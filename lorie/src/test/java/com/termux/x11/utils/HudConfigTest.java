package com.termux.x11.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class HudConfigTest {
    @Test
    public void basicModeShowsOnlyFps() {
        List<String> fields = HudConfig.fieldsForMode(HudConfig.MODE_BASIC);
        assertEquals(1, fields.size());
        assertEquals(HudConfig.FIELD_FPS, fields.get(0));
    }

    @Test
    public void advancedModeIncludesCpuFreqAndGpuButNoCpuTemp() {
        List<String> fields = HudConfig.fieldsForMode(HudConfig.MODE_ADVANCED);
        assertTrue(fields.contains(HudConfig.FIELD_FPS));
        assertTrue(fields.contains(HudConfig.FIELD_FRAMETIME));
        assertTrue(fields.contains(HudConfig.FIELD_BACKEND));
        assertTrue(fields.contains(HudConfig.FIELD_CPU));
        assertTrue(fields.contains(HudConfig.FIELD_CPU_FREQ));
        assertTrue(fields.contains(HudConfig.FIELD_RAM));
        assertTrue(fields.contains(HudConfig.FIELD_GPU_TEMP));
        assertTrue(fields.contains(HudConfig.FIELD_BATTERY_TEMP));
        assertFalse(fields.contains(HudConfig.FIELD_CPU_TEMP));
        assertFalse(fields.contains(HudConfig.FIELD_PROCS));
    }

    @Test
    public void gamingModeShowsPerfFieldsNoRam() {
        List<String> fields = HudConfig.fieldsForMode(HudConfig.MODE_GAMING);
        assertEquals(6, fields.size());
        assertTrue(fields.contains(HudConfig.FIELD_FPS));
        assertTrue(fields.contains(HudConfig.FIELD_FRAMETIME));
        assertTrue(fields.contains(HudConfig.FIELD_BACKEND));
        assertTrue(fields.contains(HudConfig.FIELD_CPU_FREQ));
        assertTrue(fields.contains(HudConfig.FIELD_GPU_TEMP));
        assertTrue(fields.contains(HudConfig.FIELD_BATTERY_TEMP));
        assertFalse(fields.contains(HudConfig.FIELD_RAM));
    }

    @Test
    public void diagnosticsModeIsASupersetOfEverything() {
        List<String> fields = HudConfig.fieldsForMode(HudConfig.MODE_DIAGNOSTICS);
        assertTrue(fields.containsAll(List.of(
                HudConfig.FIELD_FPS, HudConfig.FIELD_FRAMETIME, HudConfig.FIELD_BACKEND,
                HudConfig.FIELD_RESOLUTION, HudConfig.FIELD_TOTAL_FRAMES, HudConfig.FIELD_CPU,
                HudConfig.FIELD_CPU_FREQ, HudConfig.FIELD_CPU_TEMP,
                HudConfig.FIELD_RAM, HudConfig.FIELD_GPU_TEMP, HudConfig.FIELD_BATTERY_TEMP,
                HudConfig.FIELD_PROCS)));
    }

    @Test
    public void nullOrUnknownModesFallBackToBasic() {
        assertEquals(HudConfig.fieldsForMode(null), HudConfig.fieldsForMode("bogus"));
        assertEquals(HudConfig.fieldsForMode(HudConfig.MODE_BASIC), HudConfig.fieldsForMode(null));
    }

    @Test
    public void validatorsMatchTheArraysXmlValues() {
        for (String mode : new String[]{"basic", "advanced", "gaming", "diagnostics"})
            assertTrue(mode, HudConfig.isValidMode(mode));
        for (String position : new String[]{"topLeft", "topRight", "bottomLeft", "bottomRight"})
            assertTrue(position, HudConfig.isValidPosition(position));
        for (String size : new String[]{"small", "medium", "large"})
            assertTrue(size, HudConfig.isValidSize(size));
        assertFalse(HudConfig.isValidMode("huge"));
        assertFalse(HudConfig.isValidPosition("center"));
        assertFalse(HudConfig.isValidSize("tiny"));
    }

    @Test
    public void textSizeStaysWithinReadableBounds() {
        assertEquals(10f, HudConfig.textSizeSp("small"), 0.01f);
        assertEquals(12f, HudConfig.textSizeSp("medium"), 0.01f);
        assertEquals(16f, HudConfig.textSizeSp("large"), 0.01f);
        assertEquals(12f, HudConfig.textSizeSp("nonsense"), 0.01f); // default fallback
    }

    @Test
    public void transparencyClampsAndNeverBecomesInvisible() {
        assertEquals(0.2f, HudConfig.alphaForTransparency(-50), 0.001f);
        assertEquals(0.5f, HudConfig.alphaForTransparency(50), 0.001f);
        assertEquals(1.0f, HudConfig.alphaForTransparency(100), 0.001f);
        assertEquals(1.0f, HudConfig.alphaForTransparency(150), 0.001f);
        assertEquals(0.2f, HudConfig.alphaForTransparency(10), 0.001f); // floor keeps text readable
    }
}
