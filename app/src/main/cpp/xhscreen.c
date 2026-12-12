// SPDX-License-Identifier: MIT
// libxhscreen.so: shows xnuhost's frames (display.sock, runtime/display/src/xhd.h) in a Surface.
// Adapted from runtime/display/src/jni.c's nRun, for the Java class com.asoft.ios.HostedScreen.
// Everything that comes over the socket is untrusted: xhd.c checks the hello; the copy is clipped to both
// the mapped frame and the locked buffer.
#define _GNU_SOURCE
#include "xhd.h"
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <android/surface_control.h>
#include <dlfcn.h>
#include <errno.h>
#include <jni.h>
#include <poll.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <time.h>
#include <unistd.h>

#define TAG "hosted"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define FORMAT_RGBA_8888 1
#define FORMAT_RGBX_8888 2
#define FORMAT_BGRA_8888 5              // HAL_PIXEL_FORMAT_BGRA_8888: the guest's bytes as they are
#define HELLO_WAIT_MS 3000
#define STAT_NS 5000000000ull

struct context {
  int fd, evfd;
  volatile int stop;
  struct xhd_frame frame;
  // The layer of the own-buffers path and the view's size it is fitted into; the UI thread changes the size while
  // the display thread runs, so both are under layer_lock.
  pthread_mutex_t layer_lock;
  ASurfaceControl *layer;
  uint32_t view_w, view_h;
  uint64_t frames, lock_ns, copy_ns, pixels;       // totals, read by nStats from another thread (atomics)
};

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static struct context *g_opening;                  // the context nOpen is waiting in, so nStop(0) can end that wait

static uint64_t now_ns(void)
{
  struct timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return (uint64_t)t.tv_sec * 1000000000ull + (uint64_t)t.tv_nsec;
}

static void request_stop(struct context *c)
{
  c->stop = 1;
  uint64_t one = 1;
  if (write(c->evfd, &one, sizeof one) < 0) { }
}

JNIEXPORT jlong JNICALL Java_com_asoft_ios_HostedScreen_nOpen(JNIEnv *env, jclass type, jstring socket_path, jint wait_ms)
{
  (void)type;
  const char *path = (*env)->GetStringUTFChars(env, socket_path, NULL);
  if (!path) return 0;
  struct context *c = calloc(1, sizeof *c);
  if (!c) { (*env)->ReleaseStringUTFChars(env, socket_path, path); return 0; }
  c->fd = -1;
  c->frame.memfd = -1;
  pthread_mutex_init(&c->layer_lock, NULL);
  c->evfd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
  if (c->evfd < 0) {
    LOGE("screen: eventfd: %s", strerror(errno));
    (*env)->ReleaseStringUTFChars(env, socket_path, path);
    pthread_mutex_destroy(&c->layer_lock);
    free(c);
    return 0;
  }
  pthread_mutex_lock(&g_lock);
  g_opening = c;
  pthread_mutex_unlock(&g_lock);

  int error = 0;
  int fd = xhd_connect(path, wait_ms, &c->stop);
  if (fd < 0) {
    error = -fd;
    if (!c->stop && error != ENOENT && error != ECONNREFUSED) LOGE("screen: %s: connect: %s", path, strerror(error));
  } else {
    c->fd = fd;
    struct pollfd p[2] = { { fd, POLLIN, 0 }, { c->evfd, POLLIN, 0 } };
    int ready;
    do ready = poll(p, 2, HELLO_WAIT_MS); while (ready < 0 && errno == EINTR);
    if (ready < 0) error = errno;
    else if (!ready) error = ETIMEDOUT;
    else if (c->stop || (p[1].revents & POLLIN)) error = ECANCELED;
    else error = -xhd_recv_hello(fd, &c->frame, 0);
    if (error && error != ECANCELED) LOGE("screen: %s: no usable hello: %s", path, strerror(error));
  }
  (*env)->ReleaseStringUTFChars(env, socket_path, path);
  pthread_mutex_lock(&g_lock);
  g_opening = NULL;
  pthread_mutex_unlock(&g_lock);
  if (error || fd < 0) {
    if (c->fd >= 0) close(c->fd);
    close(c->evfd);
    pthread_mutex_destroy(&c->layer_lock);
    free(c);
    return 0;
  }
  return (jlong)(intptr_t)c;
}

JNIEXPORT jintArray JNICALL Java_com_asoft_ios_HostedScreen_nInfo(JNIEnv *env, jclass type, jlong handle)
{
  (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  jint values[4] = { 0, 0, 0, 0 };
  if (c) { values[0] = (jint)c->frame.width; values[1] = (jint)c->frame.height; values[2] = (jint)c->frame.stride; values[3] = (jint)c->frame.format; }
  jintArray array = (*env)->NewIntArray(env, 4);
  if (array) (*env)->SetIntArrayRegion(env, array, 0, 4, values);
  return array;
}

JNIEXPORT jlongArray JNICALL Java_com_asoft_ios_HostedScreen_nStats(JNIEnv *env, jclass type, jlong handle)
{
  (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  jlong values[4] = { 0, 0, 0, 0 };
  if (c) {
    values[0] = (jlong)__atomic_load_n(&c->frames, __ATOMIC_RELAXED);
    values[1] = (jlong)__atomic_load_n(&c->lock_ns, __ATOMIC_RELAXED);
    values[2] = (jlong)__atomic_load_n(&c->copy_ns, __ATOMIC_RELAXED);
    values[3] = (jlong)__atomic_load_n(&c->pixels, __ATOMIC_RELAXED);
  }
  jlongArray array = (*env)->NewLongArray(env, 4);
  if (array) (*env)->SetLongArrayRegion(env, array, 0, 4, values);
  return array;
}

// handle 0: ends the wait of the nOpen that is running now, if any.
JNIEXPORT void JNICALL Java_com_asoft_ios_HostedScreen_nStop(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  if (handle) { request_stop((struct context *)(intptr_t)handle); return; }
  pthread_mutex_lock(&g_lock);
  if (g_opening) request_stop(g_opening);
  pthread_mutex_unlock(&g_lock);
}

JNIEXPORT void JNICALL Java_com_asoft_ios_HostedScreen_nClose(JNIEnv *env, jclass type, jlong handle)
{
  (void)env; (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  if (!c) return;
  if (c->fd >= 0) close(c->fd);
  if (c->evfd >= 0) close(c->evfd);
  xhd_frame_close(&c->frame);
  pthread_mutex_destroy(&c->layer_lock);
  free(c);
}

// Posts frames until the socket closes (0) or nStop (1); negative on an error.
// Pacing as in the reference: ANativeWindow_lock blocks until the next buffer is free, every flush that
// came meanwhile is one post.
JNIEXPORT jint JNICALL Java_com_asoft_ios_HostedScreen_nRun(JNIEnv *env, jclass type, jlong handle, jobject surface)
{
  (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  if (!c) return -1;
  const struct xhd_frame *f = &c->frame;
  ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
  if (!window) { LOGE("screen: no native window for the surface"); return -1; }
  // RGBX_8888, the SurfaceView's own format: Samsung Android 16's SurfaceFlinger aborts (SIGABRT, "Unable to
  // generate SkImage") when its RenderEngine composites a BGRA_8888 window as GL_TEXTURE_EXTERNAL_OES (#820,
  // S22/S23). xhd_copy's last argument still swaps the guest's B/R bytes for this format.
  int format = FORMAT_RGBX_8888;
  ANativeWindow_setBuffersGeometry(window, (int32_t)f->width, (int32_t)f->height, format);
  struct xhd_rect pending = { 0, 0, f->width, f->height };
  unsigned long frames = 0;
  int result = 0;
  // statistics of the current 5 s window
  uint64_t since = 0, w_frames = 0, w_lock = 0, w_lock_max = 0, w_copy = 0, w_copy_max = 0, w_pixels = 0;
  for (;;) {
    struct pollfd fds[2] = { { c->fd, POLLIN, 0 }, { c->evfd, POLLIN, 0 } };
    int ready = poll(fds, 2, pending.w ? 0 : -1);
    if (ready < 0 && errno != EINTR) { result = -3; break; }
    if (c->stop || (ready > 0 && (fds[1].revents & POLLIN))) { result = 1; break; }
    if (xhd_drain(c->fd, f, &pending) < 0) { result = 0; break; }
    if (!pending.w) continue;
    // The first posts fill whole buffers; after that the window copies back what the last frame had and
    // hands out the rectangle that has to be drawn (it may be larger than what was asked).
    ARect dirty = { (int32_t)pending.x, (int32_t)pending.y, (int32_t)(pending.x + pending.w), (int32_t)(pending.y + pending.h) };
    if (frames < 4) dirty = (ARect){ 0, 0, (int32_t)f->width, (int32_t)f->height };
    ANativeWindow_Buffer buffer;
    uint64_t t0 = now_ns();
    int error = ANativeWindow_lock(window, &buffer, &dirty);
    uint64_t t1 = now_ns();
    if (error) {
      if (frames == 0 && format != FORMAT_RGBX_8888) {        // no B,G,R,A buffers here: R,G,B,X and a swap
        LOGI("screen: no buffer in format %d (%d), using R,G,B,X", format, error);
        format = FORMAT_RGBX_8888;
        ANativeWindow_setBuffersGeometry(window, (int32_t)f->width, (int32_t)f->height, format);
        continue;
      }
      LOGE("screen: the surface's buffer could not be locked (%d)", error);
      result = -2;
      break;
    }
    if (buffer.format != FORMAT_BGRA_8888 && buffer.format != FORMAT_RGBX_8888 && buffer.format != FORMAT_RGBA_8888) {
      LOGE("screen: unusable buffer format %d", buffer.format);
      ANativeWindow_unlockAndPost(window);
      result = -4;
      break;
    }
    struct xhd_rect r = { 0, 0, 0, 0 };
    if (dirty.left < 0) dirty.left = 0;
    if (dirty.top < 0) dirty.top = 0;
    if (dirty.right > dirty.left && dirty.bottom > dirty.top) {
      r = (struct xhd_rect){ (uint32_t)dirty.left, (uint32_t)dirty.top, (uint32_t)(dirty.right - dirty.left), (uint32_t)(dirty.bottom - dirty.top) };
      uint32_t width = buffer.width > 0 && (uint32_t)buffer.width < f->width ? (uint32_t)buffer.width : f->width;
      uint32_t height = buffer.height > 0 && (uint32_t)buffer.height < f->height ? (uint32_t)buffer.height : f->height;
      if (buffer.width > 0 && buffer.height > 0 && buffer.stride >= buffer.width && buffer.bits && xhd_rect_clip(&r, width, height))
        xhd_copy(buffer.bits, (size_t)buffer.stride * 4, f->pixels, f->stride, r, buffer.format != FORMAT_BGRA_8888);
      else
        r.w = r.h = 0;
    }
    uint64_t t2 = now_ns();
    ANativeWindow_unlockAndPost(window);
    if (frames++ == 0)
      LOGI("screen: connected %ux%u stride %u; window buffers %dx%d stride %d format %d", f->width, f->height, f->stride,
           buffer.width, buffer.height, buffer.stride, buffer.format);
    pending = (struct xhd_rect){ 0, 0, 0, 0 };

    uint64_t lock_ns = t1 - t0, copy_ns = t2 - t1, pixels = (uint64_t)r.w * r.h;
    __atomic_add_fetch(&c->frames, 1, __ATOMIC_RELAXED);
    __atomic_add_fetch(&c->lock_ns, lock_ns, __ATOMIC_RELAXED);
    __atomic_add_fetch(&c->copy_ns, copy_ns, __ATOMIC_RELAXED);
    __atomic_add_fetch(&c->pixels, pixels, __ATOMIC_RELAXED);
    if (!since) since = t0;
    w_frames++; w_lock += lock_ns; w_copy += copy_ns; w_pixels += pixels;
    if (lock_ns > w_lock_max) w_lock_max = lock_ns;
    if (copy_ns > w_copy_max) w_copy_max = copy_ns;
    uint64_t now = now_ns();
    if (now - since >= STAT_NS) {
      double secs = (double)(now - since) / 1e9;
      double area = 100.0 * (double)w_pixels / ((double)w_frames * f->width * f->height);
      LOGI("screen: %llu frames posted in %.1f s; lock wait mean %llu us max %llu us; copy mean %llu us max %llu us; mean area %.1f %% of the frame",
           (unsigned long long)w_frames, secs, (unsigned long long)(w_lock / w_frames / 1000), (unsigned long long)(w_lock_max / 1000),
           (unsigned long long)(w_copy / w_frames / 1000), (unsigned long long)(w_copy_max / 1000), area);
      since = now;
      w_frames = w_lock = w_lock_max = w_copy = w_copy_max = w_pixels = 0;
    }
  }
  ANativeWindow_release(window);
  LOGI("screen: %s after %lu frames", result == 0 ? "the socket closed" : result == 1 ? "asked to stop" : "error", frames);
  return result;
}

// ---- the helper's own buffers ----------------------------------------------------------------------------------------
// Instead of copying the memfd's frame into the window's buffer queue, the app allocates RING_BUFFERS Android buffers and
// hands xnuhost their dma-bufs (xhd.h: buffer, ready). xnuhost writes each frame straight into a free one and names it
// (show); the app presents that buffer on a layer and gives it back once surfaceflinger lets go of it (release, with the
// fence). The frame is copied once, by xnuhost, and the display thread never touches the pixels.
//
// The layer is a child of the SurfaceView's own layer (ASurfaceControl_createFromWindow on the view's Surface; when that
// fails and the Java side passed the view's SurfaceControl, ASurfaceControl_fromJava + ASurfaceControl_create). A child
// stays inside the view's layer, which lies behind the window with a hole punched into it: the cover View above it keeps
// covering the picture and touch input keeps going to the SurfaceView. The parent itself holds a black frame (HostedScreen.java),
// which shows in the bars when the frame's aspect is not the view's.
// Looked up at run time: AHardwareBuffer_getNativeHandle (else the handle is sent through a socket pair and the dma-buf
// taken from the message), ASurfaceControl_fromJava (Android 14) and ASurfaceTransaction_setBufferWithRelease (Android 16;
// else setBuffer + setOnComplete + the previous release fence).
#define RING_BUFFERS 4
#define RING_UNSUPPORTED (-100)            // nRunRing: no ring here; the caller runs the copying loop
#define RING_ANSWER_MS 3000

typedef struct { int version, numFds, numInts, data[]; } ring_native_handle;
typedef const ring_native_handle *(*ring_get_handle_fn)(const AHardwareBuffer *);
typedef ASurfaceControl *(*ring_from_java_fn)(JNIEnv *, jobject);
typedef void (*ring_release_fn)(void *, int);
typedef void (*ring_set_release_fn)(ASurfaceTransaction *, ASurfaceControl *, AHardwareBuffer *, int, void *, ring_release_fn);

// State the transaction callbacks (binder threads) share with the display thread. One ring runs at a time; a late
// callback of an earlier connection carries an older generation and is dropped.
static struct {
  pthread_mutex_t lock;
  int fd;                                  // xnuhost's socket while the ring runs, else -1
  uint32_t gen;
  ASurfaceControl *layer;
  uint64_t shown, back;
  // the fallback without setBufferWithRelease: which buffers are with surfaceflinger, and which one is on screen
  bool held[RING_BUFFERS];
  uint32_t held_seq[RING_BUFFERS];
  int current;
  // for the home card's small picture (nSnapshot): read-only maps of the buffers' dma-bufs (NULL where the map failed),
  // their layout, and the buffer shown last (-1 before the first frame)
  const uint8_t *map[RING_BUFFERS];
  size_t map_bytes;
  uint32_t map_stride, map_width, map_height;
  int last;
} g_ring = { .lock = PTHREAD_MUTEX_INITIALIZER, .fd = -1, .current = -1, .last = -1 };

// out_w x out_h pixels of a B,G,R,X picture, nearest neighbour, as opaque ARGB ints.
static void snapshot_rows(JNIEnv *env, jintArray out, jint out_w, jint out_h, jint *row, const uint8_t *pixels, uint32_t stride,
                          uint32_t width, uint32_t height)
{
  for (jint y = 0; y < out_h; y++) {
    const uint8_t *line = pixels + (size_t)((uint64_t)y * height / (uint32_t)out_h) * stride;
    for (jint x = 0; x < out_w; x++) {
      const uint8_t *p = line + (size_t)((uint64_t)x * width / (uint32_t)out_w) * 4;
      row[x] = (jint)(0xff000000u | (uint32_t)p[2] << 16 | (uint32_t)p[1] << 8 | (uint32_t)p[0]);
    }
    (*env)->SetIntArrayRegion(env, out, y * out_w, out_w, row);
  }
}

// A small copy of the frame for the home card's picture (HostedThumb): 0 when it was written, -1 without a picture that can
// be read. While the frames go through the app's own buffers the memfd's frame is not written (it stays black), so the
// picture is the buffer shown last, through its read-only map; on the copy path it is the memfd's frame. xnuhost may write
// under the read, and a torn small picture is fine. The Java side calls it with the connection's lock held, so the context
// is not closed under it; the ring's maps are read under the ring's lock, which its end takes before it unmaps them.
JNIEXPORT jint JNICALL Java_com_asoft_ios_HostedScreen_nSnapshot(JNIEnv *env, jclass type, jlong handle, jintArray out, jint out_w, jint out_h)
{
  (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  if (!c || !out || out_w <= 0 || out_h <= 0 || out_w > 4096 || out_h > 4096) return -1;
  if ((*env)->GetArrayLength(env, out) < out_w * out_h) return -1;
  jint *row = malloc((size_t)out_w * sizeof(jint));
  if (!row) return -1;
  int result = -1;
  bool ring = false;
  pthread_mutex_lock(&g_ring.lock);
  if (g_ring.fd >= 0 && g_ring.fd == c->fd) {
    ring = true;
    const uint8_t *pixels = g_ring.last >= 0 && g_ring.last < RING_BUFFERS ? g_ring.map[g_ring.last] : NULL;
    if (pixels && g_ring.map_width && g_ring.map_height && (size_t)g_ring.map_width * 4 <= g_ring.map_stride &&
        (size_t)g_ring.map_stride * g_ring.map_height <= g_ring.map_bytes) {
      snapshot_rows(env, out, out_w, out_h, row, pixels, g_ring.map_stride, g_ring.map_width, g_ring.map_height);
      result = 0;
    }
  }
  pthread_mutex_unlock(&g_ring.lock);
  const struct xhd_frame *f = &c->frame;
  if (!ring && f->pixels && f->width && f->height && (size_t)f->width * 4 <= f->stride && (size_t)f->stride * f->height <= f->bytes) {
    snapshot_rows(env, out, out_w, out_h, row, f->pixels, f->stride, f->width, f->height);
    result = 0;
  }
  free(row);
  return result;
}

static uintptr_t ring_context(unsigned index, uint32_t gen, uint32_t seq)
{
  return (uintptr_t)index | (uintptr_t)(gen & 0xffff) << 8 | (uintptr_t)seq << 24;
}

// With g_ring.lock held. The release message of buffer index; fence < 0: none (the buffer is free already).
static void ring_send_release(unsigned index, uint32_t seq, int fence)
{
  struct xhd_message m = { { 'X', 'H', 'D', 'R' }, index, seq, fence >= 0, 0 };
  char control[CMSG_SPACE(sizeof(int))];
  struct iovec iov = { &m, sizeof m };
  struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1 };
  if (fence >= 0) {
    memset(control, 0, sizeof control);
    msg.msg_control = control;
    msg.msg_controllen = sizeof control;
    struct cmsghdr *cm = CMSG_FIRSTHDR(&msg);
    cm->cmsg_level = SOL_SOCKET;
    cm->cmsg_type = SCM_RIGHTS;
    cm->cmsg_len = CMSG_LEN(sizeof(int));
    memcpy(CMSG_DATA(cm), &fence, sizeof(int));
  }
  // never blocks: a callback runs on a binder thread, and xnuhost writes into the buffer again only after this
  ssize_t n;
  do n = sendmsg(g_ring.fd, &msg, MSG_NOSIGNAL | MSG_DONTWAIT); while (n < 0 && errno == EINTR);
  if (n < 0) LOGE("screen: ring: release of buffer %u not sent: %s", index, strerror(errno));
  else g_ring.back++;
}

// setBufferWithRelease: surfaceflinger lets go of one buffer; the callback owns the fence.
static void ring_on_release(void *context, int fence)
{
  uintptr_t v = (uintptr_t)context;
  unsigned index = (unsigned)(v & 0xff);
  uint32_t gen = (uint32_t)(v >> 8 & 0xffff), seq = (uint32_t)(v >> 24);
  pthread_mutex_lock(&g_ring.lock);
  if (g_ring.fd >= 0 && gen == (g_ring.gen & 0xffff) && index < RING_BUFFERS) ring_send_release(index, seq, fence);
  pthread_mutex_unlock(&g_ring.lock);
  if (fence >= 0) close(fence);
}

// setOnComplete: the transaction with buffer index and sequence seq was presented, so every buffer shown before it is
// no longer read. The one that was on screen until now gets the previous release fence; one that was replaced before it
// reached the screen was never read and is free at once.
static void ring_on_complete(void *context, ASurfaceTransactionStats *stats)
{
  uintptr_t v = (uintptr_t)context;
  unsigned index = (unsigned)(v & 0xff);
  uint32_t gen = (uint32_t)(v >> 8 & 0xffff), seq = (uint32_t)(v >> 24);
  pthread_mutex_lock(&g_ring.lock);
  if (g_ring.fd >= 0 && gen == (g_ring.gen & 0xffff) && index < RING_BUFFERS) {
    for (unsigned i = 0; i < RING_BUFFERS; i++) {
      if (!g_ring.held[i] || i == index || (int32_t)(g_ring.held_seq[i] - seq) >= 0) continue;
      int fence = -1;
      if ((int)i == g_ring.current && g_ring.layer) fence = ASurfaceTransactionStats_getPreviousReleaseFenceFd(stats, g_ring.layer);
      ring_send_release(i, g_ring.held_seq[i], fence);
      if (fence >= 0) close(fence);
      g_ring.held[i] = false;
    }
    g_ring.current = (int)index;
  }
  pthread_mutex_unlock(&g_ring.lock);
}

// The layer off the view and our reference dropped. ASurfaceControl_release alone keeps a layer that has a buffer on screen
// while its parent is (the NDK's rule), so a stale frame would sit above the copy path's picture or a newer layer.
static void ring_drop_layer(ASurfaceControl *layer)
{
  ASurfaceTransaction *t = ASurfaceTransaction_create();
  if (t) {
    ASurfaceTransaction_reparent(t, layer, NULL);
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
  }
  ASurfaceControl_release(layer);
}

static int ring_unsupported(const char *fmt, ...) __attribute__((format(printf, 1, 2)));
static int ring_unsupported(const char *fmt, ...)
{
  char why[200];
  va_list ap;
  va_start(ap, fmt);
  vsnprintf(why, sizeof why, fmt, ap);
  va_end(ap);
  LOGI("screen: display path: copy from the memfd (%s)", why);
  return RING_UNSUPPORTED;
}

// The dma-buf of an AHardwareBuffer: from its native handle, else out of the message AHardwareBuffer_sendHandleToUnixSocket
// writes (the descriptors travel as SCM_RIGHTS). *owned: the caller closes the returned descriptor.
static int ring_dmabuf(AHardwareBuffer *buffer, ring_get_handle_fn get_handle, int *owned)
{
  *owned = 0;
  if (get_handle) {
    const ring_native_handle *h = get_handle(buffer);
    return h && h->numFds > 0 ? h->data[0] : -1;
  }
  int sv[2];
  if (socketpair(AF_UNIX, SOCK_SEQPACKET | SOCK_CLOEXEC, 0, sv)) return -1;
  int found = -1;
  if (!AHardwareBuffer_sendHandleToUnixSocket(buffer, sv[0])) {
    uint8_t data[4096];
    char control[CMSG_SPACE(sizeof(int) * 16)];
    struct iovec iov = { data, sizeof data };
    struct msghdr msg = { .msg_iov = &iov, .msg_iovlen = 1, .msg_control = control, .msg_controllen = sizeof control };
    if (recvmsg(sv[1], &msg, MSG_DONTWAIT | MSG_CMSG_CLOEXEC) >= 0) {
      for (struct cmsghdr *cm = CMSG_FIRSTHDR(&msg); cm; cm = CMSG_NXTHDR(&msg, cm)) {
        if (cm->cmsg_level != SOL_SOCKET || cm->cmsg_type != SCM_RIGHTS) continue;
        for (size_t i = 0; i < (cm->cmsg_len - CMSG_LEN(0)) / sizeof(int); i++) {
          int got;
          memcpy(&got, CMSG_DATA(cm) + i * sizeof(int), sizeof got);
          if (found < 0) found = got; else close(got);
        }
      }
    }
  }
  close(sv[0]);
  close(sv[1]);
  *owned = found >= 0;
  return found;
}

// With c->layer_lock held and c->layer set: the frame, scaled to the largest size that fits the view and centred.
static void ring_place(struct context *c)
{
  if (!c->view_w || !c->view_h) return;
  struct xhd_fit fit;
  xhd_fit(c->frame.width, c->frame.height, c->view_w, c->view_h, &fit);
  ARect source = { 0, 0, (int32_t)c->frame.width, (int32_t)c->frame.height };
  ARect dest = { (int32_t)fit.x, (int32_t)fit.y, (int32_t)(fit.x + fit.w), (int32_t)(fit.y + fit.h) };
  ASurfaceTransaction *t = ASurfaceTransaction_create();
  if (!t) return;
  ASurfaceTransaction_setGeometry(t, c->layer, &source, &dest, 0);
  ASurfaceTransaction_setVisibility(t, c->layer, ASURFACE_TRANSACTION_VISIBILITY_SHOW);
  ASurfaceTransaction_setBufferTransparency(t, c->layer, ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE);   // the X byte is not alpha
  ASurfaceTransaction_apply(t);
  ASurfaceTransaction_delete(t);
}

// The view's size changed (UI thread): the frame is fitted again; with no layer yet the size is kept for when it exists.
JNIEXPORT void JNICALL Java_com_asoft_ios_HostedScreen_nSetViewSize(JNIEnv *env, jclass type, jlong handle, jint width, jint height)
{
  (void)env; (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  if (!c || width <= 0 || height <= 0) return;
  pthread_mutex_lock(&c->layer_lock);
  c->view_w = (uint32_t)width;
  c->view_h = (uint32_t)height;
  if (c->layer) ring_place(c);
  pthread_mutex_unlock(&c->layer_lock);
}

// Answer to the ready message; skips flushes. 0 with *count, or -ETIMEDOUT, -ECANCELED (stop), -ECONNRESET, -errno.
static int ring_wait_answer(struct context *c, uint32_t *count)
{
  uint64_t end = now_ns() + (uint64_t)RING_ANSWER_MS * 1000000ull;
  for (;;) {
    uint64_t now = now_ns();
    if (now >= end) return -ETIMEDOUT;
    struct pollfd p[2] = { { c->fd, POLLIN, 0 }, { c->evfd, POLLIN, 0 } };
    int ready = poll(p, 2, (int)((end - now) / 1000000ull) + 1);
    if (ready < 0 && errno == EINTR) continue;
    if (ready < 0) return -errno;
    if (c->stop || (p[1].revents & POLLIN)) return -ECANCELED;
    if (!ready) return -ETIMEDOUT;
    struct xhd_message m;
    ssize_t n = recv(c->fd, &m, sizeof m, MSG_DONTWAIT);
    if (n < 0 && (errno == EAGAIN || errno == EINTR)) continue;
    if (n < 0) return -errno;
    if (n == 0) return -ECONNRESET;
    if (n == (ssize_t)sizeof m && !memcmp(m.magic, "XHDA", 4)) { *count = m.a; return 0; }
  }
}

// RING_UNSUPPORTED (nothing of the ring is left behind, the socket is still good for nRun), else as nRun.
JNIEXPORT jint JNICALL Java_com_asoft_ios_HostedScreen_nRunRing(JNIEnv *env, jclass type, jlong handle, jobject surface, jobject surface_control)
{
  (void)type;
  struct context *c = (struct context *)(intptr_t)handle;
  if (!c) return -1;
  const struct xhd_frame *f = &c->frame;
  void *nw = dlopen("libnativewindow.so", RTLD_NOW);
  ring_get_handle_fn get_handle = nw ? (ring_get_handle_fn)dlsym(nw, "AHardwareBuffer_getNativeHandle") : NULL;
  ring_from_java_fn from_java = (ring_from_java_fn)dlsym(RTLD_DEFAULT, "ASurfaceControl_fromJava");
  ring_set_release_fn set_release = (ring_set_release_fn)dlsym(RTLD_DEFAULT, "ASurfaceTransaction_setBufferWithRelease");
  const char *parent_how = "the view's window";

  // The layer first: when there is none, nothing has been told to xnuhost.
  ASurfaceControl *layer = NULL;
  ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
  if (window) {
    layer = ASurfaceControl_createFromWindow(window, "hosted screen");
    ANativeWindow_release(window);
  }
  if (!layer && from_java && surface_control) {
    ASurfaceControl *parent = from_java(env, surface_control);
    if (parent) { layer = ASurfaceControl_create(parent, "hosted screen"); ASurfaceControl_release(parent); }
    parent_how = "the view's SurfaceControl";
  }
  if (!layer) return ring_unsupported("no child layer on the view");

  AHardwareBuffer *buffers[RING_BUFFERS] = { 0 };
  const uint8_t *maps[RING_BUFFERS] = { 0 };       // read-only, for the small picture; NULL where a map failed
  size_t map_bytes = 0;
  uint32_t map_stride = 0;
  unsigned made = 0;
  int result = RING_UNSUPPORTED;
  bool taken = false;
  const char *why = NULL;
  char why_text[160];
  // B,G,R,A, the guest's bytes, written by xnuhost's CPU and read by the composer
  for (; made < RING_BUFFERS; made++) {
    AHardwareBuffer_Desc d = { .width = f->width, .height = f->height, .layers = 1, .format = FORMAT_BGRA_8888,
                               .usage = AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY |
                                        AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE };
    int error = AHardwareBuffer_allocate(&d, &buffers[made]);
    if (error) { snprintf(why_text, sizeof why_text, "buffer %u of %ux%u not allocated (%d)", made, f->width, f->height, error); why = why_text; break; }
    AHardwareBuffer_describe(buffers[made], &d);
    int owned;
    int dmabuf = ring_dmabuf(buffers[made], get_handle, &owned);
    off_t size = dmabuf >= 0 ? lseek(dmabuf, 0, SEEK_END) : -1;
    uint32_t stride = d.stride * 4;
    if (dmabuf < 0 || size < (off_t)((size_t)stride * d.height) || d.width != f->width || d.height != f->height ||
        stride < f->width * 4 || stride > f->width * 4 + 65536) {
      snprintf(why_text, sizeof why_text, "buffer %u has no usable dma-buf (fd %d, %lld bytes, stride %u)", made, dmabuf, (long long)size, stride);
      why = why_text;
      if (owned) close(dmabuf);
      made++;                                          // this one was allocated and is released below
      break;
    }
    struct xhd_message b = { { 'X', 'H', 'D', 'B' }, made, d.width, d.height, stride };
    error = xhd_send_fd(c->fd, &b, dmabuf);
    // (every buffer has the first one's layout, or it is not mapped: the picture reads them with one stride)
    if (!error && (made == 0 || ((size_t)stride * d.height == map_bytes && stride == map_stride))) {
      void *view = mmap(NULL, (size_t)stride * d.height, PROT_READ, MAP_SHARED, dmabuf, 0);
      if (view != MAP_FAILED) { maps[made] = view; map_bytes = (size_t)stride * d.height; map_stride = stride; }
    }
    if (owned) close(dmabuf);
    if (error) { snprintf(why_text, sizeof why_text, "buffer %u not sent: %s", made, strerror(-error)); why = why_text; made++; break; }
    if (made == 0)
      LOGI("screen: ring: %ux%u buffers, stride %u, %lld bytes each, dma-buf from %s", d.width, d.height, d.stride, (long long)size,
           get_handle ? "the native handle" : "a socket pair");
  }
  if (!why) {
    struct xhd_message go = { { 'X', 'H', 'D', 'G' }, made, 0, 0, 0 };
    uint32_t answered = 0;
    int error = xhd_send_fd(c->fd, &go, -1);
    if (!error) error = ring_wait_answer(c, &answered);
    if (error == -ECANCELED) result = 1;
    else if (error == -ECONNRESET || error == -EPIPE) result = 0;
    else if (error) { snprintf(why_text, sizeof why_text, "no answer to the buffers: %s", strerror(-error)); why = why_text; }
    else if (answered != made) why = "xnuhost did not take the buffers (an older xnuhost)";
    else taken = true;
  }
  if (!taken) {
    for (unsigned i = 0; i < RING_BUFFERS; i++) if (maps[i]) munmap((void *)maps[i], map_bytes);
    for (unsigned i = 0; i < made; i++) if (buffers[i]) AHardwareBuffer_release(buffers[i]);
    ring_drop_layer(layer);
    if (why) return ring_unsupported("%s", why);
    LOGI("screen: ring: %s during the handshake", result == 0 ? "the socket closed" : "asked to stop");
    return result;
  }

  pthread_mutex_lock(&g_ring.lock);
  g_ring.fd = c->fd;
  g_ring.gen++;
  g_ring.layer = layer;
  g_ring.shown = g_ring.back = 0;
  g_ring.current = -1;
  memset(g_ring.held, 0, sizeof g_ring.held);
  memcpy(g_ring.map, maps, sizeof g_ring.map);
  g_ring.map_bytes = map_bytes;
  g_ring.map_stride = map_stride;
  g_ring.map_width = f->width;
  g_ring.map_height = f->height;
  g_ring.last = -1;
  uint32_t gen = g_ring.gen;
  pthread_mutex_unlock(&g_ring.lock);
  pthread_mutex_lock(&c->layer_lock);
  c->layer = layer;
  ring_place(c);
  pthread_mutex_unlock(&c->layer_lock);
  LOGI("screen: display path: own buffers (%u, %s, layer under %s): xnuhost writes the frames into them", made,
       set_release ? "setBufferWithRelease" : "setBuffer + setOnComplete", parent_how);

  unsigned long frames = 0;
  uint64_t since = now_ns(), noted_shown = 0, noted_back = 0;
  for (;;) {
    struct pollfd fds[2] = { { c->fd, POLLIN, 0 }, { c->evfd, POLLIN, 0 } };
    int ready = poll(fds, 2, -1);
    if (ready < 0 && errno != EINTR) { result = -3; break; }
    if (c->stop || (ready > 0 && (fds[1].revents & POLLIN))) { result = 1; break; }
    struct xhd_message m;
    ssize_t n = recv(c->fd, &m, sizeof m, MSG_DONTWAIT);
    if (n < 0 && (errno == EAGAIN || errno == EINTR)) continue;
    if (n <= 0) { result = 0; break; }
    if (n != (ssize_t)sizeof m || memcmp(m.magic, "XHDS", 4) || m.a >= made) continue;          // flushes: the memfd's, not shown now
    unsigned index = m.a;
    uint32_t seq = m.b;
    ASurfaceTransaction *t = ASurfaceTransaction_create();
    if (!t) { LOGE("screen: ring: no transaction"); continue; }
    void *context = (void *)ring_context(index, gen, seq);
    if (set_release) {
      set_release(t, layer, buffers[index], -1, context, ring_on_release);
    } else {
      pthread_mutex_lock(&g_ring.lock);
      g_ring.held[index] = true;
      g_ring.held_seq[index] = seq;
      pthread_mutex_unlock(&g_ring.lock);
      ASurfaceTransaction_setBuffer(t, layer, buffers[index], -1);
      ASurfaceTransaction_setOnComplete(t, context, ring_on_complete);
    }
    ASurfaceTransaction_apply(t);
    ASurfaceTransaction_delete(t);
    pthread_mutex_lock(&g_ring.lock);
    g_ring.shown++;
    g_ring.last = (int)index;
    pthread_mutex_unlock(&g_ring.lock);
    __atomic_add_fetch(&c->frames, 1, __ATOMIC_RELAXED);
    if (frames++ == 0) LOGI("screen: ring: first frame shown from buffer %u", index);
    uint64_t now = now_ns();
    if (now - since >= STAT_NS) {
      pthread_mutex_lock(&g_ring.lock);
      uint64_t shown = g_ring.shown, back = g_ring.back;
      pthread_mutex_unlock(&g_ring.lock);
      LOGI("screen: ring: %llu frames shown in %.1f s, %llu buffers given back", (unsigned long long)(shown - noted_shown),
           (double)(now - since) / 1e9, (unsigned long long)(back - noted_back));
      noted_shown = shown; noted_back = back;
      since = now;
    }
  }

  // Late callbacks send nothing from here on; releasing the layer removes it from the view's.
  pthread_mutex_lock(&g_ring.lock);
  g_ring.fd = -1;
  g_ring.layer = NULL;
  g_ring.last = -1;
  memset(g_ring.map, 0, sizeof g_ring.map);        // a picture is read under this lock: none reads the maps after it
  pthread_mutex_unlock(&g_ring.lock);
  for (unsigned i = 0; i < RING_BUFFERS; i++) if (maps[i]) munmap((void *)maps[i], map_bytes);
  pthread_mutex_lock(&c->layer_lock);
  c->layer = NULL;
  pthread_mutex_unlock(&c->layer_lock);
  ring_drop_layer(layer);
  for (unsigned i = 0; i < made; i++) AHardwareBuffer_release(buffers[i]);     // the transactions hold their own references
  LOGI("screen: %s after %lu frames in the own buffers", result == 0 ? "the socket closed" : result == 1 ? "asked to stop" : "error", frames);
  return result;
}
