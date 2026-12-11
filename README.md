<p align="center">
  <img src="docs/readme/banner.png" alt="ASoftware iOS for Android: iOS 27 running natively in the app on a Galaxy S25 Ultra, with watchOS on a watch beside it" width="100%">
</p>

<p align="center">
  <a href="https://github.com/alpersamur3/asoft-ios-android/releases/latest"><b>Download the app</b></a>
  &nbsp;·&nbsp; <a href="DEVICES.md">Tested phones</a>
  &nbsp;·&nbsp; <a href="#if-something-goes-wrong">If something goes wrong</a>
  &nbsp;·&nbsp; <a href="https://github.com/alpersamur3/asoft-ios">Windows version</a>
</p>

Real iOS in an Android app. iOS 16 runs on most 64-bit phones; iOS 26 and watchOS run on phones whose
GPU passes the app's check, which today means most Snapdragon phones (Adreno). A normal phone is
enough: no root, no unlocked bootloader, no Termux and no PC. The app downloads iOS from Apple's own
servers and builds it on the phone.

New in 0.1.8: **iOS 27 runs natively**, on the phone's own CPU and GPU with no QEMU and no CPU translation:
without root as an app, or with root taking the whole phone over. It is experimental and has run on a
Galaxy S25 Ultra only ([more below](#ios-27-native-experimental)).

0.1.9 fixes its start without root: in 0.1.8 iOS 27's kernel panicked a few minutes after Start on
phones other than ours ("no task process or thread").

0.1.9.1 fixes the next start after Android closed the app under iOS 27 ("data is in use by another
xnuhost"), carries the rooted-mode port for the Galaxy S23 Ultra, lets a rooted phone without a port
try the mode, adds ways to remove iOS 27 and the rooted copy from the phone, and draws iOS 27 for the
phone's own screen, with a Display page for the screen size and the UI size (by itsAllexB).

It is a research preview: iOS 16, iOS 26 and watchOS are slow next to a real iPhone, a setup takes
hours, and some phones hit problems that are not solved yet (listed below). The app and this
repository contain no Apple files.

## Will it run on my phone?

| | What the phone needs | Free space while it installs | Space it keeps |
|---|---|---|---|
| **iOS 16** | 64-bit Android 10 or newer. No GPU needed. 6 GB of RAM or more is comfortable; 4 GB phones run it, slowly. | about 26.5 GB | about 6.5 GB, and about 4 GB for its save |
| **iOS 26** | the same, plus a GPU that passes the app's GPU check, and 7 GB of RAM or more (12 GB is comfortable) | about 48 GB | about 12 GB |
| **watchOS** | the same GPU check as iOS 26, and 5 GB of RAM or more | about 20 GB | about 4 GB |
| **iOS 27** (native, experimental) | a Snapdragon phone: an Adreno GPU on Linux kernel 5.10 or newer, and 12 GB of RAM is what it was run with. A phone with less starts with a note and 3 GB for iOS instead of 4; that was not tried. Android's limit on child processes has to be lifted; the app shows how. With root: a phone that has a port. | about 25 GB | about 18 GB, and iOS's own data (about 2 GB at first) |

- The GPU check runs before anything is downloaded and takes about 10 seconds. It says plainly whether
  iOS 26 and watchOS will run on your phone, will never run on it, or are not supported on it yet.
  iOS 27's card on the home screen says what a phone lacks for it.
- Adreno GPUs (Snapdragon) run through the Turnip driver that comes with the app. Some of them (for
  example the Adreno 750 and the 6xx series) run in a compatibility mode that can stop after long use;
  the app saves before that when it can. Mali (most Exynos, MediaTek and Tensor phones), Xclipse and
  PowerVR GPUs do not run iOS 26 or watchOS yet. iOS 16 runs on them, because it draws on the CPU.
- Newer CPUs are much faster. iOS's code runs natively only on cores with a few ARMv8.2 features
  ([How it works](#how-it-works)), which most phones from 2019 on have; on older cores (Cortex-A73,
  A53) everything is emulated and several times slower.
- [DEVICES.md](DEVICES.md) lists the phones people have run it on, with the speed they saw. After iOS
  has run for ten minutes on a phone that is not on the list, the app offers to add it.

## Install

1. Download `ASoftware-iOS-Android-<version>.apk` (about 112 MB) from
   [Releases](https://github.com/alpersamur3/asoft-ios-android/releases/latest) and install it. Android
   asks once to allow installs from your browser or file manager.
2. Open the app, tap **Set up**, and start iOS 16, iOS 26, watchOS or iOS 27.
3. Leave the phone on its charger and on Wi-Fi, with the app open. If it waits for you, tap **Resume**:
   what is done stays done.
4. When it is done, tap the system on the home screen to start it.

How long it takes depends on the phone. On a Galaxy S25 Ultra, iOS 16 takes about 1.5 hours from
Apple, watchOS about an hour and iOS 26 a few hours; iOS 27 took 39 minutes, 33 of them its download.
On reporters' phones iOS 16 alone has taken from about an hour to more than 16 hours.

## While it installs

These are the things that stop most setups, from the reports we get:

- **Android closes the app.** Some phones (Xiaomi, OPPO, realme, vivo, Tecno, Samsung's sleeping
  apps) end long-running apps. Lock ASoftware in the recent apps (hold its card, tap the lock), set
  its battery use to *No restrictions*, and do not press *Clear all*. When Android closes it for low
  memory, the next try of that step uses less memory.
- **Not enough room.** The numbers in the table are what the build needs at its biggest moment. The
  app checks before each step and says how much is missing.
- **The battery.** Below 15 % and not on the charger, the setup waits for the charger.
- **Heat.** When Android reports the phone's heat as *severe* or worse, the setup pauses until Android
  says it has cooled down. Some phones report *severe* while only warm on the charger: *Pause setup
  when hot* in the app's settings turns this wait off.
- **iOS 26's second boot.** A new setup leaves out DataMigration, the step of that boot in which setups
  stalled for hours on some phones ([#16](https://github.com/alpersamur3/asoft-ios-android/issues/16));
  why it stalls is still not known. The box is *Leave out DataMigration* in Set up > iOS 26, on by
  default, and a setup begun on an older version gets the change at Resume (not run on a phone yet).
  With the box off, DataMigration takes about an hour on a fast phone, the minutes in the text are the
  real progress, and the app ends the wait two hours into a stall.

## Using it

- A side bar on the right edge has Home, the side button, a touch lock, screen pinning and saves.
  Tap its handle to show or hide it, drag it to move it. A long press on a button says what it does.
- The phone's volume keys are iOS's, Android's back gesture is iOS's edge swipe, and turning the
  phone's screen off locks iOS.
- Closing the app (swiping it away, or **Save and close**) keeps iOS as it is: next time it is back
  in seconds instead of a boot of a few minutes. Named saves are in the side bar's save button.
- Each system's menu on the home screen (the three dots) has its memory size, Erase, Remove from this
  phone, and for iOS 26 **Install an .ipa…** (decrypted .ipa files; App Store downloads are encrypted
  and do not run).
- iOS 27 has no saves. **Start** boots it (the first picture after about a minute, the lock screen
  half a minute later) and **Stop** turns it off; what you did stays in its own data. Its menu has
  the screen (Fast or Full), the small window, the storage size of a new iPhone, Erase the iPhone,
  and on a rooted phone the way into the rooted mode.
- **Free memory for iOS** (Settings on the home screen) ends other apps' background processes every
  90 s while iOS runs, so Android does not close iOS for memory. On Android 14 and later it goes through
  Wireless debugging, paired once in the same Settings; that needs Wi-Fi and is off after a restart.
- Not working yet: Apple ID sign-in, App Store downloads and purchases (iOS 27's App Store can be
  browsed), sound in iOS 16, iOS 26 and watchOS (iOS 27 has sound), and GPU acceleration on iOS 16.

## If something goes wrong

1. Read the message: the app says why it stopped, and for most stops what to do.
2. Send the log: on the home screen, **Settings > Logs > App log > Share as a file**, and attach it to
   an [issue](https://github.com/alpersamur3/asoft-ios-android/issues). When the app offers a report
   after a stop, **Report on GitHub** opens an issue with everything filled in. The app sends nothing
   by itself.
3. The open problems most reports are about:
   - [#16](https://github.com/alpersamur3/asoft-ios-android/issues/16): iOS 26's DataMigration never finishes on some phones (a new setup leaves it out since 0.1.8).
   - [#92](https://github.com/alpersamur3/asoft-ios-android/issues/92): some phones restart during iOS 26's second boot.
   - [#51](https://github.com/alpersamur3/asoft-ios-android/issues/51): Mali GPUs.
   - [#22](https://github.com/alpersamur3/asoft-ios-android/issues/22): Exynos phones with Xclipse GPUs.

Test builds for specific problems appear as pre-releases on the
[Releases](https://github.com/alpersamur3/asoft-ios-android/releases) page.

---

The rest of this page is the technical detail: what each system does, how the setup builds it, how
it works, building the app, and the licenses.

## What works, in detail

### iOS 16

iOS 16.7 (20H392): full screen, touch, iOS's own keyboard, Safari with HTTPS pages. A quick save
comes back in about 10 s instead of a boot of 2 to 4 minutes; named saves are about 3 GB each. Turn
off shuts iOS down without a save, and Go back returns to the last quick save until the next Save and
close replaces it. The side bar's pin is Android's screen pinning: the phone's edge swipes stay in iOS.

### iOS 26 (preview)

iOS 26.6.2 in Apple's research VM (vphone600), drawing on the phone's GPU: Metal is translated to
Vulkan (reims-vgpu, metal2vulkan). Home screen, apps, touch, keyboard, Liquid Glass; quick boot and
saves as for iOS 16. It boots in about 3 minutes and is slow for about 15 minutes after a boot; the
app saves by itself once iOS has settled. The screen is 2x by default (faster); 3x (sharp) is in its
menu on the home screen.

### watchOS (preview)

watchOS 27.2 as an Apple Watch Series 9, on the phone's GPU like iOS 26, in a drawn watch: tap the
crown to press it, drag it to turn it; the side button is under it. Its own disk and saves. The first
start boots in 5 to 7 minutes; a save comes back in about 5 s.

### iOS 27 (native, experimental)

iOS 27.0.1 (24A446, as an iPhone18,2), and not in QEMU: iOS's kernel runs as a program on Android's
own Linux kernel and iOS's processes run directly on the phone's CPU and GPU
([How it works](#how-it-works)). It has run on a Galaxy S25 Ultra only. Both modes use the same
image set and the same data, so what you did in one is there in the other.

*Native* here means that iOS's own code, its kernel included, runs on the phone's CPU untranslated.
It is not bare metal: iOS's kernel is a program on Android's Linux, and the engine stands in for the
hardware around it (the timer, the interrupt controller and the devices).

- **Without root**, from the *Native* card on the home screen: touch, iOS's keyboard, the side button
  and the volume keys, sound, and the network through the phone's own connection. A new iPhone gets
  32 GB of storage unless you choose another size (16 to 256 GB) before its first start, and the phone
  holds only what iOS really uses. Not there: the camera and the mobile network. iOS 27 runs as
  about 250 small processes of the app, and Android 12 and later end an app's child processes past
  a limit of 32, so the app starts it only once that limit is lifted (*Disable child process
  restrictions* in Developer options on Android 14 and later; the Start question shows the way for
  each Android version).
- **With root**, iOS runs on the phone's own kernel and takes the phone over. Android's framework
  stops while it runs, so there are no calls, SMS, alarms or notifications from Android, emergency
  calls included. Holding both volume keys for 3 seconds brings Android back; if it cannot come back
  in place, the phone restarts. On the Galaxy S25 Ultra the display, touch, 3D graphics, calls, SMS
  (with its banner and sound) and mobile data work, sound partly, the camera does not, and Wi-Fi was
  not tried. Settings > Cellular shows every app's switch greyed and off there, although apps use the
  mobile network.
- In both modes the App Store can be browsed without an Apple ID: its Games, Apps and Search pages
  load, their requests signed on the phone. Apple ID sign-in, downloads and purchases do not work.
- The rooted mode needs a port, a data file that names one phone model's panel, touch, clocks and
  heat limits ([ports/](ports/README.md)). The Galaxy S25 Ultra's is the one that was run; the Galaxy
  S23 Ultra's was run once by its owner (it boots, but is laggy: its port says what was seen); the
  Galaxy S24 Ultra, S25 and S26 Ultra have ports made from other people's records that nobody has run
  here. The Galaxy S23 port was probed on an SM-S911B on Android 14, but is on hold:
  iOS appeared small at the top-left, and returning left a black screen requiring a reboot
  (the phone's Treat Wheel/ReZygisk stack crashed while Android apps restarted).
  On any other rooted phone, **Request a port for this phone** shows the phone's own facts and sends
  them, the way you choose, as a pull request under [ports/requests/](ports/requests/README.md) or as
  an issue.

## How the setup builds them

Set up builds each system on the phone from Apple's files, the way the Windows installers do. The
downloader fetches only the parts of Apple's IPSW a disk is made of, straight from Apple's servers;
it goes on after an app kill, a restart or a lost network, can wait for Wi-Fi, and has Pause and
Cancel on its notification. Then a small arm64 Linux that comes with the app (the Windows installer's
helper VM) runs in the app's QEMU and builds the disk with the installers' own steps.

- **iOS 16**: 5.8 GB of iOS 16.7.16 (iPhone X). The disk is started once until its lock screen and
  saved, so your first start takes seconds.
- **iOS 26 and watchOS**: the GPU check first, then their shared part once (cloudOS 26.4's kernel,
  firmware and GPU driver, about 1 GB), then about 10.2 GB for iOS 26 or 5 GB for watchOS. iOS 26 is
  started once until it has made its wallpaper, watchOS until its watch face. Besides Apple's servers
  they fetch, from GitHub: a small iOS sysroot ([jprx/darwin-vm](https://github.com/jprx/darwin-vm)),
  our device-tree fix-up (qemu-sptm), the GPU compiler plugin (vphone-cli's GraphicLoader with our
  patch) and the FCS key list [blacktop/ipsw](https://github.com/blacktop/ipsw) carries, used when
  Apple's key service does not answer.
- **iOS 27**: 11.4 GB of iOS 27.0.1 (iPhone18,2), and no first boot. The helper VM makes the first
  content of iOS's data volume and the kernel, from Apple's kernelcache and a kernel kit. That kit and
  a second one (OneiOS's hook scripts and the iOS programs built from its tree) come from this
  repository's releases, about 40 and 37 MB, each file checked against the SHA-256 the app pins. The
  boot add-on (the GPU plug-in and the App Store's signing service, 14 MB, from the same releases,
  checked the same way) comes later: a start without root fetches it, and so does the rooted page's
  Set up; when it cannot be had, iOS 27 starts with the plug-in its data came with and without the
  App Store. After an app update that brings a newer kernel, the card says **Update
  needed** and remakes only the kernel (about a minute, with a 40 MB download); iOS's data is not
  touched.

The app and this repository hold no Apple file: what is built comes from Apple's servers on the phone.

## Setting it up from a PC

1. On a Windows PC, install [ASoftware iOS](https://github.com/alpersamur3/asoft-ios) with iOS 16.
2. Install this app on the phone (iOS 16 needs about 6.5 GB, and 4 GB more for a save).
3. On the PC, run `Send-ToPhone.cmd` from the ASoftware iOS folder. It packs that iOS into
   `ASoftware-iOS16.asoft` (about 6.5 GB) and, with the phone on USB and USB debugging on, sends it
   to the app. Otherwise copy the file to the phone.
4. In the app: Set up > From your PC > Choose file… (or Import, when the file is already there), then
   Start iOS 16.

The file is made on your PC from what the Windows installer downloaded from Apple. Neither this
repository nor the app holds any Apple file. Do not share the file.

## How it works

QEMU runs as the app's child process. A locked phone gives an app no hypervisor, so QEMU emulates
XNU's kernel, but the iOS processes themselves run on the phone's CPU: the native EL0 engine maps
each iOS address space into a helper process and runs its arm64 code there, trapping to QEMU for
system calls and page faults. It needs cores with LSE atomics, RDM, dot product, FP16, RCpc and
DC CVAP; without them QEMU emulates everything. Speed is mostly the big cores. iOS 16's screen is
read straight from the guest's RAM into a GLES texture each display frame. iOS 26 and watchOS draw
through the phone's Vulkan driver (Turnip on an Adreno); without sparse binds from host memory the
GPU runs in the compatibility mode. Input goes over QMP.

iOS 27 takes another road, with no QEMU and no emulated CPU. [OneiOS](https://github.com/akshaynexus/OneiOS)'s
engine, xnuhost, runs Apple's XNU kernel (XNU 12377 from Apple's open source, built with
[UniXNU](https://github.com/UniXNU/UniXNU)'s, OneiOS's and our changes) as a program on Android's own
Linux kernel, the way User-Mode Linux runs Linux. Every iOS task is a process of the app that runs
its arm64 code directly, and iOS draws on the Adreno GPU through a Metal driver made for it, which
runs inside iOS ([CREDITS.md](CREDITS.md) names its parts). Without root all of that stays inside
the app's own sandbox, which is why Android's limit on an app's child processes matters. With root
the same engine gets the phone's display, touch, sound and modem themselves, and Android's
framework has to stop for as long as iOS has them.

## Building

- iOS 16's QEMU and `qemu-img`: [qemu-sptm](https://github.com/alpersamur3/qemu-sptm), branch
  `asoft-android-ios16`, built in Termux on the phone (`-D__TERMUX__ -O2 -fno-emulated-tls`).
  `pull-libs.sh` copies them (as `libqemu.so`, `libqemuimg.so`) and their Termux libraries into
  `app/src/main/jniLibs`.
- iOS 26's QEMU (`libqemu26.so`): branch `asoft-android` with reims-vgpu and metal2vulkan linked in,
  built with the NDK; Turnip and the Vulkan loader beside it. `pull-libs26.sh` puts them in
  `app/src/main/jniLibs26`.
- The setup from Apple: `pull-setup.sh [ASOFT_IOS_CHECKOUT]` copies the helper VM (`Image.gz`,
  `initrd.gz`; `Image16k.gz` from `$KERNEL16K`, built with `setup/helper-kernel16k.config`), the
  iOS 16 kernel, the tools that make `payload.bin` and `asoft-setup.json` (the member and step list
  the installers share), and for iOS 26 and watchOS the Windows installers' Linux step bodies and
  scripts (`ios26/`, `watchos/` there) with this repository's `setup/phone` jobs, into
  `app/src/main/assets`.
- iOS 27: `pull-xnuhost.sh` brings the engine (`libxnuhost.so`, built from OneiOS's sources with our
  changes) and its sound helper into `app/src/oneios`, and `pull-rooted-runtime.sh` the rooted
  mode's display, camera and network helpers; each file's SHA-256 has to be the one
  `app/src/main/assets/hosted/runtime.json` records. `pull-hosted-kit.sh` puts the two kits into a
  debug build, so its setup needs no download; a release fetches them from the addresses
  `setup/hosted27.json` pins. The rooted mode's ports are the data files in `ports/`.
- The app: `./gradlew assembleDebug` (Android Studio's JDK, SDK 36, NDK 29). A release build is
  signed when `~/.android/asoft-ios-release.properties` (or `$ASOFT_SIGNING`) names a key.
- Tests and measurements on a phone over adb: `dev/` (`dev/test-*.sh`; input goes to the phone only
  while the app is on top and the phone is unlocked).

## Licenses

The app's code: MIT (LICENSE). The APK also carries:

- QEMU 11.1 (GPL v2): source at https://github.com/alpersamur3/qemu-sptm, branches `asoft-android`
  (iOS 26 and watchOS) and `asoft-android-ios16` (iOS 16).
- reims-vgpu and metal2vulkan (GPL v2 or later, or LGPL v3 or later): sources at
  https://github.com/alpersamur3/reims-vgpu and https://github.com/alpersamur3/metal2vulkan, branch
  `asoft-android`.
- Mesa's Turnip Vulkan driver (MIT) and the Khronos Vulkan loader (Apache 2.0).
- For the setup from Apple: our XNU kernel for iOS 16 (Apple Public Source License 2.0; built from
  Apple's XNU with the patches in [asoft-ios](https://github.com/alpersamur3/asoft-ios) `xnu/`),
  and the Windows installer's helper VM (`installer/helper` there): Linux 6.12 (GPL v2; kernel.org's
  6.12.114 with `installer/helper/kernel.config`, and for the phone's engine also
  `setup/helper-kernel16k.config` here), Ubuntu 24.04 arm64 packages under their own licenses
  (sources at https://launchpad.net/ubuntu), and apfs-fuse (GPL v2,
  https://github.com/sgan81/apfs-fuse).
- Termux packages QEMU links (GLib, GnuTLS, Nettle, libslirp, pixman, zstd and others, under
  their own licenses): sources at https://github.com/termux/termux-packages.
- iOS 27's engine (xnuhost, built with our changes) and its sound, display, camera and network helpers,
  from OneiOS (https://github.com/akshaynexus/OneiOS): MIT License, Copyright (c) 2026 akshaynexus and
  OneiOS contributors (its `LICENSE`, here `licenses/OneiOS-MIT.txt`; the notice is also at the end of
  CREDITS.md, which the app shows as its Credits page). A few of its files are BSD-2-Clause-Patent by
  their own SPDX headers. Without root only the engine and the sound helper run. The two kits and the
  boot add-on iOS 27 downloads are built from the same tree and the projects CREDITS.md names for iOS 27.
  Our copy of that tree is https://github.com/alpersamur3/asoft-hosted: the engine's source, and the patches
  the kernel in the kernel kit is built with (Apple's XNU, Apple Public Source License 2.0).
- In that boot add-on, the App Store's signing service: sapd (OneiOS's port of
  [ipatool](https://github.com/majd/ipatool)'s SAP code, both MIT; its Rust crates under their own
  licenses) with [Unicorn](https://github.com/unicorn-engine/unicorn) 2.1.4 linked in (GPL v2: the
  complete source of that program is in https://github.com/alpersamur3/asoft-hosted, `sapd/`), and two
  hook libraries from [hakios-xnu-kernel](https://github.com/oosexgang/hakios-xnu-kernel) with our
  changes (MIT). The four Apple files sapd needs are never shipped: sapd fetches them from Apple on
  the phone.
- Conscrypt (Apache 2.0, https://github.com/google/conscrypt): TLS 1.3 for the pairing with Wireless
  debugging. The adb client itself (`Adb*.java`, `Spake2.java`) is the app's own, written after
  AOSP's adb (Apache 2.0); SPAKE2's two points are BoringSSL's.

The projects this is built on and the people whose reports, tests and patches shaped it are in
[CREDITS.md](CREDITS.md).

Not affiliated with Apple. iOS is Apple's.
