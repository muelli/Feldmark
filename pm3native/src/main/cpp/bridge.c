// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include <jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>

#include "comms.h"
#include "pm3.h"
#include "ui.h"
#include "util.h"

// Text crosses as byte arrays: JNI strings use a modified UTF-8 that aborts on the client's emojis.

static JavaVM *g_vm;
static pthread_key_t g_attached;
static jmethodID g_on_output;
static atomic_bool g_aborting;
static atomic_uint g_abort_polls;

typedef struct {
    jobject output;
} stream_t;

static void detach(void *unused) {
    (*g_vm)->DetachCurrentThread(g_vm);
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved) {
    JNIEnv *env;
    if ((*vm)->GetEnv(vm, (void **)&env, JNI_VERSION_1_6) != JNI_OK) {
        return JNI_ERR;
    }
    jclass output = (*env)->FindClass(env, "io/github/muelli/feldmark/pm3/Native$Output");
    if (output == NULL) {
        return JNI_ERR;
    }
    g_on_output = (*env)->GetMethodID(env, output, "onOutput", "([B)V");
    if ((g_on_output == NULL) || (pthread_key_create(&g_attached, detach) != 0)) {
        return JNI_ERR;
    }
    g_vm = vm;
    return JNI_VERSION_1_6;
}

// The client may print from its own communication thread.
static JNIEnv *thread_env(void) {
    JNIEnv *env = NULL;
    if ((*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK) {
        return env;
    }
    JavaVMAttachArgs args = {JNI_VERSION_1_6, "pm3-comms", NULL};
    if ((*g_vm)->AttachCurrentThread(g_vm, &env, &args) != JNI_OK) {
        return NULL;
    }
    pthread_setspecific(g_attached, env);
    return env;
}

static void on_output(const char *text, void *ctx) {
    const stream_t *stream = ctx;
    JNIEnv *env = thread_env();
    if (env == NULL) {
        return;
    }
    jsize length = (jsize)strlen(text);
    jbyteArray bytes = (*env)->NewByteArray(env, length);
    if (bytes != NULL) {
        (*env)->SetByteArrayRegion(env, bytes, 0, length, (const jbyte *)text);
        (*env)->CallVoidMethod(env, stream->output, g_on_output, bytes);
        (*env)->DeleteLocalRef(env, bytes);
    }
    // No exception may stay pending while the client continues.
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionDescribe(env);
        (*env)->ExceptionClear(env);
    }
}

// The client asks this wherever its terminal version would look for a key press. True on every second
// call only: the terminal reports each press once, and a loop that drains presses must end.
static bool abort_requested(void) {
    return atomic_load(&g_aborting) && (atomic_fetch_add(&g_abort_polls, 1) % 2 == 0);
}

static char *to_c_string(JNIEnv *env, jbyteArray bytes) {
    jsize length = (*env)->GetArrayLength(env, bytes);
    char *text = malloc((size_t)length + 1);
    if (text != NULL) {
        (*env)->GetByteArrayRegion(env, bytes, 0, length, (jbyte *)text);
        text[length] = '\0';
    }
    return text;
}

// Starts the client offline. It keeps its settings and files below `home`.
JNIEXPORT jboolean JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_open(JNIEnv *env, jobject self, jbyteArray home) {
    char *path = to_c_string(env, home);
    if (path == NULL) {
        return JNI_FALSE;
    }
    setenv("HOME", path, 1);
    free(path);
    // The app logs the output. The client's own log file would grow without limit.
    g_printAndLog &= (uint8_t)~PRINTANDLOG_LOG;
    kbd_set_hook(abort_requested);
    return pm3_open(NULL) != NULL;
}

// Tells the Proxmark that the session ends, and closes the port.
JNIEXPORT void JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_close(JNIEnv *env, jobject self) {
    pm3_close(pm3_get_current_dev());
}

// The only function that may be called while `run` is running.
JNIEXPORT void JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_setAborting(JNIEnv *env, jobject self, jboolean aborting) {
    atomic_store(&g_abort_polls, 0);
    atomic_store(&g_aborting, aborting == JNI_TRUE);
}

JNIEXPORT jint JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_run(JNIEnv *env, jobject self, jbyteArray command, jobject output) {
    char *text = to_c_string(env, command);
    if (text == NULL) {
        return PM3_EMALLOC;
    }
    // Global: the communication thread uses it too.
    stream_t stream = {(*env)->NewGlobalRef(env, output)};
    int result = pm3_console_stream(pm3_get_current_dev(), text, on_output, &stream, true);
    (*env)->DeleteGlobalRef(env, stream.output);
    free(text);
    return result;
}

// `hw connect` reports success even when it could not open the port, so ask the session.
// The communication thread ends when the link breaks.
JNIEXPORT jboolean JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_isConnected(JNIEnv *env, jobject self) {
    return (g_session.pm3_present && (IsCommunicationThreadDead() == false)) ? JNI_TRUE : JNI_FALSE;
}
