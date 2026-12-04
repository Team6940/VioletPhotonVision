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

package org.photonvision.common.configuration;

import io.avaje.jsonb.Json;

/**
 * Controls the size and rate of the MJPEG streams the dashboard previews. Deliberately separate
 * from the per-pipeline streaming frame divisor: that one trades detection resolution for
 * processing speed, while this one only exists to keep the browser preview cheap.
 */
@Json
public class StreamPreviewSettings {
    public static final int DEFAULT_WIDTH = 340;
    public static final int DEFAULT_HEIGHT = 200;
    public static final int DEFAULT_FPS = 10;

    public int width = DEFAULT_WIDTH;
    public int height = DEFAULT_HEIGHT;
    public int fps = DEFAULT_FPS;

    /**
     * When set, the preview follows the camera's configured input resolution and frame rate instead
     * of {@link #width}/{@link #height}/{@link #fps}.
     */
    public boolean followInputResolution = false;

    public StreamPreviewSettings() {}

    public StreamPreviewSettings(int width, int height, int fps, boolean followInputResolution) {
        this.width = width;
        this.height = height;
        this.fps = fps;
        this.followInputResolution = followInputResolution;
    }

    /** Clamp away nonsensical values that a hand-edited config or a bad request could produce. */
    public void sanitize() {
        width = Math.clamp(width, 16, 7680);
        height = Math.clamp(height, 16, 4320);
        fps = Math.clamp(fps, 0, 120); // 0 means unlimited
    }
}
