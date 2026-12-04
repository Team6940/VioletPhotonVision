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
     * <p>Deliberately excluded: {@code threads} (affects speed, not quality) and {@code tagFamily} /
     * {@code doMultiTarget} / {@code doSingleTargetAlways} (change what a result means rather than
     * how good it is).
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
}
