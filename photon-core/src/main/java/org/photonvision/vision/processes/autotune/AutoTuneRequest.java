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

/**
 * What the user asked Auto Tune to do.
 *
 * <p>The tuning schedule itself is fixed in three stages (focus, then a blend, then detections) --
 * see {@link PipelineAutoTuner}. Only the blend weight is exposed, because that is the one genuinely
 * ambiguous knob.
 *
 * @param weight for the blended middle stage, how much to favour DpF (0..1)
 * @param params names of the parameters that are allowed to change
 * @param evalFrames how many frames to average each candidate over. Detection counts are noisy frame
 *     to frame, so this must not be too small
 * @param maxTotalFrames overall budget across all stages, so a tune always terminates
 * @param maxPasses how many times to sweep the parameter list within each stage
 */
public record AutoTuneRequest(
        double weight,
        List<String> params,
        int evalFrames,
        int maxTotalFrames,
        int maxPasses) {

    public static final int DEFAULT_EVAL_FRAMES = 20;
    public static final int DEFAULT_MAX_TOTAL_FRAMES = 2000;
    public static final int DEFAULT_MAX_PASSES = 1;

    public static AutoTuneRequest defaults() {
        return new AutoTuneRequest(0.5, List.of(), DEFAULT_EVAL_FRAMES, DEFAULT_MAX_TOTAL_FRAMES, DEFAULT_MAX_PASSES);
    }

    public AutoTuneRequest sanitized() {
        return new AutoTuneRequest(
                Math.clamp(weight, 0.0, 1.0),
                params == null ? List.of() : new ArrayList<>(params),
                Math.clamp(evalFrames, 5, 200),
                Math.clamp(maxTotalFrames, 50, 100_000),
                Math.clamp(maxPasses, 1, 10));
    }
}
