/*
 * Copyright (C) 2026 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.lineageos.settings;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.Icon;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.io.File;
import java.io.FileWriter;
import java.util.Scanner;

public class TorchTileService extends TileService {

    public static final String FLASHLIGHT = "/sys/class/leds/flashlight/brightness";
    // Safe continuous torch limit (pm8150l torch default is 300mA, max 500mA)
    public static final int MAX_BRIGHTNESS = 500;
    public static final int DEFAULT_BRIGHTNESS = 300;
    private static final String PREFS_NAME = "torch_prefs";
    private static final String KEY_BRIGHTNESS = "torch_brightness";

    public static int readBrightness() {
        try {
            File f = new File(FLASHLIGHT);
            if (f.exists()) {
                try (Scanner scanner = new Scanner(f)) {
                    if (scanner.hasNextInt()) {
                        return Math.max(0, Math.min(MAX_BRIGHTNESS, scanner.nextInt()));
                    }
                }
            }
        } catch (Exception e) {
            // Ignore
        }
        return 0;
    }

    public static void writeBrightness(int value) {
        int clamped = Math.max(0, Math.min(MAX_BRIGHTNESS, value));
        try (FileWriter writer = new FileWriter(FLASHLIGHT)) {
            writer.write(String.valueOf(clamped));
        } catch (Exception e) {
            // Ignore
        }
    }

    public static int getSavedBrightness(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        int saved = prefs.getInt(KEY_BRIGHTNESS, DEFAULT_BRIGHTNESS);
        return Math.max(1, Math.min(MAX_BRIGHTNESS, saved));
    }

    public static void saveBrightness(Context context, int value) {
        if (value <= 0) return;
        int clamped = Math.max(1, Math.min(MAX_BRIGHTNESS, value));
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs.edit().putInt(KEY_BRIGHTNESS, clamped).apply();
    }

    public static int brightnessToPercent(int brightness) {
        if (brightness <= 0) return 0;
        return Math.max(1, Math.min(100, Math.round((brightness * 100f) / MAX_BRIGHTNESS)));
    }

    public static int percentToBrightness(int percent) {
        if (percent <= 0) return 0;
        return Math.max(1, Math.min(MAX_BRIGHTNESS, Math.round((percent * MAX_BRIGHTNESS) / 100f)));
    }

    private void toggleTorch() {
        if (readBrightness() > 0) {
            writeBrightness(0);
        } else {
            writeBrightness(getSavedBrightness(this));
        }
    }

    private void updateTileView() {
        Tile tile = getQsTile();
        if (tile == null) return;
        int brightness = readBrightness();
        boolean on = brightness > 0;
        tile.setIcon(Icon.createWithResource(
                this, on ? R.drawable.ic_qs_torch_on : R.drawable.ic_qs_torch));
        tile.setState(on ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(on ? (brightnessToPercent(brightness) + "%") : "Off");
        tile.updateTile();
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTileView();
    }

    @Override
    public void onClick() {
        super.onClick();
        toggleTorch();
        updateTileView();
    }
}
