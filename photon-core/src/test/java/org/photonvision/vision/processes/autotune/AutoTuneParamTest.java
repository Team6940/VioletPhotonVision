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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.photonvision.vision.NativeLibraries;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.photonvision.vision.pipeline.CVPipelineSettings;

class AutoTuneParamTest {
    @BeforeAll
    static void requireNativeOpenCv() {
        // Constructing pipeline settings initialises TargetModel, which allocates a Mat.
        assumeTrue(NativeLibraries.areAvailable());
    }

    private static List<String> namesFor(CVPipelineSettings settings) {
        return AutoTuneParam.forPipeline(settings).stream().map(AutoTuneParam::name).toList();
    }

    @Test
    void offersTagParametersThenCameraParameters() {
        assertEquals(
                List.of(
                        "decimate",
                        "blur",
                        "numIterations",
                        "hammingDist",
                        "decisionMargin",
                        "refineEdges",
                        "cameraBrightness",
                        "cameraGain",
                        "cameraExposureRaw"),
                namesFor(new AprilTagPipelineSettings()));
    }

    @Test
    void excludesParametersThatChangeWhatAResultMeans() {
        var names = namesFor(new AprilTagPipelineSettings());

        // Tuning any of these would redefine the output rather than improve it.
        assertFalse(names.contains("threads"));
        assertFalse(names.contains("tagFamily"));
        assertFalse(names.contains("doMultiTarget"));
        assertFalse(names.contains("doSingleTargetAlways"));
    }

    @Test
    void marksCameraParametersSoTheirRangeCanBeReplacedAtStart() {
        var params = AutoTuneParam.forPipeline(new AprilTagPipelineSettings());

        assertTrue(
                params.stream()
                        .filter(AutoTuneParam::cameraParam)
                        .map(AutoTuneParam::name)
                        .toList()
                        .containsAll(
                                List.of("cameraBrightness", "cameraGain", "cameraExposureRaw")));
        assertFalse(
                params.stream()
                        .filter(p -> p.name().equals("decimate"))
                        .findFirst()
                        .orElseThrow()
                        .cameraParam());
    }

    /**
     * The filter has to run before anything touches the driver: a caller that only tunes pipeline
     * parameters must not need a live camera.
     */
    @Test
    void resolveFiltersBeforeTouchingSettables() {
        var resolved =
                AutoTuneParam.resolve(
                        new AprilTagPipelineSettings(), null, List.of("decimate", "blur"));

        assertEquals(
                List.of("decimate", "blur"), resolved.stream().map(AutoTuneParam::name).toList());
    }

    @Test
    void pipelineParametersCarryUsableStepsWithinTheirBounds() {
        for (var param : AutoTuneParam.forPipeline(new AprilTagPipelineSettings())) {
            assertTrue(param.min() <= param.max(), param.name() + " has an empty range");
            assertTrue(param.initialStep() > 0, param.name() + " cannot move");
            assertTrue(param.minStep() > 0, param.name() + " would never settle");
            assertTrue(param.minStep() <= param.initialStep(), param.name() + " steps upward");
        }
    }
}
