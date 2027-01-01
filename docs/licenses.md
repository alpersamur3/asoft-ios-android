# Licenses

The app's code: MIT (../LICENSE). The APK, and the files the setups download, also carry:

- The kernels and Metal plug-ins of 0.2.0's systems are not in the APK: the setups download them from the release page `kits-0.2.0`. Which branch
  each was built from, file by file, is in https://github.com/alpersamur3/asoft-hosted, `SOURCES-0.2.0.md`; their notices and the full
  licence texts are in `NOTICES-0.2.0.txt`, there and beside the downloads. In short:
  - the kernels of iOS 27, the iPhone Duo, iOS 16 (iOS 7 runs on it too), watchOS, visionOS and macOS: Apple's XNU (Apple Public Source License 2.0) with
    UniXNU's (BSD-2-Clause-Patent), OneiOS's (MIT) and our changes. Sources: the branches `0.2.0/kernel-*` of asoft-hosted. No closed code of
    Apple's is in them; each phone joins that part from the file it downloaded from Apple.
  - the Metal plug-ins of iOS 27, the iPhone Duo, iOS 16, watchOS, visionOS and macOS: Mesa's Turnip (MIT), Droid-VM's NativeMetal and NativeAdreno and UniXNU's
    AdrenoPM4 (MIT), two headers of NativeMobileDisplay (BSD-2-Clause-Patent), OneiOS's bridge with our changes (MIT), and metal2vulkan (GPL v2
    or later, or LGPL v3 or later) with iDroid's, OneiOS's and our changes, so such a plug-in as a whole is under metal2vulkan's licences.
    Sources: the branches `0.2.0/metal-*` of asoft-hosted, and of https://github.com/alpersamur3/metal2vulkan the branches `0.2.0/ios27-macos`
    (d3a4b927, also the iPhone Duo's, with two patches in its recipe), `0.2.0/ios16` (c3facb0e), `0.2.0/watchos` (eae4831f) and `0.2.0/visionos` (9fac7e19).
  - the iPhone Duo's camera plug-in, in its kernel kit: OneiOS's with our changes (MIT), one file of it ported from HakiOS (MIT). Source:
    `userland/camera` of the branch `0.2.0/kernel-duo` of asoft-hosted.
  - iOS 7's OpenGL ES library, made from Mesa (MIT), and its shim (ours, MIT): the branch `0.2.0/ios7` of asoft-hosted.
- For drawing iOS 27 through the phone's own Vulkan driver (a phone without Adreno):
  - the GPU process `libasoftgpuhost.so`, in the APK: ours (asoft-gpu-host), LGPL v3 or later, with
    metal2vulkan's runtime linked in. Its source is in https://github.com/alpersamur3/asoft-hosted, `gpu-host/`
    (asoft-gpu-host 13bc23f). The metal2vulkan it is built with is
    https://github.com/alpersamur3/metal2vulkan/tree/asoft/g1-host-m2v (5441206c).
  - the Metal-to-Vulkan layer `libreims_vgpu.so`, which the app downloads at the first such start (not in the APK):
    reims-vgpu with metal2vulkan's runtime and its Vulkan 1.3 adapter, both GPL v2 or later, or LGPL v3 or later.
    Sources: https://github.com/alpersamur3/reims-vgpu/tree/asoft/g1-vk13 (faa6ccaf) and
    https://github.com/alpersamur3/metal2vulkan/tree/asoft/vk13-on-idroid (9c9c8d1e).
  - `reims-graphics.bundle` in iOS 27's GPU plug-in: the guest side of reims-vgpu, under the same licences.
    Source: https://github.com/alpersamur3/reims-vgpu/tree/asoft/g1-bundle-020 (e9bf3880).
  - `ReimsGraphics`, reims-vgpu's kernel driver (LGPL v3 or later), built into the kernels of iOS 27 and the iPhone Duo with our changes:
    its source is with the kernel's, in https://github.com/alpersamur3/asoft-hosted/tree/0.2.0/kernel-ios27
    (`kernel/patches/oneios-hosted/gpu/reims`).
- In the APK: Mesa's Turnip Vulkan driver (MIT) and the Khronos Vulkan loader (Apache 2.0).
- For the setup from Apple: the setup's own tool (`tools/setup-native`, MIT) built with OneiOS's prelink and image crates (MIT, its
  `LICENSE`) and the Rust crates they use, each under its own license (MIT, Apache 2.0 or both; `Cargo.lock` of OneiOS's
  `tools/oneios-tool` lists them), and four patches of ours and of the macOS session's tree to those crates
  (`tools/setup-native/patches`, each header names its source). The device-tree, property-list, tar and APFS code in it is ours or
  OneiOS's; nothing of Apple's is in it. It replaces the helper VM (Linux, Ubuntu packages, apfs-fuse, QEMU), which is not in the APK any more.
- The engine every system runs on (xnuhost, built with our changes) and its sound, display, camera and network helpers,
  from OneiOS (https://github.com/akshaynexus/OneiOS): MIT License, Copyright (c) 2026 akshaynexus and
  OneiOS contributors (its `LICENSE`, here `licenses/OneiOS-MIT.txt`; the notice is also at the end of
  CREDITS.md, which the app shows as its Credits page). A few of its files are BSD-2-Clause-Patent by
  their own SPDX headers. Without root only the engine and the sound helper run; the app's
  own camera code (`app/src/main/cpp/camera`) has files of OneiOS's camera helper in it. The engine's source is
  https://github.com/alpersamur3/asoft-hosted/tree/0.2.1/engine.
- In iOS 27's GPU add-on, the App Store's signing service: sapd (OneiOS's port of
  [ipatool](https://github.com/majd/ipatool)'s SAP code, both MIT; its Rust crates under their own
  licenses) with [Unicorn](https://github.com/unicorn-engine/unicorn) 2.1.4 linked in (GPL v2: the
  complete source of that program is in https://github.com/alpersamur3/asoft-hosted, `sapd/`), and two
  hook libraries from [hakios-xnu-kernel](https://github.com/oosexgang/hakios-xnu-kernel) with our
  changes (MIT). The four Apple files sapd needs are never shipped: sapd fetches them from Apple on
  the phone.
- Google's ARCore SDK 1.58.0 (com.google.ar:core, under the ARCore Additional Terms of Service,
  https://developers.google.com/ar/develop/terms): visionOS's Walking. It works through Google Play Services
  for AR on the phone, and only when Walking is turned on.
- Conscrypt (Apache 2.0, https://github.com/google/conscrypt): TLS 1.3 for the pairing with Wireless
  debugging. The adb client itself (`Adb*.java`, `Spake2.java`) is the app's own, written after
  AOSP's adb (Apache 2.0); SPAKE2's two points are BoringSSL's.

The projects this is built on and the people whose reports, tests and patches shaped it are in
[CREDITS.md](../CREDITS.md).
