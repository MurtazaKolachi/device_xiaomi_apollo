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

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.os.Bundle;
import android.service.quicksettings.TileService;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

public class TorchStrengthActivity extends Activity {

    private AlertDialog mDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        int currentBrightness = TorchTileService.readBrightness();
        int initialPercent = TorchTileService.brightnessToPercent(currentBrightness);

        int padH = dpToPx(24);
        int padV = dpToPx(16);

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(padH, padV, padH, dpToPx(8));

        TextView percentView = new TextView(this);
        percentView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        percentView.setGravity(Gravity.CENTER_HORIZONTAL);
        percentView.setPadding(0, 0, 0, dpToPx(12));
        percentView.setText(initialPercent > 0 ? (initialPercent + "%") : "Off");

        SeekBar seekBar = new SeekBar(this);
        seekBar.setMax(100);
        seekBar.setProgress(initialPercent);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                percentView.setText(progress > 0 ? (progress + "%") : "Off");
                if (fromUser) {
                    int brightness = TorchTileService.percentToBrightness(progress);
                    TorchTileService.writeBrightness(brightness);
                    if (brightness > 0) {
                        TorchTileService.saveBrightness(TorchStrengthActivity.this, brightness);
                    }
                    refreshTile();
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar bar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar bar) {
            }
        });

        container.addView(percentView);
        container.addView(seekBar);

        mDialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.torch_tile_title)
                .setView(container)
                .setNeutralButton("Turn off", (dialog, which) -> {
                    TorchTileService.writeBrightness(0);
                    refreshTile();
                })
                .setPositiveButton("Done", (dialog, which) -> dialog.dismiss())
                .setOnDismissListener(dialog -> {
                    refreshTile();
                    finish();
                })
                .create();
        mDialog.show();
    }

    private void refreshTile() {
        TileService.requestListeningState(
                this, new ComponentName(this, TorchTileService.class));
    }

    private int dpToPx(int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onDestroy() {
        if (mDialog != null && mDialog.isShowing()) {
            mDialog.dismiss();
        }
        super.onDestroy();
    }
}
