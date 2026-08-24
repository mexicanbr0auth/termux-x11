package com.termux.x11.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RenderBackendPolicyTest {
    @Test
    public void backendValuesMapToNativeConstants() {
        assertEquals(RenderBackendPolicy.BACKEND_AUTO, RenderBackendPolicy.backendModeFor("auto"));
        assertEquals(RenderBackendPolicy.BACKEND_NATIVE, RenderBackendPolicy.backendModeFor("native"));
        assertEquals(RenderBackendPolicy.BACKEND_GLES, RenderBackendPolicy.backendModeFor("gles"));
        assertEquals(RenderBackendPolicy.BACKEND_VULKAN, RenderBackendPolicy.backendModeFor("vulkan"));
        assertEquals(RenderBackendPolicy.BACKEND_SOFTWARE, RenderBackendPolicy.backendModeFor("software"));
    }

    @Test
    public void unknownOrNullBackendFallsBackToAuto() {
        assertEquals(RenderBackendPolicy.BACKEND_AUTO, RenderBackendPolicy.backendModeFor("bogus"));
        assertEquals(RenderBackendPolicy.BACKEND_AUTO, RenderBackendPolicy.backendModeFor(null));
    }

    @Test
    public void pacingValuesMapToNativeConstants() {
        assertEquals(RenderBackendPolicy.PACING_AUTO, RenderBackendPolicy.pacingModeFor("auto"));
        assertEquals(RenderBackendPolicy.PACING_VSYNC, RenderBackendPolicy.pacingModeFor("vsync"));
        assertEquals(RenderBackendPolicy.PACING_ADAPTIVE, RenderBackendPolicy.pacingModeFor("adaptive"));
        assertEquals(RenderBackendPolicy.PACING_IMMEDIATE, RenderBackendPolicy.pacingModeFor("immediate"));
        assertEquals(RenderBackendPolicy.PACING_AUTO, RenderBackendPolicy.pacingModeFor(null));
    }

    @Test
    public void nativeBackendRequestsZeroCopyBuffers() {
        assertEquals(0, RenderBackendPolicy.serverLegacyDrawingFor("native"));
    }

    @Test
    public void softwareBackendRequestsCpuReadableBuffers() {
        assertEquals(1, RenderBackendPolicy.serverLegacyDrawingFor("software"));
    }

    @Test
    public void autoAndGlesKeepDetectedBufferType() {
        assertEquals(-1, RenderBackendPolicy.serverLegacyDrawingFor("auto"));
        assertEquals(-1, RenderBackendPolicy.serverLegacyDrawingFor("gles"));
        assertEquals(-1, RenderBackendPolicy.serverLegacyDrawingFor("vulkan"));
        assertEquals(-1, RenderBackendPolicy.serverLegacyDrawingFor(null));
    }

    @Test
    public void missingEglAlwaysResolvesToSoftware() {
        assertEquals("software", RenderBackendPolicy.resolveEffectiveBackend("auto", false, true));
        assertEquals("software", RenderBackendPolicy.resolveEffectiveBackend("native", false, false));
    }

    @Test
    public void vulkanRequestWithoutVulkanDeviceHonestyFallsBackToGles() {
        assertEquals("gles", RenderBackendPolicy.resolveEffectiveBackend("vulkan", true, false));
        assertEquals("vulkan", RenderBackendPolicy.resolveEffectiveBackend("vulkan", true, true));
    }

    @Test
    public void declaredValueArraysCoverEverySupportedMode() {
        for (String value : RenderBackendPolicy.BACKEND_VALUES)
            assertTrue(value, RenderBackendPolicy.backendModeFor(value) >= 0);
    }
}
