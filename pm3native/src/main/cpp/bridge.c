// SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
// SPDX-License-Identifier: AGPL-3.0-or-later
#include <jni.h>
#include <netinet/in.h>
#include <netinet/tcp.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <unistd.h>

#include "comms.h"
#include "frames.h"
#include "pm3.h"
#include "pm3_cmd.h"
#include "ui.h"
#include "util.h"

// Text crosses as byte arrays: JNI strings use a modified UTF-8 that aborts on the client's emojis.

static JavaVM *g_vm;
static pthread_key_t g_attached;
static jmethodID g_on_output;
static jmethodID g_on_frame;
static jobject g_frames;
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
    if (g_on_output == NULL) {
        return JNI_ERR;
    }
    jclass frames = (*env)->FindClass(env, "io/github/muelli/feldmark/pm3/Native$Frames");
    if (frames == NULL) {
        return JNI_ERR;
    }
    g_on_frame = (*env)->GetMethodID(env, frames, "onFrame", "(Z[B)V");
    if ((g_on_frame == NULL) || (pthread_key_create(&g_attached, detach) != 0)) {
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

static void on_frame(bool sent, const uint8_t *data, size_t length) {
    JNIEnv *env = thread_env();
    if (env == NULL) {
        return;
    }
    jbyteArray bytes = (*env)->NewByteArray(env, (jsize)length);
    if (bytes != NULL) {
        (*env)->SetByteArrayRegion(env, bytes, 0, (jsize)length, (const jbyte *)data);
        (*env)->CallVoidMethod(env, g_frames, g_on_frame, sent ? JNI_TRUE : JNI_FALSE, bytes);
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
Java_io_github_muelli_feldmark_pm3_NativeClient_open(JNIEnv *env, jobject self, jbyteArray home, jobject frames) {
    char *path = to_c_string(env, home);
    if (path == NULL) {
        return JNI_FALSE;
    }
    setenv("HOME", path, 1);
    // Android starts a process in /, where it cannot write. The client puts files with a relative name here.
    bool entered = chdir(path) == 0;
    free(path);
    if (entered == false) {
        return JNI_FALSE;
    }
    // The app logs the output. The client's own log file would grow without limit.
    g_printAndLog &= (uint8_t)~PRINTANDLOG_LOG;
    kbd_set_hook(abort_requested);
    // The client stays open until the process ends.
    if (g_frames == NULL) {
        g_frames = (*env)->NewGlobalRef(env, frames);
        set_frame_hook(on_frame);
    }
    return pm3_open(NULL) != NULL;
}

// Tells the Proxmark that the session ends, and closes the port.
JNIEXPORT void JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_close(JNIEnv *env, jobject self) {
    pm3_close(pm3_get_current_dev());
}

// This and breakLoop are the only functions that may be called while `run` is running.
JNIEXPORT void JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_setAborting(JNIEnv *env, jobject self, jboolean aborting) {
    atomic_store(&g_abort_polls, 0);
    atomic_store(&g_aborting, aborting == JNI_TRUE);
}

// Skipped while a command of the client itself is on its way, because two threads must not wait for the send buffer.
JNIEXPORT void JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_breakLoop(JNIEnv *env, jobject self) {
    if (g_session.pm3_present && (IsCommunicationThreadDead() == false) && WaitForTxIdle(0)) {
        SendCommandNG(CMD_BREAK_LOOP, NULL, 0);
    }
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

// Without keepalive, a Proxmark that is switched off or out of range looks connected until the next command.
// The client does not give its socket away, so look for it: this process has no other network connection.
// The network stack of the wireless module answers, so the firmware never sees this.
JNIEXPORT jint JNICALL
Java_io_github_muelli_feldmark_pm3_NativeClient_keepAlive(JNIEnv *env, jobject self) {
    const int on = 1, idle_s = 10, interval_s = 5, probes = 4;
    jint count = 0;
    for (int fd = 0; fd < 1024; fd++) {
        struct sockaddr_storage peer;
        socklen_t length = sizeof(peer);
        if ((getpeername(fd, (struct sockaddr *)&peer, &length) != 0)
                || ((peer.ss_family != AF_INET) && (peer.ss_family != AF_INET6))) {
            continue;
        }
        if ((setsockopt(fd, IPPROTO_TCP, TCP_KEEPIDLE, &idle_s, sizeof(idle_s)) == 0)
                && (setsockopt(fd, IPPROTO_TCP, TCP_KEEPINTVL, &interval_s, sizeof(interval_s)) == 0)
                && (setsockopt(fd, IPPROTO_TCP, TCP_KEEPCNT, &probes, sizeof(probes)) == 0)
                && (setsockopt(fd, SOL_SOCKET, SO_KEEPALIVE, &on, sizeof(on)) == 0)) {
            count++;
        }
    }
    return count;
}
