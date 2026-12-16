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

package org.lineageos.settings.zram;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceManager;

import com.android.settingslib.widget.MainSwitchPreference;
import com.android.settingslib.widget.SettingsBasePreferenceFragment;

import org.lineageos.settings.R;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ZramSettingsFragment extends SettingsBasePreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    private static final String KEY_ZRAM_ENABLE = "zram_enable";
    private static final String KEY_ZRAM_STATUS = "zram_status";
    private static final String KEY_ZRAM_SIZE = "zram_size";
    private static final String KEY_ZRAM_COMP = "zram_comp_algorithm";
    private static final String KEY_ZRAM_SWAPPINESS = "zram_swappiness";
    private static final String PREF_LAST_ENABLED_SIZE_MB = "zram_last_enabled_size_mb";

    private static final int APPLY_TIMEOUT_MS = 10000;
    private static final int APPLY_POLL_INTERVAL_MS = 250;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    private MainSwitchPreference mEnablePref;
    private Preference mStatusPref;
    private ListPreference mSizePref;
    private ListPreference mCompPref;
    private ListPreference mSwappinessPref;

    private boolean mApplying = false;

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        addPreferencesFromResource(R.xml.zram_settings);

        mEnablePref = findPreference(KEY_ZRAM_ENABLE);
        mStatusPref = findPreference(KEY_ZRAM_STATUS);
        mSizePref = findPreference(KEY_ZRAM_SIZE);
        mCompPref = findPreference(KEY_ZRAM_COMP);
        mSwappinessPref = findPreference(KEY_ZRAM_SWAPPINESS);

        setupSizeEntries();
        setupCompEntries();

        mEnablePref.setOnPreferenceChangeListener(this);
        mSizePref.setOnPreferenceChangeListener(this);
        mCompPref.setOnPreferenceChangeListener(this);
        mSwappinessPref.setOnPreferenceChangeListener(this);
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!mApplying) {
            refreshUi(false);
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        mExecutor.shutdownNow();
        mMainHandler.removeCallbacksAndMessages(null);
    }

    private void setupSizeEntries() {
        Context context = requireContext();
        int[] sizesGb = ZramUtils.getSupportedSizesGb(context);
        CharSequence[] entries = new CharSequence[sizesGb.length];
        CharSequence[] values = new CharSequence[sizesGb.length];
        for (int i = 0; i < sizesGb.length; i++) {
            entries[i] = getString(R.string.zram_size_gb, sizesGb[i]);
            values[i] = String.valueOf(sizesGb[i] * 1024);
        }
        mSizePref.setEntries(entries);
        mSizePref.setEntryValues(values);
    }

    private void setupCompEntries() {
        List<String> algos = ZramUtils.getAvailableCompAlgorithms();
        CharSequence[] entries = new CharSequence[algos.size()];
        for (int i = 0; i < algos.size(); i++) {
            entries[i] = algos.get(i);
        }
        mCompPref.setEntries(entries);
        mCompPref.setEntryValues(entries);
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (mApplying) {
            return false;
        }

        Context context = requireContext();
        if (preference == mEnablePref) {
            boolean enable = (Boolean) newValue;
            int targetSizeMb = enable ? getLastEnabledSizeMb(context) : 0;
            String targetComp = ZramUtils.getConfiguredComp();
            ZramUtils.setConfiguredSizeMb(targetSizeMb);
            applyAndAwait(targetSizeMb, targetComp);
            return true;
        } else if (preference == mSizePref) {
            int targetSizeMb = Integer.parseInt((String) newValue);
            saveLastEnabledSizeMb(context, targetSizeMb);
            String targetComp = ZramUtils.getConfiguredComp();
            ZramUtils.setConfiguredSizeMb(targetSizeMb);
            applyAndAwait(targetSizeMb, targetComp);
            return true;
        } else if (preference == mCompPref) {
            String targetComp = (String) newValue;
            int targetSizeMb = ZramUtils.getConfiguredSizeMb(context);
            ZramUtils.setConfiguredComp(targetComp);
            applyAndAwait(targetSizeMb, targetComp);
            return true;
        } else if (preference == mSwappinessPref) {
            int swappiness = Integer.parseInt((String) newValue);
            ZramUtils.setConfiguredSwappiness(swappiness);
            mSwappinessPref.setValue(String.valueOf(swappiness));
            updateSwappinessSummary();
            return true;
        }
        return false;
    }

    private void applyAndAwait(int targetSizeMb, String targetComp) {
        mApplying = true;
        setControlsEnabled(false);
        mStatusPref.setSummary(R.string.zram_status_applying);

        mExecutor.execute(() -> {
            long deadline = System.currentTimeMillis() + APPLY_TIMEOUT_MS;
            boolean matched = false;
            while (System.currentTimeMillis() < deadline) {
                if (matchesLiveState(targetSizeMb, targetComp)) {
                    matched = true;
                    break;
                }
                try {
                    Thread.sleep(APPLY_POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
            final boolean rebootPending = !matched;
            mMainHandler.post(() -> {
                if (!isAdded()) {
                    return;
                }
                mApplying = false;
                refreshUi(rebootPending);
            });
        });
    }

    private boolean matchesLiveState(int targetSizeMb, String targetComp) {
        boolean active = ZramUtils.isZramSwapActive();
        int liveSizeMb = ZramUtils.getLiveSizeMb();
        if (targetSizeMb == 0) {
            return !active && liveSizeMb == 0;
        }
        String liveComp = ZramUtils.getActiveCompAlgorithm();
        return active && liveSizeMb == targetSizeMb && targetComp.equals(liveComp);
    }

    private void refreshUi(boolean rebootPending) {
        Context context = requireContext();
        int configuredSizeMb = ZramUtils.getConfiguredSizeMb(context);
        boolean enabled = configuredSizeMb > 0;
        if (enabled) {
            saveLastEnabledSizeMb(context, configuredSizeMb);
        }

        mEnablePref.setChecked(enabled);

        int displaySizeMb = enabled ? configuredSizeMb : getLastEnabledSizeMb(context);
        mSizePref.setValue(String.valueOf(displaySizeMb));
        CharSequence sizeEntry = mSizePref.getEntry();
        mSizePref.setSummary(sizeEntry != null
                ? sizeEntry
                : getString(R.string.zram_size_gb, Math.max(1, displaySizeMb / 1024)));

        String configuredComp = ZramUtils.getConfiguredComp();
        mCompPref.setValue(configuredComp);
        mCompPref.setSummary(configuredComp);

        int swappiness = ZramUtils.getConfiguredSwappiness();
        mSwappinessPref.setValue(String.valueOf(swappiness));
        updateSwappinessSummary();

        setControlsEnabled(true);
        mSizePref.setEnabled(enabled);
        mCompPref.setEnabled(enabled);
        mSwappinessPref.setEnabled(enabled);

        if (rebootPending) {
            mStatusPref.setSummary(R.string.zram_status_reboot_pending);
            return;
        }

        boolean liveActive = ZramUtils.isZramSwapActive();
        int liveSizeMb = ZramUtils.getLiveSizeMb();
        if (!liveActive || liveSizeMb <= 0) {
            mStatusPref.setSummary(R.string.zram_status_disabled);
        } else {
            String liveComp = ZramUtils.getActiveCompAlgorithm();
            if (liveComp == null) {
                liveComp = configuredComp;
            }
            long[] mmStat = ZramUtils.getMmStatBytes();
            String totalStr = ZramUtils.formatBytes(context, (long) liveSizeMb * 1024L * 1024L);
            String origStr = ZramUtils.formatBytes(context, mmStat[0]);
            String comprStr = ZramUtils.formatBytes(context, mmStat[1]);
            mStatusPref.setSummary(getString(R.string.zram_status_active,
                    totalStr, liveComp, origStr, comprStr));
        }
    }

    private void updateSwappinessSummary() {
        CharSequence entry = mSwappinessPref.getEntry();
        mSwappinessPref.setSummary(entry != null ? entry : mSwappinessPref.getValue());
    }

    private void setControlsEnabled(boolean enabled) {
        mEnablePref.setEnabled(enabled);
        mSizePref.setEnabled(enabled);
        mCompPref.setEnabled(enabled);
        mSwappinessPref.setEnabled(enabled);
    }

    private int getLastEnabledSizeMb(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        int defaultMb = ZramUtils.getDefaultSizeMb(context);
        int saved = prefs.getInt(PREF_LAST_ENABLED_SIZE_MB, defaultMb);
        return saved > 0 ? saved : defaultMb;
    }

    private void saveLastEnabledSizeMb(Context context, int sizeMb) {
        if (sizeMb > 0) {
            PreferenceManager.getDefaultSharedPreferences(context)
                    .edit()
                    .putInt(PREF_LAST_ENABLED_SIZE_MB, sizeMb)
                    .apply();
        }
    }
}
