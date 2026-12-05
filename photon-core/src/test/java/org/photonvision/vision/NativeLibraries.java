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

package org.photonvision.vision;

import org.photonvision.common.LoadJNI;

/**
 * Loads the native libraries that vision tests need on the test path.
 *
 * <p>Nothing loads them on its own here: {@code photon-core} starts no camera and no server in a
 * unit test, so the JNI libraries the application pulls in during startup never arrive. A test that
 * allocates a {@code Mat}, touches a {@code CVMat}, constructs a {@code Frame} or a static {@code
 * TargetModel} then fails with {@code UnsatisfiedLinkError} or a load error instead of a real
 * assertion. This goes through {@link LoadJNI}, so the load order and search path are the ones the
 * application uses rather than something invented for tests.
 *
 * <p>The answer is cached because a JVM gets one attempt per native method: once linking has
 * failed, retrying cannot succeed. Call it first in {@code @BeforeAll} and hand the result to
 * {@link org.junit.jupiter.api.Assumptions#assumeTrue}, so a platform without the natives skips
 * these tests instead of failing them.
 */
public final class NativeLibraries {
    private static Boolean available;

    private NativeLibraries() {}

    public static synchronized boolean areAvailable() {
        if (available == null) {
            try {
                LoadJNI.loadLibraries();
                new org.opencv.core.Mat().release();
                available = true;
            } catch (Throwable unavailable) {
                available = false;
            }
        }
        return available;
    }
}
