/*
 * Minimal, capability-free JNI adapter for the pinned WAMR Fast Interpreter.
 * WAMR is Apache-2.0 WITH LLVM-exception; this adapter is project code.
 */
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "wasm_export.h"

/* WAMR 2.4.6 exports this internally but omits it from wasm_export.h. Unlike
 * wasm_runtime_get_exception(), it copies under WAMR's exception lock. */
extern bool wasm_runtime_copy_exception(wasm_module_inst_t module_inst,
                                        char *exception_buf);

#define MAX_WASM_BYTES (4U * 1024U * 1024U)
#define MAX_MEMORY_PAGES 128U
#define MAX_TABLE_ENTRIES 4096U
#define MAX_CALL_ARGS 16U
#define WASM_STACK_BYTES (96U * 1024U)
#define ERROR_BYTES 512U
#define MODULE_DIGEST_BYTES 32U
#define MODULE_CACHE_MAX_ENTRIES 8U
#define MODULE_CACHE_MAX_BYTES (16U * 1024U * 1024U)
#define MAX_ACTIVE_INSTANCES 16U

typedef struct ParsedModule {
    uint8_t digest[MODULE_DIGEST_BYTES];
    uint8_t *wasm_bytes; /* WAMR requires this buffer to remain alive until unload. */
    uint32_t wasm_size;
    wasm_module_t module;
    uint32_t references; /* live WasmJsModule handles */
    uint64_t last_use;
    int cached;
    struct ParsedModule *next;
} ParsedModule;

typedef struct NativeInstance {
    uint64_t id;
    ParsedModule *parsed;
    wasm_module_t module;
    wasm_module_inst_t module_inst;
    pthread_mutex_t lock;
    pthread_cond_t changed;
    uint32_t references; /* registry + all active JNI operations */
    uint32_t active_ops;
    int running;
    int cancelled;
    int closing;
    int instance_slot_reserved;
    struct NativeInstance *next;
} NativeInstance;

static pthread_mutex_t g_registry_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_module_cache_lock = PTHREAD_MUTEX_INITIALIZER;
static NativeInstance *g_registry;
static ParsedModule *g_module_cache;
static uint32_t g_module_cache_entries;
static size_t g_module_cache_bytes;
static uint64_t g_module_cache_clock;
static uint64_t g_module_cache_hits;
static uint64_t g_module_cache_misses;
static uint64_t g_next_id = 1;
static uint32_t g_active_instances;
static pthread_once_t g_runtime_once = PTHREAD_ONCE_INIT;
static int g_runtime_ok;

/* Each instance is capped at 8 MiB of linear memory. Bound the aggregate
 * worst case across all concurrently active book-source requests to 128 MiB. */
static int
reserve_instance_slot(void)
{
    int reserved = 0;
    pthread_mutex_lock(&g_registry_lock);
    if (g_active_instances < MAX_ACTIVE_INSTANCES) {
        g_active_instances++;
        reserved = 1;
    }
    pthread_mutex_unlock(&g_registry_lock);
    return reserved;
}

static void
release_instance_slot(void)
{
    pthread_mutex_lock(&g_registry_lock);
    if (g_active_instances > 0)
        g_active_instances--;
    pthread_mutex_unlock(&g_registry_lock);
}

static void
init_runtime_once(void)
{
    g_runtime_ok = wasm_runtime_init() ? 1 : 0;
}

static int
throw_exception(JNIEnv *env, const char *class_name, const char *message)
{
    jclass cls = (*env)->FindClass(env, class_name);
    if (cls)
        (*env)->ThrowNew(env, cls, message ? message : "WAMR operation failed");
    return 0;
}

static int
thread_env_enter(void)
{
    return wasm_runtime_init_thread_env() ? 1 : 0;
}

static void
thread_env_leave(void)
{
    wasm_runtime_destroy_thread_env();
}

static int
read_uleb(const uint8_t *bytes, size_t end, size_t *cursor, uint32_t *value)
{
    uint32_t out = 0;
    unsigned shift = 0;
    for (unsigned n = 0; n < 5; n++) {
        if (*cursor >= end)
            return 0;
        uint8_t b = bytes[(*cursor)++];
        if (shift == 28 && (b & 0xf0U))
            return 0;
        out |= ((uint32_t)(b & 0x7fU)) << shift;
        if (!(b & 0x80U)) {
            *value = out;
            return 1;
        }
        shift += 7;
    }
    return 0;
}

static void
free_parsed_module(ParsedModule *parsed)
{
    if (!parsed)
        return;
    if (parsed->module)
        wasm_runtime_unload(parsed->module);
    free(parsed->wasm_bytes);
    free(parsed);
}

static void
evict_one_unused_module_locked(void)
{
    ParsedModule **oldest_link = NULL;
    uint64_t oldest_time = UINT64_MAX;
    for (ParsedModule **link = &g_module_cache; *link; link = &(*link)->next) {
        ParsedModule *candidate = *link;
        if (candidate->references == 0 && candidate->last_use < oldest_time) {
            oldest_time = candidate->last_use;
            oldest_link = link;
        }
    }
    if (!oldest_link)
        return;
    ParsedModule *victim = *oldest_link;
    *oldest_link = victim->next;
    g_module_cache_entries--;
    g_module_cache_bytes -= victim->wasm_size;
    free_parsed_module(victim);
}

/* The LRU stores only parsed immutable modules. Every handle still gets a fresh instance. */
static ParsedModule *
acquire_parsed_module(uint8_t *bytes, uint32_t size, const uint8_t *digest,
                      char *error, size_t error_size)
{
    pthread_mutex_lock(&g_module_cache_lock);
    for (ParsedModule *it = g_module_cache; it; it = it->next) {
        /* SHA-256 is computed over the immutable input bytes on the Kotlin side.
         * WAMR may normalize/patch its retained load buffer, so comparing that
         * buffer byte-for-byte would create false misses after the first load. */
        if (it->wasm_size == size && memcmp(it->digest, digest, MODULE_DIGEST_BYTES) == 0) {
            g_module_cache_hits++;
            it->references++;
            it->last_use = ++g_module_cache_clock;
            pthread_mutex_unlock(&g_module_cache_lock);
            free(bytes);
            return it;
        }
    }

    g_module_cache_misses++;

    ParsedModule *parsed = (ParsedModule *)calloc(1, sizeof(*parsed));
    if (!parsed) {
        pthread_mutex_unlock(&g_module_cache_lock);
        free(bytes);
        snprintf(error, error_size, "Cannot allocate parsed WASM module");
        return NULL;
    }
    memcpy(parsed->digest, digest, MODULE_DIGEST_BYTES);
    parsed->wasm_bytes = bytes;
    parsed->wasm_size = size;
    parsed->references = 1;
    parsed->last_use = ++g_module_cache_clock;
    parsed->module = wasm_runtime_load(bytes, size, error, (uint32_t)error_size);
    if (!parsed->module) {
        free(parsed->wasm_bytes);
        free(parsed);
        pthread_mutex_unlock(&g_module_cache_lock);
        return NULL;
    }

    while ((g_module_cache_entries >= MODULE_CACHE_MAX_ENTRIES ||
            g_module_cache_bytes + size > MODULE_CACHE_MAX_BYTES) && g_module_cache) {
        uint32_t before = g_module_cache_entries;
        evict_one_unused_module_locked();
        if (g_module_cache_entries == before)
            break; /* all cached modules are leased by live instances */
    }
    if (g_module_cache_entries < MODULE_CACHE_MAX_ENTRIES &&
        g_module_cache_bytes + size <= MODULE_CACHE_MAX_BYTES) {
        parsed->cached = 1;
        parsed->next = g_module_cache;
        g_module_cache = parsed;
        g_module_cache_entries++;
        g_module_cache_bytes += size;
    }
    pthread_mutex_unlock(&g_module_cache_lock);
    return parsed;
}

static void
release_parsed_module(ParsedModule *parsed)
{
    if (!parsed)
        return;
    pthread_mutex_lock(&g_module_cache_lock);
    if (parsed->references > 0)
        parsed->references--;
    if (parsed->cached) {
        parsed->last_use = ++g_module_cache_clock;
        pthread_mutex_unlock(&g_module_cache_lock);
        return;
    }
    int dispose = parsed->references == 0;
    pthread_mutex_unlock(&g_module_cache_lock);
    if (dispose)
        free_parsed_module(parsed);
}

/* Preflight only the safety-critical section envelope. WAMR validates the full binary. */
static int
preflight_wasm(const uint8_t *bytes, uint32_t size, char *error, size_t error_size)
{
    if (!bytes || size < 8 || size > MAX_WASM_BYTES ||
        memcmp(bytes, "\0asm\1\0\0\0", 8) != 0) {
        snprintf(error, error_size, "WASM binary must be 8 bytes to 4 MiB and use version 1");
        return 0;
    }
    size_t pos = 8;
    while (pos < size) {
        uint8_t section_id = bytes[pos++];
        uint32_t payload_size;
        if (!read_uleb(bytes, size, &pos, &payload_size) || payload_size > size - pos) {
            snprintf(error, error_size, "Malformed WASM section length");
            return 0;
        }
        size_t end = pos + payload_size;
        if (section_id == 8) {
            snprintf(error, error_size, "WASM start section is not allowed");
            return 0;
        }
        if (section_id == 2) {
            snprintf(error, error_size, "WASM imports are not allowed");
            return 0;
        }
        if (section_id == 5) {
            uint32_t count;
            if (!read_uleb(bytes, end, &pos, &count) || count > 1) {
                snprintf(error, error_size, "At most one 32-bit WASM memory is allowed");
                return 0;
            }
            for (uint32_t i = 0; i < count; i++) {
                uint32_t flags, initial, maximum = 0;
                if (!read_uleb(bytes, end, &pos, &flags) || flags > 1 ||
                    !read_uleb(bytes, end, &pos, &initial) ||
                    ((flags & 1U) && !read_uleb(bytes, end, &pos, &maximum))) {
                    snprintf(error, error_size, "Shared or memory64 WASM memory is not supported");
                    return 0;
                }
                if (initial > MAX_MEMORY_PAGES || ((flags & 1U) && maximum > MAX_MEMORY_PAGES)) {
                    snprintf(error, error_size, "WASM memory declaration exceeds 128 pages (8 MiB)");
                    return 0;
                }
            }
            if (pos != end) {
                snprintf(error, error_size, "Malformed WASM memory section");
                return 0;
            }
        }
        if (section_id == 4) {
            uint32_t count;
            if (!read_uleb(bytes, end, &pos, &count) || count > 1) {
                snprintf(error, error_size, "At most one WASM table is allowed");
                return 0;
            }
            for (uint32_t i = 0; i < count; i++) {
                uint32_t flags, minimum, maximum;
                if (pos >= end) {
                    snprintf(error, error_size, "Malformed WASM table section");
                    return 0;
                }
                uint8_t ref_type = bytes[pos++];
                if ((ref_type != 0x70 && ref_type != 0x6f) ||
                    !read_uleb(bytes, end, &pos, &flags) || flags != 1 ||
                    !read_uleb(bytes, end, &pos, &minimum) ||
                    !read_uleb(bytes, end, &pos, &maximum) ||
                    minimum > MAX_TABLE_ENTRIES || maximum > MAX_TABLE_ENTRIES) {
                    snprintf(error, error_size, "WASM tables require a declared maximum of at most 4096");
                    return 0;
                }
            }
            if (pos != end) {
                snprintf(error, error_size, "Malformed WASM table section");
                return 0;
            }
        }
        pos = end;
    }
    return pos == size;
}

static NativeInstance *
lookup_instance(uint64_t id)
{
    NativeInstance *found = NULL;
    pthread_mutex_lock(&g_registry_lock);
    for (NativeInstance *it = g_registry; it; it = it->next) {
        if (it->id == id) {
            pthread_mutex_lock(&it->lock);
            if (!it->closing) {
                it->references++;
                found = it;
            }
            pthread_mutex_unlock(&it->lock);
            break;
        }
    }
    pthread_mutex_unlock(&g_registry_lock);
    return found;
}

static void
release_instance(NativeInstance *instance)
{
    pthread_mutex_lock(&instance->lock);
    if (instance->references > 0)
        instance->references--;
    pthread_cond_broadcast(&instance->changed);
    pthread_mutex_unlock(&instance->lock);
}

static int
memory_bounds(NativeInstance *instance, uint32_t offset, uint32_t length)
{
    wasm_memory_inst_t memory = wasm_runtime_get_default_memory(instance->module_inst);
    if (!memory)
        return length == 0 && offset == 0;
    uint64_t size = wasm_memory_get_cur_page_count(memory) * 65536ULL;
    return (uint64_t)offset <= size && (uint64_t)length <= size - offset &&
           wasm_runtime_validate_app_addr(instance->module_inst, offset, length);
}

static void
destroy_instance_in_thread_env(NativeInstance *instance)
{
    if (instance->module_inst)
        wasm_runtime_deinstantiate(instance->module_inst);
    release_parsed_module(instance->parsed);
    if (instance->instance_slot_reserved)
        release_instance_slot();
    pthread_cond_destroy(&instance->changed);
    pthread_mutex_destroy(&instance->lock);
    free(instance);
}

static void
destroy_instance(NativeInstance *instance)
{
    /* Prefer a leak to freeing the instance/module if WAMR cannot register this thread. */
    if (!thread_env_enter())
        return;
    destroy_instance_in_thread_env(instance);
    thread_env_leave();
}

static jlong
native_create(JNIEnv *env, jclass cls, jbyteArray input, jbyteArray java_digest)
{
    (void)cls;
    if (!input)
        return throw_exception(env, "java/lang/IllegalArgumentException", "WASM bytes are null"), 0;
    if (!java_digest || (*env)->GetArrayLength(env, java_digest) != MODULE_DIGEST_BYTES)
        return throw_exception(env, "java/lang/IllegalArgumentException", "Invalid SHA-256 module digest"), 0;
    uint8_t digest[MODULE_DIGEST_BYTES];
    (*env)->GetByteArrayRegion(env, java_digest, 0, MODULE_DIGEST_BYTES, (jbyte *)digest);
    if ((*env)->ExceptionCheck(env))
        return 0;
    jsize length = (*env)->GetArrayLength(env, input);
    if (length <= 0 || (uint32_t)length > MAX_WASM_BYTES)
        return throw_exception(env, "java/lang/IllegalArgumentException", "WASM module must be 1 byte to 4 MiB"), 0;
    uint8_t *bytes = (uint8_t *)malloc((size_t)length);
    if (!bytes)
        return throw_exception(env, "java/lang/OutOfMemoryError", "Cannot allocate WASM binary"), 0;
    (*env)->GetByteArrayRegion(env, input, 0, length, (jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) {
        free(bytes);
        return 0;
    }
    char error[ERROR_BYTES] = { 0 };
    if (!preflight_wasm(bytes, (uint32_t)length, error, sizeof(error))) {
        free(bytes);
        return throw_exception(env, "java/lang/IllegalArgumentException", error), 0;
    }
    pthread_once(&g_runtime_once, init_runtime_once);
    if (!g_runtime_ok) {
        free(bytes);
        return throw_exception(env, "java/lang/IllegalStateException", "WAMR runtime initialization failed"), 0;
    }
    if (!thread_env_enter()) {
        free(bytes);
        return throw_exception(env, "java/lang/IllegalStateException", "WAMR thread environment initialization failed"), 0;
    }
    NativeInstance *instance = (NativeInstance *)calloc(1, sizeof(*instance));
    if (!instance) {
        thread_env_leave(); free(bytes);
        return throw_exception(env, "java/lang/OutOfMemoryError", "Cannot allocate WASM instance"), 0;
    }
    pthread_mutex_init(&instance->lock, NULL);
    pthread_cond_init(&instance->changed, NULL);
    instance->references = 1; /* registry ownership */
    instance->parsed = acquire_parsed_module(bytes, (uint32_t)length, digest, error, sizeof(error));
    if (!instance->parsed) {
        destroy_instance_in_thread_env(instance); thread_env_leave();
        return throw_exception(env, "java/lang/IllegalArgumentException", error), 0;
    }
    instance->module = instance->parsed->module;
    if (wasm_runtime_get_import_count(instance->module) != 0) {
        destroy_instance_in_thread_env(instance); thread_env_leave();
        return throw_exception(env, "java/lang/IllegalArgumentException", "WASM imports are not allowed"), 0;
    }
    int32_t export_count = wasm_runtime_get_export_count(instance->module);
    for (int32_t i = 0; i < export_count; i++) {
        wasm_export_t export_info;
        wasm_runtime_get_export_type(instance->module, i, &export_info);
        if (export_info.name &&
            (!strcmp(export_info.name, "__post_instantiate") ||
             !strcmp(export_info.name, "__wasm_call_ctors") ||
             !strcmp(export_info.name, "_initialize"))) {
            destroy_instance_in_thread_env(instance); thread_env_leave();
            return throw_exception(env, "java/lang/IllegalArgumentException", "WASM implicit initialization exports are not allowed"), 0;
        }
    }
    InstantiationArgs args = { WASM_STACK_BYTES, 0, MAX_MEMORY_PAGES };
    if (!reserve_instance_slot()) {
        destroy_instance_in_thread_env(instance); thread_env_leave();
        return throw_exception(env, "java/lang/IllegalStateException",
                               "WASM process-wide instance limit (16) reached"), 0;
    }
    instance->instance_slot_reserved = 1;
    instance->module_inst = wasm_runtime_instantiate_ex(instance->module, &args, error, sizeof(error));
    if (!instance->module_inst) {
        destroy_instance_in_thread_env(instance); thread_env_leave();
        return throw_exception(env, "java/lang/IllegalArgumentException", error), 0;
    }
    thread_env_leave();
    pthread_mutex_lock(&g_registry_lock);
    instance->id = g_next_id++;
    if (instance->id == 0) instance->id = g_next_id++;
    instance->next = g_registry;
    g_registry = instance;
    pthread_mutex_unlock(&g_registry_lock);
    return (jlong)instance->id;
}

static void
native_close(JNIEnv *env, jclass cls, jlong raw_id)
{
    (void)env; (void)cls;
    uint64_t id = (uint64_t)raw_id;
    NativeInstance *instance = NULL;
    pthread_mutex_lock(&g_registry_lock);
    NativeInstance **link = &g_registry;
    while (*link) {
        if ((*link)->id == id) {
            instance = *link;
            pthread_mutex_lock(&instance->lock);
            instance->references++; /* close-operation lease */
            instance->closing = 1;
            *link = instance->next;
            instance->references--; /* remove registry ownership */
            if (instance->running) {
                instance->cancelled = 1;
                wasm_runtime_terminate(instance->module_inst);
            }
            pthread_mutex_unlock(&instance->lock);
            break;
        }
        link = &(*link)->next;
    }
    pthread_mutex_unlock(&g_registry_lock);
    if (!instance)
        return;
    pthread_mutex_lock(&instance->lock);
    while (instance->active_ops != 0 || instance->references != 1)
        pthread_cond_wait(&instance->changed, &instance->lock);
    instance->references = 0;
    pthread_mutex_unlock(&instance->lock);
    destroy_instance(instance);
}

static void
native_terminate(JNIEnv *env, jclass cls, jlong raw_id)
{
    (void)env; (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance)
        return;
    pthread_mutex_lock(&instance->lock);
    if (!instance->closing) {
        instance->cancelled = 1;
        if (instance->running)
            wasm_runtime_terminate(instance->module_inst);
    }
    pthread_mutex_unlock(&instance->lock);
    release_instance(instance);
}

static jlongArray
native_call(JNIEnv *env, jclass cls, jlong raw_id, jstring export_name,
            jint fuel, jint result_kind, jintArray java_kinds, jlongArray java_args)
{
    (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance)
        return throw_exception(env, "java/lang/IllegalStateException", "WASM module is closed"), NULL;
    const char *name = (*env)->GetStringUTFChars(env, export_name, NULL);
    if (!name) { release_instance(instance); return NULL; }
    jsize argc = (*env)->GetArrayLength(env, java_kinds);
    jsize values_len = (*env)->GetArrayLength(env, java_args);
    if (argc > MAX_CALL_ARGS || argc != values_len) {
        (*env)->ReleaseStringUTFChars(env, export_name, name); release_instance(instance);
        return throw_exception(env, "java/lang/IllegalArgumentException", "WASM call accepts at most 16 matching arguments"), NULL;
    }
    jint kinds[MAX_CALL_ARGS] = { 0 };
    jlong raw_args[MAX_CALL_ARGS] = { 0 };
    if (argc) {
        (*env)->GetIntArrayRegion(env, java_kinds, 0, argc, kinds);
        (*env)->GetLongArrayRegion(env, java_args, 0, argc, raw_args);
    }
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ReleaseStringUTFChars(env, export_name, name); release_instance(instance); return NULL;
    }
    pthread_mutex_lock(&instance->lock);
    if (instance->closing || instance->cancelled || instance->running) {
        pthread_mutex_unlock(&instance->lock);
        (*env)->ReleaseStringUTFChars(env, export_name, name); release_instance(instance);
        return throw_exception(env, "java/lang/IllegalStateException", "WASM instance is closed, cancelled, or busy"), NULL;
    }
    instance->running = 1;
    instance->active_ops++;
    pthread_mutex_unlock(&instance->lock);

    jlongArray output = NULL;
    char error[ERROR_BYTES] = { 0 };
    wasm_exec_env_t exec_env = NULL;
    if (!thread_env_enter()) {
        snprintf(error, sizeof(error), "WAMR thread environment initialization failed");
        goto done;
    }
    exec_env = wasm_runtime_create_exec_env(instance->module_inst, WASM_STACK_BYTES);
    if (!exec_env) {
        snprintf(error, sizeof(error), "Cannot create WAMR execution environment");
        thread_env_leave();
        goto done;
    }
    wasm_function_inst_t function = wasm_runtime_lookup_function(instance->module_inst, name);
    if (!function) {
        snprintf(error, sizeof(error), "WASM export is not a function: %.180s", name);
        goto call_done;
    }
    uint32_t param_count = wasm_func_get_param_count(function, instance->module_inst);
    uint32_t result_count = wasm_func_get_result_count(function, instance->module_inst);
    if (param_count != (uint32_t)argc || result_count != (result_kind < 0 ? 0U : 1U)) {
        snprintf(error, sizeof(error), "WASM export signature does not match arguments/result");
        goto call_done;
    }
    wasm_valkind_t param_types[MAX_CALL_ARGS];
    wasm_valkind_t result_type = WASM_I32;
    wasm_func_get_param_types(function, instance->module_inst, param_types);
    if (result_count) wasm_func_get_result_types(function, instance->module_inst, &result_type);
    wasm_val_t args[MAX_CALL_ARGS];
    wasm_val_t result;
    memset(args, 0, sizeof(args));
    memset(&result, 0, sizeof(result));
    for (jsize i = 0; i < argc; i++) {
        if (kinds[i] < 0 || kinds[i] > 3) {
            snprintf(error, sizeof(error), "Unsupported WASM argument type");
            goto call_done;
        }
        wasm_valkind_t kind = (wasm_valkind_t)kinds[i];
        if (param_types[i] != kind) {
            snprintf(error, sizeof(error), "WASM argument type mismatch at index %d", (int)i);
            goto call_done;
        }
        args[i].kind = kind;
        switch (kind) {
        case WASM_I32: args[i].of.i32 = (int32_t)raw_args[i]; break;
        case WASM_I64: args[i].of.i64 = (int64_t)raw_args[i]; break;
        case WASM_F32: { uint32_t bits = (uint32_t)raw_args[i]; memcpy(&args[i].of.f32, &bits, 4); break; }
        case WASM_F64: { uint64_t bits = (uint64_t)raw_args[i]; memcpy(&args[i].of.f64, &bits, 8); break; }
        default: snprintf(error, sizeof(error), "Unsupported WASM argument type"); goto call_done;
        }
    }
    if (result_count && result_type != (wasm_valkind_t)result_kind) {
        snprintf(error, sizeof(error), "WASM export result type mismatch");
        goto call_done;
    }
    /* Clear a prior call's trap only while serialized with terminate/close.
     * Once `running` is published, cancellation may set a fresh exception at
     * any point; never clear it after that signal has won the race. */
    pthread_mutex_lock(&instance->lock);
    if (instance->closing || instance->cancelled) {
        pthread_mutex_unlock(&instance->lock);
        snprintf(error, sizeof(error), "WASM call cancelled before execution");
        goto call_done;
    }
    wasm_runtime_clear_exception(instance->module_inst);
    pthread_mutex_unlock(&instance->lock);
    if (fuel <= 0 || fuel > 500000000) {
        snprintf(error, sizeof(error), "WASM instruction budget is invalid");
        goto call_done;
    }
    wasm_runtime_set_instruction_count_limit(exec_env, fuel);
    if (!wasm_runtime_call_wasm_a(exec_env, function, result_count, result_count ? &result : NULL,
                                  (uint32_t)argc, argc ? args : NULL)) {
        if (!wasm_runtime_copy_exception(instance->module_inst, error))
            snprintf(error, sizeof(error), "WASM call failed");
        goto call_done;
    }
    output = (*env)->NewLongArray(env, result_count ? 1 : 0);
    if (output && result_count) {
        jlong encoded = 0;
        switch (result.kind) {
        case WASM_I32: encoded = result.of.i32; break;
        case WASM_I64: encoded = result.of.i64; break;
        case WASM_F32: { uint32_t bits; memcpy(&bits, &result.of.f32, 4); encoded = bits; break; }
        case WASM_F64: { uint64_t bits; memcpy(&bits, &result.of.f64, 8); encoded = (jlong)bits; break; }
        default: snprintf(error, sizeof(error), "Unsupported WASM result type"); break;
        }
        (*env)->SetLongArrayRegion(env, output, 0, 1, &encoded);
    }
call_done:
    wasm_runtime_destroy_exec_env(exec_env);
    thread_env_leave();
done:
    pthread_mutex_lock(&instance->lock);
    instance->running = 0;
    instance->active_ops--;
    pthread_cond_broadcast(&instance->changed);
    pthread_mutex_unlock(&instance->lock);
    (*env)->ReleaseStringUTFChars(env, export_name, name);
    release_instance(instance);
    if (error[0]) {
        if (output) (*env)->DeleteLocalRef(env, output);
        throw_exception(env, "java/lang/IllegalStateException", error);
        return NULL;
    }
    return output;
}

static jobjectArray
native_exports(JNIEnv *env, jclass cls, jlong raw_id)
{
    (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance)
        return throw_exception(env, "java/lang/IllegalStateException", "WASM module is closed"), NULL;
    pthread_mutex_lock(&instance->lock);
    int32_t count = wasm_runtime_get_export_count(instance->module);
    int32_t functions = 0;
    for (int32_t i = 0; i < count; i++) {
        wasm_export_t info; wasm_runtime_get_export_type(instance->module, i, &info);
        if (info.kind == WASM_IMPORT_EXPORT_KIND_FUNC) functions++;
    }
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    jobjectArray array = (*env)->NewObjectArray(env, functions, string_class, NULL);
    int32_t out = 0;
    for (int32_t i = 0; array && i < count; i++) {
        wasm_export_t info; wasm_runtime_get_export_type(instance->module, i, &info);
        if (info.kind == WASM_IMPORT_EXPORT_KIND_FUNC) {
            jstring name = (*env)->NewStringUTF(env, info.name ? info.name : "");
            (*env)->SetObjectArrayElement(env, array, out++, name);
            (*env)->DeleteLocalRef(env, name);
        }
    }
    pthread_mutex_unlock(&instance->lock);
    release_instance(instance);
    return array;
}

static jint
native_memory_size(JNIEnv *env, jclass cls, jlong raw_id)
{
    (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance) return throw_exception(env, "java/lang/IllegalStateException", "WASM module is closed"), 0;
    pthread_mutex_lock(&instance->lock);
    if (instance->running) {
        pthread_mutex_unlock(&instance->lock); release_instance(instance);
        return throw_exception(env, "java/lang/IllegalStateException", "WASM memory is busy"), 0;
    }
    wasm_memory_inst_t memory = wasm_runtime_get_default_memory(instance->module_inst);
    uint64_t size = memory ? wasm_memory_get_cur_page_count(memory) * 65536ULL : 0;
    pthread_mutex_unlock(&instance->lock); release_instance(instance);
    if (size > INT32_MAX) return throw_exception(env, "java/lang/IllegalStateException", "WASM memory size overflow"), 0;
    return (jint)size;
}

static jlongArray
native_cache_stats(JNIEnv *env, jclass cls)
{
    (void)cls;
    jlong values[4];
    pthread_mutex_lock(&g_module_cache_lock);
    values[0] = (jlong)g_module_cache_entries;
    values[1] = (jlong)g_module_cache_hits;
    values[2] = (jlong)g_module_cache_misses;
    values[3] = (jlong)g_module_cache_bytes;
    pthread_mutex_unlock(&g_module_cache_lock);
    jlongArray result = (*env)->NewLongArray(env, 4);
    if (result)
        (*env)->SetLongArrayRegion(env, result, 0, 4, values);
    return result;
}

static jbyteArray
native_read_bytes(JNIEnv *env, jclass cls, jlong raw_id, jint offset, jint length)
{
    (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance) return throw_exception(env, "java/lang/IllegalStateException", "WASM module is closed"), NULL;
    if (offset < 0 || length < 0 || length > (jint)MAX_MEMORY_PAGES * 65536) {
        release_instance(instance); return throw_exception(env, "java/lang/IllegalArgumentException", "Invalid WASM memory range"), NULL;
    }
    pthread_mutex_lock(&instance->lock);
    if (instance->running || !memory_bounds(instance, (uint32_t)offset, (uint32_t)length)) {
        pthread_mutex_unlock(&instance->lock); release_instance(instance);
        return throw_exception(env, "java/lang/IndexOutOfBoundsException", "WASM memory read is out of bounds or busy"), NULL;
    }
    jbyteArray result = (*env)->NewByteArray(env, length);
    if (result && length) {
        uint8_t *native = (uint8_t *)wasm_runtime_addr_app_to_native(instance->module_inst, (uint32_t)offset);
        if (native) (*env)->SetByteArrayRegion(env, result, 0, length, (jbyte *)native);
        else { (*env)->DeleteLocalRef(env, result); result = NULL; throw_exception(env, "java/lang/IndexOutOfBoundsException", "Invalid WASM memory address"); }
    }
    pthread_mutex_unlock(&instance->lock); release_instance(instance);
    return result;
}

static jint
native_write_bytes(JNIEnv *env, jclass cls, jlong raw_id, jint offset, jbyteArray input)
{
    (void)cls;
    NativeInstance *instance = lookup_instance((uint64_t)raw_id);
    if (!instance) return throw_exception(env, "java/lang/IllegalStateException", "WASM module is closed"), -1;
    jsize length = (*env)->GetArrayLength(env, input);
    if (offset < 0 || length < 0 || length > (jint)MAX_MEMORY_PAGES * 65536) {
        release_instance(instance); return throw_exception(env, "java/lang/IllegalArgumentException", "Invalid WASM memory range"), -1;
    }
    pthread_mutex_lock(&instance->lock);
    if (instance->running || !memory_bounds(instance, (uint32_t)offset, (uint32_t)length)) {
        pthread_mutex_unlock(&instance->lock); release_instance(instance);
        return throw_exception(env, "java/lang/IndexOutOfBoundsException", "WASM memory write is out of bounds or busy"), -1;
    }
    if (length) {
        uint8_t *native = (uint8_t *)wasm_runtime_addr_app_to_native(instance->module_inst, (uint32_t)offset);
        if (native) (*env)->GetByteArrayRegion(env, input, 0, length, (jbyte *)native);
        else { pthread_mutex_unlock(&instance->lock); release_instance(instance); return throw_exception(env, "java/lang/IndexOutOfBoundsException", "Invalid WASM memory address"), -1; }
    }
    pthread_mutex_unlock(&instance->lock); release_instance(instance);
    return length;
}

static JNINativeMethod methods[] = {
    { "nativeCreate", "([B[B)J", (void *)native_create },
    { "nativeClose", "(J)V", (void *)native_close },
    { "nativeTerminate", "(J)V", (void *)native_terminate },
    { "nativeCall", "(JLjava/lang/String;II[I[J)[J", (void *)native_call },
    { "nativeExports", "(J)[Ljava/lang/String;", (void *)native_exports },
    { "nativeMemorySize", "(J)I", (void *)native_memory_size },
    { "nativeCacheStats", "()[J", (void *)native_cache_stats },
    { "nativeReadBytes", "(JII)[B", (void *)native_read_bytes },
    { "nativeWriteBytes", "(JI[B)I", (void *)native_write_bytes },
};

JNIEXPORT jint JNICALL
JNI_OnLoad(JavaVM *vm, void *reserved)
{
    (void)reserved;
    JNIEnv *env = NULL;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK)
        return JNI_ERR;
    jclass cls = (*env)->FindClass(env, "io/legado/app/help/wasm/WasmNative");
    if (!cls || (*env)->RegisterNatives(env, cls, methods, sizeof(methods) / sizeof(methods[0])) != JNI_OK)
        return JNI_ERR;
    return JNI_VERSION_1_6;
}
