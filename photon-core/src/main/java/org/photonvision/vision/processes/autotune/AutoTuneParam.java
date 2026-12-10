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
import java.util.List;
import org.photonvision.vision.pipeline.AdvancedPipelineSettings;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.photonvision.vision.pipeline.CVPipelineSettings;
import org.photonvision.vision.processes.VisionSourceSettables;

/**
 * What Auto Tune is allowed to move, and by how much.
 *
 * <p>Bounds are either static (pipeline parameters) or supplied by the caller at start time (camera
 * controls, where the driver decides the range -- see {@code VisionSourceSettables#getMinGain}).
 */
public record AutoTuneParam(
        String name,
        ParamType type,
        double min,
        double max,
        double initialStep,
        double minStep,
        boolean cameraParam) {

    public enum ParamType {
        INT,
        DOUBLE,
        BOOLEAN
    }

    /**
     * The parameters Auto Tune offers for a given pipeline.
     *
     * <p>Deliberately excluded: {@code threads} (affects speed, not quality) and {@code tagFamily}
     * / {@code doMultiTarget} / {@code doSingleTargetAlways} (change what a result means rather
     * than how good it is).
     */
    public static List<AutoTuneParam> forPipeline(CVPipelineSettings settings) {
        List<AutoTuneParam> ret = new ArrayList<>();

        if (settings instanceof AprilTagPipelineSettings) {
            ret.add(new AutoTuneParam("decimate", ParamType.INT, 1, 8, 1, 1, false));
            ret.add(new AutoTuneParam("blur", ParamType.DOUBLE, 0, 10, 1, 0.25, false));
            ret.add(new AutoTuneParam("numIterations", ParamType.INT, 5, 100, 10, 5, false));
            ret.add(new AutoTuneParam("hammingDist", ParamType.INT, 0, 3, 1, 1, false));
            ret.add(new AutoTuneParam("decisionMargin", ParamType.INT, 0, 255, 25, 5, false));
            ret.add(new AutoTuneParam("refineEdges", ParamType.BOOLEAN, 0, 1, 1, 1, false));
        }

        if (settings instanceof AdvancedPipelineSettings) {
            // min/max for exposure and gain are replaced with the driver's real range at start time
            ret.add(new AutoTuneParam("cameraBrightness", ParamType.INT, 0, 100, 10, 5, true));
            ret.add(new AutoTuneParam("cameraGain", ParamType.INT, 0, 100, 10, 5, true));
            ret.add(new AutoTuneParam("cameraExposureRaw", ParamType.DOUBLE, 0, 100, 10, 2, true));
        }

        return ret;
    }

    /**
     * The catalogue with everything resolved that only the running system knows: the driver's real
     * gain and exposure ranges, and whether this camera has a gain control at all.
     *
     * <p>This is the single source of truth for both the tuner and what the UI is told it may tune,
     * so the two cannot drift apart.
     *
     * @param wanted parameter names to keep; empty keeps everything. Filtering happens first, so a
     *     caller that only tunes pipeline parameters never has to supply settables.
     */
    public static List<AutoTuneParam> resolve(
            CVPipelineSettings settings, VisionSourceSettables settables, List<String> wanted) {
        List<AutoTuneParam> ret = new ArrayList<>();

        for (var param : forPipeline(settings)) {
            if (!wanted.isEmpty() && !wanted.contains(param.name())) continue;

            switch (param.name()) {
                case "cameraGain" -> {
                    boolean storedUnsupported =
                            settings instanceof AdvancedPipelineSettings adv && adv.cameraGain < 0;
                    if (!settables.hasGainControl() && storedUnsupported) continue;
                    ret.add(withDriverRange(param, settables.getMinGain(), settables.getMaxGain()));
                }
                case "cameraExposureRaw" ->
                        ret.add(
                                withDriverRange(
                                        param,
                                        settables.getMinExposureRaw(),
                                        settables.getMaxExposureRaw()));
                default -> ret.add(param);
            }
        }

        return ret;
    }

    /** Steps are scaled to the driver's range so a coarse pass spans it in a handful of samples. */
    private static AutoTuneParam withDriverRange(AutoTuneParam param, double min, double max) {
        double lo = Math.min(min, max);
        double hi = Math.max(min, max);
        double span = Math.max(1, hi - lo);

        return new AutoTuneParam(
                param.name(),
                param.type(),
                lo,
                hi,
                Math.max(1, span / 10),
                Math.max(1, span / 50),
                true);
    }
}
