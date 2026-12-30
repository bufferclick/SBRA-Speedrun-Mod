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

static JavaVM* g_vm = nullptr;
static bool g_symbolsOk = false;
static bool g_ready = false;
static std::mutex g_mutex;
static std::chrono::steady_clock::time_point g_lastResolveAttempt;
static bool g_lastResolveAttemptSet = false;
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

static bool ensureResolvedLocked() {
    if (g_ready) return true;
    // Throttle full resolve attempts to ~1.3 Hz max. Before the runtime is
    // up (or while a class is still missing) the poll loop calls this every
    // 200 ms; re-scanning every image that often is wasteful and, from any
    // thread other than Unity's main thread, unsafe during il2cpp_init.
    {
        auto now = std::chrono::steady_clock::now();
        if (g_lastResolveAttemptSet
                && now - g_lastResolveAttempt < std::chrono::milliseconds(750)) {
            return false;
        }
        g_lastResolveAttempt = now;
        g_lastResolveAttemptSet = true;
    }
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

    g_ready = g_mFindObject && g_mPressToStart && g_fCurrentRestartLevel;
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

static void* findUnityObject(Il2CppClass* klass) {
    if (!klass || !g_mFindObject) return nullptr;
    const Il2CppType* type = g_class_get_type(klass);
    if (!type) return nullptr;
    Il2CppObject* typeObj = g_type_get_object(type);
    if (!typeObj) return nullptr;
    void* params[] = {typeObj};
    Il2CppObject* result = nullptr;
    if (!invokeMethod(g_mFindObject, nullptr, params, &result)) return nullptr;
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

    void* sm = findUnityObject(g_smClass);
    if (sm && g_fCurrentRestartLevel) {
        Il2CppString* marker = g_string_new("InstantRestart");
        g_field_set(sm, g_fCurrentRestartLevel, marker);
    }

    if (!g_mLoadScene) return false;
    Il2CppString* level = g_string_new("Level_A");
    void* params[] = {level};
    bool ok = invokeMethod(g_mLoadScene, nullptr, params, nullptr);
    LOGI("instant restart LoadScene(Level_A) ok=%d", ok ? 1 : 0);
    return ok;
}

static bool checkMarkerLocked() {
    void* sm = findUnityObject(g_smClass);
    if (!sm || !g_fCurrentRestartLevel) return false;
    void* marker = getObjField(sm, g_fCurrentRestartLevel);
    if (!stringEqualsAscii(marker, "InstantRestart")) return false;

    void* mgr = findUnityObject(g_gmClass);
    if (!mgr) return false;
    int bits = computeUiStateLocked(mgr);
    bool started = (bits & BIT_STARTED) != 0;
    bool menuMain = (bits & BIT_MENU_MAIN) != 0;
    if (started || !menuMain) return false; // wait until the fresh scene shows the menu

    Il2CppString* empty = g_string_new("");
    g_field_set(sm, g_fCurrentRestartLevel, empty);
    bool ok = invokeMethod(g_mPressToStart, mgr, nullptr, nullptr);
    LOGI("marker consumed, PressToStart ok=%d", ok ? 1 : 0);
    return ok;
}

// ---- JNI entry points (called from com.sbramod.ModMenu) ----

extern "C" JNIEXPORT jint JNICALL
Java_com_sbramod_ModMenu_nativeIsReady(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lock(g_mutex);
    bool ok = ensureResolvedLocked();
    return ok ? JNI_TRUE : JNI_FALSE;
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

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    // No background init thread: it called il2cpp_domain_get_assemblies /
    // il2cpp_class_from_name off Unity's main thread while il2cpp_init was
    // still populating the domain, which crashed the game at launch.
    // Symbols/classes are now resolved lazily from the Java poll (main
    // thread) via ensureSymbolsLocked()/ensureResolvedLocked().
    return JNI_VERSION_1_6;
}
