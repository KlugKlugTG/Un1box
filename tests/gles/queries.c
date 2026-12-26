/* Occlusion queries: the GPU counts where it can, the bridge answers where it cannot.
 *
 * The guest's glGenQueries/glBeginQuery/glEndQuery/glGetQuery*Object* arrive as ids
 * 634-641. Three hosts have to serve them and only one has the entry points:
 * desktop GL and platform GLES 2/3 count samples on the GPU (GLES_QUERY_HARDWARE 1),
 * while ANGLE runs an ES1 context and EAGL is the guest's own ES 1.1 context, where
 * glGenQueries is not in the headers and calling it would land on a NULL slot
 * (GLES_QUERY_HARDWARE 0). Before 0021 that second case was not merely unanswered,
 * it was `UNHANDLED glGenQueries (id 634) -- returning 0`: names of 0, and a guest
 * that culls with them draws everything or crashes.
 *
 * The cases drive gles_query_* and gles_queries_free(), sliced out of
 * hw/arm/gles-queries.h, in both configurations:
 *
 *   names    generated names are non-zero and distinct, isQuery answers for them
 *            and not for a name the guest never got; the argument checks refuse
 *            n < 0, n > 4096, an unknown target and an unknown pname
 *   order    begin refuses an active query, the result of a query that has not
 *            ended is INVALID_OPERATION, delete during a query keeps it alive
 *            until the end, and freeing the context releases what is left
 *   answers  available as soon as the query ends; software says samples passed,
 *            the quantifier cases answer 1, and GL_QUERY_COUNTER_BITS is the
 *            host's own number when the host is asked
 *   silence  with GLES_QUERY_HARDWARE 0 not one gl* entry point is called: that
 *            is what makes the ANGLE and EAGL builds safe
 *
 * SLICE engine hw/arm/gles-queries.h fn gles_query_boolean gles_query_target gles_query_combine gles_query_active gles_query_pause gles_query_resume gles_query_call gles_queries_free
 * CFLAGS -Wall -Wextra -Werror -Wno-unused-function -Wno-unused-variable -Wno-unused-parameter
 */
#include <limits.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifndef GLES_QUERY_HARDWARE
#error "build this twice: -DGLES_QUERY_HARDWARE=0 and -DGLES_QUERY_HARDWARE=1"
#endif

typedef uint32_t GLenum, GLuint;
typedef int32_t GLint;

#define MIN(a, b) ((a) < (b) ? (a) : (b))
#define ARRAY_SIZE(a) (sizeof(a) / sizeof((a)[0]))

/* The enums, spelled out: these headers are the ES1 ones, which predate them. */
#define GL_SAMPLES_PASSED 0x8914
#define GL_ANY_SAMPLES_PASSED 0x8c2f
#define GL_ANY_SAMPLES_PASSED_CONSERVATIVE 0x8d6a
#define GL_CURRENT_QUERY 0x8865
#define GL_QUERY_COUNTER_BITS 0x8864
#define GL_QUERY_RESULT 0x8866
#define GL_QUERY_RESULT_AVAILABLE 0x8867
#define GL_NO_ERROR 0
#define GL_INVALID_ENUM 0x0500
#define GL_INVALID_VALUE 0x0501
#define GL_INVALID_OPERATION 0x0502
#define GL_OUT_OF_MEMORY 0x0505
#define GL_TEXTURE_2D 0x0de1

typedef struct CPUState CPUState;

/* --- glib, reduced to the hash table and the allocation macros --- */
typedef void *gpointer;
typedef void (*GDestroyNotify)(void *);
#define g_direct_hash NULL
#define g_direct_equal NULL
#define GUINT_TO_POINTER(u) ((void *)(uintptr_t)(u))

/* The engine refuses a table of more than 16384 names, and a case here asks for
 * 512 at once, so the shim's table is sized for the engine's limit rather than
 * for a handful: a full table must not turn a lookup into a walk of the ring. */
#define SLOTS 20480
typedef struct { void *key; void *val; bool used; } HSlot;
typedef struct { HSlot slot[SLOTS]; GDestroyNotify destroy; unsigned size; } GHashTable;
typedef struct { GHashTable *table; unsigned at; } GHashTableIter;

static unsigned hash_of(uintptr_t key)
{
    key *= 0x9E3779B97F4A7C15ull;
    return (unsigned)(key >> 47) & (SLOTS - 1);
}

static GHashTable *g_hash_table_new_full(void *hash, void *equal, GDestroyNotify key_destroy,
                                        GDestroyNotify value_destroy)
{
    (void)hash; (void)equal; (void)key_destroy;
    GHashTable *table = calloc(1, sizeof(*table));
    table->destroy = value_destroy;
    return table;
}

static void *g_hash_table_lookup(GHashTable *table, void *key)
{
    unsigned i = hash_of((uintptr_t)key);
    for (unsigned n = 0; n < SLOTS; n++, i = (i + 1) & (SLOTS - 1)) {
        if (!table->slot[i].used) {
            return NULL;
        }
        if (table->slot[i].key == key) {
            return table->slot[i].val;
        }
    }
    return NULL;
}

static bool g_hash_table_contains(GHashTable *table, void *key)
{
    return g_hash_table_lookup(table, key) != NULL;
}

static unsigned g_hash_table_size(GHashTable *table)
{
    return table->size;
}

static void g_hash_table_insert(GHashTable *table, void *key, void *val)
{
    unsigned i = hash_of((uintptr_t)key);
    while (table->slot[i].used && table->slot[i].key != key) {
        i = (i + 1) & (SLOTS - 1);
    }
    if (table->slot[i].used && table->destroy && table->slot[i].val != val) {
        table->destroy(table->slot[i].val);
    } else if (!table->slot[i].used) {
        table->size++;
    }
    table->slot[i].key = key;
    table->slot[i].val = val;
    table->slot[i].used = true;
}

/* Removes the entry and destroys its value. */
static bool g_hash_table_remove(GHashTable *table, void *key)
{
    unsigned i = hash_of((uintptr_t)key);
    for (unsigned n = 0; n < SLOTS; n++, i = (i + 1) & (SLOTS - 1)) {
        if (!table->slot[i].used) {
            return false;
        }
        if (table->slot[i].key == key) {
            if (table->destroy) {
                table->destroy(table->slot[i].val);
            }
            table->slot[i].used = false;
            table->size--;
            return true;
        }
    }
    return false;
}

/* Removes the entry and leaves its value alone: glib's steal, which the delete
 * path uses to keep a query that is still running. */
static bool g_hash_table_steal(GHashTable *table, void *key)
{
    unsigned i = hash_of((uintptr_t)key);
    for (unsigned n = 0; n < SLOTS; n++, i = (i + 1) & (SLOTS - 1)) {
        if (!table->slot[i].used) {
            return false;
        }
        if (table->slot[i].key == key) {
            table->slot[i].used = false;
            table->size--;
            return true;
        }
    }
    return false;
}

static void g_hash_table_iter_init(GHashTableIter *iter, GHashTable *table)
{
    iter->table = table;
    iter->at = 0;
}

static bool g_hash_table_iter_next(GHashTableIter *iter, void **key, void **val)
{
    while (iter->at < SLOTS) {
        HSlot *slot = &iter->table->slot[iter->at++];
        if (slot->used) {
            if (key) { *key = slot->key; }
            if (val) { *val = slot->val; }
            return true;
        }
    }
    return false;
}

static void g_hash_table_destroy(GHashTable *table)
{
    for (unsigned i = 0; i < SLOTS; i++) {
        if (table->slot[i].used && table->destroy) {
            table->destroy(table->slot[i].val);
        }
    }
    free(table);
}

static void autofree_pointer(void *p)
{
    free(*(void **)p);
}

#define g_autofree __attribute__((cleanup(autofree_pointer)))
#define g_new0(T, n) ((T *)calloc((n), sizeof(T)))

/* A function rather than a macro: the header also hands it to the table as the
 * value destructor, and a function-like macro does not survive being named. */
static void g_free(void *p)
{
    free(p);
}

/* --- the host's GL entry points, counted: the software build must call none --- */
static unsigned gen_calls, delete_calls, begin_calls, end_calls, queryiv_calls, object_calls;
static GLuint host_next = 4000;
static GLenum host_error;
static GLuint host_samples = 7;

/* 0 until glEndQuery, then the count glGetQueryObjectuiv reports. */
static bool host_ended;

static void glGenQueries(GLuint n, GLuint *hosts)
{
    gen_calls++;
    for (GLuint i = 0; i < n; i++) {
        hosts[i] = ++host_next;
    }
}

static void glDeleteQueries(GLuint n, const GLuint *hosts)
{
    (void)n; (void)hosts;
    delete_calls++;
}

static void glBeginQuery(GLenum target, GLuint host)
{
    (void)target;
    begin_calls++;
    (void)host;
    host_ended = false;
}

static void glEndQuery(GLenum target)
{
    (void)target;
    end_calls++;
    host_ended = true;
}

static GLenum glGetError(void)
{
    GLenum error = host_error;
    host_error = GL_NO_ERROR;
    return error;
}

static void glGetQueryiv(GLenum target, GLenum pname, GLint *value)
{
    (void)target; (void)pname;
    queryiv_calls++;
    *value = 32;
}

static void glGetQueryObjectuiv(GLuint host, GLenum pname, GLuint *value)
{
    (void)host;
    object_calls++;
    *value = pname == GL_QUERY_RESULT_AVAILABLE ? !!host_ended
                                                : (host_ended ? host_samples : 0);
}

/* --- guest memory: the array the ids and results travel through --- */
static uint8_t guest[8192];

static uint32_t guest_get(uint32_t ptr)
{
    uint32_t value = 0;
    memcpy(&value, guest + ptr, sizeof(value));
    return value;
}

static void guest_put(uint32_t ptr, uint32_t value)
{
    memcpy(guest + ptr, &value, sizeof(value));
}

static void *gles_es2_fetch(CPUState *cpu, uint32_t ptr, uint64_t n)
{
    (void)cpu;
    if (!ptr || !n || n > 65536 || ptr + n * 4 > sizeof(guest)) {
        return NULL;
    }
    void *buf = calloc(n, 4);
    memcpy(buf, guest + ptr, n * 4);
    return buf;
}

static bool gles_es2_write(CPUState *cpu, uint32_t ptr, const void *data, size_t n)
{
    (void)cpu;
    if (!ptr || ptr + n > sizeof(guest)) {
        return false;
    }
    memcpy(guest + ptr, data, n);
    return true;
}

/* --- the query record and the host, matching hw/arm/gles-host.c --- */
typedef struct GLESQuery {
    GLuint host;
    GLenum target;
    bool begun, ended, restored;
    GLuint saved, partial;
} GLESQuery;

typedef struct {
    GHashTable *queries;
    uint32_t active_query;
    GLESQuery *deleted_query;
    uint32_t next_query;
    GLenum error;
} GLESHost;

static GLESHost gh_state;
#define gh (gh_state)

static int64_t gles_reject(GLenum error)
{
    if (!gh.error) {
        gh.error = error;
    }
    return -1;
}


/* The slices come after this setup, so the entry points they define are named here. */
static int64_t gles_query_call(CPUState *cpu, uint32_t slot, const uint32_t *a);
static void gles_queries_free(GLESHost *host);
static void gles_query_pause(void);
static void gles_query_resume(void);

/* ------------------------------------------------------------- cases ---- */
static int failures, checks;

#define CHECK(cond, ...) do { \
    checks++; \
    if (!(cond)) { failures++; printf("FAIL %s:%d ", __func__, __LINE__); printf(__VA_ARGS__); printf("\n"); } \
} while (0)

static void check_ok(int64_t result, const char *what)
{
    checks++;
    if (result != 0) {
        failures++;
        printf("FAIL %s returned %lld\n", what, (long long)result);
    }
}

static void check_refused(int64_t result, GLenum want, const char *what)
{
    checks++;
    if (result != -1 || gh.error != want) {
        failures++;
        printf("FAIL %s: returned %lld and error 0x%x, wanted -1 and 0x%x\n",
               what, (long long)result, gh.error, want);
    }
    gh.error = GL_NO_ERROR;
}

/* The ids land in the guest array at 64; the return value is the bridge's. */
static int64_t gen(CPUState *cpu, uint32_t n)
{
    uint32_t a[2] = { n, 64 };
    return gles_query_call(cpu, 634, a);
}

static int64_t begin(CPUState *cpu, GLenum target, uint32_t name)
{
    uint32_t a[2] = { target, name };
    return gles_query_call(cpu, 637, a);
}

static int64_t end(CPUState *cpu, GLenum target)
{
    uint32_t a[1] = { target };
    return gles_query_call(cpu, 638, a);
}

static int64_t delete(CPUState *cpu, uint32_t n)
{
    uint32_t a[2] = { n, 64 };
    return gles_query_call(cpu, 635, a);
}

static GLuint result(CPUState *cpu, uint32_t name, GLenum pname)
{
    uint32_t a[3] = { name, pname, 128 };
    check_ok(gles_query_call(cpu, 640, a), "glGetQueryObjectuiv");
    return guest_get(128);
}

static GLint queryiv(CPUState *cpu, GLenum target, GLenum pname)
{
    uint32_t a[3] = { target, pname, 128 };
    check_ok(gles_query_call(cpu, 639, a), "glGetQueryiv");
    return (GLint)guest_get(128);
}

static void free_host(void)
{
    if (gh.queries) {
        g_hash_table_destroy(gh.queries);
        gh.queries = NULL;
    }
    gh.active_query = 0;
    gh.deleted_query = NULL;
    gh.next_query = 0;
    gh.error = GL_NO_ERROR;
}

/* One query start to finish: the guest gets a name, it answers available only once
 * it has ended, and the answer is the conservative one. */
static void one_query_round_trip(void)
{
    CPUState *cpu = NULL;

    free_host();

    check_ok(gen(cpu, 1), "glGenQueries");
    GLuint name = guest_get(64);
    CHECK(name != 0, "glGenQueries handed back 0");
    check_ok(begin(cpu, GL_SAMPLES_PASSED, name), "glBeginQuery");
    check_refused(gles_query_call(cpu, 640, (uint32_t[]){ name, GL_QUERY_RESULT, 128 }),
                  GL_INVALID_OPERATION, "the result of a query that has not ended");
    check_ok(end(cpu, GL_SAMPLES_PASSED), "glEndQuery");
    CHECK(result(cpu, name, GL_QUERY_RESULT_AVAILABLE) == 1, "the result is not available after the end");
    GLuint samples = result(cpu, name, GL_QUERY_RESULT);
#if GLES_QUERY_HARDWARE
    CHECK(samples == host_samples, "the host counted %u samples, the guest read %u",
          host_samples, samples);
#else
    CHECK(samples == 1, "the software answer is %u, wanted samples passed", samples);
#endif
}

/* The quantifier targets are boolean; their result is 1 and their counter is one bit. */
static void boolean_query(void)
{
    CPUState *cpu = NULL;

    free_host();

    GLenum targets[] = { GL_ANY_SAMPLES_PASSED, GL_ANY_SAMPLES_PASSED_CONSERVATIVE };
    for (unsigned i = 0; i < ARRAY_SIZE(targets); i++) {
        /* One name per target: a query object keeps the target it was begun with. */
        check_ok(gen(cpu, 1), "glGenQueries");
        GLuint name = guest_get(64);
        check_ok(begin(cpu, targets[i], name), "glBeginQuery(quantifier)");
        check_ok(end(cpu, targets[i]), "glEndQuery(quantifier)");
        CHECK(result(cpu, name, GL_QUERY_RESULT) == 1, "a quantifier answered something other than 1");
        CHECK(queryiv(cpu, targets[i], GL_QUERY_COUNTER_BITS) == 1, "a quantifier reported more than one bit");
    }
    CHECK(queryiv(cpu, GL_SAMPLES_PASSED, GL_QUERY_COUNTER_BITS) >= 1,
          "a sample count reported no bits");
}

/* The refusals: what the bridge must not accept. */
static void refusals(void)
{
    CPUState *cpu = NULL;

    free_host();

    gh.error = GL_NO_ERROR;
    CHECK(gen(cpu, 0) == 0, "glGenQueries(0) failed");
    check_refused(gen(cpu, 4097), GL_INVALID_VALUE, "glGenQueries(4097)");
    check_refused(gen(cpu, 0xffffffffu), GL_INVALID_VALUE, "glGenQueries(-1)");
    check_refused(begin(cpu, GL_SAMPLES_PASSED, 999999), GL_INVALID_OPERATION,
                  "glBeginQuery on a name the guest was never given");
    check_refused(begin(cpu, GL_TEXTURE_2D, 1), GL_INVALID_ENUM,
                  "glBeginQuery on something that is not a query target");
    check_refused(gles_query_call(cpu, 641, (uint32_t[]){ 1, 0x1234, 128 }), GL_INVALID_ENUM,
                  "glGetQueryObjectui with an unknown pname");
    check_refused(end(cpu, GL_SAMPLES_PASSED), GL_INVALID_OPERATION, "glEndQuery with nothing active");
}

/* Generous batches: the guest asks for thousands of names at once. */
static void a_large_batch(void)
{
    CPUState *cpu = NULL;

    free_host();

    check_ok(gen(cpu, 512), "glGenQueries(512)");
    CHECK(g_hash_table_size(gh.queries) == 512, "the bridge kept %u of 512 names",
          g_hash_table_size(gh.queries));
    for (unsigned i = 0; i < 8; i++) {
        GLuint name = guest_get(64 + i * 4);
        CHECK(name != 0, "name %u of the batch is 0", i);
        CHECK(gles_query_call(cpu, 636, (uint32_t[]){ name }) == 1, "glIsQuery said no to a live name");
    }
    CHECK(gles_query_call(cpu, 636, (uint32_t[]){ host_next + 1 }) == 0,
          "glIsQuery said yes to a name that was never generated");
}

/* Deleting the name of a running query: the GL name goes, the count still arrives. */
static void delete_during_a_query(void)
{
    CPUState *cpu = NULL;

    free_host();

    check_ok(gen(cpu, 1), "glGenQueries");
    GLuint name = guest_get(64);
    check_ok(begin(cpu, GL_SAMPLES_PASSED, name), "glBeginQuery");
    check_ok(delete(cpu, 1), "glDeleteQueries of the running name");
    CHECK(gh.deleted_query != NULL, "the running query was not kept alive");
    CHECK(g_hash_table_size(gh.queries) == 0, "the deleted name is still in the table");
    check_ok(end(cpu, GL_SAMPLES_PASSED), "glEndQuery after the delete");
    CHECK(gh.deleted_query == NULL, "the kept query was not released at the end");
    check_refused(gles_query_call(cpu, 641, (uint32_t[]){ name, GL_QUERY_RESULT, 128 }),
                  GL_INVALID_OPERATION, "the result of a query whose name was deleted");
}

/* A host error at generation is the guest's error, and nothing is written. */
static void host_error_surfaces(void)
{
    CPUState *cpu = NULL;

    free_host();

    if (!GLES_QUERY_HARDWARE) {
        return;                     /* no host call, so nothing can fail there */
    }
    host_error = GL_OUT_OF_MEMORY;
    check_refused(gen(cpu, 4), GL_OUT_OF_MEMORY, "glGenQueries with the host out of memory");
    CHECK(g_hash_table_size(gh.queries) == 0, "names were kept after the host refused");
}

int main(void)
{
    CPUState *cpu = NULL;

    printf("%s queries: ", GLES_QUERY_HARDWARE ? "GPU" : "software");

    free_host();
    check_ok(gen(cpu, 2), "glGenQueries(2)");
    GLuint first = guest_get(64), second = guest_get(68);
    CHECK(first != 0 && second != 0 && first != second, "the names are %u and %u", first, second);
    CHECK(gles_query_call(cpu, 636, (uint32_t[]){ first }) == 1, "glIsQuery said no to a live name");
    CHECK(gles_query_call(cpu, 636, (uint32_t[]){ 0 }) == 0, "glIsQuery said yes to name 0");
    delete(cpu, 2);
    CHECK(g_hash_table_size(gh.queries) == 0, "the deleted names are still in the table");
    one_query_round_trip();
    boolean_query();
    refusals();
    a_large_batch();
    delete_during_a_query();
    host_error_surfaces();

#if GLES_QUERY_HARDWARE
    CHECK(gen_calls, "the GPU was never asked for a name");
    CHECK(delete_calls, "the GPU was never told to release a name");
    CHECK(begin_calls && end_calls, "the GPU was never asked to count");
#else
    /* The whole point of the patch: on ANGLE and EAGL this build must call none of
     * them, because those hosts do not have them. */
    CHECK(gen_calls == 0, "the software build called glGenQueries %u times", gen_calls);
    CHECK(delete_calls == 0, "the software build called glDeleteQueries %u times", delete_calls);
    CHECK(begin_calls == 0, "the software build called glBeginQuery %u times", begin_calls);
    CHECK(end_calls == 0, "the software build called glEndQuery %u times", end_calls);
    CHECK(queryiv_calls == 0, "the software build called glGetQueryiv %u times", queryiv_calls);
    CHECK(object_calls == 0, "the software build called glGetQueryObjectuiv %u times", object_calls);
#endif

    /* Freeing is idempotent and leaves nothing behind for the next context. */
    check_ok(gen(cpu, 1), "glGenQueries");
    gles_queries_free(&gh);
    CHECK(gh.queries == NULL, "the table survived the context");
    gles_queries_free(&gh);
    free_host();

    printf("%d checks, %d failed\n", checks, failures);
    return failures != 0;
}
