// libsbramod.so — native side of the SBRA mobile mod (IL2CPP port of the PC mod).
//
// Loaded by the Java overlay (ModMenu) via System.loadLibrary("sbramod").
// Talks to the game's IL2CPP runtime with the public il2cpp_* API:
//   - finds GameManager / SessionManager instances like the PC mod does,
//   - reports UI state (main menu / pause / in-game / dead / endings),
//   - instant restart: timeScale = 1, marker on SessionManager, then a
//     synchronous SceneManager.LoadScene("Level_A"); once the fresh scene's
//     GameManager shows the menu, PressToStart() is fired (normal intro).
//   - Application.targetFrameRate for the FPS unlock toggle.
// Everything is defensive: any failure just disables the feature, never crashes.

#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <thread>
#include <chrono>
#include <mutex>
#include <cstring>
#include <cstdint>
#include <vector>
#include <string>
#include <array>
#include <map>
#include <unordered_set>
#include <deque>
#include <algorithm>
#include <cctype>
#include <cstdlib>
#include <csignal>
#include <csetjmp>
#include <atomic>

#define LOG_TAG "SBRAMod"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

using Il2CppObject = void;
using Il2CppClass = void;
using Il2CppType = void;
using Il2CppMethodInfo = void;
using Il2CppFieldInfo = void;
using Il2CppImage = void;
using Il2CppAssembly = void;
using Il2CppDomain = void;
using Il2CppString = void;

// ---- il2cpp API function pointers ----
typedef Il2CppDomain* (*il2cpp_domain_get_t)();
typedef const Il2CppAssembly** (*il2cpp_domain_get_assemblies_t)(Il2CppDomain*, size_t*);
typedef const Il2CppImage* (*il2cpp_assembly_get_image_t)(const Il2CppAssembly*);
typedef const char* (*il2cpp_image_get_name_t)(const Il2CppImage*);
typedef Il2CppClass* (*il2cpp_class_from_name_t)(const Il2CppImage*, const char*, const char*);
typedef const Il2CppMethodInfo* (*il2cpp_class_get_method_from_name_t)(Il2CppClass*, const char*, int);
typedef Il2CppFieldInfo* (*il2cpp_class_get_field_from_name_t)(Il2CppClass*, const char*);
typedef void (*il2cpp_field_get_value_t)(void*, Il2CppFieldInfo*, void*);
typedef void (*il2cpp_field_set_value_t)(void*, Il2CppFieldInfo*, void*);
typedef Il2CppObject* (*il2cpp_runtime_invoke_t)(const Il2CppMethodInfo*, void*, void**, void**);
typedef Il2CppString* (*il2cpp_string_new_t)(const char*);
typedef uint32_t (*il2cpp_string_length_t)(const Il2CppString*);
typedef const uint16_t* (*il2cpp_string_chars_t)(const Il2CppString*);
typedef Il2CppClass* (*il2cpp_object_get_class_t)(Il2CppObject*);
typedef const Il2CppType* (*il2cpp_class_get_type_t)(Il2CppClass*);
typedef Il2CppObject* (*il2cpp_type_get_object_t)(const Il2CppType*);
typedef void* (*il2cpp_thread_attach_t)(Il2CppDomain*);
typedef void* (*il2cpp_object_unbox_t)(Il2CppObject*);
typedef uint32_t (*il2cpp_array_length_t)(void*);
typedef const char* (*il2cpp_class_get_name_t)(Il2CppClass*);
typedef const char* (*il2cpp_class_get_namespace_t)(Il2CppClass*);

static il2cpp_domain_get_t g_domain_get = nullptr;
static il2cpp_domain_get_assemblies_t g_get_assemblies = nullptr;
static il2cpp_assembly_get_image_t g_assembly_get_image = nullptr;
static il2cpp_image_get_name_t g_image_get_name = nullptr;
static il2cpp_class_from_name_t g_class_from_name = nullptr;
static il2cpp_class_get_method_from_name_t g_get_method = nullptr;
static il2cpp_class_get_field_from_name_t g_get_field = nullptr;
static il2cpp_field_get_value_t g_field_get = nullptr;
static il2cpp_field_set_value_t g_field_set = nullptr;
static il2cpp_runtime_invoke_t g_invoke = nullptr;
static il2cpp_string_new_t g_string_new = nullptr;
static il2cpp_string_length_t g_string_length = nullptr;
static il2cpp_string_chars_t g_string_chars = nullptr;
static il2cpp_object_get_class_t g_object_get_class = nullptr;
static il2cpp_class_get_type_t g_class_get_type = nullptr;
static il2cpp_type_get_object_t g_type_get_object = nullptr;
static il2cpp_thread_attach_t g_thread_attach = nullptr;
static il2cpp_object_unbox_t g_object_unbox = nullptr;
static il2cpp_array_length_t g_array_length = nullptr;
static il2cpp_class_get_name_t g_class_get_name = nullptr;
static il2cpp_class_get_namespace_t g_class_get_namespace = nullptr;

static JavaVM* g_vm = nullptr;
static bool g_symbolsOk = false;
static bool g_ready = false;
static std::mutex g_mutex;
static std::chrono::steady_clock::time_point g_lastResolveAttempt;
static bool g_lastResolveAttemptSet = false;
static std::chrono::steady_clock::time_point g_readySince;
static bool g_readySinceSet = false;
static std::chrono::steady_clock::time_point g_firstResolveAttempt;
static bool g_firstResolveAttemptSet = false;
static void* g_il2cppHandle = nullptr;

// ---- cached game classes / methods / fields ----
static Il2CppClass* g_gmClass = nullptr;      // LinkedSquad.PlayerControls.GameManager
static Il2CppClass* g_smClass = nullptr;      // SessionManager
static Il2CppClass* g_objectClass = nullptr;  // UnityEngine.Object
static Il2CppClass* g_timeClass = nullptr;    // UnityEngine.Time
static Il2CppClass* g_sceneMgrClass = nullptr;// UnityEngine.SceneManagement.SceneManager
static Il2CppClass* g_appClass = nullptr;     // UnityEngine.Application

static const Il2CppMethodInfo* g_mFindObject = nullptr;   // Object.FindObjectOfType(Type)
static const Il2CppMethodInfo* g_mGetInstanceId = nullptr;// Object.GetInstanceID()
static const Il2CppMethodInfo* g_mPressToStart = nullptr; // GameManager.PressToStart()
static const Il2CppMethodInfo* g_mSetTimeScale = nullptr; // Time.set_timeScale(float)
static const Il2CppMethodInfo* g_mLoadScene = nullptr;    // SceneManager.LoadScene(string)
static const Il2CppMethodInfo* g_mSetFrameRate = nullptr; // Application.set_targetFrameRate(int)

static Il2CppFieldInfo* g_fMenuMain = nullptr;
static Il2CppFieldInfo* g_fMenuPause = nullptr;
static Il2CppFieldInfo* g_fPanelEndings = nullptr;
static Il2CppFieldInfo* g_fCanvasGame = nullptr;
static Il2CppFieldInfo* g_fIsGameStarted = nullptr;
static Il2CppFieldInfo* g_fIsDead = nullptr;
static Il2CppFieldInfo* g_fCurrentRestartLevel = nullptr;

// ---- extra classes/methods/fields (presets, bob, ads, restart flags) ----
static Il2CppClass* g_transformClass = nullptr;
static Il2CppClass* g_gameObjectClass = nullptr;
static Il2CppClass* g_componentClass = nullptr;
static Il2CppClass* g_sceneClass = nullptr;
static Il2CppClass* g_audioListenerClass = nullptr;
static Il2CppClass* g_randomSpawnClass = nullptr;
static Il2CppClass* g_localSpawnClass = nullptr;
static Il2CppClass* g_variationSpawnClass = nullptr;
static Il2CppClass* g_hintManagerClass = nullptr;
static Il2CppClass* g_headBobClass = nullptr;
static Il2CppClass* g_adsManagerClass = nullptr;
static Il2CppClass* g_adsCustomClass = nullptr;
static Il2CppClass* g_interstitialOldClass = nullptr;
static Il2CppClass* g_bannerOldClass = nullptr;

static const Il2CppMethodInfo* g_mFindObjectsOfType = nullptr;
static const Il2CppMethodInfo* g_mGetTransform = nullptr;
static const Il2CppMethodInfo* g_mGetGameObject = nullptr;
static const Il2CppMethodInfo* g_mGetComponents = nullptr;
static const Il2CppMethodInfo* g_mGetParent = nullptr;
static const Il2CppMethodInfo* g_mGetSiblingIndex = nullptr;
static const Il2CppMethodInfo* g_mGetUnityName = nullptr;
static const Il2CppMethodInfo* g_mSetActive = nullptr;
static const Il2CppMethodInfo* g_mGetActiveHierarchy = nullptr;
static const Il2CppMethodInfo* g_mGetScene = nullptr;
static const Il2CppMethodInfo* g_mSceneGetName = nullptr;
static const Il2CppMethodInfo* g_mSetAudioPause = nullptr;
static const Il2CppMethodInfo* g_mStopAd = nullptr;
static const Il2CppMethodInfo* g_mHideBannerAds = nullptr;
static const Il2CppMethodInfo* g_mHideBannerOld = nullptr;

static Il2CppFieldInfo* g_fVariationsSpawn = nullptr;
static Il2CppFieldInfo* g_fRandomHintManager = nullptr;
static Il2CppFieldInfo* g_fLocalItems = nullptr;
static Il2CppFieldInfo* g_fVariation = nullptr;
static Il2CppFieldInfo* g_fCurrentVariation = nullptr;
static Il2CppFieldInfo* g_fBobHeight = nullptr;
static Il2CppFieldInfo* g_fBobSide = nullptr;
static Il2CppFieldInfo* g_fBobSway = nullptr;
static Il2CppFieldInfo* g_fAdsInterval = nullptr;
static Il2CppFieldInfo* g_fAdsInstance = nullptr;
static Il2CppFieldInfo* g_fOldInterstitialInterval = nullptr;
static Il2CppFieldInfo* g_fNeedSkipMenu = nullptr;
static Il2CppFieldInfo* g_fNeedWakeUp = nullptr;
static Il2CppFieldInfo* g_fSmInstance = nullptr;

// UI state bits (must match ModMenu.java)
static const int BIT_MENU_MAIN = 1;
static const int BIT_PAUSE = 2;
static const int BIT_STARTED = 4;
static const int BIT_DEAD = 8;
static const int BIT_ENDINGS = 16;
static const int BIT_CANVAS = 32;

template <typename T>
static bool loadSym(void* handle, T& out, const char* name) {
    out = reinterpret_cast<T>(dlsym(handle, name));
    if (!out) LOGW("missing symbol %s", name);
    return out != nullptr;
}

static bool resolveSymbols(void* handle) {
    bool ok = true;
    ok &= loadSym(handle, g_domain_get, "il2cpp_domain_get");
    ok &= loadSym(handle, g_get_assemblies, "il2cpp_domain_get_assemblies");
    ok &= loadSym(handle, g_assembly_get_image, "il2cpp_assembly_get_image");
    ok &= loadSym(handle, g_image_get_name, "il2cpp_image_get_name");
    ok &= loadSym(handle, g_class_from_name, "il2cpp_class_from_name");
    ok &= loadSym(handle, g_get_method, "il2cpp_class_get_method_from_name");
    ok &= loadSym(handle, g_get_field, "il2cpp_class_get_field_from_name");
    ok &= loadSym(handle, g_field_get, "il2cpp_field_get_value");
    ok &= loadSym(handle, g_field_set, "il2cpp_field_set_value");
    ok &= loadSym(handle, g_invoke, "il2cpp_runtime_invoke");
    ok &= loadSym(handle, g_string_new, "il2cpp_string_new");
    ok &= loadSym(handle, g_string_length, "il2cpp_string_length");
    ok &= loadSym(handle, g_string_chars, "il2cpp_string_chars");
    ok &= loadSym(handle, g_object_get_class, "il2cpp_object_get_class");
    ok &= loadSym(handle, g_class_get_type, "il2cpp_class_get_type");
    ok &= loadSym(handle, g_type_get_object, "il2cpp_type_get_object");
    ok &= loadSym(handle, g_thread_attach, "il2cpp_thread_attach");
    // optional
    loadSym(handle, g_object_unbox, "il2cpp_object_unbox");
    loadSym(handle, g_array_length, "il2cpp_array_length");
    loadSym(handle, g_class_get_name, "il2cpp_class_get_name");
    loadSym(handle, g_class_get_namespace, "il2cpp_class_get_namespace");
    g_symbolsOk = ok;
    return ok;
}

static bool ensureThreadAttached() {
    if (!g_symbolsOk) return false;
    Il2CppDomain* domain = g_domain_get();
    if (!domain) return false;
    static thread_local void* tlsThread = nullptr;
    if (!tlsThread) tlsThread = g_thread_attach(domain);
    return tlsThread != nullptr;
}

static std::vector<const Il2CppImage*> allImages() {
    std::vector<const Il2CppImage*> images;
    if (!g_symbolsOk) return images;
    Il2CppDomain* domain = g_domain_get();
    if (!domain) return images;
    size_t count = 0;
    const Il2CppAssembly** assemblies = g_get_assemblies(domain, &count);
    if (!assemblies) return images;
    for (size_t i = 0; i < count; i++) {
        const Il2CppImage* img = g_assembly_get_image(assemblies[i]);
        if (img) images.push_back(img);
    }
    return images;
}

static const Il2CppImage* findImage(const std::vector<const Il2CppImage*>& images, const char* name) {
    for (auto* img : images) {
        const char* n = g_image_get_name(img);
        if (n && std::strcmp(n, name) == 0) return img;
    }
    return nullptr;
}

static Il2CppClass* findClass(const std::vector<const Il2CppImage*>& images,
                              const char* preferredImage,
                              const char* const* namespaces, int nsCount,
                              const char* name) {
    const Il2CppImage* preferred = preferredImage ? findImage(images, preferredImage) : nullptr;
    if (preferred) {
        for (int i = 0; i < nsCount; i++) {
            Il2CppClass* c = g_class_from_name(preferred, namespaces[i], name);
            if (c) return c;
        }
    }
    for (auto* img : images) {
        if (img == preferred) continue;
        for (int i = 0; i < nsCount; i++) {
            Il2CppClass* c = g_class_from_name(img, namespaces[i], name);
            if (c) return c;
        }
    }
    return nullptr;
}

static const Il2CppMethodInfo* getMethod(Il2CppClass* klass, const char* name, int args) {
    if (!klass) return nullptr;
    return g_get_method(klass, name, args);
}

static Il2CppFieldInfo* getField(Il2CppClass* klass, const char* name) {
    if (!klass) return nullptr;
    return g_get_field(klass, name);
}

static bool ensureSymbolsLocked() {
    if (g_symbolsOk) return true;
    if (!g_il2cppHandle) {
        g_il2cppHandle = dlopen("libil2cpp.so", RTLD_NOW | RTLD_GLOBAL);
        if (!g_il2cppHandle) return false;
    }
    return resolveSymbols(g_il2cppHandle);
}

// ---- crash guard (used by resolve + cross-thread Unity invokes) ----
static thread_local sigjmp_buf* g_segvGuard = nullptr;
static std::atomic<bool> g_segvHandlerInstalled{false};

static void segvGuardHandler(int sig) {
    if (g_segvGuard) siglongjmp(*g_segvGuard, 1);
    std::signal(sig, SIG_DFL);
    std::raise(sig);
}

static void installSegvGuard() {
    if (g_segvHandlerInstalled.exchange(true)) return;
    std::signal(SIGSEGV, segvGuardHandler);
    std::signal(SIGBUS, segvGuardHandler);
}

static bool ensureResolvedLockedImpl();

static bool ensureResolvedLocked() {
    if (g_ready) return true;
    auto now = std::chrono::steady_clock::now();
    // Startup grace: calling il2cpp APIs (class/method lookups, thread
    // attach) while il2cpp_init is still running on Unity's main thread can
    // fault inside libil2cpp. Make no il2cpp calls at all for the first
    // seconds after the poll thread first asks.
    if (!g_firstResolveAttemptSet) {
        g_firstResolveAttempt = now;
        g_firstResolveAttemptSet = true;
    }
    if (now - g_firstResolveAttempt < std::chrono::milliseconds(3000)) return false;
    // Throttle full resolve attempts to ~1.3 Hz max. Before the runtime is
    // up (or while a class is still missing) the poll loop calls this every
    // 200 ms; re-scanning every image that often is wasteful and, from any
    // thread other than Unity's main thread, unsafe during il2cpp_init.
    if (g_lastResolveAttemptSet
            && now - g_lastResolveAttempt < std::chrono::milliseconds(750)) {
        return false;
    }
    g_lastResolveAttempt = now;
    g_lastResolveAttemptSet = true;
    // Guard the whole resolution: if any il2cpp lookup faults (init race),
    // recover and retry on a later poll instead of crashing the game.
    installSegvGuard();
    sigjmp_buf buf;
    sigjmp_buf* prev = g_segvGuard;
    if (sigsetjmp(buf, 1) != 0) {
        g_segvGuard = prev;
        LOGW("resolve recovered from SEGV (init race?)");
        return false;
    }
    g_segvGuard = &buf;
    bool ok = ensureResolvedLockedImpl();
    g_segvGuard = prev;
    return ok;
}

static bool ensureResolvedLockedImpl() {
    if (!ensureSymbolsLocked()) return false;
    if (!ensureThreadAttached()) return false;

    auto images = allImages();
    if (images.empty()) return false;

    static const char* gmNs[] = {"LinkedSquad.PlayerControls", ""};
    static const char* smNs[] = {"LinkedSquad.SavingSystem", "LinkedSquad.PlayerControls", "LinkedSquad", ""};
    static const char* unityNs[] = {"UnityEngine"};
    static const char* unitySmNs[] = {"UnityEngine.SceneManagement"};
    static const char* emptyNs[] = {""};

    if (!g_gmClass) g_gmClass = findClass(images, "Assembly-CSharp.dll", gmNs, 2, "GameManager");
    if (!g_smClass) g_smClass = findClass(images, "Assembly-CSharp.dll", smNs, 4, "SessionManager");
    if (!g_objectClass) g_objectClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "Object");
    if (!g_timeClass) g_timeClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "Time");
    if (!g_sceneMgrClass) g_sceneMgrClass = findClass(images, "UnityEngine.CoreModule.dll", unitySmNs, 1, "SceneManager");
    if (!g_appClass) g_appClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "Application");
    (void)emptyNs;

    if (!g_gmClass || !g_smClass) return false;

    if (!g_mFindObject && g_objectClass) g_mFindObject = getMethod(g_objectClass, "FindObjectOfType", 1);
    if (!g_mGetInstanceId && g_objectClass) g_mGetInstanceId = getMethod(g_objectClass, "GetInstanceID", 0);
    if (!g_mPressToStart) g_mPressToStart = getMethod(g_gmClass, "PressToStart", 0);
    if (!g_mSetTimeScale && g_timeClass) g_mSetTimeScale = getMethod(g_timeClass, "set_timeScale", 1);
    if (!g_mLoadScene && g_sceneMgrClass) g_mLoadScene = getMethod(g_sceneMgrClass, "LoadScene", 1);
    if (!g_mSetFrameRate && g_appClass) g_mSetFrameRate = getMethod(g_appClass, "set_targetFrameRate", 1);

    if (!g_fMenuMain) g_fMenuMain = getField(g_gmClass, "menu_Main");
    if (!g_fMenuPause) g_fMenuPause = getField(g_gmClass, "menu_Pause");
    if (!g_fPanelEndings) g_fPanelEndings = getField(g_gmClass, "panelEndings");
    if (!g_fCanvasGame) g_fCanvasGame = getField(g_gmClass, "canvasGame");
    if (!g_fIsGameStarted) g_fIsGameStarted = getField(g_gmClass, "isGameStarted");
    if (!g_fIsDead) g_fIsDead = getField(g_gmClass, "isDead");
    if (!g_fCurrentRestartLevel) g_fCurrentRestartLevel = getField(g_smClass, "currentRestartLevel");

    // ---- extras (optional: features degrade gracefully if missing) ----
    static const char* pcNs[] = {"LinkedSquad.PlayerControls"};
    static const char* adsNs[] = {"Ads"};
    if (!g_transformClass) g_transformClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "Transform");
    if (!g_gameObjectClass) g_gameObjectClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "GameObject");
    if (!g_componentClass) g_componentClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "Component");
    if (!g_sceneClass) g_sceneClass = findClass(images, "UnityEngine.CoreModule.dll", unitySmNs, 1, "Scene");
    if (!g_audioListenerClass) g_audioListenerClass = findClass(images, "UnityEngine.CoreModule.dll", unityNs, 1, "AudioListener");
    if (!g_randomSpawnClass) g_randomSpawnClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "RandomSpawn");
    if (!g_localSpawnClass) g_localSpawnClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "LocalRandomSpawn");
    if (!g_variationSpawnClass) g_variationSpawnClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "VariationSpawn");
    if (!g_hintManagerClass) g_hintManagerClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "HintManagerV2");
    if (!g_headBobClass) g_headBobClass = findClass(images, "Assembly-CSharp.dll", pcNs, 1, "HeadBob");
    if (!g_adsManagerClass) g_adsManagerClass = findClass(images, "Assembly-CSharp.dll", adsNs, 1, "AdsManager");
    if (!g_adsCustomClass) g_adsCustomClass = findClass(images, "Assembly-CSharp.dll", adsNs, 1, "AdsCustomUnit");
    if (!g_interstitialOldClass) g_interstitialOldClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "InterstitialAds");
    if (!g_bannerOldClass) g_bannerOldClass = findClass(images, "Assembly-CSharp.dll", emptyNs, 1, "BannerAds");

    if (!g_mFindObjectsOfType && g_objectClass) g_mFindObjectsOfType = getMethod(g_objectClass, "FindObjectsOfType", 1);
    if (!g_mGetTransform && g_componentClass) g_mGetTransform = getMethod(g_componentClass, "get_transform", 0);
    if (!g_mGetGameObject && g_componentClass) g_mGetGameObject = getMethod(g_componentClass, "get_gameObject", 0);
    if (!g_mGetComponents && g_componentClass) g_mGetComponents = getMethod(g_componentClass, "GetComponents", 0);
    if (!g_mGetParent && g_transformClass) g_mGetParent = getMethod(g_transformClass, "get_parent", 0);
    if (!g_mGetSiblingIndex && g_transformClass) g_mGetSiblingIndex = getMethod(g_transformClass, "GetSiblingIndex", 0);
    if (!g_mGetUnityName && g_objectClass) g_mGetUnityName = getMethod(g_objectClass, "get_name", 0);
    if (!g_mSetActive && g_gameObjectClass) g_mSetActive = getMethod(g_gameObjectClass, "SetActive", 1);
    if (!g_mGetActiveHierarchy && g_gameObjectClass) g_mGetActiveHierarchy = getMethod(g_gameObjectClass, "get_activeInHierarchy", 0);
    if (!g_mGetScene && g_gameObjectClass) g_mGetScene = getMethod(g_gameObjectClass, "get_scene", 0);
    if (!g_mSceneGetName && g_sceneClass) g_mSceneGetName = getMethod(g_sceneClass, "get_name", 0);
    if (!g_mSetAudioPause && g_audioListenerClass) g_mSetAudioPause = getMethod(g_audioListenerClass, "set_pause", 1);
    if (!g_mStopAd && g_adsCustomClass) g_mStopAd = getMethod(g_adsCustomClass, "StopAd", 0);
    if (!g_mHideBannerAds && g_adsManagerClass) g_mHideBannerAds = getMethod(g_adsManagerClass, "HideBanner", 0);
    if (!g_mHideBannerOld && g_bannerOldClass) g_mHideBannerOld = getMethod(g_bannerOldClass, "HideBanner", 0);

    if (!g_fVariationsSpawn) g_fVariationsSpawn = getField(g_randomSpawnClass, "variationsSpawn");
    if (!g_fRandomHintManager) g_fRandomHintManager = getField(g_randomSpawnClass, "hintManager");
    if (!g_fLocalItems) g_fLocalItems = getField(g_localSpawnClass, "items");
    if (!g_fVariation) g_fVariation = getField(g_variationSpawnClass, "variation");
    if (!g_fCurrentVariation) g_fCurrentVariation = getField(g_hintManagerClass, "currentVariation");
    if (!g_fBobHeight) g_fBobHeight = getField(g_headBobClass, "BobHeight");
    if (!g_fBobSide) g_fBobSide = getField(g_headBobClass, "BobSideMovement");
    if (!g_fBobSway) g_fBobSway = getField(g_headBobClass, "BobSwayAngle");
    if (!g_fAdsInterval) g_fAdsInterval = getField(g_adsManagerClass, "interstitialInterval");
    if (!g_fAdsInstance) g_fAdsInstance = getField(g_adsManagerClass, "Instance");
    if (!g_fOldInterstitialInterval) g_fOldInterstitialInterval = getField(g_interstitialOldClass, "interstitialInterval");
    if (!g_fNeedSkipMenu) g_fNeedSkipMenu = getField(g_smClass, "needSkipMenu");
    if (!g_fNeedWakeUp) g_fNeedWakeUp = getField(g_smClass, "needWakeUp");
    if (!g_fSmInstance) g_fSmInstance = getField(g_smClass, "Instance");

    // PressToStart is no longer required (restart uses needSkipMenu -> StartGame).
    g_ready = g_gmClass && g_smClass && g_mFindObject;
    if (g_ready && !g_readySinceSet) {
        g_readySince = std::chrono::steady_clock::now();
        g_readySinceSet = true;
    }
    if (g_ready) LOGI("resolved GameManager=%p SessionManager=%p", (void*)g_gmClass, (void*)g_smClass);
    return g_ready;
}

static bool invokeMethod(const Il2CppMethodInfo* method, void* obj, void** params, Il2CppObject** out) {
    if (!method) return false;
    void* exc = nullptr;
    Il2CppObject* result = g_invoke(method, obj, params, &exc);
    if (exc) {
        LOGW("il2cpp exception in invoke");
        return false;
    }
    if (out) *out = result;
    return true;
}

static bool unboxBool(Il2CppObject* obj, bool& out) {
    if (!obj) return false;
    if (g_object_unbox) {
        void* p = g_object_unbox(obj);
        if (p) { out = *reinterpret_cast<bool*>(p); return true; }
    }
    Il2CppClass* cls = g_object_get_class(obj);
    Il2CppFieldInfo* f = cls ? g_get_field(cls, "m_value") : nullptr;
    if (!f) return false;
    bool v = false;
    g_field_get(obj, f, &v);
    out = v;
    return true;
}

static bool invokeBool(const Il2CppMethodInfo* method, void* obj, void** params, bool& out) {
    Il2CppObject* result = nullptr;
    if (!invokeMethod(method, obj, params, &result)) return false;
    return unboxBool(result, out);
}

static bool isAliveUnity(void* obj) {
    if (!obj) return false;
    if (g_mGetInstanceId) {
        Il2CppObject* result = nullptr;
        if (invokeMethod(g_mGetInstanceId, obj, nullptr, &result) && result) {
            int id = 0;
            if (g_object_unbox) {
                void* p = g_object_unbox(result);
                if (p) id = *reinterpret_cast<int*>(p);
            }
            return id != 0;
        }
    }
    return true;
}

// ---- crash guard for cross-thread Unity object searches ----
// FindObjectOfType/FindObjectsOfType invoked from the mod's poll thread can
// fault inside Unity internals while the runtime is still starting up (or a
// scene is mid-teardown). The grace gate delays such searches until startup
// has settled; the sigsetjmp guard turns any residual fault into a skipped
// poll cycle instead of a crash. The handler only intercepts on threads
// that installed a guard (thread_local), so Unity's own threads are
// unaffected and still crash loudly if they fault unguarded.
static bool invokeGuarded(const Il2CppMethodInfo* method, void* obj, void** params, Il2CppObject** out) {
    if (!method || !g_invoke) return false;
    installSegvGuard();
    sigjmp_buf buf;
    sigjmp_buf* prev = g_segvGuard;
    if (sigsetjmp(buf, 1) != 0) {
        g_segvGuard = prev;
        LOGW("guarded invoke recovered from SEGV (startup race?)");
        return false;
    }
    g_segvGuard = &buf;
    bool ok = invokeMethod(method, obj, params, out);
    g_segvGuard = prev;
    return ok;
}

static bool startupSettled() {
    if (!g_readySinceSet) return false;
    return std::chrono::steady_clock::now() - g_readySince >= std::chrono::milliseconds(1200);
}

static void* findUnityObject(Il2CppClass* klass) {
    if (!klass || !g_mFindObject) return nullptr;
    if (!startupSettled()) return nullptr;
    const Il2CppType* type = g_class_get_type(klass);
    if (!type) return nullptr;
    Il2CppObject* typeObj = g_type_get_object(type);
    if (!typeObj) return nullptr;
    void* params[] = {typeObj};
    Il2CppObject* result = nullptr;
    if (!invokeGuarded(g_mFindObject, nullptr, params, &result)) return nullptr;
    if (!isAliveUnity(result)) return nullptr;
    return result;
}

static bool isActiveObj(void* obj) {
    if (!obj || !isAliveUnity(obj)) return false;
    Il2CppClass* cls = g_object_get_class(reinterpret_cast<Il2CppObject*>(obj));
    if (auto* m = getMethod(cls, "get_activeInHierarchy", 0)) {
        bool b = false;
        if (invokeBool(m, obj, nullptr, b)) return b;
    }
    if (auto* m = getMethod(cls, "get_enabled", 0)) {
        bool en = false;
        if (invokeBool(m, obj, nullptr, en) && !en) return false;
    }
    if (auto* m = getMethod(cls, "get_gameObject", 0)) {
        Il2CppObject* go = nullptr;
        if (invokeMethod(m, obj, nullptr, &go) && go) {
            Il2CppClass* goCls = g_object_get_class(go);
            if (auto* m2 = getMethod(goCls, "get_activeInHierarchy", 0)) {
                bool b = false;
                if (invokeBool(m2, go, nullptr, b)) return b;
            }
        }
    }
    return false;
}

static bool getBoolField(void* obj, Il2CppFieldInfo* field, bool def) {
    if (!obj || !field) return def;
    bool v = def;
    g_field_get(obj, field, &v);
    return v;
}

static void* getObjField(void* obj, Il2CppFieldInfo* field) {
    if (!obj || !field) return nullptr;
    void* v = nullptr;
    g_field_get(obj, field, &v);
    return v;
}

static bool stringEqualsAscii(void* strObj, const char* ascii) {
    if (!strObj) return false;
    auto* s = reinterpret_cast<Il2CppString*>(strObj);
    uint32_t len = g_string_length(s);
    const uint16_t* chars = g_string_chars(s);
    if (!chars) return false;
    size_t want = std::strlen(ascii);
    if (len != want) return false;
    for (size_t i = 0; i < want; i++) {
        if (chars[i] != static_cast<uint16_t>(ascii[i])) return false;
    }
    return true;
}

// ---- helpers for presets / bob / ads ----
static std::string il2cppStringToUtf8(void* strObj) {
    if (!strObj || !g_string_length || !g_string_chars) return "";
    auto* s = reinterpret_cast<Il2CppString*>(strObj);
    uint32_t len = g_string_length(s);
    const uint16_t* chars = g_string_chars(s);
    if (!chars) return "";
    std::string out;
    for (uint32_t i = 0; i < len; i++) {
        uint32_t c = chars[i];
        if (c < 0x80) {
            out.push_back((char)c);
        } else if (c < 0x800) {
            out.push_back((char)(0xC0 | (c >> 6)));
            out.push_back((char)(0x80 | (c & 0x3F)));
        } else {
            out.push_back((char)(0xE0 | (c >> 12)));
            out.push_back((char)(0x80 | ((c >> 6) & 0x3F)));
            out.push_back((char)(0x80 | (c & 0x3F)));
        }
    }
    return out;
}

static bool getStringField(void* obj, Il2CppFieldInfo* field, std::string& out) {
    if (!obj || !field) return false;
    void* v = nullptr;
    g_field_get(obj, field, &v);
    out = il2cppStringToUtf8(v);
    return v != nullptr;
}

static void setStringField(void* obj, Il2CppFieldInfo* field, const std::string& s) {
    if (!obj || !field || !g_string_new) return;
    Il2CppString* v = g_string_new(s.c_str());
    if (v) g_field_set(obj, field, v);
}

static void setBoolField(void* obj, Il2CppFieldInfo* field, bool v) {
    if (obj && field) g_field_set(obj, field, &v);
}

static float getFloatField(void* obj, Il2CppFieldInfo* field, float def) {
    if (!obj || !field) return def;
    float v = def;
    g_field_get(obj, field, &v);
    return v;
}

static void setFloatField(void* obj, Il2CppFieldInfo* field, float v) {
    if (obj && field) g_field_set(obj, field, &v);
}

static void* getStaticObjField(Il2CppFieldInfo* field) {
    if (!field) return nullptr;
    void* v = nullptr;
    g_field_get(nullptr, field, &v);
    return v;
}

struct Il2CppArrayHeader {
    Il2CppClass* klass;
    void* monitor;
    void* bounds;
    uintptr_t length;
};

static size_t arrayLengthOf(void* arr) {
    if (!arr) return 0;
    if (g_array_length) return g_array_length(arr);
    return (size_t)reinterpret_cast<Il2CppArrayHeader*>(arr)->length;
}

static void* arrayElem(void* arr, size_t i) {
    if (!arr) return nullptr;
    void** vec = reinterpret_cast<void**>(reinterpret_cast<uint8_t*>(arr) + sizeof(Il2CppArrayHeader));
    return vec[i];
}

static bool unboxIntValue(Il2CppObject* obj, int& out) {
    if (!obj) return false;
    if (g_object_unbox) {
        void* p = g_object_unbox(obj);
        if (p) { out = *reinterpret_cast<int*>(p); return true; }
    }
    Il2CppClass* cls = g_object_get_class(obj);
    Il2CppFieldInfo* f = cls ? g_get_field(cls, "m_value") : nullptr;
    if (!f) return false;
    int v = 0;
    g_field_get(obj, f, &v);
    out = v;
    return true;
}

static void* invokeObj(const Il2CppMethodInfo* m, void* obj, void** params) {
    Il2CppObject* r = nullptr;
    if (!invokeMethod(m, obj, params, &r)) return nullptr;
    return r;
}

static bool invokeInt(const Il2CppMethodInfo* m, void* obj, void** params, int& out) {
    Il2CppObject* r = nullptr;
    if (!invokeMethod(m, obj, params, &r)) return false;
    return unboxIntValue(r, out);
}

static std::vector<void*> findObjectsOfTypeAll(Il2CppClass* klass) {
    std::vector<void*> out;
    if (!klass || !g_mFindObjectsOfType) return out;
    if (!startupSettled()) return out;
    const Il2CppType* type = g_class_get_type(klass);
    if (!type) return out;
    Il2CppObject* typeObj = g_type_get_object(type);
    if (!typeObj) return out;
    void* params[] = {typeObj};
    Il2CppObject* arr = nullptr;
    if (!invokeGuarded(g_mFindObjectsOfType, nullptr, params, &arr)) return out;
    size_t n = arrayLengthOf(arr);
    for (size_t i = 0; i < n; i++) {
        void* e = arrayElem(arr, i);
        if (e) out.push_back(e);
    }
    return out;
}

static bool invokeSetActive(void* gameObject, bool on) {
    if (!gameObject || !g_mSetActive) return false;
    bool v = on;
    void* params[] = {&v};
    return invokeMethod(g_mSetActive, gameObject, params, nullptr);
}

static bool isActiveHierarchyGO(void* go) {
    if (!go || !g_mGetActiveHierarchy) return false;
    bool b = false;
    return invokeBool(g_mGetActiveHierarchy, go, nullptr, b) && b;
}

static void* compGameObject(void* comp) {
    return invokeObj(g_mGetGameObject, comp, nullptr);
}

// PC ReflectionUtil.StableKey equivalent:
// scene:/Seg[0]/Seg[1]#Full.Type[compIndex] (segments root -> leaf).
static std::string stableKeyFor(void* comp, const char* typeFallback) {
    if (!comp) return "";
    std::deque<std::string> parts;
    void* t = invokeObj(g_mGetTransform, comp, nullptr);
    int guard = 0;
    while (t && isAliveUnity(t) && guard++ < 64) {
        std::string seg = il2cppStringToUtf8(invokeObj(g_mGetUnityName, t, nullptr));
        int sib = 0;
        invokeInt(g_mGetSiblingIndex, t, nullptr, sib);
        seg += "[";
        seg += std::to_string(sib);
        seg += "]";
        parts.push_front(seg);
        t = invokeObj(g_mGetParent, t, nullptr);
    }
    std::string sceneName;
    void* go = compGameObject(comp);
    if (go && g_mGetScene && g_mSceneGetName) {
        void* scene = invokeObj(g_mGetScene, go, nullptr);
        if (scene) sceneName = il2cppStringToUtf8(invokeObj(g_mSceneGetName, scene, nullptr));
    }
    if (sceneName.empty()) sceneName = "Level_A";
    int compIndex = 0;
    void* comps = invokeObj(g_mGetComponents, comp, nullptr);
    size_t nc = arrayLengthOf(comps);
    for (size_t i = 0; i < nc; i++) {
        if (arrayElem(comps, i) == comp) { compIndex = (int)i; break; }
    }
    std::string joined;
    for (size_t i = 0; i < parts.size(); i++) {
        if (i) joined += "/";
        joined += parts[i];
    }
    return sceneName + ":/" + joined + "#" + typeFallback + "[" + std::to_string(compIndex) + "]";
}

static bool parseJsonStringAt(const std::string& s, size_t& pos, std::string& out) {
    if (pos >= s.size() || s[pos] != '"') return false;
    pos++;
    out.clear();
    while (pos < s.size()) {
        char c = s[pos++];
        if (c == '"') return true;
        if (c == '\\' && pos < s.size()) {
            char e = s[pos++];
            if (e == 'n') out.push_back('\n');
            else if (e == 't') out.push_back('\t');
            else if (e == 'r') out.push_back('\r');
            else out.push_back(e);
        } else {
            out.push_back(c);
        }
    }
    return false;
}

static bool extractJsonStringField(const std::string& s, const char* field, std::string& out) {
    std::string needle = std::string("\"") + field + "\"";
    size_t p = s.find(needle);
    if (p == std::string::npos) return false;
    p = s.find(':', p + needle.size());
    if (p == std::string::npos) return false;
    p++;
    while (p < s.size() && std::isspace((unsigned char)s[p])) p++;
    return parseJsonStringAt(s, p, out);
}

struct SpawnChoiceRec {
    std::string key;
    int index;
};

static std::vector<SpawnChoiceRec> parseSpawnChoices(const std::string& json, const char* section) {
    std::vector<SpawnChoiceRec> out;
    size_t sec = json.find(std::string("\"") + section + "\"");
    if (sec == std::string::npos) return out;
    size_t begin = json.find('[', sec);
    if (begin == std::string::npos) return out;
    size_t end = json.find(']', begin);
    if (end == std::string::npos) end = json.size();
    std::string part = json.substr(begin, end - begin);
    size_t p = 0;
    while (true) {
        size_t kp = part.find("\"key\"", p);
        if (kp == std::string::npos) break;
        size_t q = part.find(':', kp);
        if (q == std::string::npos) break;
        q++;
        while (q < part.size() && std::isspace((unsigned char)part[q])) q++;
        std::string key;
        size_t qq = q;
        if (!parseJsonStringAt(part, qq, key)) break;
        size_t ip = part.find("\"index\"", qq);
        if (ip == std::string::npos) break;
        size_t iq = part.find(':', ip);
        if (iq == std::string::npos) break;
        iq++;
        while (iq < part.size() && std::isspace((unsigned char)part[iq])) iq++;
        char* endp = nullptr;
        long v = std::strtol(part.c_str() + iq, &endp, 10);
        SpawnChoiceRec r;
        r.key = key;
        r.index = (int)v;
        out.push_back(r);
        p = endp ? (size_t)(endp - part.c_str()) : qq;
    }
    return out;
}

static int builtinVarNumber(const std::string& v) {
    if (v == "VarA") return 1;
    if (v == "VarB") return 2;
    if (v == "VarC") return 3;
    if (v == "VarD") return 4;
    if (v == "VarE") return 5;
    return 0;
}

static std::string jsonEscape(const std::string& s) {
    std::string o;
    for (char c : s) {
        if (c == '"' || c == '\\') o.push_back('\\');
        o.push_back(c);
    }
    return o;
}

static void* g_presetSceneMgr = nullptr;
static std::unordered_set<void*> g_presetApplied;

static bool applyPresetLocked(const std::string& selected, const std::string& customJson) {
    if (selected.empty() || selected == "Random") return false;
    std::string globalVar;
    std::vector<SpawnChoiceRec> rndChoices, locChoices;
    bool isCustom = selected.rfind("custom:", 0) == 0;
    if (isCustom && !customJson.empty()) {
        extractJsonStringField(customJson, "globalVariation", globalVar);
        rndChoices = parseSpawnChoices(customJson, "randomSpawns");
        locChoices = parseSpawnChoices(customJson, "localSpawns");
    }
    auto builtinVar = [&]() -> std::string {
        if (builtinVarNumber(selected)) return selected;
        if (builtinVarNumber(globalVar)) return globalVar;
        return "";
    };
    void* mgr = findUnityObject(g_gmClass);
    if (mgr && mgr != g_presetSceneMgr) {
        g_presetSceneMgr = mgr;
        g_presetApplied.clear();
    }
    bool any = false;
    if (g_randomSpawnClass && g_fVariationsSpawn) {
        for (void* sp : findObjectsOfTypeAll(g_randomSpawnClass)) {
            if (g_presetApplied.count(sp)) continue;
            void* arr = getObjField(sp, g_fVariationsSpawn);
            size_t n = arrayLengthOf(arr);
            if (!arr || n == 0) continue;
            int idx = -1;
            if (isCustom) {
                std::string key = stableKeyFor(sp, "RandomSpawn");
                for (auto& c : rndChoices) {
                    if (c.key == key) { idx = c.index; break; }
                }
            }
            if (idx < 0) {
                std::string bv = builtinVar();
                if (!bv.empty()) {
                    for (size_t i = 0; i < n; i++) {
                        std::string v;
                        if (getStringField(arrayElem(arr, i), g_fVariation, v) && v == bv) {
                            idx = (int)i;
                            break;
                        }
                    }
                }
            }
            if (idx < 0 || (size_t)idx >= n) continue;
            void* hint = getObjField(sp, g_fRandomHintManager);
            std::string chosenVar;
            for (size_t i = 0; i < n; i++) {
                void* opt = arrayElem(arr, i);
                if (!opt) continue;
                if ((int)i == idx) getStringField(opt, g_fVariation, chosenVar);
                void* go = compGameObject(opt);
                if (go) invokeSetActive(go, (int)i == idx);
            }
            if (hint && !chosenVar.empty()) setStringField(hint, g_fCurrentVariation, chosenVar);
            g_presetApplied.insert(sp);
            any = true;
        }
    }
    if (g_localSpawnClass && g_fLocalItems) {
        for (void* sp : findObjectsOfTypeAll(g_localSpawnClass)) {
            if (g_presetApplied.count(sp)) continue;
            void* arr = getObjField(sp, g_fLocalItems);
            size_t n = arrayLengthOf(arr);
            if (!arr || n == 0) continue;
            int idx = -1;
            if (isCustom) {
                std::string key = stableKeyFor(sp, "LocalRandomSpawn");
                for (auto& c : locChoices) {
                    if (c.key == key) { idx = c.index; break; }
                }
            }
            if (idx < 0) {
                int bn = builtinVarNumber(builtinVar());
                if (bn > 0) idx = std::min(bn - 1, (int)n - 1);
            }
            if (idx < 0 || (size_t)idx >= n) continue;
            for (size_t i = 0; i < n; i++) {
                void* go = arrayElem(arr, i);
                if (go) invokeSetActive(go, (int)i == idx);
            }
            g_presetApplied.insert(sp);
            any = true;
        }
    }
    if (any) LOGI("preset applied selected=%s", selected.c_str());
    return any;
}

static std::string capturePresetJsonLocked() {
    std::vector<std::string> rndEntries, locEntries;
    std::string globalVar;
    if (g_randomSpawnClass && g_fVariationsSpawn) {
        for (void* sp : findObjectsOfTypeAll(g_randomSpawnClass)) {
            void* arr = getObjField(sp, g_fVariationsSpawn);
            size_t n = arrayLengthOf(arr);
            if (!arr || n == 0) continue;
            int idx = 0;
            for (size_t i = 0; i < n; i++) {
                void* go = compGameObject(arrayElem(arr, i));
                if (go && isActiveHierarchyGO(go)) { idx = (int)i; break; }
            }
            if (globalVar.empty()) {
                void* hint = getObjField(sp, g_fRandomHintManager);
                if (hint) getStringField(hint, g_fCurrentVariation, globalVar);
            }
            rndEntries.push_back("    {\"key\": \"" + jsonEscape(stableKeyFor(sp, "RandomSpawn")) +
                                 "\", \"index\": " + std::to_string(idx) + "}");
        }
    }
    if (g_localSpawnClass && g_fLocalItems) {
        for (void* sp : findObjectsOfTypeAll(g_localSpawnClass)) {
            void* arr = getObjField(sp, g_fLocalItems);
            size_t n = arrayLengthOf(arr);
            if (!arr || n == 0) continue;
            int idx = 0;
            for (size_t i = 0; i < n; i++) {
                void* go = arrayElem(arr, i);
                if (go && isActiveHierarchyGO(go)) { idx = (int)i; break; }
            }
            locEntries.push_back("    {\"key\": \"" + jsonEscape(stableKeyFor(sp, "LocalRandomSpawn")) +
                                 "\", \"index\": " + std::to_string(idx) + "}");
        }
    }
    if (rndEntries.empty() && locEntries.empty()) return "";
    if (globalVar.empty()) globalVar = "VarA";
    auto joinEntries = [](const std::vector<std::string>& v) -> std::string {
        std::string s;
        for (size_t i = 0; i < v.size(); i++) {
            if (i) s += ",\n";
            s += v[i];
        }
        return s;
    };
    std::string out = "{\n  \"formatVersion\": 1,\n  \"name\": \"Captured\",\n  \"scene\": \"\",\n";
    out += "  \"globalVariation\": \"" + jsonEscape(globalVar) + "\",\n";
    out += "  \"randomSpawns\": [\n" + joinEntries(rndEntries) + (rndEntries.empty() ? "" : "\n") + "  ],\n";
    out += "  \"localSpawns\": [\n" + joinEntries(locEntries) + (locEntries.empty() ? "" : "\n") + "  ]\n}";
    return out;
}

static std::map<void*, std::array<float, 3>> g_savedBob;

static bool setNoBobLocked(bool on) {
    if (!g_headBobClass) return false;
    auto objs = findObjectsOfTypeAll(g_headBobClass);
    if (objs.empty()) return false;
    for (void* o : objs) {
        if (on) {
            if (!g_savedBob.count(o)) {
                std::array<float, 3> s = {getFloatField(o, g_fBobHeight, 0.0f),
                                          getFloatField(o, g_fBobSide, 0.0f),
                                          getFloatField(o, g_fBobSway, 0.0f)};
                g_savedBob[o] = s;
            }
            setFloatField(o, g_fBobHeight, 0.0f);
            setFloatField(o, g_fBobSide, 0.0f);
            setFloatField(o, g_fBobSway, 0.0f);
        } else {
            auto it = g_savedBob.find(o);
            if (it != g_savedBob.end()) {
                setFloatField(o, g_fBobHeight, it->second[0]);
                setFloatField(o, g_fBobSide, it->second[1]);
                setFloatField(o, g_fBobSway, it->second[2]);
            }
        }
    }
    if (!on) g_savedBob.clear();
    return true;
}

static void suppressAdsLocked() {
    if (!startupSettled()) return;
    const float kHugeInterval = 1e9f;
    if (g_fAdsInstance) {
        void* inst = getStaticObjField(g_fAdsInstance);
        if (inst) {
            setFloatField(inst, g_fAdsInterval, kHugeInterval);
            if (g_mHideBannerAds) invokeMethod(g_mHideBannerAds, inst, nullptr, nullptr);
        }
    }
    if (g_adsCustomClass) {
        for (void* u : findObjectsOfTypeAll(g_adsCustomClass)) {
            if (g_mStopAd) invokeMethod(g_mStopAd, u, nullptr, nullptr);
            void* go = compGameObject(u);
            if (go) invokeSetActive(go, false);
        }
    }
    if (g_interstitialOldClass && g_fOldInterstitialInterval) {
        for (void* o : findObjectsOfTypeAll(g_interstitialOldClass)) {
            setFloatField(o, g_fOldInterstitialInterval, kHugeInterval);
        }
    }
    if (g_bannerOldClass && g_mHideBannerOld) {
        for (void* o : findObjectsOfTypeAll(g_bannerOldClass)) {
            invokeMethod(g_mHideBannerOld, o, nullptr, nullptr);
        }
    }
}

static int computeUiStateLocked(void* mgr) {
    int bits = 0;
    if (isActiveObj(getObjField(mgr, g_fMenuMain))) bits |= BIT_MENU_MAIN;
    if (isActiveObj(getObjField(mgr, g_fMenuPause))) bits |= BIT_PAUSE;
    if (getBoolField(mgr, g_fIsGameStarted, false)) bits |= BIT_STARTED;
    if (getBoolField(mgr, g_fIsDead, false)) bits |= BIT_DEAD;
    if (isActiveObj(getObjField(mgr, g_fPanelEndings))) bits |= BIT_ENDINGS;
    void* canvas = getObjField(mgr, g_fCanvasGame);
    if (canvas && isAliveUnity(canvas)) {
        Il2CppClass* cls = g_object_get_class(reinterpret_cast<Il2CppObject*>(canvas));
        if (auto* m = getMethod(cls, "get_enabled", 0)) {
            bool en = false;
            if (invokeBool(m, canvas, nullptr, en) && en) bits |= BIT_CANVAS;
        }
    }
    return bits;
}

static bool doRestartLocked() {
    void* mgr = findUnityObject(g_gmClass);
    if (!mgr) return false;

    int bits = computeUiStateLocked(mgr);
    bool inMainMenu = (bits & BIT_MENU_MAIN) && !(bits & BIT_STARTED);
    if (inMainMenu) return false; // PC mod: CanRestart is false in the main menu

    if (g_mSetTimeScale) {
        float one = 1.0f;
        void* params[] = {&one};
        invokeMethod(g_mSetTimeScale, nullptr, params, nullptr);
    }

    if (g_mSetAudioPause) {
        bool unpause = false;
        void* aparams[] = {&unpause};
        invokeMethod(g_mSetAudioPause, nullptr, aparams, nullptr);
    }
    void* sm = getStaticObjField(g_fSmInstance);
    if (!sm) sm = findUnityObject(g_smClass);
    if (sm) {
        // Game's own instant path: GameManager.Start() sees needSkipMenu and
        // invokes StartGame() — no menu, no intro timeline, no PressToStart.
        setBoolField(sm, g_fNeedSkipMenu, true);
        setBoolField(sm, g_fNeedWakeUp, false);
        setStringField(sm, g_fCurrentRestartLevel, "Level_A");
    }

    if (!g_mLoadScene) return false;
    Il2CppString* level = g_string_new("Level_A");
    void* params[] = {level};
    bool ok = invokeMethod(g_mLoadScene, nullptr, params, nullptr);
    LOGI("instant restart LoadScene(Level_A) ok=%d", ok ? 1 : 0);
    return ok;
}

static bool checkMarkerLocked() { return false; }  // unused: restart now uses needSkipMenu

// ---- JNI entry points (called from com.sbramod.ModMenu) ----

// Declared as `native boolean nativeIsReady()` in ModMenu.java: it has to return
// jboolean (it used to be a jint) and it must NOT resolve anything. Resolution
// belongs to the poll path (nativeGetUiState); this only reports whether that
// already happened, so calling it while drawing the panel cannot block the UI
// thread or fault inside libil2cpp during il2cpp_init.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeIsReady(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    return g_ready ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_sbramod_ModMenu_nativeGetUiState(JNIEnv*, jclass) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return 0;
        void* mgr = findUnityObject(g_gmClass);
        if (!mgr) return 0;
        return computeUiStateLocked(mgr);
    } catch (...) {
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeRestart(JNIEnv*, jclass) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return JNI_FALSE;
        return doRestartLocked() ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeCheckMarker(JNIEnv*, jclass) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return JNI_FALSE;
        return checkMarkerLocked() ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeSetTargetFps(JNIEnv*, jclass, jint fps) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return JNI_FALSE;
        if (!g_mSetFrameRate) return JNI_FALSE;
        int value = fps;
        void* params[] = {&value};
        return invokeMethod(g_mSetFrameRate, nullptr, params, nullptr) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_sbramod_ModMenu_nativeCapturePresetJson(JNIEnv* env, jclass) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return nullptr;
        std::string json = capturePresetJsonLocked();
        if (json.empty()) return nullptr;
        return env->NewStringUTF(json.c_str());
    } catch (...) {
        return nullptr;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeApplyPreset(JNIEnv* env, jclass, jstring selected, jstring customJson) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return JNI_FALSE;
        const char* s1 = selected ? env->GetStringUTFChars(selected, nullptr) : nullptr;
        const char* s2 = customJson ? env->GetStringUTFChars(customJson, nullptr) : nullptr;
        std::string sel = s1 ? s1 : "";
        std::string js = s2 ? s2 : "";
        if (s1) env->ReleaseStringUTFChars(selected, s1);
        if (s2) env->ReleaseStringUTFChars(customJson, s2);
        return applyPresetLocked(sel, js) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_sbramod_ModMenu_nativeSetNoBob(JNIEnv*, jclass, jboolean on) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return JNI_FALSE;
        return setNoBobLocked(on == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
    } catch (...) {
        return JNI_FALSE;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_sbramod_ModMenu_nativeSuppressAds(JNIEnv*, jclass) {
    try {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!ensureResolvedLocked()) return;
        suppressAdsLocked();
    } catch (...) {
    }
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    // No background init thread: it called il2cpp_domain_get_assemblies /
    // il2cpp_class_from_name off Unity's main thread while il2cpp_init was
    // still populating the domain, which crashed the game at launch.
    // Symbols/classes are now resolved lazily from the Java poll (main
    // thread) via ensureSymbolsLocked()/ensureResolvedLocked().
    return JNI_VERSION_1_6;
}
