/*
 * Copyright (C) Photon Vision.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.photonvision.vision.processes.autotune;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.photonvision.common.dataflow.CVPipelineResultConsumer;
import org.photonvision.common.dataflow.DataChangeService;
import org.photonvision.common.dataflow.events.OutgoingUIEvent;
import org.photonvision.common.logging.LogGroup;
import org.photonvision.common.logging.Logger;
import org.photonvision.vision.pipe.impl.FocusPipe;
import org.photonvision.vision.pipeline.AdvancedPipelineSettings;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.photonvision.vision.pipeline.CVPipelineSettings;
import org.photonvision.vision.pipeline.result.CVPipelineResult;
import org.photonvision.vision.processes.VisionSourceSettables;


/**
 * Hill-climbs pipeline parameters over a three-stage schedule.
 *
 * <p>Why stages: focus score (variance of the Laplacian) is a dense signal available on every
 * frame, so it is a good guide early when nothing is detected yet and a bad guide late -- it
 * happily rewards cranking gain and noise. Detections per frame is the metric we actually care
 * about, but it is sparse and noisy. So we walk from the dense, smooth signal to the sparse,
 * meaningful one:
 *
 * <ol>
 *   <li><b>Focus only</b> -- get the image usable (exposure, gain, blur).
 *   <li><b>Blended</b> -- focus and DpF together, weighted by the user.
 *   <li><b>DpF only</b> -- squeeze detection settings.
 * </ol>
 *
 * <p>Each parameter is searched in two passes. A coarse pass samples the whole range evenly, so the
 * fine pass starts somewhere sensible instead of walking in from wherever the user happened to
 * leave the slider. The fine pass then probes both directions at the current step, follows
 * whichever one gained more, keeps going while it keeps gaining, and shrinks the step by a constant
 * factor when neither direction helps. The step shrinks until it is below the parameter's minimum
 * step, so the search anneals onto the peak rather than hopping around it.
 *
 * <p>That two-pass shape is what keeps it usable on a discrete, noisy objective: detection counts
 * are not differentiable, and a single-sided hill climb on a noisy plateau happily wanders off.
 *
 * <p>The sharpness signal itself is never used raw. Variance of the Laplacian rises as an image
 * gets darker or noisier, so maximising it walks exposure down to its minimum and gain up to its
 * maximum -- the classic way contrast-detection autofocus gets fooled. It is therefore divided by
 * the frame's own mean intensity, and frames outside a usable exposure band score zero. That
 * mirrors what a camera does: auto-exposure settles the brightness first, and focus hunting then
 * runs at a fixed exposure instead of trading sharpness against darkness.
 *
 * <p>{@link #accept} runs on the vision thread, once per frame, so it can mutate the live settings
 * object directly; the pipeline picks the new values up on the following frame.
 */
public class PipelineAutoTuner implements CVPipelineResultConsumer {
    private static final Logger logger = new Logger(PipelineAutoTuner.class, LogGroup.VisionModule);

    /** Objective improvements smaller than this are treated as noise. */
    private static final double IMPROVEMENT_EPSILON = 1e-3;

    /** How many values the coarse pass samples across a parameter's range. */
    private static final int COARSE_SAMPLES = 5;

    /** Step multiplier applied when neither direction improves. */
    private static final double STEP_DECAY = 0.5;

    /** Mean luminance (0-255) a sharpness-based search is willing to trust. */
    private static final double LUMA_TARGET = 118;

    /** Within this distance of the target, sharpness gets full credit. */
    private static final double LUMA_FULL_CREDIT = 25;

    /** At or beyond this distance from the target, sharpness gets no credit at all. */
    private static final double LUMA_ZERO_CREDIT = 60;

    private static final long UPDATE_PERIOD_MS = 1000 / 5;

    private enum Phase {
        IDLE,
        BASELINE,
        EVAL,
        DONE
    }

    public enum Objective {
        DPF,
        FOCUS,
        WEIGHTED
    }

    private record Stage(Objective objective, double weight) {}

    private final String uniqueName;
    private final FocusPipe focusPipe = new FocusPipe();
    private final Runnable onComplete;

    // Configuration
    private AutoTuneRequest request = AutoTuneRequest.defaults();
    private final List<Stage> stages = new ArrayList<>();
    private final List<AutoTuneParam> catalog = new ArrayList<>();
    private CVPipelineSettings settings;
    private AprilTagPipelineSettings aprilTagSettings;
    private AdvancedPipelineSettings advancedSettings;
    private VisionSourceSettables settables;

    /** Original values, so a cancel can put everything back. */
    private final Map<String, Double> originalValues = new HashMap<>();

    /**
     * Values confirmed as improvements, per parameter. Kept across stages so a later stage starts
     * from the earlier stage's best configuration.
     */
    private final Map<String, Double> committedValues = new HashMap<>();

    // Stage state
    private int stageIdx;
    private Objective objective = Objective.DPF;
    private double objectiveWeight = 0.5;
    private boolean needsFocus = false;
    private long stageFramesUsed;
    private long stageFrameBudget = 1;

    /** Which part of a parameter's search the next evaluation belongs to. */
    private enum SearchStep {
        COARSE,
        PLUS,
        MINUS
    }

    // Search state
    private Phase phase = Phase.IDLE;
    private SearchStep searchStep = SearchStep.COARSE;
    private int passIdx;
    private int paramIdx;
    private double[] coarseValues = new double[0];
    private int coarseIdx;
    private double plusValue;
    private double plusScore;
    private double minusValue;
    private double minusScore;
    private double step;
    private double paramBestValue;
    private double paramBestScore;
    private double candidateValue;
    private double bestScore;

    // Evaluation accumulator
    private int evalCount;
    private double evalDpf;
    private double evalFocus;
    private long totalFrames;

    // Reference values used to normalise the blended objective, per stage
    private double baseDpf = 1;
    private double baseFocus = 1;

    private long lastUpdateTime;

    public PipelineAutoTuner(String uniqueName, Runnable onComplete) {
        this.uniqueName = uniqueName;
        this.onComplete = onComplete == null ? () -> {} : onComplete;
    }

    public synchronized boolean isRunning() {
        return phase == Phase.BASELINE || phase == Phase.EVAL;
    }

    /**
     * Begin a tune.
     *
     * @return false if nothing can be tuned (no known parameters for this pipeline, or none
     *     selected)
     */
    public synchronized boolean start(
            AutoTuneRequest rawRequest,
            CVPipelineSettings settings,
            VisionSourceSettables settables) {
        if (isRunning()) {
            logger.warn("Auto tune already running; ignoring start request");
            return false;
        }

        this.request = rawRequest.sanitized();
        this.settings = settings;
        this.settables = settables;
        this.aprilTagSettings = settings instanceof AprilTagPipelineSettings at ? at : null;
        this.advancedSettings = settings instanceof AdvancedPipelineSettings adv ? adv : null;

        resolveCatalog();

        if (catalog.isEmpty()) {
            logger.warn("Auto tune requested but no tunable parameters applied");
            return false;
        }

        stages.clear();
        stages.add(new Stage(Objective.FOCUS, 1.0));
        stages.add(new Stage(Objective.WEIGHTED, request.weight()));
        stages.add(new Stage(Objective.DPF, 1.0));

        originalValues.clear();
        committedValues.clear();
        for (var param : catalog) {
            originalValues.put(param.name(), getValue(param));
        }

        totalFrames = 0;
        stageIdx = 0;
        lastUpdateTime = 0;

        logger.info(
                "Starting auto tune over "
                        + catalog.size()
                        + " parameters in "
                        + stages.size()
                        + " stages, "
                        + request.evalFrames()
                        + " frames each");

        beginStage();
        return true;
    }

    /** Abort and put every parameter back where it started. */
    public synchronized void cancel() {
        if (!isRunning()) return;

        logger.info("Auto tune cancelled; restoring original parameters");
        restoreOriginal();
        phase = Phase.IDLE;
        broadcast();
    }

    public synchronized void reset() {
        if (isRunning()) return;
        originalValues.clear();
        committedValues.clear();
        catalog.clear();
        stages.clear();
        phase = Phase.IDLE;
    }

    @Override
    public synchronized void accept(CVPipelineResult result) {
        if (phase != Phase.BASELINE && phase != Phase.EVAL) return;

        // Dummy results (camera not connected, camera disabled) carry no real frame
        if (result.inputAndOutputFrame == null) return;

        evalDpf += result.targets.size();
        if (needsFocus) evalFocus += computeFocus(result);
        evalCount++;
        totalFrames++;
        stageFramesUsed++;

        if (evalCount >= request.evalFrames()) {
            finishEvaluation();
        } else if (totalFrames >= request.maxTotalFrames()) {
            // Out of budget mid-probe: the value on the settings object right now was never shown
            // to
            // be an improvement, so fall back to the best confirmed configuration first.
            logger.info("Auto tune budget exhausted; reverting to best confirmed values");
            revertToBestConfirmed();
            finish();
        } else if (stageFramesUsed >= stageFrameBudget) {
            logger.info("Stage " + (stageIdx + 1) + " budget exhausted; moving on");
            commitCurrentParam();
            advanceStage();
        } else {
            broadcastProgressIfDue();
        }
    }

    // ----------------------------------------------------------------- stages

    private void beginStage() {
        var stage = stages.get(stageIdx);

        objective = stage.objective();
        objectiveWeight = stage.weight();
        needsFocus = objective != Objective.DPF;

        passIdx = 0;
        paramIdx = 0;
        searchStep = SearchStep.COARSE;
        coarseValues = new double[0];
        coarseIdx = 0;
        stageFramesUsed = 0;
        stageFrameBudget =
                Math.max(
                        request.evalFrames(),
                        request.maxTotalFrames() / Math.max(1, stages.size()));

        // Scores from different objectives are not comparable, so start the stage fresh
        bestScore = 0;
        baseDpf = 1;
        baseFocus = 1;

        evalCount = 0;
        evalDpf = 0;
        evalFocus = 0;

        logger.info(
                "Auto tune stage "
                        + (stageIdx + 1)
                        + "/"
                        + stages.size()
                        + " objective="
                        + objective
                        + " budget="
                        + stageFrameBudget
                        + " frames");

        phase = Phase.BASELINE;
        broadcast();
    }

    private void advanceStage() {
        stageIdx++;
        if (stageIdx >= stages.size()) {
            finish();
            return;
        }
        beginStage();
    }

    // ---------------------------------------------------------------- search

    private void finishEvaluation() {
        double meanDpf = evalDpf / evalCount;
        double meanFocus = evalFocus / evalCount;
        double score = scoreOf(meanDpf, meanFocus);

        if (phase == Phase.BASELINE) {
            // Ratio-to-baseline is what makes the weight meaningful without having to know the
            // absolute scale of either metric.
            baseDpf = Math.max(meanDpf, 1e-6);
            baseFocus = Math.max(meanFocus, 1e-6);
            bestScore = score;

            logger.debug(
                    "Stage "
                            + (stageIdx + 1)
                            + " baseline: dpf="
                            + meanDpf
                            + " focus="
                            + meanFocus
                            + " score="
                            + score);

            beginParam(0);
        } else if (searchStep == SearchStep.COARSE) {
            recordIfBetter(score, candidateValue);
            applyNextCoarseSample();
        } else if (searchStep == SearchStep.PLUS) {
            plusScore = score;
            plusValue = candidateValue;
            applyMinusProbe();
        } else {
            minusScore = score;
            minusValue = candidateValue;
            pickDirection();
        }

        broadcastProgressIfDue();
    }

    private void beginParam(int idx) {
        if (idx >= catalog.size()) {
            passIdx++;
            if (passIdx >= request.maxPasses()) {
                advanceStage();
                return;
            }
            idx = 0;
        }

        paramIdx = idx;
        var param = catalog.get(paramIdx);
        // Whatever is currently committed *is* the best known configuration
        paramBestValue = getValue(param);
        paramBestScore = bestScore;
        step = param.initialStep();
        coarseValues = coarseGrid(param);
        coarseIdx = 0;
        searchStep = SearchStep.COARSE;

        applyNextCoarseSample();
    }

    /**
     * First pass: an even spread across the whole range, so the fine pass starts near the peak
     * instead of walking there from the user's current value one step at a time.
     */
    private double[] coarseGrid(AutoTuneParam param) {
        if (param.type() == AutoTuneParam.ParamType.BOOLEAN) {
            return new double[] {1, 0};
        }

        double[] grid = new double[COARSE_SAMPLES];
        for (int i = 0; i < COARSE_SAMPLES; i++) {
            double t = (double) i / (COARSE_SAMPLES - 1);
            grid[i] = clampAndRound(param, param.min() + t * (param.max() - param.min()));
        }
        return grid;
    }

    private void applyNextCoarseSample() {
        var param = catalog.get(paramIdx);

        while (coarseIdx < coarseValues.length) {
            double candidate = coarseValues[coarseIdx++];
            // No point re-measuring the value we are already on
            if (Math.abs(candidate - getValue(param)) < 1e-9) continue;

            candidateValue = candidate;
            setValue(param, candidate);
            startEvaluation();
            return;
        }

        beginAscent();
    }

    /** Second pass: climb from the best coarse sample until the step has annealed away. */
    private void beginAscent() {
        var param = catalog.get(paramIdx);
        setValue(param, paramBestValue);
        step = param.initialStep();
        probePlus();
    }

    private void probePlus() {
        var param = catalog.get(paramIdx);

        if (step < param.minStep() - 1e-9) {
            finishParam();
            return;
        }

        double candidate = clampAndRound(param, paramBestValue + step);
        if (Math.abs(candidate - paramBestValue) < 1e-9) {
            // Already at the top of the range; the other side may still improve
            plusScore = Double.NEGATIVE_INFINITY;
            plusValue = paramBestValue;
            applyMinusProbe();
            return;
        }

        candidateValue = candidate;
        setValue(param, candidate);
        searchStep = SearchStep.PLUS;
        startEvaluation();
    }

    private void applyMinusProbe() {
        var param = catalog.get(paramIdx);
        double candidate = clampAndRound(param, paramBestValue - step);

        if (Math.abs(candidate - paramBestValue) < 1e-9) {
            // Nothing to gain on that side either; let pickDirection() decide
            minusScore = Double.NEGATIVE_INFINITY;
            minusValue = paramBestValue;
            pickDirection();
            return;
        }

        candidateValue = candidate;
        setValue(param, candidate);
        searchStep = SearchStep.MINUS;
        startEvaluation();
    }

    private void pickDirection() {
        var param = catalog.get(paramIdx);
        boolean plusWon = plusScore >= minusScore;
        double winnerScore = plusWon ? plusScore : minusScore;
        double winnerValue = plusWon ? plusValue : minusValue;

        if (winnerScore > paramBestScore + IMPROVEMENT_EPSILON) {
            // Follow whichever direction gained more, still at the current step
            recordIfBetter(winnerScore, winnerValue);
            setValue(param, paramBestValue);
            probePlus();
            return;
        }

        // Neither side helped: shrink the step and retry from the best point so far
        setValue(param, paramBestValue);
        step *= STEP_DECAY;
        probePlus();
    }

    /** Keep the best value seen for this parameter, and the best overall score for the stage. */
    private void recordIfBetter(double score, double value) {
        if (score > paramBestScore + IMPROVEMENT_EPSILON) {
            paramBestScore = score;
            paramBestValue = value;
        }
        if (score > bestScore) bestScore = score;
    }

    private void startEvaluation() {
        phase = Phase.EVAL;
        evalCount = 0;
        evalDpf = 0;
        evalFocus = 0;
    }

    private void finishParam() {
        commitCurrentParam();
        beginParam(paramIdx + 1);
    }

    /** Record the current parameter's best value as confirmed, so later stages build on it. */
    private void commitCurrentParam() {
        if (paramIdx < catalog.size()) {
            var param = catalog.get(paramIdx);
            setValue(param, paramBestValue);
            committedValues.put(param.name(), paramBestValue);
        }
    }

    /**
     * Restore the best confirmed configuration: every finished parameter goes back to its committed
     * value, and the parameter currently being probed goes back to its best-so-far.
     */
    private void revertToBestConfirmed() {
        for (var param : catalog) {
            Double committed = committedValues.get(param.name());
            if (committed != null) {
                setValue(param, committed);
            } else if (paramIdx < catalog.size()
                    && catalog.get(paramIdx).name().equals(param.name())) {
                setValue(param, paramBestValue);
            }
        }
    }

    // ------------------------------------------------------------- parameter IO

    private double clampAndRound(AutoTuneParam param, double value) {
        double clamped = Math.clamp(value, param.min(), param.max());
        if (param.type() == AutoTuneParam.ParamType.INT
                || param.type() == AutoTuneParam.ParamType.BOOLEAN) {
            clamped = Math.round(clamped);
        }
        return clamped;
    }

    private double getValue(AutoTuneParam param) {
        return switch (param.name()) {
            case "decimate" -> aprilTagSettings.decimate;
            case "blur" -> aprilTagSettings.blur;
            case "numIterations" -> aprilTagSettings.numIterations;
            case "hammingDist" -> aprilTagSettings.hammingDist;
            case "decisionMargin" -> aprilTagSettings.decisionMargin;
            case "refineEdges" -> aprilTagSettings.refineEdges ? 1 : 0;
            case "cameraBrightness" -> advancedSettings.cameraBrightness;
            case "cameraGain" -> advancedSettings.cameraGain;
            case "cameraExposureRaw" -> advancedSettings.cameraExposureRaw;
            default ->
                    throw new IllegalArgumentException(
                            "Unknown auto tune parameter " + param.name());
        };
    }

    private void setValue(AutoTuneParam param, double value) {
        switch (param.name()) {
            case "decimate" -> aprilTagSettings.decimate = (int) value;
            case "blur" -> aprilTagSettings.blur = value;
            case "numIterations" -> aprilTagSettings.numIterations = (int) value;
            case "hammingDist" -> aprilTagSettings.hammingDist = (int) value;
            case "decisionMargin" -> aprilTagSettings.decisionMargin = (int) value;
            case "refineEdges" -> aprilTagSettings.refineEdges = value >= 0.5;
            case "cameraBrightness" -> {
                advancedSettings.cameraBrightness = (int) value;
                settables.setBrightness((int) value);
            }
            case "cameraGain" -> {
                advancedSettings.cameraGain = (int) value;
                settables.setGain((int) value);
            }
            case "cameraExposureRaw" -> {
                advancedSettings.cameraExposureRaw = value;
                settables.setExposureRaw(value);
            }
            default ->
                    throw new IllegalArgumentException(
                            "Unknown auto tune parameter " + param.name());
        }
    }

    private void restoreOriginal() {
        for (var param : catalog) {
            Double original = originalValues.get(param.name());
            if (original != null) setValue(param, original);
        }
    }

    // ------------------------------------------------------------------ scoring

    private double scoreOf(double dpf, double focus) {
        return switch (objective) {
            case DPF -> dpf;
            case FOCUS -> focus;
            case WEIGHTED ->
                    objectiveWeight * (dpf / baseDpf) + (1 - objectiveWeight) * (focus / baseFocus);
        };
    }

    /**
     * Sharpness of the raw input frame, normalised so it can be compared across exposures.
     *
     * <p>Raw variance of the Laplacian is not usable as an exposure objective: it grows as the
     * image gets darker or noisier, so maximising it drives exposure to its minimum and gain to its
     * maximum. Contrast-detection autofocus avoids this by dividing the high-frequency energy by
     * the image's own intensity (brightness-invariant sharpness) and by only trusting frames that
     * sit in a usable exposure band -- the same guard an auto-exposure loop gives it in a real
     * camera, where AE converges first and focus hunting happens afterwards at a fixed exposure.
     *
     * <p>Allocates a Mat per call, so the intermediate must be released immediately.
     */
    private double computeFocus(CVPipelineResult result) {
        try {
            var mat = result.inputAndOutputFrame.colorImage.getMat();
            if (mat == null || mat.empty()) return 0;

            var pipeResult = focusPipe.run(mat);
            if (pipeResult == null || pipeResult.output == null) return 0;

            try {
                return scoredSharpness(pipeResult.output.variance, mat);
            } finally {
                if (pipeResult.output.frame != null) pipeResult.output.frame.release();
            }
        } catch (Exception e) {
            logger.debug("Could not compute focus score during auto tune: " + e);
            return 0;
        }
    }

    /**
     * Brightness-normalised sharpness, zeroed outside the exposure band. Package-private for tests.
     */
    static double scoredSharpness(double laplacianVariance, Mat mat) {
        double mean = meanLuma(mat);
        if (mean < 1) return 0;

        double normalised = laplacianVariance / (mean * mean);
        return normalised * lumaGate(mean);
    }

    /**
     * Full credit inside {@link #LUMA_FULL_CREDIT} of {@link #LUMA_TARGET}, ramping to zero at
     * {@link #LUMA_ZERO_CREDIT}. Without this the darkest search candidate always wins the
     * sharpness test.
     */
    static double lumaGate(double meanLuma) {
        double delta = Math.abs(meanLuma - LUMA_TARGET);
        return Math.clamp(
                (LUMA_ZERO_CREDIT - delta) / (LUMA_ZERO_CREDIT - LUMA_FULL_CREDIT), 0.0, 1.0);
    }

    static double meanLuma(Mat mat) {
        var mean = Core.mean(mat);
        int channels = Math.clamp(mat.channels(), 1, 3);
        if (channels == 1) return mean.val[0];

        double sum = 0;
        for (int i = 0; i < channels; i++) sum += mean.val[i];
        return sum / channels;
    }

    // ----------------------------------------------------------------- catalog

    private void resolveCatalog() {
        List<AutoTuneParam> available = AutoTuneParam.forPipeline(settings);

        for (var param : available) {
            if (!request.params().isEmpty() && !request.params().contains(param.name())) continue;

            if (param.name().equals("cameraGain")) {
                // Only offer gain when the camera actually has one (a negative value is the
                // "unsupported" sentinel the settings use)
                if (!settables.hasGainControl() && advancedSettings.cameraGain < 0) {
                    continue;
                }
                double min = settables.getMinGain();
                double max = settables.getMaxGain();
                catalog.add(
                        new AutoTuneParam(
                                param.name(),
                                param.type(),
                                min,
                                max,
                                Math.max(1, (max - min) / 10),
                                Math.max(1, (max - min) / 50),
                                true));
            } else if (param.name().equals("cameraExposureRaw")) {
                double min = settables.getMinExposureRaw();
                double max = settables.getMaxExposureRaw();
                catalog.add(
                        new AutoTuneParam(
                                param.name(),
                                param.type(),
                                min,
                                max,
                                Math.max(1, (max - min) / 10),
                                Math.max(1, (max - min) / 50),
                                true));
            } else {
                catalog.add(param);
            }
        }
    }

    // ---------------------------------------------------------------- progress

    private void finish() {
        if (phase == Phase.DONE) return;
        phase = Phase.DONE;

        // Whatever is applied now should be the best confirmed configuration
        revertToBestConfirmed();
        broadcast();

        try {
            onComplete.run();
        } catch (Exception e) {
            logger.error("Auto tune completion callback failed", e);
        }
    }

    private void broadcastProgressIfDue() {
        long now = System.currentTimeMillis();
        if (now - lastUpdateTime < UPDATE_PERIOD_MS) return;
        lastUpdateTime = now;
        broadcast();
    }

    private void broadcast() {
        Map<String, Object> data = new HashMap<>();
        data.put("running", isRunning());
        data.put("phase", phase.name());
        data.put("objective", objective.name());
        data.put("stageIndex", Math.min(stageIdx + 1, stages.size()));
        data.put("stageCount", stages.size());
        data.put("currentParam", paramIdx < catalog.size() ? catalog.get(paramIdx).name() : "");
        data.put("candidateValue", candidateValue);
        data.put("bestObjective", bestScore);
        data.put("framesUsed", totalFrames);
        data.put("maxFrames", request.maxTotalFrames());
        data.put("pass", passIdx + 1);
        data.put("maxPasses", request.maxPasses());

        Map<String, Object> values = new HashMap<>();
        for (var param : catalog) {
            values.put(param.name(), getValue(param));
        }
        data.put("currentValues", values);

        Map<String, Object> uiMap = new HashMap<>();
        uiMap.put(uniqueName, data);

        DataChangeService.getInstance()
                .publishEvent(OutgoingUIEvent.wrappedOf("autoTuneProgress", uiMap));
    }
}
