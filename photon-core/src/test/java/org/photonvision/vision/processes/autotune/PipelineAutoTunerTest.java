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

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.opencv.core.CvType;
import org.opencv.core.Mat;
import org.photonvision.vision.NativeLibraries;
import org.photonvision.vision.frame.Frame;
import org.photonvision.vision.frame.FrameStaticProperties;
import org.photonvision.vision.frame.FrameThresholdType;
import org.photonvision.vision.opencv.CVMat;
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

    /**
     * A frame whose focus score peaks at {@code blur == 4}: stripe pitch shrinks as blur approaches
     * 4, so variance of the Laplacian rises. Lets the search be judged against a known optimum.
     */
    private static CVPipelineResult frameFor(double blur) {
        int width = 320;
        int height = 60;
        int halfPeriod = Math.max(1, (int) Math.round(1 + 2 * Math.abs(blur - 4)));

        byte[] pixels = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = (byte) ((x / halfPeriod) % 2 == 0 ? 255 : 0);
            }
        }

        Mat mat = new Mat(height, width, CvType.CV_8UC1);
        mat.put(0, 0, pixels);

        var frame =
                new Frame(
                        0,
                        new CVMat(mat),
                        new CVMat(mat),
                        FrameThresholdType.NONE,
                        0,
                        new FrameStaticProperties(width, height, 60, null));
        return new CVPipelineResult(0, 0, 0, List.of(), frame);
    }

    /**
     * The point of the guard: a dark frame must never look sharper than a well exposed one, or the
     * exposure search runs away to its minimum.
     */
    @Test
    void darkFramesDoNotScoreAsSharperThanWellExposedOnes() {
        Mat dark = striped(320, 60, 1, 20);
        Mat exposed = striped(320, 60, 1, 255);

        double darkScore = PipelineAutoTuner.scoredSharpness(laplacianVariance(dark), dark);
        double exposedScore =
                PipelineAutoTuner.scoredSharpness(laplacianVariance(exposed), exposed);

        assertEquals(
                0.0, PipelineAutoTuner.lumaGate(2), 1e-9, "the darkest candidates must score 0");
        assertEquals(1.0, PipelineAutoTuner.lumaGate(118), 1e-9);
        assertTrue(
                darkScore < exposedScore,
                "dark frame scored " + darkScore + " vs exposed " + exposedScore);
    }

    /**
     * Brightness-normalised: the same pattern should not score better just because it is dimmer.
     */
    @Test
    void sharpnessIsNormalisedByBrightnessWithinTheUsableBand() {
        // Amplitudes chosen so both means (100 and 140) sit inside the full-credit band, leaving
        // the
        // normalisation itself as the only thing that can differ.
        Mat dim = striped(320, 60, 1, 200);
        Mat bright = striped(320, 60, 1, 230);

        assertEquals(1.0, PipelineAutoTuner.lumaGate(PipelineAutoTuner.meanLuma(dim)), 1e-9);
        assertEquals(1.0, PipelineAutoTuner.lumaGate(PipelineAutoTuner.meanLuma(bright)), 1e-9);

        double dimScore = PipelineAutoTuner.scoredSharpness(laplacianVariance(dim), dim);
        double brightScore = PipelineAutoTuner.scoredSharpness(laplacianVariance(bright), bright);

        assertEquals(
                dimScore,
                brightScore,
                0.05 * dimScore + 1e-6,
                "same pattern at two usable brightnesses should score about the same");
    }

    private static Mat striped(int width, int height, int halfPeriod, int amplitude) {
        // Bytes are unsigned in the Mat, so an amplitude over 255 would silently wrap
        byte[] pixels = new byte[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = (byte) ((x / halfPeriod) % 2 == 0 ? amplitude : 0);
            }
        }

        Mat mat = new Mat(height, width, CvType.CV_8UC1);
        mat.put(0, 0, pixels);
        return mat;
    }

    private static double laplacianVariance(Mat mat) {
        Mat lap = new Mat();
        var mean = new org.opencv.core.MatOfDouble();
        var stddev = new org.opencv.core.MatOfDouble();
        try {
            org.opencv.imgproc.Imgproc.Laplacian(mat, lap, CvType.CV_64F);
            org.opencv.core.Core.meanStdDev(lap, mean, stddev);
            double sd = stddev.get(0, 0)[0];
            return sd * sd;
        } finally {
            lap.release();
            mean.release();
            stddev.release();
        }
    }

    @Test
    void coarseScanThenAscentFindsTheFocusPeakFarFromTheStartingValue() {
        var settings = new AprilTagPipelineSettings();
        settings.blur = 0; // optimum is 4, so a local climb alone would have to cross the range
        var tuner = new PipelineAutoTuner("front", null);

        assertTrue(
                tuner.start(new AutoTuneRequest(0.5, List.of("blur"), 5, 6000, 1), settings, null));

        List<Double> probed = new ArrayList<>();
        for (int i = 0; i < 5000 && tuner.isRunning(); i++) {
            probed.add(settings.blur);
            tuner.accept(frameFor(settings.blur));
        }

        assertFalse(tuner.isRunning());
        // The coarse pass has to reach the far end of the range, not crawl there in +1 steps
        assertTrue(
                probed.stream().anyMatch(v -> v >= 7.5),
                "coarse pass should sample the far end of the range, probed " + probed);
        // And the search should anneal onto the peak
        assertEquals(
                4.0, settings.blur, 0.3, "should converge on the focus peak, probed " + probed);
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
