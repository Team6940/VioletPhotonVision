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

import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import org.photonvision.common.dataflow.CVPipelineResultConsumer;
import org.photonvision.common.dataflow.DataChangeService;
import org.photonvision.common.dataflow.events.OutgoingUIEvent;
import org.photonvision.vision.pipeline.result.CVPipelineResult;

/**
 * Accumulates detection counts over a user-started measurement window and reports detections per
 * frame (DpF).
 *
 * <p>This has to live in the backend: results only reach the UI at 10 Hz, so counting in the
 * browser would silently miss frames.
 */
public class DetectionStabilityMeasurer implements CVPipelineResultConsumer {
    /**
     * Push interim numbers to the UI at this rate; the user-visible value rarely changes faster.
     */
    private static final long UPDATE_PERIOD_MS = 1000 / 5;

    private final String uniqueName;

    private boolean running = false;
    private long frameCount = 0;
    private long totalDetections = 0;
    private final Map<Integer, Long> framesPerTag = new TreeMap<>();

    private long lastUpdateTime = 0;

    public DetectionStabilityMeasurer(String uniqueName) {
        this.uniqueName = uniqueName;
    }

    @Override
    public void accept(CVPipelineResult result) {
        if (!running) return;

        // Dummy results (camera not connected yet, disabled, driver mode) have no frame
        if (result.inputAndOutputFrame == null) return;

        frameCount++;
        totalDetections += result.targets.size();

        for (var target : result.targets) {
            int id = target.getFiducialId();
            if (id >= 0) framesPerTag.merge(id, 1L, Long::sum);
        }

        long now = System.currentTimeMillis();
        if (now - lastUpdateTime >= UPDATE_PERIOD_MS) {
            lastUpdateTime = now;
            broadcast();
        }
    }

    public synchronized void start() {
        frameCount = 0;
        totalDetections = 0;
        framesPerTag.clear();
        lastUpdateTime = 0;
        running = true;
        broadcast();
    }

    public synchronized void stop() {
        running = false;
        broadcast();
    }

    public synchronized void reset() {
        running = false;
        frameCount = 0;
        totalDetections = 0;
        framesPerTag.clear();
        lastUpdateTime = 0;
        broadcast();
    }

    public synchronized boolean isRunning() {
        return running;
    }

    public synchronized long getFrameCount() {
        return frameCount;
    }

    public synchronized long getTotalDetections() {
        return totalDetections;
    }

    public synchronized double getDetectionsPerFrame() {
        return frameCount == 0 ? 0 : (double) totalDetections / frameCount;
    }

    /** Per tag ID: the fraction of frames in which that tag was seen. */
    public synchronized Map<Integer, Double> getDetectionsPerFrameByTag() {
        Map<Integer, Double> ret = new TreeMap<>();
        if (frameCount == 0) return ret;
        for (var entry : framesPerTag.entrySet()) {
            ret.put(entry.getKey(), (double) entry.getValue() / frameCount);
        }
        return ret;
    }

    private void broadcast() {
        Map<String, Object> data = new HashMap<>();
        data.put("running", running);
        data.put("frameCount", frameCount);
        data.put("totalDetections", totalDetections);
        data.put("detectedPerFrame", getDetectionsPerFrame());
        data.put("perTag", getDetectionsPerFrameByTag());

        Map<String, Object> uiMap = new HashMap<>();
        uiMap.put(uniqueName, data);

        DataChangeService.getInstance()
                .publishEvent(OutgoingUIEvent.wrappedOf("detectionStability", uiMap));
    }
}
