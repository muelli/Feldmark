// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include <jni.h>
#include <pthread.h>
#include <stdlib.h>
#include <string.h>

#include "pm3.h"
#include "ui.h"
#include "util.h"

// Text crosses as byte arrays: JNI strings use a modified UTF-8 that aborts on the client's emojis.

static JavaVM *g_vm;
static pthread_key_t g_attached;
static jmethodID g_on_output;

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
    jclass output = (*env)->FindClass(env, "io/github/muelli/feldmark/pm3/NativeClient$Output");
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
    return pm3_open(NULL) != NULL;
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
JNIEXPORT jboolean JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_isConnected(JNIEnv *env, jobject self) {
    return g_session.pm3_present ? JNI_TRUE : JNI_FALSE;
}
