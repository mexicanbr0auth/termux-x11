# Termux:X11 Performance Fork

This is a feature fork of [termux/termux-x11](https://github.com/termux/termux-x11) focused on
**graphics rendering, performance tuning and diagnostics**, while keeping 100% compatibility with
the upstream architecture (no root required, same two-process design, same companion packages).

Everything described below is real implementation - each section states exactly what happens,
including what is *not* possible and why.

---

## New features

### 1. Renderer backend selection (`Settings > Rendering`)

| Option | What it actually does |
|---|---|
| **Auto** (default) | The proven upstream path: GLES2 composition in the renderer process; `rendererTestCapabilities()` probes the device at X server startup and picks AHardwareBuffer (zero-copy GPU texture) or memfd pixmaps accordingly. |
| **Native (zero-copy GPU)** | Forces the auto-detected decision to the AHardwareBuffer path: the app tells the X server process over the existing event socket (new `EVENT_SERVER_CONFIG` message) to create root/window pixmaps as AHardwareBuffers, removing the CPU upload from the frame path on devices that support it. |
| **OpenGL ES** | Same composition engine as Auto; buffer sharing stays on auto-detection. Useful to document intent or to re-enable GPU sampling after experiments. |
| **Vulkan (detection only)** | Real Vulkan detection: `gpudetect.c` opens `libvulkan.so`, creates a `VkInstance`, enumerates physical devices and reports names, vendor IDs, driver/API versions, memory heaps and key extensions (incl. `VK_ANDROID_external_memory_android_hardware_buffer`) in Diagnostics. **Composition itself still runs on GLES2** - see the honest limitation below. |
| **Software (fallback)** | Two-sided fallback: the X server is asked for plain memfd pixmaps (always CPU-readable) and the renderer runs a dedicated CPU loop (`softwareLoop()`) that blits frames into the SurfaceView with nearest-neighbour scaling via `ANativeWindow_lock`. Also entered automatically when EGL/GLES initialisation fails on any backend. Cursor overlay and zoom/pan are GL-only features and unavailable in this mode. |

> **Why Vulkan cannot replace composition yet:** the whole cross-process frame protocol is built
> around EGL images (`eglGetNativeClientBufferANDROID` + `glEGLImageTargetTexture2DOES`). Replacing
> GLES2 composition with Vulkan means rewriting buffer import, present and the GPU-copy offload
> path around VK_ANDROID_external_memory_android_hardware_buffer + external format textures. That
> is future work; this fork gives you *real* Vulkan device reporting instead of pretending.

The backend choice is applied live for pacing-related parts; the buffer-type override takes
effect when the root pixmap is next recreated (resolution change or client reconnect), because
that is the moment a new LorieBuffer of the chosen type is allocated.

### 2. Render scale (`Settings > Rendering`)

25%–100% slider. The requested X screen resolution is multiplied by this factor before the cvt
mode is computed, so the X server renders fewer pixels while the renderer upscales back to the
physical surface. Input transformation stays consistent because it is derived from the reported
viewport/source rectangles.

### 3. Frame pacing & FPS limit (`Settings > Performance`)

| Mode | Behaviour |
|---|---|
| Auto | Upstream behaviour: drawing gated by Android's choreographer (`waitForNextFrame`), swap interval 0. Damage-driven up to one redraw per vsync tick. |
| VSync | `eglSwapInterval(display, 1)` - the display driver blocks swaps to the panel's refresh. |
| Adaptive | VSync pacing plus an explicit FPS target defaulting to half the real refresh rate (Java reads `Display.getRefreshRate()` and passes the value down). |
| Immediate | No choreographer gate, no vsync wait - every damage draws immediately. Lowest latency, may tear. |

An additional **FPS limit** (24–120 or off) applies a hard deadline after each frame
(`clock_nanosleep` schedule with burst-catch-up protection). Works with any pacing mode.

### 4. Performance profiles & Game mode (`Settings > Performance`)

- **Performance profile** writes concrete settings (documented in the preference summary):
  Balanced = defaults · Performance = uncapped @85% scale · Extreme = immediate pacing @70% ·
  Battery saver = vsync + 30 FPS cap @80%. Custom changes nothing.
- **Game mode** is a toggle that applies fullscreen + screen-always-on + pointer capture +
  hidden extra-key bar + uncapped pacing in one switch. Your previous values are snapshotted
  into an internal profile (`_pre_gamemode`) and restored exactly when you switch it off.

### 5. Performance HUD (`Settings > HUD`)

Real measured values only - no invented metrics:

- **FPS / frame time**: computed inside the native renderer thread (500 ms windows, EMA for
  frame time), shared with Java through lock-protected stats.
- **Backend in use**: resolved name including automatic software-fallback state.
- **CPU %**: our own process's jiffies delta from `/proc/self/stat`.
- **RAM free**: `ActivityManager.MemoryInfo`.
- **Battery temperature**: `BatteryManager.BATTERY_PROPERTY_TEMPERATURE` (polled ≥5 s apart).

Modes: Basic (FPS only), Advanced (+backend/resolution/CPU/RAM), Gaming (+battery temp),
Diagnostics (everything incl. total frames). Position, text size and opacity configurable.
Per-app GPU usage is intentionally absent: unprivileged apps cannot query it.

### 6. Diagnostics screen (`Settings > Diagnostics`)

Collects and displays: device model/board/ABI, Android version, native GPU report (see §1),
live renderer stats, memory state, current rendering preferences, X screen size and connection
state. Buttons: Refresh / Copy / Export - export saves a timestamped `.txt` to the app's
external files dir and opens the system share sheet.

### 7. Sessions manager (`Settings > Sessions`)

Named snapshots of rendering/output/input settings stored as `java.util.Properties` files in the
app-private `files/profiles/` directory. Create from current settings, apply (writes values back
and triggers the live re-apply pass), long-press to delete. Quick buttons apply the four built-in
performance profiles without snapshotting.

### 8. Unit tests

Pure-Java decision logic (`RenderBackendPolicy`, `ProfileStore`, `HudConfig`) is covered by JVM
unit tests (`./gradlew :lorie:testDebugUnitTest`, run in CI).

---

## Architecture notes

Upstream design (unchanged):

```
┌─────────────────────── Termux (X server process) ───────────────────────┐
│  Xorg (Xlorie DDX): InitOutput.c creates root pixmap as LorieBuffer     │
│  ├─ AHardwareBuffer type → zero-copy GPU texture (Native/Auto path)     │
│  └─ memfd type → CPU upload texture (legacy/software path)              │
└──────────────┬───────────────────────────────────────────────────┘
               │ unix socket: lorieEvent structs + fds (port 7892)
               │ shared memory: lorie_shared_server_state
┌──────────────▼──────────── Android app process ────────────────────────┐
│  Renderer thread (renderer.cpp): EGL/GLES2 compositor → SurfaceView    │
│  gpudetect.c: dlopen(libvulkan.so) + vkEnumeratePhysicalDevices        │
│  HudOverlayView / DiagnosticsActivity read native stats                │
└─────────────────────────────────────────────────────────────────────────┘
```

New native pieces:

- `EVENT_SERVER_CONFIG` (app → X server): carries tri-state overrides
  `legacyDrawing` (-1 keep auto / 0 force AHB / 1 force memfd) and
  `gpuPresentDisabled`; applied via `lorieApplyServerConfig()` on the server thread.
- `rendererSetBackend/SetFramePacing/SetFpsLimit` + `lorieGetRenderStats`: JNI surface for the UI.
- `gpudetect.c`: runtime-only capability detection (no invented values; failures are reported).
- Software fallback loop mirroring the GL thread loop without touching EGL/GLES.

## Honest limitations

1. **Vulkan composition is not implemented.** Detection/diagnostics only (§1 rationale).
2. Backend/buffer-type switches apply on next root-pixmap recreation (resolution change /
   reconnect); pacing, scale and FPS cap apply immediately. Switching *into* the Software
   backend additionally requires recreating the activity (e.g. reopen the app), because the
   renderer thread chooses its loop kind once at start.
3. Software mode has no cursor overlay, zoom or pan; picture stretches to the surface.
4. Per-app GPU usage cannot be shown without privileges; battery temperature is the closest
   thermal signal available.
5. "Native" mode trusts the device's AHardwareBuffer/EGL image stack - devices where the
   upstream probe detects broken BGRA sampling will show artifacts until switched back to Auto.
6. Release APKs are unsigned unless signing config is added.

## Building

Same as upstream - GitHub Actions does everything:

```
git clone <this fork> && cd termux-x11
git submodule update --init --recursive   # xserver, pixman, libx11, ...
./gradlew assembleDebug                    # debug APKs
./gradlew :lorie:testDebugUnitTest         # unit tests
./gradlew assembleRelease                  # unsigned release APKs
```

CI (`.github/workflows/debug_build.yml`) builds debug + release, runs unit tests and uploads:
universal/sharedUid APKs, companion `.deb`/`.pkg.tar.xz`, unit test results and unstripped libs.

Requirements: JDK 17, Android SDK 34, NDK `29.0.14206865` (pinned in `lorie/version.gradle`),
platform minSdk 24 (Android 7+).

## Compatibility

No behavior changes for existing users: all new preferences default to the exact upstream
behavior (Auto backend, Auto pacing, no FPS cap, 100% scale, HUD off). Root is never used;
the fork never asks for more permissions than upstream.
