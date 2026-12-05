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

package org.photonvision.common.dataflow.websocket;

import io.avaje.jsonb.Json;
import org.wpilib.vision.camera.VideoProperty;

/**
 * A camera control that the device exposes but that PhotonVision has no dedicated setting for.
 * These are surfaced verbatim so users can reach driver-specific controls (sharpness, gamma,
 * backlight compensation, ...) without us having to model each one.
 */
@Json
public class UICameraRawProperty {
    /** Property name as reported by the driver, e.g. "sharpness". */
    public String name;

    /** One of BOOLEAN, INTEGER, STRING or ENUM -- mirrors {@link VideoProperty.Kind}. */
    public String kind;

    public int min;
    public int max;
    public int step;
    public int defaultValue;
    public int value;

    /** Possible values, only populated for ENUM properties. */
    public String[] choices;

    public UICameraRawProperty() {}

    public UICameraRawProperty(VideoProperty prop) {
        this.name = prop.getName();
        this.kind = prop.getKind().name();
        this.min = prop.getMin();
        this.max = prop.getMax();
        this.step = Math.max(1, prop.getStep());
        this.defaultValue = prop.getDefault();
        this.value = prop.get();
        this.choices = prop.isEnum() ? prop.getChoices() : new String[0];
    }
}
