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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.photonvision.common.configuration.CameraConfiguration;
import org.photonvision.common.dataflow.websocket.UICameraRawProperty;
import org.photonvision.vision.camera.CameraQuirk;
import org.photonvision.vision.processes.VisionSourceSettables;
import org.wpilib.util.PixelFormat;
import org.wpilib.vision.camera.UsbCamera;
import org.wpilib.vision.camera.VideoException;
import org.wpilib.vision.camera.VideoMode;
import org.wpilib.vision.camera.VideoProperty;

public class GenericUSBCameraSettables extends VisionSourceSettables {
    // We need to remember the last exposure set when exiting
    // auto exposure mode so we can restore it
    protected double lastExposureRaw = -1;

    // Some cameras need logic where we re-apply brightness after changing exposure
    protected int lastBrightness = -1;

    protected VideoProperty exposureAbsProp = null;
    protected VideoProperty autoExposureProp = null;
    protected VideoProperty wbTempProp = null;

    /**
     * Every property the device reported when we last scanned it, in driver order. Populated by
     * {@link #scanProperties()} on first connect.
     */
    protected List<VideoProperty> scannedProperties = List.of();

    /** The device's gain control, if it has one. Resolved by {@link #resolveGainProperty()}. */
    protected VideoProperty gainProp = null;

    /**
     * Gain property names we accept, in priority order.
     *
     * <p>`raw_gain` comes first because that is what CSCore exposes for the driver's own `gain`
     * control, with the driver's real range. The unprefixed `gain` CSCore reports alongside it is a
     * rescaled copy (observed 0..100 on a camera whose driver range is 0..1023), so preferring it
     * silently caps the gain slider fourfold.
     */
    protected static final List<String> GAIN_PROPERTY_NAMES =
            List.of("raw_gain", "gain", "sensor_gain", "analog_gain", "digital_gain", "gain_absolute");

    /**
     * Properties we already expose through a dedicated PhotonVision setting (or that we pin in
     * {@link #setAllCamDefaults()}). These must not show up again in the Advanced list. Lowercase.
     */
    protected static final Set<String> ALREADY_EXPOSED_PROPERTY_NAMES =
            Set.of(
                    // Exposure -- has its own slider
                    "raw_exposure_absolute",
                    "raw_exposure_time_absolute",
                    "exposure",
                    "raw_exposure",
                    "exposure_auto",
                    "auto_exposure",
                    // Pinned by setAllCamDefaults()
                    "auto_exposure_bias",
                    "exposure_metering_mode",
                    "exposure_dynamic_framerate",
                    "iso_sensitivity",
                    "iso_sensitivity_auto",
                    // Gain -- has its own slider
                    // CSCore prefixes the driver control with raw_; the unprefixed name is a rescaled
                    // copy, so both have to be listed or the slider's control reappears below.
                    "raw_gain",
                    "gain",
                    "gain_absolute",
                    "gain_automatic",
                    "sensor_gain",
                    "analog_gain",
                    "digital_gain",
                    // Brightness -- has its own slider
                    "raw_brightness",
                    "brightness",
                    // White balance -- has its own controls
                    "white_balance_temperature",
                    "whitebalance",
                    "white_balance_automatic",
                    // Pinned by setAllCamDefaults()
                    "image_stabilization",
                    "power_line_frequency",
                    "scene_mode",
                    "focus_auto",
                    "focus_absolute");

    protected double minExposure = 1;
    protected double maxExposure = 80000;

    protected double minWhiteBalanceTemp = 1;
    protected double maxWhiteBalanceTemp = 4000;
    protected int lastWhiteBalanceTemp = 4000;

    protected double minGain = 0;
    protected double maxGain = 100;

    protected static final int PROP_AUTO_EXPOSURE_ENABLED = 3;
    protected static final int PROP_AUTO_EXPOSURE_DISABLED = 1;

    protected UsbCamera camera;
    protected CameraConfiguration configuration;

    public GenericUSBCameraSettables(CameraConfiguration configuration, UsbCamera camera) {
        super(configuration);

        this.configuration = configuration;
        this.camera = camera;

        // TODO - how should this work post-refactor???
        if (!configuration.cameraQuirks.hasQuirk(CameraQuirk.StickyFPS)) {
            if (!videoModes.isEmpty()) {
                setVideoMode(videoModes.get(0)); // fixes double FPS set
            }
        }
    }

    protected void setUpWhiteBalanceProperties() {
        wbTempProp = findProperty("white_balance_temperature", "WhiteBalance").orElse(null);
        if (wbTempProp != null) {
            this.minWhiteBalanceTemp = wbTempProp.getMin();
            this.maxWhiteBalanceTemp = wbTempProp.getMax();
        }
    }

    /**
     * Ask the driver which controls this device actually exposes. Must only be called once the
     * device is connected -- before that cscore has no properties to report.
     */
    protected void scanProperties() {
        List<VideoProperty> found = new ArrayList<>();
        try {
            for (VideoProperty prop : camera.enumerateProperties()) {
                if (prop.getKind() != VideoProperty.Kind.NONE) found.add(prop);
            }
        } catch (Exception e) {
            logger.error("Exception while enumerating camera properties!", e);
            scannedProperties = List.of();
            return;
        }

        scannedProperties = List.copyOf(found);
        logger.debug("Scanned " + scannedProperties.size() + " properties for " + camera.getName());
        resolveGainProperty();
    }

    /**
     * Pick the device's gain control, preferring well-known names in {@link #GAIN_PROPERTY_NAMES}.
     * Some drivers name it something else entirely, so fall back to any property whose name
     * contains "gain" but which isn't an automatic-white-balance gain.
     */
    protected void resolveGainProperty() {
        gainProp = null;

        for (String name : GAIN_PROPERTY_NAMES) {
            for (VideoProperty prop : scannedProperties) {
                if (prop.getName().equalsIgnoreCase(name)) {
                    gainProp = prop;
                    break;
                }
            }
            if (gainProp != null) break;
        }

        if (gainProp == null) {
            for (VideoProperty prop : scannedProperties) {
                var name = prop.getName().toLowerCase();
                if (name.contains("gain")
                        && !name.contains("white_balance")
                        && !name.contains("awb")
                        && prop.isInteger()) {
                    gainProp = prop;
                    break;
                }
            }
        }

        if (gainProp != null) {
            minGain = gainProp.getMin();
            maxGain = gainProp.getMax();
            // Guard against drivers that report a degenerate or inverted range
            if (maxGain <= minGain) {
                minGain = 0;
                maxGain = Math.max(1, gainProp.getMax());
            }
            logger.debug(
                    "Resolved gain control '"
                            + gainProp.getName()
                            + "' with range "
                            + minGain
                            + ".."
                            + maxGain);
        }
    }

    @Override
    public boolean hasGainControl() {
        return gainProp != null;
    }

    @Override
    public double getMinGain() {
        return minGain;
    }

    @Override
    public double getMaxGain() {
        return maxGain;
    }

    @Override
    public List<UICameraRawProperty> getScannedProperties() {
        if (!cameraPropertiesCached) return List.of();

        List<UICameraRawProperty> ret = new ArrayList<>();
        for (VideoProperty prop : scannedProperties) {
            // STRING properties can't be represented by our integer-valued UI control
            if (prop.getKind() == VideoProperty.Kind.NONE || prop.isString()) continue;

            var lowerName = prop.getName().toLowerCase(Locale.ROOT);
            if (ALREADY_EXPOSED_PROPERTY_NAMES.contains(lowerName)) continue;

            // Belt and braces: never re-list whatever we resolved as the gain control
            if (gainProp != null && prop.getName().equalsIgnoreCase(gainProp.getName())) continue;

            ret.add(new UICameraRawProperty(prop));
        }

        ret.sort(Comparator.comparing(p -> p.name));
        return ret;
    }

    @Override
    public void setRawProperty(String name, int value) {
        VideoProperty target = null;
        for (VideoProperty prop : scannedProperties) {
            if (prop.getName().equalsIgnoreCase(name)) {
                target = prop;
                break;
            }
        }

        if (target == null || target.getKind() == VideoProperty.Kind.NONE) {
            logger.warn("Camera " + camera.getName() + " has no property named " + name);
            return;
        }

        try {
            int propVal = (int) Math.clamp(value, target.getMin(), target.getMax());
            target.set(propVal);

            // Stored under the driver's own casing so we can find it again on reconnect
            configuration.advancedCameraControls.put(target.getName(), propVal);
        } catch (VideoException e) {
            logger.error("Failed to set camera property " + name + "!", e);
        }
    }

    /**
     * Re-apply Advanced controls the user set previously. Called after {@link #setAllCamDefaults()}
     * so our stored values win over the defaults.
     */
    protected void applyAdvancedCameraControls() {
        var saved = configuration.advancedCameraControls;
        if (saved == null || saved.isEmpty()) return;

        for (var entry : saved.entrySet()) {
            for (VideoProperty prop : scannedProperties) {
                if (!prop.getName().equalsIgnoreCase(entry.getKey())) continue;

                try {
                    prop.set((int) Math.clamp(entry.getValue(), prop.getMin(), prop.getMax()));
                } catch (VideoException e) {
                    logger.error("Failed to restore camera property " + entry.getKey(), e);
                }
                break;
            }
        }
    }

    protected void setUpExposureProperties() {
        // Photonvision needs to be able to control absolute exposure. Make sure we can
        // first.
        var expProp =
                findProperty(
                        "raw_exposure_absolute",
                        "raw_exposure_time_absolute",
                        "exposure",
                        "raw_Exposure");

        if (expProp.isEmpty()) {
            logger.warn("Could not find exposure property");
            return;
        } else {
            exposureAbsProp = expProp.get();
            this.minExposure = exposureAbsProp.getMin();
            this.maxExposure = exposureAbsProp.getMax();
        }

        // Photonvision needs to be able to control auto exposure. Make sure we can
        // first.
        var autoExpProp = findProperty("exposure_auto", "auto_exposure");

        if (autoExpProp.isPresent()) {
            autoExposureProp = autoExpProp.get();
        }
    }

    public void setAllCamDefaults() {
        // Common settings for all cameras to attempt to get their image
        // as close as possible to what we want for image processing
        softSet(
                "image_stabilization",
                0); // No image stabilization, as this will throw off odometry
        softSet("power_line_frequency", 2); // Assume 60Hz USA
        softSet("scene_mode", 0); // no presets
        softSet("exposure_metering_mode", 0);
        softSet("exposure_dynamic_framerate", 0);
        softSet("focus_auto", 0);
        softSet("focus_absolute", 0); // Focus into infinity
    }

    @Override
    public void setWhiteBalanceTemp(double tempNumber) {
        if (wbTempProp == null) {
            // bail
            return;
        }

        try {
            int temp = (int) Math.round(tempNumber);

            softSet("white_balance_automatic", 0);

            int propVal = (int) Math.clamp(temp, minWhiteBalanceTemp, maxWhiteBalanceTemp);

            logger.debug(
                    "Setting property "
                            + wbTempProp.getName()
                            + " to "
                            + propVal
                            + " (user requested "
                            + temp
                            + " degrees)");

            wbTempProp.set(propVal);

            this.lastWhiteBalanceTemp = temp;

        } catch (VideoException e) {
            logger.error("Failed to set camera exposure!", e);
        }
    }

    @Override
    public void setAutoWhiteBalance(boolean autoWB) {
        logger.debug("Setting auto white balance to " + autoWB);

        if (autoWB) {
            // Seems to be a rpi-specific property?
            softSet("white_balance_automatic", 1);
        } else {
            softSet("white_balance_automatic", 0);

            if (wbTempProp != null) {
                wbTempProp.set(this.lastWhiteBalanceTemp);
            }
        }
    }

    @Override
    public void setAutoExposure(boolean cameraAutoExposure) {
        if ((configuration.cameraQuirks.hasQuirk(CameraQuirk.ArduOV9281Controls)
                        || configuration.cameraQuirks.hasQuirk(CameraQuirk.ArduOV9782Controls)
                        || configuration.cameraQuirks.hasQuirk(CameraQuirk.ArduOV2311Controls))
                && !cameraAutoExposure) {
            // OV9281, OV9782, and OV2311 on Linux seems to sometimes ignore our exposure requests
            // on first boot if we're in manual mode. Poking the camera into and out of auto
            // exposure seems to fix it.
            try {
                setAutoExposureImpl(false);
                Thread.sleep(2000);
                setAutoExposureImpl(true);
                Thread.sleep(2000);
                setAutoExposureImpl(false);
            } catch (InterruptedException e) {
                logger.error("Thread interrupted while setting OV9281 or OV9782 exposure!", e);
            }
        } else {
            setAutoExposureImpl(cameraAutoExposure);
        }
    }

    public void setAutoExposureImpl(boolean cameraAutoExposure) {
        logger.debug("Setting auto exposure to " + cameraAutoExposure);

        if (!cameraAutoExposure) {
            // Pick a bunch of reasonable setting defaults for vision processing
            softSet("auto_exposure_bias", 0);
            softSet("iso_sensitivity_auto", 0); // Disable auto ISO adjustment
            softSet("iso_sensitivity", 0); // Manual ISO adjustment
            if (autoExposureProp != null) autoExposureProp.set(PROP_AUTO_EXPOSURE_DISABLED);

            // Most cameras leave exposure time absolute at the last value from their AE
            // algorithm.
            // Set it back to the exposure slider value
            setExposureRaw(this.lastExposureRaw);

        } else {
            // Pick a bunch of reasonable setting to make the picture nice-for-humans
            softSet("auto_exposure_bias", 12);
            softSet("iso_sensitivity_auto", 1);
            softSet("iso_sensitivity", 1); // Manual ISO adjustment by default
            if (autoExposureProp != null) autoExposureProp.set(PROP_AUTO_EXPOSURE_ENABLED);
        }
    }

    @Override
    public double getMinExposureRaw() {
        return minExposure;
    }

    @Override
    public double getMaxExposureRaw() {
        return maxExposure;
    }

    @Override
    public void setExposureRaw(double exposureRaw) {
        if (exposureRaw >= 0.0) {
            try {
                if (autoExposureProp != null) autoExposureProp.set(PROP_AUTO_EXPOSURE_DISABLED);

                int propVal = (int) Math.clamp(exposureRaw, minExposure, maxExposure);

                logger.debug(
                        "Setting property "
                                + exposureAbsProp.getName()
                                + " to "
                                + propVal
                                + " (user requested "
                                + exposureRaw
                                + " μs)");

                exposureAbsProp.set(propVal);

                this.lastExposureRaw = exposureRaw;

            } catch (VideoException e) {
                logger.error("Failed to set camera exposure!", e);
            }
        }
    }

    @Override
    public void setBrightness(int brightness) {
        try {
            camera.setBrightness(brightness);
            this.lastBrightness = brightness;
        } catch (VideoException e) {
            logger.error("Failed to set camera brightness!", e);
        }
    }

    @Override
    public void setGain(int gain) {
        // Turn off any automatic gain first, otherwise the driver may fight us
        softSet("gain_automatic", 0);

        if (gainProp != null) {
            try {
                int propVal = (int) Math.clamp(gain, minGain, maxGain);

                logger.debug(
                        "Setting property "
                                + gainProp.getName()
                                + " to "
                                + propVal
                                + " (user requested "
                                + gain
                                + ")");

                gainProp.set(propVal);
            } catch (VideoException e) {
                logger.error("Failed to set camera gain!", e);
            }
            return;
        }

        // No scanned gain control -- keep the old forgiving behavior
        softSet("gain", gain);
    }

    @Override
    public VideoMode getCurrentVideoMode() {
        // This returns the current video mode even if the camera is disconnected
        return camera.getVideoMode();
    }

    @Override
    public void setVideoModeInternal(VideoMode videoMode) {
        try {
            if (videoMode == null) {
                logger.error("Got a null video mode! Doing nothing...");
                return;
            }
            if (camera.setVideoMode(videoMode)) logger.debug("Failed to set video mode!");
        } catch (Exception e) {
            logger.error("Failed to set video mode!", e);
        }
    }

    private void cacheVideoModes() {
        List<VideoMode> videoModesList = new ArrayList<>();
        try {
            for (VideoMode videoMode : camera.enumerateVideoModes()) {
                // Filter grey modes
                if (videoMode.pixelFormat == PixelFormat.GRAY
                        || videoMode.pixelFormat == PixelFormat.UNKNOWN) {
                    continue;
                }

                if (configuration.cameraQuirks.hasQuirk(CameraQuirk.FPSCap100)
                        && videoMode.fps > 100) {
                    continue;
                }

                if (configuration.cameraQuirks.hasQuirk(CameraQuirk.MJPEGOnly)
                        && videoMode.pixelFormat != PixelFormat.MJPEG) {
                    continue;
                }

                videoModesList.add(videoMode);
            }
        } catch (Exception e) {
            logger.error("Exception while enumerating video modes!", e);
            videoModesList = List.of();
        }

        // Sort by resolution
        var sortedList =
                videoModesList.stream()
                        .distinct() // remove redundant video mode entries
                        .sorted(((a, b) -> (b.width + b.height) - (a.width + a.height)))
                        .collect(Collectors.toList());
        // The ordering is usually more logical when done like this. It typically puts higher FPSes
        // closer to the bottom.
        Collections.reverse(sortedList);
        videoModes = sortedList;

        // If after all that we still have no video modes, not much we can do besides
        // throw up our hands
        if (videoModes.isEmpty()) {
            logger.info(
                    "Camera " + camera.getPath() + " has no video modes supported by PhotonVision");
        }
    }

    @Override
    public List<VideoMode> getAllVideoModes() {
        if (!cameraPropertiesCached) {
            // Device hasn't connected at least once, best I can do is given up
            logger.warn("Device hasn't connected, cannot enumerate video modes");
            return new ArrayList<>();
        }

        return videoModes;
    }

    /**
     * Forgiving "set this property" action. Produces a debug message but skips properties if they
     * aren't supported Errors if the property exists but the set fails.
     *
     * @param property
     * @param value
     */
    protected void softSet(String property, int value) {
        VideoProperty prop = camera.getProperty(property);
        if (prop.getKind() == VideoProperty.Kind.NONE) {
            logger.debug("No property " + property + " for " + camera.getName() + " , skipping.");
        } else {
            try {
                prop.set(value);
            } catch (VideoException e) {
                logger.error("Failed to set " + property + " for " + camera.getName() + " !", e);
            }
        }
    }

    /**
     * Returns the first property with a name in the list. Useful to find gandolf property that goes
     * by many names in different os/releases/whatever
     *
     * @param options
     * @return
     */
    protected Optional<VideoProperty> findProperty(String... options) {
        VideoProperty retProp = null;
        boolean found = false;
        for (var option : options) {
            retProp = camera.getProperty(option);
            if (retProp.getKind() != VideoProperty.Kind.NONE) {
                // got em
                found = true;
                break;
            }
        }

        if (!found) {
            logger.warn(
                    "Expected at least one of the following properties to be available: "
                            + Arrays.toString(options));
            retProp = null;
        }

        return Optional.ofNullable(retProp);
    }

    @Override
    public double getMaxWhiteBalanceTemp() {
        return maxWhiteBalanceTemp;
    }

    @Override
    public double getMinWhiteBalanceTemp() {
        return minWhiteBalanceTemp;
    }

    @Override
    public void onCameraConnected() {
        super.onCameraConnected();

        logger.info("Caching cscore properties");

        // Now that our device is actually connected, we can enumerate properties/video modes
        scanProperties();
        setUpExposureProperties();
        setUpWhiteBalanceProperties();
        cacheVideoModes();

        setAllCamDefaults();
        applyAdvancedCameraControls();

        calculateFrameStaticProps();
    }
}
