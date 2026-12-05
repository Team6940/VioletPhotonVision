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

package org.photonvision.vision.processes;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.Point;
import org.photonvision.vision.NativeLibraries;
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.pipeline.result.CVPipelineResult;
import org.photonvision.vision.target.TrackedTarget;

class DetectionStabilityMeasurerTest {
    private static final List<Point> CORNERS =
            List.of(new Point(0, 0), new Point(0, 1), new Point(1, 1), new Point(1, 0));

    @BeforeAll
    static void requireNativeOpenCv() {
        // photon-core's test JVM has no OpenCV natives on java.library.path, and constructing a
        // TrackedTarget allocates a Mat. Skip instead of failing where the natives are absent.
        assumeTrue(NativeLibraries.areAvailable());
    }

    private static CVPipelineResult frameWith(int targetCount) {
        List<TrackedTarget> targets = new ArrayList<>();
        for (int i = 0; i < targetCount; i++) {
            targets.add(new TrackedTarget(CORNERS));
        }
        return new CVPipelineResult(0, 0, 0, targets, new Frame());
    }

    @Test
    void averagesDetectionsOverTheFramesThatWereCounted() {
        var measurer = new DetectionStabilityMeasurer("front");
        measurer.start();

        measurer.accept(frameWith(2));
        measurer.accept(frameWith(1));
        measurer.accept(frameWith(0));

        assertEquals(3, measurer.getFrameCount());
        assertEquals(3, measurer.getTotalDetections());
        assertEquals(1.0, measurer.getDetectionsPerFrame(), 1e-9);
    }

    @Test
    void ignoresResultsThatCarryNoFrame() {
        var measurer = new DetectionStabilityMeasurer("front");
        measurer.start();

        // What the pipeline emits before the camera is connected, in driver mode, or disabled.
        measurer.accept(new CVPipelineResult(0, 0, 0, List.<TrackedTarget>of(), (Frame) null));

        assertEquals(0, measurer.getFrameCount());
        assertEquals(0.0, measurer.getDetectionsPerFrame(), 1e-9);
    }

    @Test
    void reportsNothingBeforeStartAndAfterStop() {
        var measurer = new DetectionStabilityMeasurer("front");
        measurer.accept(frameWith(3));
        assertEquals(0, measurer.getFrameCount());

        measurer.start();
        measurer.accept(frameWith(3));
        measurer.stop();
        measurer.accept(frameWith(3));

        assertEquals(1, measurer.getFrameCount());
        assertFalse(measurer.isRunning());
    }

    @Test
    void resetClearsAccumulatedNumbers() {
        var measurer = new DetectionStabilityMeasurer("front");
        measurer.start();
        measurer.accept(frameWith(2));

        measurer.reset();

        assertEquals(0, measurer.getFrameCount());
        assertEquals(0, measurer.getTotalDetections());
        assertEquals(0.0, measurer.getDetectionsPerFrame(), 1e-9);
        assertTrue(measurer.getDetectionsPerFrameByTag().isEmpty());
    }
}
