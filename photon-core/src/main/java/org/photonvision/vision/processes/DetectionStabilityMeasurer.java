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

    /**
     * Guards the counters. Deliberately never held while publishing: a websocket send can block,
     * and {@link #accept} runs on the vision thread, so publishing under the lock stalled the whole
     * pipeline -- and with it the camera stream -- the moment a measurement started.
     */
    private final Object lock = new Object();

    /** Read on the vision thread for every frame, so it is kept cheap. */
    private volatile boolean running = false;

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

        Map<String, Object> payload = null;

        synchronized (lock) {
            frameCount++;
            totalDetections += result.targets.size();

            for (var target : result.targets) {
                int id = target.getFiducialId();
                if (id >= 0) framesPerTag.merge(id, 1L, Long::sum);
            }

            long now = System.currentTimeMillis();
            if (now - lastUpdateTime >= UPDATE_PERIOD_MS) {
                lastUpdateTime = now;
                payload = snapshotLocked();
            }
        }

        if (payload != null) publish(payload);
    }

    public void start() {
        Map<String, Object> payload;

        synchronized (lock) {
            frameCount = 0;
            totalDetections = 0;
            framesPerTag.clear();
            lastUpdateTime = 0;
            running = true;
            payload = snapshotLocked();
        }

        publish(payload);
    }

    public void stop() {
        Map<String, Object> payload;

        synchronized (lock) {
            running = false;
            payload = snapshotLocked();
        }

        publish(payload);
    }

    public void reset() {
        Map<String, Object> payload;

        synchronized (lock) {
            running = false;
            frameCount = 0;
            totalDetections = 0;
            framesPerTag.clear();
            lastUpdateTime = 0;
            payload = snapshotLocked();
        }

        publish(payload);
    }

    public boolean isRunning() {
        return running;
    }

    public long getFrameCount() {
        synchronized (lock) {
            return frameCount;
        }
    }

    public long getTotalDetections() {
        synchronized (lock) {
            return totalDetections;
        }
    }

    public double getDetectionsPerFrame() {
        synchronized (lock) {
            return frameCount == 0 ? 0 : (double) totalDetections / frameCount;
        }
    }

    /** Per tag ID: the fraction of frames in which that tag was seen. */
    public Map<Integer, Double> getDetectionsPerFrameByTag() {
        Map<Integer, Double> ret = new TreeMap<>();

        synchronized (lock) {
            if (frameCount == 0) return ret;
            for (var entry : framesPerTag.entrySet()) {
                ret.put(entry.getKey(), (double) entry.getValue() / frameCount);
            }
        }

        return ret;
    }

    private void publish(Map<String, Object> snapshot) {
        Map<String, Object> uiMap = new HashMap<>();
        uiMap.put(uniqueName, snapshot);

        DataChangeService.getInstance()
                .publishEvent(OutgoingUIEvent.wrappedOf("detectionStability", uiMap));
    }

    /** Builds the UI payload. Caller must hold {@link #lock}. */
    private Map<String, Object> snapshotLocked() {
        Map<String, Object> data = new HashMap<>();
        data.put("running", running);
        data.put("frameCount", frameCount);
        data.put("totalDetections", totalDetections);
        data.put("detectedPerFrame", frameCount == 0 ? 0.0 : (double) totalDetections / frameCount);

        // Keys must be strings: this map is serialised straight to JSON for the UI, and an integer
        // key makes the jsonb writer throw a ClassCastException. That exception killed every
        // broadcast once the first tag was seen, so the measurement looked frozen exactly when it
        // started producing something.
        Map<String, Double> perTag = new TreeMap<>();
        if (frameCount > 0) {
            for (var entry : framesPerTag.entrySet()) {
                perTag.put(String.valueOf(entry.getKey()), (double) entry.getValue() / frameCount);
            }
        }
        data.put("perTag", perTag);

        return data;
    }
}
