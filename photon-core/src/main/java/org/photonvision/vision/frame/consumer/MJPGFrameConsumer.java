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

package org.photonvision.vision.frame.consumer;

import org.photonvision.vision.frame.StaticFrames;
import org.photonvision.vision.opencv.CVMat;
import org.wpilib.networktables.NetworkTablesJNI;
import org.wpilib.util.PixelFormat;
import org.wpilib.vision.camera.*;
import org.wpilib.vision.stream.CameraServer;

public class MJPGFrameConsumer implements AutoCloseable {
    private long lastFrameTimeNs;

    /** Minimum nanoseconds between pushed frames. 0 means unlimited. */
    private long maxFramePeriodNs = 0;

    private CvSource cvSource;
    private MjpegServer mjpegServer;

    public MJPGFrameConsumer(String sourceName, int width, int height, int port) {
        this.cvSource = new CvSource(sourceName, PixelFormat.MJPEG, width, height, 30);

        this.mjpegServer = new MjpegServer("serve_" + cvSource.getName(), port);
        mjpegServer.setSource(cvSource);
        mjpegServer.setCompression(75);
        CameraServer.addServer(mjpegServer);
    }

    public MJPGFrameConsumer(String name, int port) {
        this(name, 320, 240, port);
    }

    /**
     * Set the size the MJPEG server rescales to. Cheap to call; the server does the resizing, so
     * frames do not need to be resized here.
     */
    public void setResolution(int width, int height) {
        if (width > 0 && height > 0) {
            mjpegServer.setResolution(width, height);
        }
    }

    /**
     * Cap how often frames are pushed, which also avoids paying for JPEG encoding frames nobody
     * will see.
     *
     * @param fps frames per second, or 0/negative for unlimited
     */
    public void setFPS(int fps) {
        if (fps > 0) {
            maxFramePeriodNs = Math.round(1e9 / fps);
            mjpegServer.setFPS(fps);
        } else {
            maxFramePeriodNs = 0;
            // 0 tells the server to leave the rate unspecified, i.e. don't rate limit
            mjpegServer.setFPS(0);
        }
    }

    public void accept(CVMat image) {
        long now = NetworkTablesJNI.now();

        if (image == null || image.getMat() == null || image.getMat().empty()) {
            image.copyFrom(StaticFrames.LOST_MAT);
        }

        if (maxFramePeriodNs == 0 || now - lastFrameTimeNs > maxFramePeriodNs) {
            lastFrameTimeNs = now;
            cvSource.putFrame(image.getMat());
        }
    }

    @Override
    public void close() {
        CameraServer.removeServer(mjpegServer.getName());
        mjpegServer.close();
        cvSource.close();
        mjpegServer = null;
        cvSource = null;
    }
}
