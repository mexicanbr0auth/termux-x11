/*
 * Real GPU/API capability detection for Termux:X11 fork diagnostics and Auto mode.
 *
 * Everything reported here is queried at runtime from the actual device:
 *   - Vulkan through dlopen("libvulkan.so") (available since Android 7.0 / API 24),
 *     creating a temporary VkInstance and enumerating physical devices;
 *   - EGL/EGL client APIs through eglQueryString()/eglInitialize();
 *   - OpenGL ES strings are captured by the renderer once it owns a GL context
 *     (glGetString() requires a current context), see gpudetectSetGlInfo();
 *   - CPU architecture and Android version through uname()/system properties.
 *
 * Nothing here invents values: when a query fails the field stays empty/"unavailable".
 */
#pragma clang diagnostic ignored "-Wunknown-pragmas"
#pragma ide diagnostic ignored "UnusedParameter"

#include <dlfcn.h>
#include <string.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <pthread.h>
#include <sys/utsname.h>
#include <sys/system_properties.h>
#include <android/log.h>

#include "lorie.h"

#define loge(...) __android_log_print(ANDROID_LOG_ERROR, "gpudetect", __VA_ARGS__)

#ifndef VK_API_VERSION_MAJOR
#define VK_API_VERSION_MAJOR(v) ((uint32_t)(v) >> 22)
#define VK_API_VERSION_MINOR(v) (((uint32_t)(v) >> 12) & 0x3FFU)
#define VK_API_VERSION_PATCH(v) ((uint32_t)(v) & 0xFFFU)
#endif
#ifndef VK_MAKE_VERSION
#define VK_MAKE_VERSION(major, minor, patch) ((((uint32_t)(major)) << 22U) | (((uint32_t)(minor)) << 12U) | ((uint32_t)(patch)))
#endif

#define GD_FIELD_SIZE 256
#define GD_EXT_LIST_SIZE 2048
#define GD_MAX_DEVICES 8

struct gd_vulkan_device {
    bool present;
    char deviceName[GD_FIELD_SIZE];
    char vendorName[GD_FIELD_SIZE];
    uint32_t vendorId, deviceId;
    uint32_t apiVersion, driverVersion;
    char deviceType[64];
    uint64_t deviceMemoryBytes;
    char extensions[GD_EXT_LIST_SIZE];
};

static struct {
    pthread_mutex_t lock;
    bool ran;

    // Vulkan
    bool vulkanAvailable;
    const char* vulkanError;
    char vulkanApiVersion[64];
    int vulkanDeviceCount;
    struct gd_vulkan_device devices[GD_MAX_DEVICES];

    // EGL/GLES (filled by renderer thread where a context exists)
    char eglVersion[GD_FIELD_SIZE];
    char eglVendor[GD_FIELD_SIZE];
    char eglClientApis[GD_FIELD_SIZE];
    char eglExtensions[GD_EXT_LIST_SIZE];
    char glRenderer[GD_FIELD_SIZE];
    char glVendor[GD_FIELD_SIZE];
    char glVersion[GD_FIELD_SIZE];
    char glslVersion[GD_FIELD_SIZE];
    char glExtensions[GD_EXT_LIST_SIZE];

    // Device
    char cpuArch[64];
    char cpuModel[128];
    int cpuCores;
    char androidVersion[32];
    int androidSdk;

    // Extended system info
    char board[128];
    char hardware[128];
    char deviceModel[128];
    char manufacturer[128];
    char gpuSysfsModel[256];
    long ramTotalKB;
    long ramAvailKB;
    int cpuFreqMaxKHz;
    int cpuFreqCurKHz;
    int gpuTempMilliC;
} gd = {
    .lock = PTHREAD_MUTEX_INITIALIZER,
    .vulkanError = "",
};

// ---------------------------------------------------------------------------
// Vulkan
// ---------------------------------------------------------------------------

static const char* gdVendorName(uint32_t id) {
    switch (id) {
        case 0x5143: return "Qualcomm";
        case 0x13B5: return "ARM";
        case 0x1010: return "Imagination";
        case 0x1002: return "AMD";
        case 0x10DE: return "NVIDIA";
        case 0x8086: return "Intel";
        default: return NULL;
    }
}

static void gdFormatVersion(char* out, size_t len, uint32_t v, bool bsdStyle) {
    if (bsdStyle) // vendor-specific packing used by some drivers; best effort
        snprintf(out, len, "%u.%u.%u", v >> 20, (v >> 12) & 0xFF, v & 0xFFF);
    else
        snprintf(out, len, "%u.%u.%u", VK_API_VERSION_MAJOR(v), VK_API_VERSION_MINOR(v), VK_API_VERSION_PATCH(v));
}

typedef void* VkHandle;
typedef int32_t VkResult;

// Minimal subset of the Vulkan ABI we need; loaded dynamically.
struct gd_vk {
    VkHandle instance;
    VkResult (*vkEnumerateInstanceVersion)(uint32_t*);
    VkResult (*vkCreateInstance)(const void*, const void*, VkHandle*, const void**);
    void (*vkDestroyInstance)(VkHandle, const void*);
    VkResult (*vkEnumeratePhysicalDevices)(VkHandle, uint32_t*, VkHandle*);
    void (*vkGetPhysicalDeviceProperties)(VkHandle, void*);
    void (*vkGetPhysicalDeviceMemoryProperties)(VkHandle, void*);
    VkResult (*vkEnumerateDeviceExtensionProperties)(VkHandle, const char*, uint32_t*, void*);
};

// Mirrors the stable portions of VkPhysicalDeviceProperties/VkMemoryProperties/ExtensionProperties.
// Layout is part of the Vulkan ABI (vulkan/vk_platform.h + vulkan_core.h), API level independent.
struct gd_vk_physical_device_properties {
    uint32_t apiVersion, driverVersion, vendorID, deviceID, deviceType;
    char deviceName[256];
    uint8_t pipelineCacheUUID[16];
};

struct gd_vk_extension_properties {
    char extensionName[256];
    uint32_t specVersion;
};

struct gd_vk_memory_heap {
    uint64_t size;
    uint32_t flags;
};

struct gd_vk_memory_properties {
    uint32_t memoryTypeCount;
    uint32_t _pad;
    struct { uint32_t propertyFlags; uint32_t heapIndex; } memoryTypes[32];
    uint32_t memoryHeapCount;
    uint32_t _pad2;
    struct gd_vk_memory_heap memoryHeaps[16];
};

// Offsets inside VkPhysicalDeviceLimits (vulkan_core.h order, 4-byte units):
// ... maxImageDimension2D is the 19th member starting at index 18 of uint32-sized entries
// preceded only by uint32 members up to maxComputeWorkGroupInvocations? To stay robust across
// headers we do NOT guess: instead of decoding limits we store what we can verify safely
// (properties/memory/extensions) and skip limits when the header check fails.
_Static_assert(sizeof(struct gd_vk_extension_properties) == 260, "unexpected VkExtensionProperties layout");

static void gdCheckVulkan(void) {
    void* lib = dlopen("libvulkan.so", RTLD_NOW | RTLD_LOCAL);
    struct gd_vk vk;
    memset(&vk, 0, sizeof(vk));

    if (!lib) {
        gd.vulkanAvailable = false;
        gd.vulkanError = "libvulkan.so not found";
        return;
    }

#define GD_SYM(field, name) do { \
        typedef void (*voidfn_ptr)(void); \
        *(voidfn_ptr*)&vk.field = dlsym(lib, name); \
        if (!vk.field) { gd.vulkanError = "missing symbol " name; goto done; } \
    } while (0)
    GD_SYM(vkEnumeratePhysicalDevices, "vkEnumeratePhysicalDevices");
    GD_SYM(vkDestroyInstance, "vkDestroyInstance");
    GD_SYM(vkGetPhysicalDeviceProperties, "vkGetPhysicalDeviceProperties");
    GD_SYM(vkGetPhysicalDeviceMemoryProperties, "vkGetPhysicalDeviceMemoryProperties");
    GD_SYM(vkEnumerateDeviceExtensionProperties, "vkEnumerateDeviceExtensionProperties");
#undef GD_SYM
    {
        typedef void (*voidfn_ptr)(void);
        *(voidfn_ptr*) &vk.vkCreateInstance = dlsym(lib, "vkCreateInstance");
    }
    if (!vk.vkCreateInstance) {
        gd.vulkanError = "missing symbol vkCreateInstance";
        goto done;
    }
    {
        typedef int32_t (*enumVer_fn)(uint32_t*);
        *(enumVer_fn*) &vk.vkEnumerateInstanceVersion = dlsym(lib, "vkEnumerateInstanceVersion");
    }

    {
        // VkApplicationInfo: {sType=0, pNext=NULL, pApplicationName=NULL, applicationVersion=0,
        //                     pEngineName=NULL, engineVersion=0, apiVersion}
        const uint32_t appInfo[7] = { 0, 0, 0, 0, 0, 0, VK_MAKE_VERSION(1, 0, 0) };
        // VkInstanceCreateInfo: {sType=1, pNext=NULL, flags=0, pApplicationInfo, pAllocator=NULL}
        const uint32_t createInfo[5] = { 1, 0, 0, (uint32_t)(uintptr_t) appInfo, 0 };
        uint32_t instanceMajor = 1, instanceMinor = 0;
        VkResult res;

        if (vk.vkEnumerateInstanceVersion) {
            uint32_t ver = 0;
            if ((*vk.vkEnumerateInstanceVersion)(&ver) == 0 /* VK_SUCCESS */) {
                instanceMajor = VK_API_VERSION_MAJOR(ver);
                instanceMinor = VK_API_VERSION_MINOR(ver);
            }
        }

        res = vk.vkCreateInstance(createInfo, NULL, &vk.instance, NULL);
        if (res != 0 || !vk.instance) {
            gd.vulkanError = "vkCreateInstance failed";
            goto done;
        }

        snprintf(gd.vulkanApiVersion, sizeof(gd.vulkanApiVersion), "%u.%u (instance)", instanceMajor, instanceMinor);

        uint32_t count = 0;
        if (vk.vkEnumeratePhysicalDevices(vk.instance, &count, NULL) != 0 || count == 0) {
            gd.vulkanError = "no Vulkan physical devices";
            goto destroy;
        }

        if (count > GD_MAX_DEVICES)
            count = GD_MAX_DEVICES;

        VkHandle devs[GD_MAX_DEVICES] = {0};
        if (vk.vkEnumeratePhysicalDevices(vk.instance, &count, devs) != 0 || count == 0) {
            gd.vulkanError = "vkEnumeratePhysicalDevices failed";
            goto destroy;
        }

        gd.vulkanAvailable = true;
        gd.vulkanError = "";
        gd.vulkanDeviceCount = (int) count;

        for (uint32_t i = 0; i < count; i++) {
            struct gd_vulkan_device* d = &gd.devices[i];
            struct gd_vk_physical_device_properties props;
            struct gd_vk_memory_properties mem;
            memset(&props, 0, sizeof(props));
            memset(&mem, 0, sizeof(mem));

            vk.vkGetPhysicalDeviceProperties(devs[i], &props);
            d->present = true;
            strlcpy(d->deviceName, props.deviceName, sizeof(d->deviceName));
            d->vendorId = props.vendorID;
            d->deviceId = props.deviceID;
            d->apiVersion = props.apiVersion;
            d->driverVersion = props.driverVersion;
            const char* vn = gdVendorName(props.vendorID);
            snprintf(d->vendorName, sizeof(d->vendorName), "%s", vn ? vn : "unknown");
            switch (props.deviceType) {
                case 1: snprintf(d->deviceType, sizeof(d->deviceType), "integrated"); break;
                case 2: snprintf(d->deviceType, sizeof(d->deviceType), "discrete"); break;
                case 3: snprintf(d->deviceType, sizeof(d->deviceType), "virtual"); break;
                case 4: snprintf(d->deviceType, sizeof(d->deviceType), "cpu"); break;
                default: snprintf(d->deviceType, sizeof(d->deviceType), "other"); break;
            }

            vk.vkGetPhysicalDeviceMemoryProperties(devs[i], &mem);
            // Sum every heap: device-local and host-visible allocations both come from it.
            for (uint32_t h = 0; h < mem.memoryHeapCount && h < 16; h++)
                d->deviceMemoryBytes += mem.memoryHeaps[h].size;

            uint32_t extCount = 0;
            if (vk.vkEnumerateDeviceExtensionProperties(devs[i], NULL, &extCount, NULL) == 0 && extCount > 0) {
                struct gd_vk_extension_properties* exts = calloc(extCount, sizeof(*exts));
                if (exts) {
                    if (vk.vkEnumerateDeviceExtensionProperties(devs[i], NULL, &extCount, exts) == 0) {
                        size_t off = 0;
                        for (uint32_t x = 0; x < extCount && off + 2 < sizeof(d->extensions); x++) {
                            const char* interesting[] = {
                                "VK_KHR_android_surface",
                                "VK_ANDROID_external_memory_android_hardware_buffer",
                                "VK_KHR_swapchain",
                                "VK_KHR_driver_properties",
                                "VK_EXT_descriptor_indexing",
                                "VK_KHR_timeline_semaphore",
                            };
                            for (size_t n = 0; n < sizeof(interesting)/sizeof(*interesting); n++) {
                                if (!strcmp(exts[x].extensionName, interesting[n]) &&
                                    (!off || !strstr(d->extensions, exts[x].extensionName)))
                                    off += (size_t) snprintf(d->extensions + off, sizeof(d->extensions) - off,
                                                             "%s%s", off ? " " : "", exts[x].extensionName);
                            }
                        }
                        if (!off)
                            snprintf(d->extensions, sizeof(d->extensions), "(none of the tracked extensions)");
                    }
                    free(exts);
                }
            } else
                snprintf(d->extensions, sizeof(d->extensions), "(query failed)");
        }

destroy:
        if (vk.instance)
            vk.vkDestroyInstance(vk.instance, NULL);
    }

done:
    dlclose(lib);
#undef GD_SYM
}

// ---------------------------------------------------------------------------
// System info readers (live, re-readable)
// ---------------------------------------------------------------------------

static long gdReadFileInt(const char* path) {
    FILE* f = fopen(path, "r");
    if (!f) return -1;
    long val = -1;
    fscanf(f, "%ld", &val);
    fclose(f);
    return val;
}

static void gdReadMemInfo(long* totalKB, long* availKB) {
    FILE* f = fopen("/proc/meminfo", "r");
    if (!f) { *totalKB = *availKB = 0; return; }
    char line[256];
    *totalKB = *availKB = 0;
    while (fgets(line, sizeof(line), f)) {
        if (sscanf(line, "MemTotal: %ld kB", totalKB) == 1) continue;
        if (sscanf(line, "MemAvailable: %ld kB", availKB) == 1) break;
    }
    fclose(f);
}

static void gdReadCpuFreq(int* maxKHz, int* curKHz) {
    *maxKHz = (int) gdReadFileInt("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_max_freq");
    *curKHz = (int) gdReadFileInt("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq");
}

static void gdReadGpuTemp(int* milliC) {
    // Try common thermal zone paths for GPU
    const char* paths[] = {
        "/sys/class/thermal/thermal_zone0/temp",
        "/sys/class/thermal/thermal_zone1/temp",
        "/sys/class/kgsl/kgsl-3d0/temp",
        NULL
    };
    for (int i = 0; paths[i]; i++) {
        long v = gdReadFileInt(paths[i]);
        if (v > 0) { *milliC = (int) v; return; }
    }
    *milliC = -1;
}

static void gdReadGpuSysfs(char* model, size_t len) {
    const char* paths[] = {
        "/sys/class/kgsl/kgsl-3d0/gpu_model",
        "/sys/class/kgsl/kgsl-3d0/gpu_id",
        "/sys/class/misc/mali0/device/gpuinfo",
        NULL
    };
    for (int i = 0; paths[i]; i++) {
        FILE* f = fopen(paths[i], "r");
        if (f) {
            if (fgets(model, (int)len, f)) {
                // strip newline
                size_t sl = strlen(model);
                if (sl > 0 && model[sl-1] == '\n') model[sl-1] = 0;
                fclose(f);
                return;
            }
            fclose(f);
        }
    }
    model[0] = 0;
}

// ---------------------------------------------------------------------------
// Public API
// ---------------------------------------------------------------------------

void gpuDetectRun(void) {
    pthread_mutex_lock(&gd.lock);
    if (!gd.ran) {
        struct utsname un;
        gdCheckVulkan();

        if (!gd.cpuArch[0]) {
            if (uname(&un) == 0) {
                strlcpy(gd.cpuArch, un.machine, sizeof(gd.cpuArch));
                strlcpy(gd.cpuModel, un.nodename, sizeof(gd.cpuModel));
            } else
                snprintf(gd.cpuArch, sizeof(gd.cpuArch), "unknown");
            gd.cpuCores = (int) sysconf(_SC_NPROCESSORS_ONLN);
        }

        if (!gd.androidVersion[0]) {
            char value[PROP_VALUE_MAX] = {0};
            int len = __system_property_get("ro.build.version.release", value);
            strlcpy(gd.androidVersion, len > 0 ? value : "?", sizeof(gd.androidVersion));
            len = __system_property_get("ro.build.version.sdk", value);
            gd.androidSdk = len > 0 ? atoi(value) : 0;
        }

        // Extended system info
        char value[PROP_VALUE_MAX] = {0};
        if (!gd.board[0]) {
            if (__system_property_get("ro.product.board", value) > 0)
                strlcpy(gd.board, value, sizeof(gd.board));
            if (__system_property_get("ro.hardware", value) > 0)
                strlcpy(gd.hardware, value, sizeof(gd.hardware));
            if (__system_property_get("ro.product.model", value) > 0)
                strlcpy(gd.deviceModel, value, sizeof(gd.deviceModel));
            if (__system_property_get("ro.product.manufacturer", value) > 0)
                strlcpy(gd.manufacturer, value, sizeof(gd.manufacturer));
        }
        gdReadGpuSysfs(gd.gpuSysfsModel, sizeof(gd.gpuSysfsModel));

        gd.ran = true;
    }

    // Live data — always refresh (not gated by ran flag)
    gdReadMemInfo(&gd.ramTotalKB, &gd.ramAvailKB);
    gdReadCpuFreq(&gd.cpuFreqMaxKHz, &gd.cpuFreqCurKHz);
    gdReadGpuTemp(&gd.gpuTempMilliC);

    pthread_mutex_unlock(&gd.lock);
}

// Called from the renderer thread once EGL/GLES strings are known. All pointers may be NULL.
void gpudetectSetGlInfo(const char* eglVersion, const char* eglVendor, const char* eglClientApis,
                        const char* eglExtensions, const char* glRenderer, const char* glVendor,
                        const char* glVersion, const char* glslVersion, const char* glExtensions) {
    pthread_mutex_lock(&gd.lock);
#define CP(field) if (field) strlcpy(gd.field, field, sizeof(gd.field))
    CP(eglVersion); CP(eglVendor); CP(eglClientApis); CP(eglExtensions);
    CP(glRenderer); CP(glVendor); CP(glVersion); CP(glslVersion); CP(glExtensions);
#undef CP
    pthread_mutex_unlock(&gd.lock);
}

int gpuDetectGetJson(char* out, size_t outSize) {
    if (!out || outSize < 2)
        return -1;

    pthread_mutex_lock(&gd.lock);
    if (!gd.ran) {
        pthread_mutex_unlock(&gd.lock);
        return -1;
    }

    size_t off = 0;
#define P(...) off += (size_t) snprintf(out + off, outSize - off, __VA_ARGS__)
    P("{");
    if (gd.vulkanAvailable) {
        P("\"vulkan\":{\"available\":true,\"instanceVersion\":\"%s\",\"devices\":[", gd.vulkanApiVersion);
        for (int i = 0; i < gd.vulkanDeviceCount; i++) {
            struct gd_vulkan_device* d = &gd.devices[i];
            char api[64], drv[64];
            gdFormatVersion(api, sizeof(api), d->apiVersion, false);
            gdFormatVersion(drv, sizeof(drv), d->driverVersion, true);
            P("%s{\"name\":\"%s\",\"vendor\":\"%s\",\"vendorId\":%u,\"deviceId\":%u,"
              "\"type\":\"%s\",\"apiVersion\":\"%s\",\"driverVersion\":\"%s\","
              "\"memoryMB\":%llu,\"extensions\":\"%s\"}",
              i ? "," : "", d->deviceName, d->vendorName, d->vendorId, d->deviceId,
              d->deviceType, api, drv, (unsigned long long)(d->deviceMemoryBytes / (1024 * 1024)),
              d->extensions);
        }
        P("]}");
    } else
        P("\"vulkan\":{\"available\":false,\"reason\":\"%s\"}", gd.vulkanError[0] ? gd.vulkanError : "unavailable");

    P(",\"egl\":{\"version\":\"%s\",\"vendor\":\"%s\",\"clientApis\":\"%s\",\"extensions\":\"%s\"}",
      gd.eglVersion, gd.eglVendor, gd.eglClientApis, gd.eglExtensions);
    P(",\"gles\":{\"renderer\":\"%s\",\"vendor\":\"%s\",\"version\":\"%s\",\"glsl\":\"%s\",\"extensions\":\"%s\"}",
      gd.glRenderer, gd.glVendor, gd.glVersion, gd.glslVersion, gd.glExtensions);
    P(",\"cpu\":{\"arch\":\"%s\",\"cores\":%d,\"maxFreqKHz\":%d,\"curFreqKHz\":%d}",
      gd.cpuArch, gd.cpuCores, gd.cpuFreqMaxKHz, gd.cpuFreqCurKHz);
    P(",\"android\":{\"version\":\"%s\",\"sdk\":%d}", gd.androidVersion, gd.androidSdk);
    P(",\"device\":{\"board\":\"%s\",\"hardware\":\"%s\",\"model\":\"%s\",\"manufacturer\":\"%s\",\"gpuSysfs\":\"%s\"}",
      gd.board, gd.hardware, gd.deviceModel, gd.manufacturer, gd.gpuSysfsModel);
    P(",\"memory\":{\"totalKB\":%ld,\"availKB\":%ld,\"usedKB\":%ld}",
      gd.ramTotalKB, gd.ramAvailKB, gd.ramTotalKB - gd.ramAvailKB);
    P(",\"gpu\":{\"tempMilliC\":%d}}", gd.gpuTempMilliC);
#undef P

    pthread_mutex_unlock(&gd.lock);
    return (int) off;
}
