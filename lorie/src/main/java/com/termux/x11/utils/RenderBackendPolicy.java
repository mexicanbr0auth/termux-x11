package com.termux.x11.utils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Pure decision logic for the fork's rendering backend selection.
 *
 * Values match lorie_renderer_backend / lorie_frame_pacing in
 * lorie/src/main/cpp/lorie/lorie.h - keep them in sync.
 *
 * Kept free of Android dependencies so it can be unit tested on the JVM.
 */
public final class RenderBackendPolicy {
    // lorie_renderer_backend
    public static final int BACKEND_AUTO = 0;
    public static final int BACKEND_NATIVE = 1;
    public static final int BACKEND_GLES = 2;
    public static final int BACKEND_VULKAN = 3;
    public static final int BACKEND_SOFTWARE = 4;

    // lorie_frame_pacing
    public static final int PACING_AUTO = 0;
    public static final int PACING_VSYNC = 1;
    public static final int PACING_ADAPTIVE = 2;
    public static final int PACING_IMMEDIATE = 3;

    /** Preference values as stored by ListPreference (see arrays.xml renderBackendValues). */
    public static final String[] BACKEND_VALUES = {"auto", "native", "gles", "vulkan", "software"};

    private RenderBackendPolicy() {}

    /** Maps a preference value to the native backend constant; unknown values fall back to auto. */
    public static int backendModeFor(@Nullable String prefValue) {
        if (prefValue == null)
            return BACKEND_AUTO;
        switch (prefValue) {
            case "native": return BACKEND_NATIVE;
            case "gles": return BACKEND_GLES;
            case "vulkan": return BACKEND_VULKAN;
            case "software": return BACKEND_SOFTWARE;
            default: return BACKEND_AUTO;
        }
    }

    public static int pacingModeFor(@Nullable String prefValue) {
        if (prefValue == null)
            return PACING_AUTO;
        switch (prefValue) {
            case "vsync": return PACING_VSYNC;
            case "adaptive": return PACING_ADAPTIVE;
            case "immediate": return PACING_IMMEDIATE;
            default: return PACING_AUTO;
        }
    }

    /**
     * Value for the X server side "legacyDrawing" flag requested by the given backend.
     *
     * The root pixmap can be an AHardwareBuffer (GPU zero-copy, legacyDrawing=0) or a plain
     * memfd (CPU upload, legacyDrawing=1). Native mode demands the AHardwareBuffer path,
     * Software mode demands the CPU-readable memfd path, everything else keeps whatever the
     * capability probe detected (-1).
     */
    public static int serverLegacyDrawingFor(@Nullable String prefValue) {
        switch (backendModeFor(prefValue)) {
            case BACKEND_NATIVE: return 0;
            case BACKEND_SOFTWARE: return 1;
            default: return -1;
        }
    }

    /**
     * Resolves the effective backend for display/diagnostic purposes.
     *
     * Vulkan is detected and reported honestly, but composition is not implemented over Vulkan
     * (the whole cross-process buffer protocol is built around EGL images), so requesting it
     * still renders through GLES while diagnostics show real Vulkan device information.
     * When GLES/EGL is unavailable the chain falls back to software rendering.
     *
     * @param eglAvailable whether EGL/GLES initialisation succeeded
     * @param vulkanPresent whether a Vulkan loader + device were found (diagnostics only)
     * @return resolved backend constant, never null
     */
    @NonNull
    public static String resolveEffectiveBackend(@Nullable String prefValue, boolean eglAvailable,
                                                 boolean vulkanPresent) {
        if (!eglAvailable)
            return "software";
        int mode = backendModeFor(prefValue);
        if (mode == BACKEND_VULKAN && !vulkanPresent)
            return "gles"; // honest fallback; see FORK.md for why Vulkan cannot compose here yet
        return labelFor(mode);
    }

    @NonNull
    private static String labelFor(int mode) {
        switch (mode) {
            case BACKEND_NATIVE: return "native";
            case BACKEND_GLES: return "gles";
            case BACKEND_VULKAN: return "vulkan";
            case BACKEND_SOFTWARE: return "software";
            default: return "auto";
        }
    }
}
