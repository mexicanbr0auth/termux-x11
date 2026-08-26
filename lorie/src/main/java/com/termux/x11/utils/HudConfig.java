package com.termux.x11.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure configuration model for the fork's on-screen HUD.
 *
 * The HUD shows real measured values only: renderer FPS/frame time come from the native
 * renderer, CPU/RAM/temperature from Android APIs. There are no invented metrics - fields
 * that cannot be measured without privileges (per-app GPU usage) are never shown.
 *
 * Kept free of Android dependencies so it can be unit tested on the JVM.
 */
public final class HudConfig {
    public static final String MODE_BASIC = "basic";
    public static final String MODE_ADVANCED = "advanced";
    public static final String MODE_GAMING = "gaming";
    public static final String MODE_DIAGNOSTICS = "diagnostics";

    public static final String POSITION_TOP_LEFT = "topLeft";
    public static final String POSITION_TOP_RIGHT = "topRight";
    public static final String POSITION_BOTTOM_LEFT = "bottomLeft";
    public static final String POSITION_BOTTOM_RIGHT = "bottomRight";

    public static final String SIZE_SMALL = "small";
    public static final String SIZE_MEDIUM = "medium";
    public static final String SIZE_LARGE = "large";

    /** Field identifiers the overlay view understands. */
    public static final String FIELD_FPS = "fps";
    public static final String FIELD_FRAMETIME = "frametime";
    public static final String FIELD_BACKEND = "backend";
    public static final String FIELD_RESOLUTION = "resolution";
    public static final String FIELD_CPU = "cpuUsage";
    public static final String FIELD_CPU_FREQ = "cpuFreq";
    public static final String FIELD_CPU_TEMP = "cpuTemp";
    public static final String FIELD_RAM = "ram";
    public static final String FIELD_BATTERY_TEMP = "batteryTemp";
    public static final String FIELD_GPU_TEMP = "gpuTemp";
    public static final String FIELD_TOTAL_FRAMES = "totalFrames";
    public static final String FIELD_PROCS = "processCount";

    private HudConfig() {}

    /**
     * @return ordered list of field ids for the given HUD mode; unknown mode yields BASIC.
     */
    @NonNull
    public static List<String> fieldsForMode(@Nullable String mode) {
        List<String> fields = new ArrayList<>();
        if (mode == null)
            mode = MODE_BASIC;
        switch (mode) {
            case MODE_ADVANCED:
                fields.add(FIELD_FPS);
                fields.add(FIELD_FRAMETIME);
                fields.add(FIELD_BACKEND);
                fields.add(FIELD_RESOLUTION);
                fields.add(FIELD_CPU);
                fields.add(FIELD_CPU_FREQ);
                fields.add(FIELD_RAM);
                fields.add(FIELD_GPU_TEMP);
                fields.add(FIELD_BATTERY_TEMP);
                break;
            case MODE_GAMING:
                fields.add(FIELD_FPS);
                fields.add(FIELD_FRAMETIME);
                fields.add(FIELD_BACKEND);
                fields.add(FIELD_CPU_FREQ);
                fields.add(FIELD_GPU_TEMP);
                fields.add(FIELD_BATTERY_TEMP);
                break;
            case MODE_DIAGNOSTICS:
                fields.add(FIELD_FPS);
                fields.add(FIELD_FRAMETIME);
                fields.add(FIELD_BACKEND);
                fields.add(FIELD_RESOLUTION);
                fields.add(FIELD_TOTAL_FRAMES);
                fields.add(FIELD_CPU);
                fields.add(FIELD_CPU_FREQ);
                fields.add(FIELD_CPU_TEMP);
                fields.add(FIELD_RAM);
                fields.add(FIELD_GPU_TEMP);
                fields.add(FIELD_BATTERY_TEMP);
                fields.add(FIELD_PROCS);
                break;
            case MODE_BASIC:
            default:
                fields.add(FIELD_FPS);
                break;
        }
        return fields;
    }

    public static boolean isValidMode(@Nullable String mode) {
        return MODE_BASIC.equals(mode) || MODE_ADVANCED.equals(mode) ||
               MODE_GAMING.equals(mode) || MODE_DIAGNOSTICS.equals(mode);
    }

    public static boolean isValidPosition(@Nullable String position) {
        return POSITION_TOP_LEFT.equals(position) || POSITION_TOP_RIGHT.equals(position) ||
               POSITION_BOTTOM_LEFT.equals(position) || POSITION_BOTTOM_RIGHT.equals(position);
    }

    public static boolean isValidSize(@Nullable String size) {
        return SIZE_SMALL.equals(size) || SIZE_MEDIUM.equals(size) || SIZE_LARGE.equals(size);
    }

    /** Text size in sp for a HUD size preference value. */
    public static float textSizeSp(@Nullable String size) {
        if (SIZE_SMALL.equals(size))
            return 10f;
        if (SIZE_LARGE.equals(size))
            return 16f;
        return 12f;
    }

    /** Line opacity multiplier (0..1) for a transparency percentage preference (0..100). */
    public static float alphaForTransparency(int percent) {
        if (percent < 0) percent = 0;
        if (percent > 100) percent = 100;
        return Math.max(0.2f, percent / 100f); // keep the text readable at any setting
    }
}
