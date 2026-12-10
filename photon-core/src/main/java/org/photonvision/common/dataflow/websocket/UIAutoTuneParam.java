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
import org.photonvision.vision.processes.autotune.AutoTuneParam;

/**
 * One parameter Auto Tune is allowed to move, as the UI needs it. Sent with the camera settings so
 * the list and its bounds live in the backend instead of being mirrored in the frontend.
 */
@Json
public class UIAutoTuneParam {
    public String name;

    /** One of INT, DOUBLE or BOOLEAN -- mirrors {@link AutoTuneParam.ParamType}. */
    public String type;

    public double min;
    public double max;

    /** Finest step the tuner uses, which is the granularity a slider needs to show. */
    public double step;

    public UIAutoTuneParam() {}

    public UIAutoTuneParam(AutoTuneParam param) {
        this.name = param.name();
        this.type = param.type().name();
        this.min = param.min();
        this.max = param.max();
        this.step = param.minStep();
    }
}
