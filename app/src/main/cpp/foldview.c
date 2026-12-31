// SPDX-License-Identifier: MIT
// The iPhone Duo's live fold view (HostedFoldView.java): session/fold.sock (AF_UNIX SOCK_SEQPACKET, beside display.sock).
// The app hands xnuhost three R,G,B,A buffers for each panel; while frames are wanted xnuhost copies each panel's frames
// into them and names the buffer, and the app gives it back once the GPU is done with it. All messages are struct
// xhd_message, 20 bytes little-endian:
//   XHV1 (engine, on connect)  a, b = the cover's size; c, d = the inner panel's
//   XHVB (app)                 a = panel << 8 | index, b = width, c = height, d = stride in bytes, with the dma-buf
//   XHVG (app)                 a = buffers a panel                  XHVA (engine)  a = that number, 0: refused
//   XHVW (app)                 a = 1 frames wanted, 0 not wanted
//   XHVP (engine)              a = panel, b = 1 on, 0 off: both after XHVW 1 and at each change while wanted
//   XHVS (engine)              a = panel << 8 | index, b = sequence: that buffer holds the panel's newest frame; c = 1: it is black
//   XHVR (app)                 a = panel << 8 | index, b = that sequence: the buffer may be written again
// The socket is in the guest's folder: nothing that comes over it is trusted.
#define _GNU_SOURCE
#include "hwbuf.h"
#include "xhd.h"
#include <android/hardware_buffer_jni.h>
#include <android/log.h>
#include <errno.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <unistd.h>

#define TAG "hosted"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define PANELS 2
#define BUFFERS 4
#define ANSWER_MS 3000
#define MIN_SIDE 64
#define MAX_SIDE 8192

struct fold {
  pthread_mutex_t lock;                 // fd: the UI thread sends while the reader closes it
  int fd, evfd;
  volatile int stop;
  uint32_t width[PANELS], height[PANELS];
  struct hwbuf buffers[PANELS][BUFFERS];  // kept across connections while the sizes stay
};

#define OF(handle) ((struct fold *)(intptr_t)(handle))

static void buffers_free(struct fold *f, int panel)
{
  for (int i = 0; i < BUFFERS; i++) {
    struct hwbuf *b = &f->buffers[panel][i];
    hwbuf_close_fd(b);
    if (b->buffer) AHardwareBuffer_release(b->buffer);
    b->buffer = NULL;
  }
}

static void disconnect(struct fold *f)
{
  pthread_mutex_lock(&f->lock);
  if (f->fd >= 0) close(f->fd);
  f->fd = -1;
  pthread_mutex_unlock(&f->lock);
}

// One message from the socket, waiting up to ms (< 0: for ever). 1 a whole message, 0 another length, -1 closed, stopped or late.
static int receive(struct fold *f, struct xhd_message *m, int ms)
{
  for (;;) {
    struct pollfd p[2] = { { f->fd, POLLIN, 0 }, { f->evfd, POLLIN, 0 } };
    int ready = poll(p, 2, ms);
    if (ready < 0 && errno == EINTR) continue;
    if (ready <= 0 || f->stop || (p[1].revents & POLLIN)) return -1;
    ssize_t n = recv(f->fd, m, sizeof *m, MSG_DONTWAIT);
    if (n < 0 && (errno == EAGAIN || errno == EINTR)) continue;
    if (n <= 0) return -1;
    return n == (ssize_t)sizeof *m;
  }
}

// A short message that never blocks (the UI thread sends them); dropped without a connection.
static void say(struct fold *f, const char kind[4], uint32_t a, uint32_t b)
{
  struct xhd_message m = { { kind[0], kind[1], kind[2], kind[3] }, a, b, 0, 0 };
  pthread_mutex_lock(&f->lock);
  if (f->fd >= 0 && send(f->fd, &m, sizeof m, MSG_NOSIGNAL | MSG_DONTWAIT) < 0) LOGE("fold: %.4s not sent: %s", m.magic, strerror(errno));
  pthread_mutex_unlock(&f->lock);
}

JNIEXPORT jlong JNICALL Java_com_asoft_ios_HostedFoldView_nNew(JNIEnv *env, jclass type)
{
  (void)env; (void)type;
  struct fold *f = calloc(1, sizeof *f);
  if (!f) return 0;
  f->fd = -1;
  f->evfd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
  if (f->evfd < 0) { free(f); return 0; }
  pthread_mutex_init(&f->lock, NULL);
  return (jlong)(intptr_t)f;
}

// Connects and reads the engine's hello: {cover w, cover h, inner w, inner h}, or NULL.
JNIEXPORT jintArray JNICALL Java_com_asoft_ios_HostedFoldView_nConnect(JNIEnv *env, jclass type, jlong handle, jstring socket_path, jint wait_ms)
{
  (void)type;
  struct fold *f = OF(handle);
  const char *path = (*env)->GetStringUTFChars(env, socket_path, NULL);
  if (!path) return NULL;
  int fd = xhd_connect(path, wait_ms, &f->stop);
  (*env)->ReleaseStringUTFChars(env, socket_path, path);
  if (fd < 0) return NULL;                  // no socket: an engine without the fold view, or no guest yet
  pthread_mutex_lock(&f->lock);
  f->fd = fd;
  pthread_mutex_unlock(&f->lock);
  struct xhd_message m;
  if (receive(f, &m, ANSWER_MS) != 1 || memcmp(m.magic, "XHV1", 4) || m.a < MIN_SIDE || m.a > MAX_SIDE || m.b < MIN_SIDE ||
      m.b > MAX_SIDE || m.c < MIN_SIDE || m.c > MAX_SIDE || m.d < MIN_SIDE || m.d > MAX_SIDE) {
    if (!f->stop) LOGE("fold: no usable hello");
    disconnect(f);
    return NULL;
  }
  const uint32_t w[PANELS] = { m.a, m.c }, h[PANELS] = { m.b, m.d };
  for (int p = 0; p < PANELS; p++) {
    if (f->width[p] != w[p] || f->height[p] != h[p]) buffers_free(f, p);
    f->width[p] = w[p];
    f->height[p] = h[p];
  }
  const jint values[4] = { (jint)m.a, (jint)m.b, (jint)m.c, (jint)m.d };
  jintArray array = (*env)->NewIntArray(env, 4);
  if (array) (*env)->SetIntArrayRegion(env, array, 0, 4, values);
  return array;
}

// Allocates (once) and offers the buffers; true when the engine took them.
JNIEXPORT jboolean JNICALL Java_com_asoft_ios_HostedFoldView_nOffer(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  struct fold *f = OF(handle);
  for (int p = 0; p < PANELS; p++) {
    for (int i = 0; i < BUFFERS; i++) {
      struct hwbuf *b = &f->buffers[p][i];
      if (!b->buffer) {
        char why[128];
        if (hwbuf_alloc(b, f->width[p], f->height[p], AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE,
                        why, sizeof why)) {
          LOGE("fold: buffer %d of panel %d: %s", i, p, why);
          return JNI_FALSE;
        }
      }
      // (the dma-buf stays open where it is ours: a new connection sends it again)
      struct xhd_message m = { { 'X', 'H', 'V', 'B' }, (uint32_t)p << 8 | (uint32_t)i, b->width, b->height, b->stride };
      int error = xhd_send_fd(f->fd, &m, b->fd);
      if (error) { LOGE("fold: buffer not sent: %s", strerror(-error)); return JNI_FALSE; }
    }
  }
  struct xhd_message go = { { 'X', 'H', 'V', 'G' }, BUFFERS, 0, 0, 0 };
  if (xhd_send_fd(f->fd, &go, -1)) return JNI_FALSE;
  for (;;) {
    struct xhd_message m;
    int got = receive(f, &m, ANSWER_MS);
    if (got < 0) return JNI_FALSE;
    if (got && !memcmp(m.magic, "XHVA", 4)) {
      if (m.a != BUFFERS) { LOGE("fold: the engine refused the buffers"); return JNI_FALSE; }
      LOGI("fold: connected, cover %ux%u, inner %ux%u, %d buffers each", f->width[0], f->height[0], f->width[1], f->height[1], BUFFERS);
      return JNI_TRUE;
    }
  }
}

JNIEXPORT jobject JNICALL Java_com_asoft_ios_HostedFoldView_nBuffer(JNIEnv *env, jclass type, jlong handle, jint panel, jint index)
{
  (void)type;
  struct fold *f = OF(handle);
  if (panel < 0 || panel >= PANELS || index < 0 || index >= BUFFERS || !f->buffers[panel][index].buffer) return NULL;
  return AHardwareBuffer_toHardwareBuffer(env, f->buffers[panel][index].buffer);
}

// Waits for the next message that says something (HostedFoldView.java): kind << 48 | panel << 40 | index << 32 | value,
// kind 0 a frame (value: its sequence; bit 52: it is black all over), kind 1 a panel's power (value: 1 on, 0 off); -1 when the connection is over.
// Messages of other kinds are ignored.
JNIEXPORT jlong JNICALL Java_com_asoft_ios_HostedFoldView_nRead(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  struct fold *f = OF(handle);
  for (;;) {
    struct xhd_message m;
    int got = receive(f, &m, -1);
    if (got < 0) return -1;
    if (!got) continue;
    if (!memcmp(m.magic, "XHVS", 4)) {
      uint32_t panel = m.a >> 8, index = m.a & 0xff;
      if (panel < PANELS && index < BUFFERS) return (jlong)((uint64_t)(m.c == 1) << 52 | (uint64_t)panel << 40 | (uint64_t)index << 32 | m.b);
    } else if (!memcmp(m.magic, "XHVP", 4) && m.a < PANELS && m.b <= 1) {
      return (jlong)(1ull << 48 | (uint64_t)m.a << 40 | m.b);
    }
  }
}

JNIEXPORT void JNICALL Java_com_asoft_ios_HostedFoldView_nWant(JNIEnv *env, jclass type, jlong handle, jboolean wanted)
{
  (void)env; (void)type;
  say(OF(handle), "XHVW", wanted ? 1 : 0, 0);
}

JNIEXPORT void JNICALL Java_com_asoft_ios_HostedFoldView_nRelease(JNIEnv *env, jclass type, jlong handle, jint panel, jint index, jint sequence)
{
  (void)env; (void)type;
  say(OF(handle), "XHVR", (uint32_t)panel << 8 | (uint32_t)index, (uint32_t)sequence);
}

JNIEXPORT void JNICALL Java_com_asoft_ios_HostedFoldView_nDisconnect(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  disconnect(OF(handle));
}

// Ends every wait of the reader thread, which then frees.
JNIEXPORT void JNICALL Java_com_asoft_ios_HostedFoldView_nStop(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  struct fold *f = OF(handle);
  f->stop = 1;
  uint64_t one = 1;
  if (write(f->evfd, &one, sizeof one) < 0) { }
}

JNIEXPORT void JNICALL Java_com_asoft_ios_HostedFoldView_nFree(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  struct fold *f = OF(handle);
  disconnect(f);
  for (int p = 0; p < PANELS; p++) buffers_free(f, p);
  close(f->evfd);
  pthread_mutex_destroy(&f->lock);
  free(f);
}
