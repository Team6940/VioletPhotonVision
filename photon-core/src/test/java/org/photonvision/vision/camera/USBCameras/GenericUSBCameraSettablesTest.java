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

package org.photonvision.vision.camera.USBCameras;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Guards the name lists that decide what the Advanced section shows.
 *
 * <p>These are plain strings matched against whatever the driver reports, so a typo or a stray
 * capital does not fail anything -- it just quietly stops filtering, and the control shows up twice
 * in the UI (once as its own slider, once under Advanced).
 */
class GenericUSBCameraSettablesTest {
    @Test
    void everyExcludedNameIsLowercase() {
        // The Advanced list compares against lowercase driver names, so a capitalised entry never
        // matches and the control reappears there.
        for (String name : GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES) {
            assertTrue(name.equals(name.toLowerCase()), name + " is not lowercase");
        }
    }

    @Test
    void gainNamesAreExcludedFromTheAdvancedList() {
        for (String name : GenericUSBCameraSettables.GAIN_PROPERTY_NAMES) {
            assertTrue(
                    GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains(name),
                    name + " would appear both as the gain slider and under Advanced");
        }
    }

    @Test
    void exposureNamesAreExcludedFromTheAdvancedList() {
        for (String name :
                new String[] {
                    "raw_exposure_absolute",
                    "raw_exposure_time_absolute",
                    "exposure",
                    "exposure_auto",
                    "auto_exposure"
                }) {
            assertTrue(
                    GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains(name),
                    name + " would appear both as the exposure slider and under Advanced");
        }
    }

    @Test
    void everyPinnedDefaultIsExcludedFromTheAdvancedList() {
        // setAllCamDefaults() pins these on every connect; offering them again lets a user undo the
        // pin and reintroduce the sustained-exposure hunt the defaults exist to prevent.
        String[] pinned = {
            "image_stabilization",
            "power_line_frequency",
            "scene_mode",
            "exposure_metering_mode",
            "exposure_dynamic_framerate",
            "focus_auto",
            "focus_absolute"
        };
        for (String name : pinned) {
            assertTrue(GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains(name));
        }
    }

    @Test
    void doesNotBlanketExcludeEverything() {
        // A list that grew to swallow every control would pass the tests above while emptying the
        // Advanced section, which is the opposite failure.
        assertFalse(
                GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains(
                        "backlight_compensation"));
        assertFalse(
                GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains("saturation"));
        assertFalse(GenericUSBCameraSettables.ALREADY_EXPOSED_PROPERTY_NAMES.contains("contrast"));
    }
}
