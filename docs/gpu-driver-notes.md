# GPU driver notes (Adreno, Turnip, Mali) from ASoftware iOS

2026-12-12. Shared notes for projects that sit on reims-vgpu and metal2vulkan
(asoft-ios, asoft-ios-android, iDroid).

Every entry says how we know it:

- **measured**: we ran it on a device and have the log or the picture;
- **read**: read in a source tree (Mesa, the kgsl kernel driver, metal2vulkan), not run;
- **reported**: from a user's log or a contributor's work, with the issue number
  (asoft-ios-android unless another repository is named; #66 and #81 are no longer reachable);
- **open**: seen, not explained.

## 0. Read this first: our trees are old

Our fixes were written against old pins. Before taking any of them, check it against your own tree.

| Our stack | metal2vulkan | reims-vgpu | Vulkan driver |
|---|---|---|---|
| iOS 26 / watchOS in QEMU (PC and the Android app) | `62cad6be5` (2026-10-19) + 34 commits of ours | `2ce320931` (2026-10-20) + 36 commits of ours | PC: the vendor's. Phone: Turnip, Mesa 26.2.6 + our patches, over KGSL |
| iOS 27 on the phone (hosted XNU, no QEMU) | inside the guest's Metal plug-in: `624bab3` (2026-10-29) + 52 patches (NativeMetal, Droid-VM-UniXNU) | none | Turnip inside the guest, virtio-gpu native context -> drm2kgsl -> KGSL |

For comparison, iDroid pins metal2vulkan `ea3ae5c09` (2026-12-06) + 22 patches.

- iOS 26 cannot follow upstream at the moment: on 2026-11-07 upstream reims (`3db95eb18`) removed the
  device for Apple's ParavirtualizedGraphics driver, which our iOS 26 guest uses, and metal2vulkan
  `ea3ae5c` is tied to the new reims API.
- Of our 34 metal2vulkan commits, 33 conflict on `ea3ae5c` (most touch files upstream deleted:
  `host_memory.rs`, `rebind.rs`, `texture/heap.rs`). iDroid's 22 patches apply 22/22 on `ea3ae5c`
  and 0/22 on our two bases.
- We went through only the first two of our commits on the new base. The Windows build commit was
  set aside, and one was dropped because upstream has it in a more general form (constant buffers
  bound at a multiple of 4: `LoweringInputs::word_bound_buffers`). For the other 32 we have **not**
  checked whether upstream already solves the same thing.
- iOS 27: the row above is what we ship. The project our engine comes from has since moved its
  plug-in to another metal2vulkan pin (`89fb42079` + 37 patches); we have that only in local test
  builds.

So: the driver behaviour below is what we saw; the commit hashes are where our old-base fix lives,
not something that applies to a current tree.

## 1. Adreno on Turnip (Mesa 26.2.6 over KGSL)

### 1.1 Input attachment reads miss earlier draws under UBWC (Adreno 830): measured

- Device: Galaxy S25 Ultra, Adreno 830, Turnip 26.2.6, deviceID `0x44050001`.
- Symptom: black 16x16 blocks at the corners and edges of Liquid Glass shapes (pixels of coverage
  below 1 that blend with what is behind).
- Cause: with `VK_EXT_rasterization_order_attachment_access` a later draw's input attachment read
  has to see an earlier draw's write in the same subpass without a barrier. Turnip orders this by
  `GRAS_SC_CNTL.SINGLE_PRIM_MODE` alone (`tu_pipeline.cc`), with no cache clean between draws. On a
  UBWC-compressed colour image the read returns 0 in whole 16x16 blocks.
- Evidence (Settings and Freeform's toolbar, after a display sleep and wake):

  | Setting | Result |
  |---|---|
  | default, `TU_DEBUG=gmem`, `TU_DEBUG=sysmem`, `has_coherent_ubwc_flag_caches=0` | black blocks |
  | `TU_DEBUG=noubwc` | 0 of 13 frames |
  | `TU_DEBUG=flushall` | 0 of 7 frames |
  | no fix | 268 to 656 black pixels in 4 of 5 frames |
  | a by-region barrier before each fetching draw | at most 2 pixels in 10 frames (a glyph pixel that is there without the bug too) |

- An NVIDIA desktop is clean: there the fetch goes through pixel interlock and storage.
- Our fix (old base): `d5a30b5e`, `RuntimeDriverDefect::RasterOrderInputReadsStale` for
  `VK_DRIVER_ID_MESA_TURNIP`, every release: a draw that reads an input attachment after an earlier
  draw or query in the same render pass instance first takes the in-pass barrier. Shipped in our
  iOS 26 engine.
- **For iDroid, worth a check on your Turnip path (Adreno 740):** patch 0016 ("With rasterization
  order, only the first in-place read pays a barrier") drops exactly the per-draw barrier when the
  extension is active (`render_encoder.rs`, `needs_barrier = if core.raster_order {
  in_place_first_pending }`). On Qualcomm's own driver that may be right. On Turnip 26.2.6 with UBWC
  our measurement says the per-draw barrier is what keeps the corners clean. We have not run your
  build on Turnip, and have not checked a newer Mesa.
- Reliable repro for us: Freeform's toolbar after a display sleep and wake.

### 1.2 Rasterization-order access without pixel interlock (Adreno 830): measured

- Turnip has `rasterizationOrderColorAttachmentAccess` and no `VK_EXT_fragment_shader_interlock`.
  iOS's compositor builds fragment functions in raster order groups; their pipelines were refused.
- Our change (old base, `5307e81e`): a group's colour inputs and outputs are ordered by the
  attachment access and no longer ask for the interlock. An imageblock, the storage form and a
  stencil shadow still need one.
- With it iOS 26 reached its home screen on the Adreno 830 and opened Calculator (2026-11-02).

### 1.3 A big sparse bind fails with ENOMEM and Turnip loses the device (KGSL): measured

- Device: S25 Ultra, iOS 26, while Android was killing other apps for memory.
- Message: `bind submit failed: Out of memory`, after binding a sparse image of 578 ranges.
- Cause (read in kgsl): Turnip makes one `IOCTL_KGSL_GPU_AUX_COMMAND` from one bind info's ranges
  of one resource, and KGSL copies them into a kernel array of 32 bytes a range that it allocates
  with `__GFP_NORETRY` (`kgsl_sharedmem_create_bind_op`). Under memory pressure a large one fails.
- Our fix (old base, `dce3dac2`): ranges go out as bind infos of at most 64, each signalling the
  next value of a timeline, in one `vkQueueBindSparse`. Mesa does not merge two bind infos with a
  signal between them (`vk_queue_submits_merge`), so each reaches KGSL as its own call with an array
  of at most 2 KiB.
- Upstream at `ea3ae5c` still calls `vkQueueBindSparse` (`import.rs`); we have not checked how many
  ranges one bind info can carry there.

### 1.4 Old KGSL refuses a host-pointer import from a memfd whose descriptor is open: read, then reported

- Phones: Adreno 6xx on msm-5.4 and older kernels (SM8350, SM8250, SM8150, SM7325 class).
- Symptom: the first GPU buffer ends with `host import refused at allocate ...
  ERROR_INVALID_EXTERNAL_HANDLE`.
- Cause (read in the kernel trees):
  - msm-5.4 and older (`kgsl_setup_dmabuf_useraddr`): for a pointer into a file-backed mapping kgsl
    looks the file up in the process's descriptor table and calls `dma_buf_get` on it. A memfd is
    not a dma-buf, so the import fails with EINVAL. Anonymous memory, or a file with no descriptor,
    goes on to the page-pinning path and works.
  - msm-5.10 and newer check `is_dma_buf_file(vma->vm_file)` instead, so a memfd works.
  - LineageOS's kernel for the same phone (5.4.302) has the same check: a custom kernel is not the
    cause.
- Our fix: Turnip retries a refused import from a thread that did `unshare(CLONE_FILES)` and kept
  only the KGSL descriptor. `unshare` works under an app's seccomp filter.
- Proof: a user's Xiaomi 11T Pro (SM8350, Adreno 660, msm-5.4) finished the whole iOS 26 setup with
  it. On our S25 (kernel 6.6) the failure cannot be reproduced.
- Trap: a GPU check that imports `MAP_SHARED | MAP_ANONYMOUS` memory passes on these phones while
  the engine, whose guest RAM is a memfd, fails. Test the kind of memory the engine really uses.

### 1.5 Host-pointer import is not in Mesa's Turnip; a6xx gen1 cannot have it: read

- `VK_EXT_external_memory_host` on Turnip is our own patch (`tu_GetMemoryHostPointerPropertiesEXT`,
  KGSL `KGSL_USER_MEM_TYPE_ADDR`). It offers only memory types that are HOST_CACHED and
  HOST_COHERENT.
- Turnip has such a type only where kgsl takes `KGSL_MEMFLAGS_IOCOHERENT` with a write-back cache
  mode (`has_cached_coherent_memory`). The Adreno 619's types are 0x7 and 0xb: none is both. So the
  whole a6xx gen1 class (615, 616, 618, 619) has no coherent cached mapping to import into.
- The same class has no `storageBuffer16BitAccess` (a per-generation property in
  `freedreno_devices.py`; a6xx gen3/gen4 and a7xx have it).
- We left a6xx gen1 unsupported for iOS 26. The Adreno 660 (gen4) is fine.

### 1.6 Android's mapping limit and the size of imported chunks: measured

- Importing every view of guest RAM at its address needs one kernel mapping per run, and Android
  caps a process at 65,530 mappings (`vm.max_map_count`, not raisable without root).
- Our route (old base, `7105d522`): guest pages are gathered from a few large host regions, imported
  in chunks at first use, and bound into sparse buffers and images.
- Chunk size, S25 Ultra, fresh disk, cold boot, two rounds of six apps:

  | Chunk | Pinned for the live buffers | Note |
  |---|---|---|
  | 16 MiB | 2,857 MiB for 138 MiB (x21) | Android's lmkd killed the app |
  | 2 MiB | 1,641 MiB for 146 MiB (x11) | |
  | 512 KiB | 922 MiB for 169 MiB (x5.5) | |
  | 256 KiB | 703 MiB for 180 MiB (x3.9) | what we ship |

  An import took 4.6 ms at 16 MiB and 0.15 ms at 256 KiB. UI timings did not differ beyond noise.

### 1.7 GPUs the driver does not handle: reported

- Adreno 825 (Poco F7, SM8735, device `0x44030000`): Turnip 26.2.6 lists `devices: 0 (VkResult -3)`.
- Adreno 613 (SM4450, issue #989): Turnip finds it, but our sparse test reads back wrong data in
  256 of 256 pieces.
- Adreno 750 (nubia tablet, SM8650, issue #417), **open**: two whole-device restarts whose last GPU
  call was a `vkQueueBindSparse` of 11 binds after host-pointer imports. Hiding sparse binding and
  host image copy from the engine kept the tablet alive. Whether the bind or the first use after it
  hangs the kernel is not known.

### 1.8 iOS 27 path only (Turnip inside the guest)

These are in our drm2kgsl / guest Turnip route, which iDroid does not have. Listed for completeness.

- Adreno 810 (Nothing Phone (3a) Pro, issue #976), **open**: app icon glyphs and the lock screen
  clock are missing; the Adreno 830 draws them. Not the GMEM path (`sysmem,nocb` changes nothing).
  The labels under the icons come back with Reduce Transparency, the glyphs and the clock do not.
- Adreno 730 (S22 Ultra), **reported**, not verified by us: drm2kgsl masked the chip id's fuse byte
  (`0x07030001` became `0x07030000`), Turnip enumerated no device and every process fell back to the
  CPU. A contributor's patch keeps the byte (asoft-hosted PR #1).
- Guest "OutOfMemory(Device)" at device open, **measured** (11 failures in 9 of 30 runs): Turnip's
  Darwin backend allocates addresses from the probe context's slice and checks them against the
  device context's slice; two processes opening at once get different slices.
- udmabuf: `/dev/udmabuf` answers EACCES inside an app's sandbox. Guest pages reach KGSL by address
  instead (`KGSL_USER_MEM_TYPE_ADDR`).

## 2. Qualcomm's own Vulkan driver

- No `VK_EXT_external_memory_host` (**measured** on the S25's driver: our engine ends on "HostMemory
  needs ExtExternalMemoryHost" 41 s into the boot; **reported** on the Adreno 825's driver, Vulkan
  1.3.284, which has sparse binding and passes compute and render). So a stack that imports guest
  RAM by host pointer cannot use this driver; it needs dma-buf or AHardwareBuffer.
- Everything iDroid's patches 0001, 0007 and 0015 describe on this driver (the skipped 64 KiB fill,
  FlexRender's direct mode) is outside what we ran: our Adreno runs are all on Turnip.

## 3. Mali

All from two reporters' phones (Oppo Find X9 Pro, Dimensity 9500, Mali-G1-Ultra MC12, driver r54p1,
Vulkan 1.3; issues #66, #81, #96). We have no such phone.

### 3.1 The loader: reported

- `vulkan.mali.so` is a vendor shim that no ICD manifest can name. The engine has to go through
  Android's platform loader (`/system/lib64/libvulkan.so`), not a bundled loader with a manifest.

### 3.2 Host pointers import only into the cached, non-coherent memory type: reported, fix not confirmed on a device

- The driver's answer: host-pointer types `0x2`, buffer types `0x3`, both `0x2`. So an import can
  land only in type 1 (flags `0xb`: cached, not coherent). An engine that takes only the coherent
  type refuses every import. Eight probes of other sizes and alignments refused the same way: it is
  the type, not alignment or overlap.
- Our fix (old base, `2746ee0b`): imports may land in the non-coherent type, with a flush at the
  first submission and flush-then-invalidate at completion over the host pages the GPU held.
- Proven only on lavapipe with a forced hook. No Mali run of it has come back to us.
- A GPU check that compares imported memory without a cache sync reads wrong words on such a
  driver (a Mali-G715 report: 352 of 1,048,576 words wrong). That is consistent with missing cache
  maintenance, not shown to be it.
- Upstream at `ea3ae5c` has a `coherence.rs` with flush and invalidate; we have not compared it
  with the import case.

### 3.3 Display read-back through an uncached image is slow: reported

- 227 to 295 ms a frame when the frame is read with `VK_EXT_host_image_copy` out of an image in an
  uncached type (`0x7`); the Mali's cached type is `0xb`.
- Our change (old base, `59510983`): a read of an image whose memory lacks HOST_CACHED goes through
  a kept buffer in cached memory. Never measured on a Mali. (On the Adreno 830 the read stays on the
  host copy, median 7.7 ms.)

### 3.4 An import that overlaps one freed just before is refused: reported

- With reims's deferred views on, a 196,608-byte host import was refused with
  `ERROR_OUT_OF_HOST_MEMORY`; the range overlapped an import freed just before. With
  `REIMS_VGPU_DEFERRED_VIEWS=0` the phone reached the lock and home screens.

## 4. Showing the picture on Android

### 4.1 Android 16's first release aborts surfaceflinger on a BGRA_8888 buffer: measured

- Phones: Android 16 (the `android16-release` Skia), seen on a Nothing Phone (2) (issue #979),
  reproduced on the API 36 emulator.
- Symptom: Android's whole UI restarts a moment after the guest's first frame (same boot id, new
  zygote).
- Cause (read in Skia): `AHardwareBufferUtils.cpp` maps AHardwareBuffer format 5 to `kBGRA_8888`,
  and on GLES `GrGLCaps` gives RGBA8 no BGRA colour type, so `GaneshBackendTexture::makeImage`
  aborts in surfaceflinger's RenderEngine thread. Android 12 to 15, 16 QPR1/QPR2 and 17 do not have
  this case.
- Fix: hand surfaceflinger R,G,B,A (or R,G,B,X) buffers. Any presenter that gives Android a
  BGRA_8888 AHardwareBuffer or window buffer on that release can hit it.

## 5. Desktop drivers (our PC line, old base)

- AMD (Ryzen 7600X iGPU + RX 7700 XT), **reported**: the driver lists
  `VK_EXT_device_generated_commands` but `vkCreateDevice` fails with `-13` when it is enabled. Our
  change: enable it only where compute binds, with one retry without it. Never run on AMD hardware
  by us.
- Intel UHD 630, **open**: `DeviceLost` about 15 minutes into a boot, after about 31,000 frames.
- Windows, **measured**: in a process without high-entropy ASLR the driver's `vkMapMemory` pointer
  lands below 4 GiB, and (old) reims treats any address below 4 GiB as a null guest pointer:
  `display.buffer.null_contents` 2 to 3 s after start. We reserve the free gaps below 4 GiB at
  start.

## 6. metal2vulkan gaps we patched on the old base

Probably moot on a current tree; iDroid's patches 0008 to 0010, 0014, 0018 and 0020 are in the same
area. Not compared line by line.

- Extended-range (XR) colour: resolve at 2 and 4 samples (`1a1c5d73`); an XR texture through a
  runtime sampler of two filters or anisotropy (`20ce6aa9`); an imageblock slice into an XR texture
  (`0c7b5883`); an XR colour attachment in a tile function (`08005393`).
- `RGB8_444_2P` (pixel format 542) and 545: framebuffer fetch and Load (`05d1bdaa`). Before it, the
  refusal restarted the guest's GPU and iOS 26's widgets went black.
- A write-swizzled depth or stencil texture as a render target (`59569836`).
- OpenGL ES in the guest: a shader module whose language is `"OpenGL ES GLSL"` read as Metal 2.3
  (`79e1dd02`), and in reims a primitive-restart index of `0xffffffff` passed on (render `0x91`).
- Still refused on our base: tile pipelines `tile_downsample_4` / `tile_simd_blur_11` with format
  550 (`RGB10A8_2P_XR10`), `TileShading`.

## 7. What we have not done

- Run iDroid's build, or any `ea3ae5c`-based build, on Turnip for iOS 26.
- Checked any item above against a Mesa newer than 26.2.6.
- Run anything on a Mali, a PowerVR or an Xclipse ourselves.
- Compared our 32 remaining metal2vulkan commits, or any of our 36 reims commits, with what
  upstream does today.
