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

import android.app.ActivityManager;
import android.content.Context;
import android.os.SystemProperties;
import android.text.format.Formatter;
import android.util.Log;

import org.lineageos.settings.utils.FileUtils;

import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class ZramUtils {

    private static final String TAG = "ZramUtils";

    public static final String PROP_ZRAM_SIZE = "persist.sys.xiaomi.zram.size";
    public static final String PROP_ZRAM_COMP = "persist.sys.xiaomi.zram.comp";
    public static final String PROP_ZRAM_SWAPPINESS = "persist.sys.xiaomi.zram.swappiness";

    private static final String ZRAM_DEV = "/dev/block/zram0";
    private static final String ZRAM_SIZE_NODE = "/sys/block/zram0/size";
    private static final String ZRAM_COMP_NODE = "/sys/block/zram0/comp_algorithm";
    private static final String ZRAM_MM_STAT_NODE = "/sys/block/zram0/mm_stat";
    private static final String PROC_SWAPS = "/proc/swaps";

    private static final String DEFAULT_COMP = "lz4";
    private static final int DEFAULT_SWAPPINESS = 60;
    private static final int MAX_ZRAM_SIZE_MB = 8192;

    private ZramUtils() {
    }

    public static int getTotalRamGb(Context context) {
        ActivityManager am = context.getSystemService(ActivityManager.class);
        if (am != null) {
            ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
            am.getMemoryInfo(mi);
            if (mi.totalMem > 0) {
                return (int) ((mi.totalMem / (1024L * 1024L * 1024L)) + 1);
            }
        }
        return 8;
    }

    public static int getDefaultSizeMb(Context context) {
        int ramGb = getTotalRamGb(context);
        int sizeMb = (ramGb <= 2) ? (ramGb * 1024 * 3 / 4) : (ramGb * 1024 / 2);
        return Math.min(sizeMb, 4096);
    }

    public static int[] getSupportedSizesGb(Context context) {
        int maxGb = Math.min(getTotalRamGb(context), MAX_ZRAM_SIZE_MB / 1024);
        int[] candidates = {1, 2, 3, 4, 6, 8};
        List<Integer> supported = new ArrayList<>();
        for (int gb : candidates) {
            if (gb <= maxGb) {
                supported.add(gb);
            }
        }
        if (supported.isEmpty()) {
            supported.add(2);
        }
        int[] result = new int[supported.size()];
        for (int i = 0; i < supported.size(); i++) {
            result[i] = supported.get(i);
        }
        return result;
    }

    public static int getConfiguredSizeMb(Context context) {
        String raw = SystemProperties.get(PROP_ZRAM_SIZE, "");
        if (raw.isEmpty()) {
            return getDefaultSizeMb(context);
        }
        try {
            return Math.max(0, Math.min(Integer.parseInt(raw), MAX_ZRAM_SIZE_MB));
        } catch (NumberFormatException e) {
            return getDefaultSizeMb(context);
        }
    }

    public static void setConfiguredSizeMb(int sizeMb) {
        int clamped = Math.max(0, Math.min(sizeMb, MAX_ZRAM_SIZE_MB));
        SystemProperties.set(PROP_ZRAM_SIZE, String.valueOf(clamped));
    }

    public static String getConfiguredComp() {
        String raw = SystemProperties.get(PROP_ZRAM_COMP, "");
        if (!raw.isEmpty()) {
            return raw;
        }
        String active = getActiveCompAlgorithm();
        return active != null ? active : DEFAULT_COMP;
    }

    public static void setConfiguredComp(String algorithm) {
        SystemProperties.set(PROP_ZRAM_COMP, algorithm);
    }

    public static int getConfiguredSwappiness() {
        String raw = SystemProperties.get(PROP_ZRAM_SWAPPINESS, "");
        if (raw.isEmpty()) {
            return DEFAULT_SWAPPINESS;
        }
        try {
            return Math.max(0, Math.min(Integer.parseInt(raw), 100));
        } catch (NumberFormatException e) {
            return DEFAULT_SWAPPINESS;
        }
    }

    public static void setConfiguredSwappiness(int swappiness) {
        int clamped = Math.max(0, Math.min(swappiness, 100));
        SystemProperties.set(PROP_ZRAM_SWAPPINESS, String.valueOf(clamped));
    }

    public static boolean isZramSwapActive() {
        try (BufferedReader reader = new BufferedReader(new FileReader(PROC_SWAPS))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith(ZRAM_DEV + " ") || line.startsWith(ZRAM_DEV + "\t")) {
                    return true;
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Failed to read " + PROC_SWAPS, e);
        }
        return false;
    }

    public static int getLiveSizeMb() {
        String sectorsStr = FileUtils.readOneLine(ZRAM_SIZE_NODE);
        if (sectorsStr == null) {
            return 0;
        }
        try {
            long sectors = Long.parseLong(sectorsStr.trim());
            return (int) (sectors / 2048L);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static List<String> getAvailableCompAlgorithms() {
        List<String> algos = new ArrayList<>();
        String line = FileUtils.readOneLine(ZRAM_COMP_NODE);
        if (line != null) {
            for (String token : line.trim().split("\\s+")) {
                if (token.isEmpty()) {
                    continue;
                }
                String clean = token.replace("[", "").replace("]", "");
                if ("lz4".equals(clean) || "zstd".equals(clean)) {
                    algos.add(clean);
                }
            }
        }
        if (algos.isEmpty()) {
            algos.add(DEFAULT_COMP);
        }
        return algos;
    }

    public static String getActiveCompAlgorithm() {
        String line = FileUtils.readOneLine(ZRAM_COMP_NODE);
        if (line == null) {
            return null;
        }
        for (String token : line.trim().split("\\s+")) {
            if (token.startsWith("[") && token.endsWith("]")) {
                return token.substring(1, token.length() - 1);
            }
        }
        return null;
    }

    public static long[] getMmStatBytes() {
        String line = FileUtils.readOneLine(ZRAM_MM_STAT_NODE);
        if (line == null) {
            return new long[]{0L, 0L};
        }
        String[] parts = line.trim().split("\\s+");
        if (parts.length < 2) {
            return new long[]{0L, 0L};
        }
        try {
            long origDataSize = Long.parseLong(parts[0]);
            long comprDataSize = Long.parseLong(parts[1]);
            return new long[]{origDataSize, comprDataSize};
        } catch (NumberFormatException e) {
            return new long[]{0L, 0L};
        }
    }

    public static String formatBytes(Context context, long bytes) {
        return Formatter.formatShortFileSize(context, Math.max(0L, bytes));
    }
}
