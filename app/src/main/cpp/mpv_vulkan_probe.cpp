#define VK_NO_PROTOTYPES
#define VK_USE_PLATFORM_ANDROID_KHR
#include <vulkan/vulkan.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#ifndef MPV_VULKAN_PROBE_TEST
#include <dlfcn.h>
#include <jni.h>
#endif

namespace mpv_vulkan_probe {

// Candidate flags do not validate a real Surface, swapchain, or MediaCodec buffer.
struct Result {
    uint32_t loader_version = 0;
    uint32_t device_version = 0;
    uint32_t flags = 0;
    int32_t reason = 0;
};

// Stable JNI reason codes. Zero is success (including software-only candidates).
enum Reason : int32_t {
    SUCCESS = 0, NO_LOADER = 1, LOADER_FUNCTION_MISSING = 2,
    INVALID_LOADER_VERSION = 3, LOADER_TOO_OLD = 4,
    INSTANCE_EXTENSION_MISSING = 5, INSTANCE_ENUMERATION_FAILED = 6,
    INSTANCE_CREATION_FAILED = 7, INSTANCE_FUNCTION_MISSING = 8,
    DEVICE_ENUMERATION_FAILED = 9, NO_HARDWARE_DEVICE = 10,
    AMBIGUOUS_HARDWARE_DEVICE = 11, VERSION_MISMATCH = 12,
    DEVICE_TOO_OLD = 13, REQUIRED_FEATURE_MISSING = 14,
    REQUIRED_QUEUE_MISSING = 15, DEVICE_EXTENSION_ENUMERATION_FAILED = 16,
    SWAPCHAIN_EXTENSION_MISSING = 17
};

struct LibraryDispatch {
    void* (*open)(const char*, int);
    void* (*symbol)(void*, const char*);
    int (*close)(void*);
};
#ifdef MPV_VULKAN_PROBE_TEST
constexpr int kLocalNow = 2;
#else
constexpr int kLocalNow = RTLD_LOCAL | RTLD_NOW;
#endif

namespace {
constexpr uint32_t kMaximumApi = VK_API_VERSION_1_3;
constexpr uint32_t kMinimumApi = VK_API_VERSION_1_2;
constexpr uint32_t kMaxExtensions = 512;
constexpr uint32_t kMaxDevices = 32;
constexpr uint32_t kMaxQueues = 64;
constexpr int kEnumerationAttempts = 3;

struct Library {
    const LibraryDispatch& dispatch;
    void* handle;
    ~Library() { if (handle) dispatch.close(handle); }
};
struct Instance {
    PFN_vkDestroyInstance destroy;
    VkInstance handle = VK_NULL_HANDLE;
    ~Instance() { if (handle) destroy(handle, nullptr); }
};
template <typename T, uint32_t Capacity> struct List {
    T* values = static_cast<T*>(calloc(Capacity, sizeof(T)));
    uint32_t count = 0;
    ~List() { free(values); }
};

template <typename T, uint32_t Capacity, typename Enumerate>
bool enumerate(List<T, Capacity>& list, Enumerate call) {
    if (!list.values) return false;
    for (int attempt = 0; attempt < kEnumerationAttempts; ++attempt) {
        uint32_t count = 0;
        VkResult status = call(&count, nullptr);
        if ((status != VK_SUCCESS && status != VK_INCOMPLETE) || count > Capacity)
            return false;
        if (!count && status == VK_SUCCESS) { list.count = 0; return true; }
        if (!count) continue;
        uint32_t written = count;
        status = call(&written, list.values);
        if (written > count || written > Capacity) return false;
        if (status == VK_SUCCESS) { list.count = written; return true; }
        if (status != VK_INCOMPLETE) return false;
    }
    return false;
}

bool has_extension(const List<VkExtensionProperties, kMaxExtensions>& list,
                   const char* name) {
    for (uint32_t i = 0; i < list.count; ++i) {
        if (strncmp(list.values[i].extensionName, name, VK_MAX_EXTENSION_NAME_SIZE) == 0)
            return true;
    }
    return false;
}

uint32_t core_version(uint32_t version) {
    return VK_MAKE_API_VERSION(0, VK_API_VERSION_MAJOR(version),
                              VK_API_VERSION_MINOR(version), 0);
}
bool valid_version(uint32_t version) {
    return VK_API_VERSION_VARIANT(version) == 0 && VK_API_VERSION_MAJOR(version) == 1;
}

template <typename T>
T proc(PFN_vkGetInstanceProcAddr get, VkInstance instance, const char* name) {
    return reinterpret_cast<T>(get(instance, name));
}

bool functions_exist(PFN_vkGetInstanceProcAddr get, VkInstance instance,
                     const char* const* names, size_t count) {
    for (size_t i = 0; i < count; ++i)
        if (!get(instance, names[i])) return false;
    return true;
}
}  // namespace

Result probe(const LibraryDispatch& dispatch) {
    Result result;
    Library library{dispatch, dispatch.open("libvulkan.so", kLocalNow)};
    if (!library.handle) { result.reason = NO_LOADER; return result; }
    auto get = reinterpret_cast<PFN_vkGetInstanceProcAddr>(
            dispatch.symbol(library.handle, "vkGetInstanceProcAddr"));
    if (!get) { result.reason = LOADER_FUNCTION_MISSING; return result; }
    auto version = proc<PFN_vkEnumerateInstanceVersion>(get, VK_NULL_HANDLE,
                                                       "vkEnumerateInstanceVersion");
    result.loader_version = VK_API_VERSION_1_0;
    if (version && version(&result.loader_version) != VK_SUCCESS) {
        result.reason = INVALID_LOADER_VERSION; return result;
    }
    if (!valid_version(result.loader_version)) {
        result.reason = INVALID_LOADER_VERSION; return result;
    }
    uint32_t loader_core = core_version(result.loader_version);
    if (loader_core < kMinimumApi) { result.reason = LOADER_TOO_OLD; return result; }
    // mpv has no max_api_version option, so do not claim our temporary cap binds it.
    if (loader_core > kMaximumApi) { result.reason = VERSION_MISMATCH; return result; }
    auto enumerate_extensions = proc<PFN_vkEnumerateInstanceExtensionProperties>(
            get, VK_NULL_HANDLE, "vkEnumerateInstanceExtensionProperties");
    auto create = proc<PFN_vkCreateInstance>(get, VK_NULL_HANDLE, "vkCreateInstance");
    auto destroy = reinterpret_cast<PFN_vkDestroyInstance>(
            dispatch.symbol(library.handle, "vkDestroyInstance"));
    if (!enumerate_extensions || !create || !destroy) {
        result.reason = LOADER_FUNCTION_MISSING; return result;
    }
    {
        List<VkExtensionProperties, kMaxExtensions> extensions;
        if (!enumerate(extensions, [&](uint32_t* count, VkExtensionProperties* values) {
                return enumerate_extensions(nullptr, count, values);
            })) { result.reason = INSTANCE_ENUMERATION_FAILED; return result; }
        if (!has_extension(extensions, VK_KHR_SURFACE_EXTENSION_NAME)
                || !has_extension(extensions, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME)) {
            result.reason = INSTANCE_EXTENSION_MISSING; return result;
        }
    }
    const char* extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME,
                                VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    VkApplicationInfo app{};
    app.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app.pApplicationName = "WebHTV Vulkan capability probe";
    app.apiVersion = loader_core < kMaximumApi ? loader_core : kMaximumApi;
    VkInstanceCreateInfo info{};
    info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    info.pApplicationInfo = &app;
    info.enabledExtensionCount = 2;
    info.ppEnabledExtensionNames = extensions;
    Instance instance{destroy};
    if (create(&info, nullptr, &instance.handle) != VK_SUCCESS || !instance.handle) {
        result.reason = INSTANCE_CREATION_FAILED; return result;
    }
    const char* required_functions[] = {
        "vkCreateAndroidSurfaceKHR", "vkDestroySurfaceKHR",
        "vkGetPhysicalDeviceSurfaceSupportKHR", "vkGetPhysicalDeviceSurfaceCapabilitiesKHR",
        "vkGetPhysicalDeviceSurfaceFormatsKHR", "vkGetPhysicalDeviceSurfacePresentModesKHR",
        "vkCreateDevice", "vkGetDeviceProcAddr", "vkCreateSwapchainKHR",
        "vkDestroySwapchainKHR", "vkGetSwapchainImagesKHR", "vkAcquireNextImageKHR",
        "vkQueuePresentKHR"
    };
    auto enumerate_devices = proc<PFN_vkEnumeratePhysicalDevices>(get, instance.handle,
                                                               "vkEnumeratePhysicalDevices");
    auto properties = proc<PFN_vkGetPhysicalDeviceProperties>(get, instance.handle,
                                                             "vkGetPhysicalDeviceProperties");
    auto features = proc<PFN_vkGetPhysicalDeviceFeatures2>(get, instance.handle,
                                                         "vkGetPhysicalDeviceFeatures2");
    auto queues = proc<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(get, instance.handle,
                                                    "vkGetPhysicalDeviceQueueFamilyProperties");
    auto device_extensions = proc<PFN_vkEnumerateDeviceExtensionProperties>(get, instance.handle,
                                                            "vkEnumerateDeviceExtensionProperties");
    if (!enumerate_devices || !properties || !features || !queues || !device_extensions
            || !functions_exist(get, instance.handle, required_functions,
                         sizeof(required_functions) / sizeof(required_functions[0]))) {
        result.reason = INSTANCE_FUNCTION_MISSING; return result;
    }
    List<VkPhysicalDevice, kMaxDevices> devices;
    if (!enumerate(devices, [&](uint32_t* count, VkPhysicalDevice* values) {
            return enumerate_devices(instance.handle, count, values);
        })) { result.reason = DEVICE_ENUMERATION_FAILED; return result; }
    VkPhysicalDevice chosen = VK_NULL_HANDLE;
    VkPhysicalDeviceProperties chosen_properties{};
    for (uint32_t i = 0; i < devices.count; ++i) {
        if (!devices.values[i]) { result.reason = DEVICE_ENUMERATION_FAILED; return result; }
        VkPhysicalDeviceProperties current{};
        properties(devices.values[i], &current);
        if (current.deviceType != VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU
                && current.deviceType != VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU) continue;
        if (chosen) { result.reason = AMBIGUOUS_HARDWARE_DEVICE; return result; }
        chosen = devices.values[i];
        chosen_properties = current;
    }
    if (!chosen) { result.reason = NO_HARDWARE_DEVICE; return result; }
    result.device_version = chosen_properties.apiVersion;
    uint32_t device_core = core_version(result.device_version);
    if (!valid_version(result.device_version) || device_core != loader_core
            || device_core > kMaximumApi) {
        result.reason = VERSION_MISMATCH; return result;
    }
    if (device_core < kMinimumApi) { result.reason = DEVICE_TOO_OLD; return result; }
    VkPhysicalDeviceSamplerYcbcrConversionFeatures ycbcr{};
    ycbcr.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SAMPLER_YCBCR_CONVERSION_FEATURES;
    VkPhysicalDeviceVulkan12Features features12{};
    features12.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES;
    features12.pNext = &ycbcr;
    VkPhysicalDeviceFeatures2 features2{};
    features2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
    features2.pNext = &features12;
    features(chosen, &features2);
    if (!features12.hostQueryReset || !features12.timelineSemaphore) {
        result.reason = REQUIRED_FEATURE_MISSING; return result;
    }
    uint32_t queue_count = 0;
    queues(chosen, &queue_count, nullptr);
    if (!queue_count || queue_count > kMaxQueues) {
        result.reason = REQUIRED_QUEUE_MISSING; return result;
    }
    VkQueueFamilyProperties queue_properties[kMaxQueues]{};
    uint32_t written = queue_count;
    queues(chosen, &written, queue_properties);
    if (written != queue_count) { result.reason = REQUIRED_QUEUE_MISSING; return result; }
    VkQueueFlags available_queues = 0;
    for (uint32_t i = 0; i < written; ++i)
        if (queue_properties[i].queueCount) available_queues |= queue_properties[i].queueFlags;
    if ((available_queues & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT))
            != (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT)) {
        result.reason = REQUIRED_QUEUE_MISSING; return result;
    }
    List<VkExtensionProperties, kMaxExtensions> supported_extensions;
    if (!enumerate(supported_extensions, [&](uint32_t* count, VkExtensionProperties* values) {
            return device_extensions(chosen, nullptr, count, values);
        })) { result.reason = DEVICE_EXTENSION_ENUMERATION_FAILED; return result; }
    if (!has_extension(supported_extensions, VK_KHR_SWAPCHAIN_EXTENSION_NAME)) {
        result.reason = SWAPCHAIN_EXTENSION_MISSING; return result;
    }
    result.flags = 1;
    const char* import_functions[] = {
        "vkGetAndroidHardwareBufferPropertiesANDROID", "vkGetMemoryAndroidHardwareBufferANDROID",
        "vkCreateSamplerYcbcrConversion", "vkDestroySamplerYcbcrConversion",
        "vkGetPhysicalDeviceImageFormatProperties2", "vkGetImageMemoryRequirements2",
        "vkBindImageMemory2", "vkAllocateMemory", "vkFreeMemory", "vkCreateImage", "vkDestroyImage"
    };
    if (ycbcr.samplerYcbcrConversion
            && has_extension(supported_extensions,
                    VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME)
            && has_extension(supported_extensions, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME)
            && functions_exist(get, instance.handle, import_functions,
                               sizeof(import_functions) / sizeof(import_functions[0]))) {
        result.flags |= 2;
    }
    return result;
}
}  // namespace mpv_vulkan_probe

#ifndef MPV_VULKAN_PROBE_TEST
extern "C" JNIEXPORT jintArray JNICALL
Java_is_xyz_mpv_VulkanCapabilities_probeNative(JNIEnv* env, jclass) {
    const mpv_vulkan_probe::LibraryDispatch dispatch{dlopen, dlsym, dlclose};
    const auto result = mpv_vulkan_probe::probe(dispatch);
    const jint values[4] = {static_cast<jint>(result.loader_version),
                           static_cast<jint>(result.device_version),
                           static_cast<jint>(result.flags), static_cast<jint>(result.reason)};
    jintArray output = env->NewIntArray(4);
    if (output) env->SetIntArrayRegion(output, 0, 4, values);
    return output;
}
#endif
