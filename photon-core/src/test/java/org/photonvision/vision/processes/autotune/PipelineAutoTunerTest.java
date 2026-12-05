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
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.pipeline.AprilTagPipelineSettings;
import org.photonvision.vision.pipeline.result.CVPipelineResult;

/**
 * Only `decimate` is selected in these tests, which keeps {@code settables} unreferenced: the tuner
 * only dereferences it for camera parameters, so a null stands in here without any stubbing.
 */
class PipelineAutoTunerTest {
    @BeforeAll
    static void requireNativeOpenCv() {
        // Both the pipeline settings and a Frame allocate OpenCV Mats.
        assumeTrue(NativeLibraries.areAvailable());
    }

    private static AutoTuneRequest requestFor(String param, int evalFrames, int maxTotalFrames) {
        return new AutoTuneRequest(0.5, List.of(param), evalFrames, maxTotalFrames, 1);
    }

    private static CVPipelineResult emptyFrame() {
        return new CVPipelineResult(0, 0, 0, List.of(), new Frame());
    }

    @Test
    void refusesToStartWhenNoSelectedParameterIsTunable() {
        var tuner = new PipelineAutoTuner("front", null);

        assertFalse(
                tuner.start(
                        requestFor("notAParameter", 5, 50), new AprilTagPipelineSettings(), null));
        assertFalse(tuner.isRunning());
    }

    @Test
    void cancelPutsTheParameterBackWhereItStarted() {
        var settings = new AprilTagPipelineSettings();
        settings.decimate = 4;
        var tuner = new PipelineAutoTuner("front", null);
        assertTrue(tuner.start(requestFor("decimate", 5, 50), settings, null));

        settings.decimate = 1; // whatever a probe left behind
        tuner.cancel();

        assertEquals(4, settings.decimate);
        assertFalse(tuner.isRunning());
    }

    @Test
    void exhaustingTheBudgetNeverLeavesAnUnvalidatedCandidateApplied() {
        var settings = new AprilTagPipelineSettings();
        settings.decimate = 4;
        var tuner = new PipelineAutoTuner("front", null);
        assertTrue(tuner.start(requestFor("decimate", 5, 50), settings, null));

        // Frames with no detections and no focus score: nothing can be shown to be an improvement.
        for (int i = 0; i < 500 && tuner.isRunning(); i++) {
            tuner.accept(emptyFrame());
        }

        assertFalse(tuner.isRunning());
        assertEquals(4, settings.decimate);
    }

    @Test
    void aSecondStartIsIgnoredWhileTuning() {
        var settings = new AprilTagPipelineSettings();
        var tuner = new PipelineAutoTuner("front", null);
        assertTrue(tuner.start(requestFor("decimate", 5, 50), settings, null));

        assertFalse(tuner.start(requestFor("decimate", 5, 50), settings, null));
        assertTrue(tuner.isRunning());

        tuner.cancel();
    }
}
