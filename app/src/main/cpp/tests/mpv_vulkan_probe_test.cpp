#define MPV_VULKAN_PROBE_TEST 1
#ifndef MPV_VULKAN_PROBE_SOURCE
#define MPV_VULKAN_PROBE_SOURCE "../mpv_vulkan_probe.cpp"
#endif
#include MPV_VULKAN_PROBE_SOURCE
#include <stdio.h>
#include <string.h>

using mpv_vulkan_probe::LibraryDispatch;
using mpv_vulkan_probe::Result;

namespace {
constexpr uint32_t V10 = 0x00400000;
constexpr uint32_t V11 = 0x00401000;
constexpr uint32_t V12 = 0x00402000;
constexpr uint32_t V13 = 0x00403000;
struct Device {
    uint32_t version = V12;
    VkPhysicalDeviceType type = VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU;
    bool host_reset = true;
    bool timeline = true;
    bool ycbcr = true;
    bool swapchain = true;
    bool ahb = true;
    bool foreign = true;
    VkQueueFlags queues = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT;
};
struct Driver {
    uint32_t loader = V12;
    Device devices[3];
    uint32_t device_count = 1;
    bool library = true;
    bool surface = true;
    bool android_surface = true;
    bool instance_version_function = true;
    bool oversized_extensions = false;
    bool oversized_devices = false;
    bool oversized_queues = false;
    bool incomplete_once = false;
    bool incomplete_forever = false;
    bool device_incomplete_forever = false;
    bool oversized_device_extensions = false;
    bool null_device = false;
    bool fail_create = false;
    bool fail_version = false;
    bool fail_device_enumeration = false;
    bool fail_device_extensions = false;
    const char* missing_function = nullptr;
    int open_count = 0;
    int close_count = 0;
    int live_instances = 0;
    int destroy_count = 0;
    int list_calls = 0;
    int device_list_calls = 0;
    uint32_t requested_version = 0;
    bool correct_extensions = false;
    bool correct_load_flags = false;
};
Driver driver;
int failures = 0;
int cases = 0;

VkInstance instance() { return reinterpret_cast<VkInstance>(uintptr_t(7)); }
VkPhysicalDevice device_handle(uint32_t index) {
    return reinterpret_cast<VkPhysicalDevice>(uintptr_t(index + 1));
}
Device& device(VkPhysicalDevice value) {
    return driver.devices[reinterpret_cast<uintptr_t>(value) - 1];
}
void check(bool ok, const char* test, const char* detail) {
    if (!ok) { ++failures; fprintf(stderr, "FAIL %s: %s\n", test, detail); }
}
void reset() { driver = Driver{}; }
void write_extension(VkExtensionProperties& value, const char* name) {
    memset(&value, 0, sizeof(value));
    memcpy(value.extensionName, name, strlen(name) + 1);
    value.specVersion = 1;
}
VKAPI_ATTR VkResult VKAPI_CALL enumerate_version(uint32_t* value) {
    *value = driver.loader;
    return driver.fail_version ? VK_ERROR_INITIALIZATION_FAILED : VK_SUCCESS;
}
VKAPI_ATTR VkResult VKAPI_CALL enumerate_instance_extensions(
        const char*, uint32_t* count, VkExtensionProperties* output) {
    if (driver.oversized_extensions) { *count = 0xffffffffu; return VK_SUCCESS; }
    uint32_t needed = uint32_t(driver.surface) + uint32_t(driver.android_surface);
    if (!output) { *count = needed; return VK_SUCCESS; }
    uint32_t written = 0;
    if (driver.surface && written < *count)
        write_extension(output[written++], VK_KHR_SURFACE_EXTENSION_NAME);
    if (driver.android_surface && written < *count)
        write_extension(output[written++], VK_KHR_ANDROID_SURFACE_EXTENSION_NAME);
    *count = written;
    ++driver.list_calls;
    if (driver.incomplete_forever || (driver.incomplete_once && driver.list_calls == 1))
        return VK_INCOMPLETE;
    return written < needed ? VK_INCOMPLETE : VK_SUCCESS;
}
VKAPI_ATTR VkResult VKAPI_CALL create_instance(const VkInstanceCreateInfo* info,
        const VkAllocationCallbacks*, VkInstance* output) {
    driver.requested_version = info->pApplicationInfo->apiVersion;
    bool surface = false, android = false;
    for (uint32_t i = 0; i < info->enabledExtensionCount; ++i) {
        surface |= strcmp(info->ppEnabledExtensionNames[i], VK_KHR_SURFACE_EXTENSION_NAME) == 0;
        android |= strcmp(info->ppEnabledExtensionNames[i], VK_KHR_ANDROID_SURFACE_EXTENSION_NAME) == 0;
    }
    driver.correct_extensions = surface && android;
    if (driver.fail_create) return VK_ERROR_INITIALIZATION_FAILED;
    ++driver.live_instances;
    *output = instance();
    return VK_SUCCESS;
}
VKAPI_ATTR void VKAPI_CALL destroy_instance(VkInstance value,
        const VkAllocationCallbacks*) {
    if (value == instance()) { --driver.live_instances; ++driver.destroy_count; }
}
VKAPI_ATTR VkResult VKAPI_CALL enumerate_devices(VkInstance, uint32_t* count,
        VkPhysicalDevice* output) {
    if (driver.fail_device_enumeration) return VK_ERROR_INITIALIZATION_FAILED;
    if (driver.oversized_devices) { *count = 0xffffffffu; return VK_SUCCESS; }
    if (!output) { *count = driver.device_count; return VK_SUCCESS; }
    uint32_t written = *count < driver.device_count ? *count : driver.device_count;
    for (uint32_t i = 0; i < written; ++i)
        output[i] = driver.null_device ? VK_NULL_HANDLE : device_handle(i);
    *count = written;
    ++driver.device_list_calls;
    if (driver.device_incomplete_forever || (driver.incomplete_once && driver.device_list_calls == 1))
        return VK_INCOMPLETE;
    return VK_SUCCESS;
}
VKAPI_ATTR void VKAPI_CALL physical_properties(VkPhysicalDevice handle,
        VkPhysicalDeviceProperties* output) {
    memset(output, 0, sizeof(*output));
    output->apiVersion = device(handle).version;
    output->deviceType = device(handle).type;
}
VKAPI_ATTR void VKAPI_CALL physical_features(VkPhysicalDevice handle,
        VkPhysicalDeviceFeatures2* output) {
    Device& selected = device(handle);
    VkBaseOutStructure* node = static_cast<VkBaseOutStructure*>(output->pNext);
    while (node) {
        if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES) {
            auto* features = reinterpret_cast<VkPhysicalDeviceVulkan12Features*>(node);
            features->hostQueryReset = selected.host_reset;
            features->timelineSemaphore = selected.timeline;
        }
        if (node->sType == VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SAMPLER_YCBCR_CONVERSION_FEATURES)
            reinterpret_cast<VkPhysicalDeviceSamplerYcbcrConversionFeatures*>(node)
                    ->samplerYcbcrConversion = selected.ycbcr;
        node = node->pNext;
    }
}
VKAPI_ATTR void VKAPI_CALL queue_properties(VkPhysicalDevice handle, uint32_t* count,
        VkQueueFamilyProperties* output) {
    if (driver.oversized_queues) { *count = 0xffffffffu; return; }
    if (!output) { *count = 1; return; }
    if (*count) { memset(output, 0, sizeof(*output)); output->queueFlags = device(handle).queues; output->queueCount = 1; }
    *count = 1;
}
VKAPI_ATTR VkResult VKAPI_CALL enumerate_device_extensions(VkPhysicalDevice handle,
        const char*, uint32_t* count, VkExtensionProperties* output) {
    if (driver.fail_device_extensions) return VK_ERROR_INITIALIZATION_FAILED;
    if (driver.oversized_device_extensions) { *count = 0xffffffffu; return VK_SUCCESS; }
    Device& selected = device(handle);
    const char* names[3];
    uint32_t needed = 0;
    if (selected.swapchain) names[needed++] = VK_KHR_SWAPCHAIN_EXTENSION_NAME;
    if (selected.ahb) names[needed++] = VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME;
    if (selected.foreign) names[needed++] = VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME;
    if (!output) { *count = needed; return VK_SUCCESS; }
    uint32_t written = *count < needed ? *count : needed;
    for (uint32_t i = 0; i < written; ++i) write_extension(output[i], names[i]);
    *count = written;
    return written < needed ? VK_INCOMPLETE : VK_SUCCESS;
}
VKAPI_ATTR void VKAPI_CALL extension_function() {}
VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL get_proc(VkInstance, const char* name) {
    if (driver.missing_function && strcmp(driver.missing_function, name) == 0) return nullptr;
#define MAP(symbol, function) if (strcmp(name, symbol) == 0) return reinterpret_cast<PFN_vkVoidFunction>(function)
    MAP("vkEnumerateInstanceVersion", driver.instance_version_function ? enumerate_version : nullptr);
    MAP("vkEnumerateInstanceExtensionProperties", enumerate_instance_extensions);
    MAP("vkCreateInstance", create_instance);
    MAP("vkDestroyInstance", destroy_instance);
    MAP("vkEnumeratePhysicalDevices", enumerate_devices);
    MAP("vkGetPhysicalDeviceProperties", physical_properties);
    MAP("vkGetPhysicalDeviceFeatures2", physical_features);
    MAP("vkGetPhysicalDeviceQueueFamilyProperties", queue_properties);
    MAP("vkEnumerateDeviceExtensionProperties", enumerate_device_extensions);
#undef MAP
    return extension_function;
}
void* open_library(const char* name, int flags) {
    ++driver.open_count;
    driver.correct_load_flags = strcmp(name, "libvulkan.so") == 0
            && flags == mpv_vulkan_probe::kLocalNow;
    return driver.library ? reinterpret_cast<void*>(uintptr_t(9)) : nullptr;
}
void* symbol(void*, const char* name) {
    if (driver.missing_function && strcmp(driver.missing_function, name) == 0) return nullptr;
    if (strcmp(name, "vkGetInstanceProcAddr") == 0) return reinterpret_cast<void*>(get_proc);
    return reinterpret_cast<void*>(get_proc(VK_NULL_HANDLE, name));
}
int close_library(void*) { ++driver.close_count; return 0; }
Result run(const char* name, uint32_t loader, uint32_t physical, uint32_t flags, int reason) {
    ++cases;
    Result result = mpv_vulkan_probe::probe(LibraryDispatch{open_library, symbol, close_library});
    check(result.loader_version == loader, name, "wrong raw loader version");
    check(result.device_version == physical, name, "wrong same-device raw version");
    check(result.flags == flags, name, "wrong candidate flags");
    if (reason >= 0) check(result.reason == reason, name, "wrong stable reason");
    else check(result.reason > 0, name, "failure did not fail closed");
    check(driver.live_instances == 0, name, "instance leaked");
    check(driver.close_count == int(driver.library), name, "library leaked or closed unopened handle");
    check(driver.correct_load_flags, name, "loader not RTLD_LOCAL|RTLD_NOW");
    return result;
}
}

int main() {
    reset(); run("ordinary 1.2 and import", V12, V12, 3, 0);
    check(driver.requested_version == V12 && driver.correct_extensions,
            "instance contract", "wrong version or surface extensions");
    check(driver.destroy_count == 1, "success cleanup", "instance not destroyed exactly once");
    reset(); driver.loader = V13; driver.devices[0].version = V13;
    run("1.3 raw report", V13, V13, 3, 0);
    reset(); driver.loader = V13 | 100; driver.devices[0].version = V13 | 300;
    run("patch difference allowed", V13 | 100, V13 | 300, 3, 0);
    check(driver.requested_version == V13, "instance API patch", "requested unnormalized patch");
    reset(); driver.loader = 0x00404000;
    run("loader above platform refused", 0x00404000, 0, 0, 12);
    reset(); driver.devices[0].version = 0x20402000;
    run("physical variant refused", V12, 0x20402000, 0, 12);
    reset(); driver.devices[0].ycbcr = false; run("missing YCbCr keeps software", V12, V12, 1, 0);
    reset(); driver.devices[0].ahb = false; run("missing AHB keeps software", V12, V12, 1, 0);
    reset(); driver.devices[0].foreign = false; run("missing foreign keeps software", V12, V12, 1, 0);
    reset(); driver.missing_function = "vkGetAndroidHardwareBufferPropertiesANDROID";
    run("missing AHB function keeps software", V12, V12, 1, 0);
    reset(); driver.missing_function = "vkCreateSamplerYcbcrConversion";
    run("missing conversion function keeps software", V12, V12, 1, 0);
    reset(); driver.library = false; run("missing loader", 0, 0, 0, 1);
    reset(); driver.missing_function = "vkGetInstanceProcAddr";
    run("missing proc address", 0, 0, 0, 2);
    reset(); driver.instance_version_function = false; run("1.0 loader compatibility", V10, 0, 0, 4);
    check(driver.live_instances == 0 && driver.destroy_count == 0, "old loader", "created unsupported instance");
    reset(); driver.loader = V11; run("1.1 loader refused", V11, 0, 0, 4);
    reset(); driver.loader = 0; run("zero loader version", 0, 0, 0, 3);
    reset(); driver.loader = 0x20403000; run("variant loader rejected", 0x20403000, 0, 0, 3);
    reset(); driver.fail_version = true; run("loader query error", V12, 0, 0, 3);
    reset(); driver.surface = false; run("surface extension missing", V12, 0, 0, 5);
    reset(); driver.android_surface = false; run("Android surface missing", V12, 0, 0, 5);
    reset(); driver.oversized_extensions = true; run("extension count bounded", V12, 0, 0, 6);
    reset(); driver.incomplete_forever = true; run("extension retries bounded", V12, 0, 0, 6);
    check(driver.list_calls <= 3, "bounded retries", "too many incomplete retries");
    reset(); driver.incomplete_once = true; run("incomplete retry recovers", V12, V12, 3, 0);
    reset(); driver.fail_create = true; run("instance creation rejected", V12, 0, 0, 7);
    reset(); driver.missing_function = "vkDestroyInstance";
    run("missing cleanup function preflight", V12, 0, 0, 2);
    check(driver.destroy_count == 0, "cleanup preflight", "created uncleanable instance");
    reset(); driver.missing_function = "vkGetPhysicalDeviceFeatures2";
    run("features function missing", V12, 0, 0, 8);
    reset(); driver.missing_function = "vkCreateAndroidSurfaceKHR";
    run("WSI function missing", V12, 0, 0, 8);
    reset(); driver.fail_device_enumeration = true; run("physical enumeration failed", V12, 0, 0, 9);
    reset(); driver.oversized_devices = true; run("device count bounded", V12, 0, 0, 9);
    reset(); driver.device_incomplete_forever = true;
    run("device incomplete retries bounded", V12, 0, 0, 9);
    check(driver.device_list_calls == 3, "physical retries", "device retries unbounded or incomplete accepted");
    reset(); driver.device_count = 0; run("no device", V12, 0, 0, 10);
    reset(); driver.devices[0].type = VK_PHYSICAL_DEVICE_TYPE_CPU;
    run("software device refused", V12, 0, 0, 10);
    reset(); driver.null_device = true; run("null physical handle refused", V12, 0, 0, 9);
    reset(); driver.device_count = 2; run("ambiguous GPU refused", V12, 0, 0, 11);
    reset(); driver.device_count = 2; driver.devices[0].host_reset = false; driver.devices[1].timeline = false;
    run("no cross-GPU capability union", V12, 0, 0, 11);
    reset(); driver.device_count = 2; driver.devices[1].type = VK_PHYSICAL_DEVICE_TYPE_CPU;
    run("ignore CPU alongside one GPU", V12, V12, 3, 0);
    reset(); driver.loader = V13;
    run("loader above device refused", V13, V12, 0, 12);
    reset(); driver.devices[0].version = V13;
    run("device above loader refused", V12, V13, 0, 12);
    reset(); driver.loader = V13; driver.devices[0].version = 0x00404000;
    run("device above platform refused", V13, 0x00404000, 0, 12);
    reset(); driver.devices[0].version = V11;
    run("physical 1.1 refused", V12, V11, 0, 12);
    reset(); driver.devices[0].version = 0;
    run("invalid physical version", V12, 0, 0, 12);
    reset(); driver.devices[0].host_reset = false;
    run("hostQueryReset mandatory", V12, V12, 0, 14);
    reset(); driver.devices[0].timeline = false;
    run("timelineSemaphore mandatory", V12, V12, 0, 14);
    reset(); driver.devices[0].queues = VK_QUEUE_GRAPHICS_BIT;
    run("compute queue mandatory", V12, V12, 0, 15);
    reset(); driver.devices[0].queues = VK_QUEUE_COMPUTE_BIT;
    run("graphics queue mandatory", V12, V12, 0, 15);
    reset(); driver.oversized_queues = true;
    run("queue count bounded", V12, V12, 0, 15);
    reset(); driver.fail_device_extensions = true;
    run("device extension error", V12, V12, 0, 16);
    reset(); driver.oversized_device_extensions = true;
    run("device extension count bounded", V12, V12, 0, 16);
    reset(); driver.devices[0].swapchain = false;
    run("swapchain extension mandatory", V12, V12, 0, 17);
    reset(); driver.missing_function = "vkCreateSwapchainKHR";
    run("swapchain function mandatory", V12, 0, 0, 8);
    if (failures) { fprintf(stderr, "%d failures in %d cases\n", failures, cases); return 1; }
    printf("PASS %d Vulkan probe behavioral cases\n", cases);
    return 0;
}
