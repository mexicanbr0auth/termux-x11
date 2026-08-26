package com.termux.x11.utils;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Fork: applies performance presets, HUD-control profiles, and stored sessions
 * onto real preferences.
 *
 * Every preset maps to concrete existing settings - nothing here pretends to tune the GPU
 * behind the system's back. Values written are honest trade-offs between smoothness, input
 * latency, sharpness and battery life; see FORK.md for the exact tables.
 */
public final class Presets {
    /** Names of the three built-in HUD control profiles. */
    public static final String[] HUD_PROFILES = {"game", "pc", "fps"};

    // Preference value types for the capturable key subset (mirrors ProfileStore.CAPTURABLE_KEYS).
    public static final Set<String> BOOLEAN_KEYS = new HashSet<>(Set.of(
            "fullscreen", "pointerCapture", "showAdditionalKbd", "adjustResolution", "displayStretch"));
    public static final Set<String> INT_KEYS = new HashSet<>(Set.of(
            "renderScale", "displayScale"));

    private Presets() {}

    /**
     * Writes a named performance preset into the given preferences.
     *
     * @param name one of balanced/performance/extreme/battery; anything else is ignored
     */
    public static void applyPerformanceProfile(@NonNull SharedPreferences sp, @Nullable String name) {
        if (name == null)
            return;
        switch (name) {
            case "balanced":
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "auto")
                        .putString("fpsLimit", "off")
                        .putInt("renderScale", 100)
                        .commit();
                break;
            case "performance":
                // Uncapped damage-driven rendering at a slightly reduced internal resolution.
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "auto")
                        .putString("fpsLimit", "off")
                        .putInt("renderScale", 85)
                        .commit();
                break;
            case "extreme":
                // Lowest latency: no vsync gate at all, smaller picture, more GPU headroom for X clients.
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "immediate")
                        .putString("fpsLimit", "off")
                        .putInt("renderScale", 70)
                        .commit();
                break;
            case "battery":
                // Driver-paced vsync plus a conservative cap and reduced fill rate.
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "vsync")
                        .putString("fpsLimit", "30")
                        .putInt("renderScale", 80)
                        .commit();
                break;
            default:
                break; // "custom" and unknown values intentionally leave everything untouched
        }
    }

    /**
     * Writes a HUD-control profile (game / pc / fps) into the given preferences.
     *
     * @param name one of game/pc/fps; anything else is ignored
     */
    public static void applyHudControlProfile(@NonNull SharedPreferences sp, @Nullable String name) {
        if (name == null)
            return;
        switch (name) {
            case "game":
                // Gaming: low latency, full res, pointer captured, fullscreen
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "auto")
                        .putString("fpsLimit", "off")
                        .putInt("renderScale", 100)
                        .putBoolean("fullscreen", true)
                        .putBoolean("pointerCapture", true)
                        .commit();
                break;
            case "pc":
                // Desktop/workstation: vsync 60Hz, full res, windowed, free mouse
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "vsync")
                        .putString("fpsLimit", "60")
                        .putInt("renderScale", 100)
                        .putBoolean("fullscreen", false)
                        .putBoolean("pointerCapture", false)
                        .commit();
                break;
            case "fps":
                // Competitive/low-latency: immediate pacing, reduced res, captured pointer
                sp.edit().putString("renderBackend", "auto")
                        .putString("framePacing", "immediate")
                        .putString("fpsLimit", "off")
                        .putInt("renderScale", 80)
                        .putBoolean("fullscreen", true)
                        .putBoolean("pointerCapture", true)
                        .commit();
                break;
            default:
                break;
        }
    }

    /** Snapshot of all capturable keys currently stored in preferences. */
    @NonNull
    public static Properties captureCurrent(@NonNull SharedPreferences sp) {
        Map<String, ?> all = sp.getAll();
        java.util.Properties result = new java.util.Properties();
        for (String key : ProfileStore.CAPTURABLE_KEYS) {
            Object value = all.get(key);
            if (value != null)
                result.setProperty(key, String.valueOf(value));
        }
        return result;
    }

    /** Writes previously captured values back; keys absent from the session are left alone. */
    public static void applySession(@NonNull SharedPreferences sp, @Nullable Properties session) {
        if (session == null)
            return;
        SharedPreferences.Editor editor = sp.edit();
        for (String key : ProfileStore.CAPTURABLE_KEYS) {
            String value = session.getProperty(key);
            if (value == null)
                continue;
            try {
                if (BOOLEAN_KEYS.contains(key))
                    editor.putBoolean(key, Boolean.parseBoolean(value));
                else if (INT_KEYS.contains(key))
                    editor.putInt(key, Integer.parseInt(value));
                else
                    editor.putString(key, value);
            } catch (NumberFormatException ignored) {
                // Corrupted entry: skip rather than crash the whole restore.
            }
        }
        editor.commit();
    }
}
