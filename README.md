<p align="center">
  <img src="docs/readme/banner.png" alt="ASoftware is an Android app that runs iOS 27 and macOS on the phone itself." width="100%">
</p>

# iOS, macOS and watchOS on your Android phone

ASoftware is an Android app that runs iOS 27 and macOS on the phone itself. It also runs watchOS and iOS 16, and three experiments: iOS 7, iPhone Duo and visionOS. Apple's open-source kernel (XNU), patched to run as a program on Android, starts each of them, and apps run directly on the phone's own CPU and GPU.

The app downloads each system from Apple's servers and builds it on the phone. It contains no Apple files. You need no PC and no root.

It is a research preview: slower than a real iPhone or Mac, a setup can take hours, and some phones hit problems that are not solved yet.

<p align="center">
  <a href="https://github.com/alpersamur3/asoft-ios-android/releases/latest"><b>Download the app</b></a>
  &nbsp;·&nbsp; <a href="DEVICES.md">Tested phones</a>
  &nbsp;·&nbsp; <a href="docs/troubleshooting.md">If something goes wrong</a>
  &nbsp;·&nbsp; <a href="https://github.com/alpersamur3/asoft-ios">Windows version</a>
</p>

<p align="center">
  <img src="docs/readme/systems.jpg" alt="Screens of iOS 27, macOS, watchOS, iOS 16, visionOS, iPhone Duo and iOS 7, taken on a Galaxy S25 Ultra." width="100%">
</p>
<p align="center"><sub>Real screens from a Galaxy S25 Ultra. The strip at the edge of iOS 16 and iOS 7 and the round key on the Mac are the app's own.</sub></p>

## Will it run on my phone?

- **What it needs:** a 64-bit phone with Android 10 or newer. A Snapdragon with an Adreno GPU runs it best and is the only kind 0.2.0 has been run on, but only visionOS and the rooted mode need one. No Linux kernel version is asked for: the app runs the engine's own check of the CPU, the kernel and the GPU driver before it downloads anything and says what a phone lacks. Owners have run iOS 27 on many phone models, some with 8 GB of memory ([list](DEVICES.md)); most of those reports are from versions before 0.2.0. Only the Galaxy S25 Ultra (12 GB) has run macOS so far.
- A normal phone is enough: no root, no unlocked bootloader, no Termux and no PC. Without root, Android's limit on an app's child processes has to be lifted once; the app shows how. (Root is optional. A phone model without a port can try it in an experimental way.)
- A phone with another GPU (Mali, Xclipse, PowerVR): iOS 27 is drawn through the phone's own Vulkan driver, and by the CPU alone when that fails (much slower, no glass effects). Both ways are new and nobody has run them on such a phone yet. watchOS, iOS 16, iOS 7 and the iPhone Duo have the CPU way only there, tried on no such phone either. macOS is let through with a warning, but its desktop did not come up when it was last tried without the GPU. An Adreno phone whose driver does not take the engine's memory is drawn by the CPU too.
- **watchOS and iOS 16:** the same check as iOS 27. They are smaller: 3 GB of memory for the guest, and about 13 GB (watchOS) or 17 GB (iOS 16) free while they install. Only the Galaxy S25 Ultra has run them.
- **The experiments** (iOS 7, iPhone Duo, visionOS): the app runs its check for each before it downloads anything. visionOS needs an Adreno GPU. While they install, iOS 7 needs about 6 GB free, the iPhone Duo and visionOS about 24 GB each. Only the Galaxy S25 Ultra has run them.
- **Folding phones:** owners have run iOS 27 on several Galaxy Z Fold and Flip models. It takes the size of the screen in use when it starts. Before 0.2.0 some reported touches landing in the wrong place on the wide inner screen. The iPhone Duo follows the phone's hinge; one owner has shown it on a Galaxy Z Fold 8, before 0.2.4 made the folding smoother.
- A setup of iOS 27 or macOS needs about 25 GB free while it installs.

[DEVICES.md](DEVICES.md) lists the phones people have run it on, with what they saw. The [full table](docs/requirements.md) has RAM, free space and GPU details.

## Install

1. Download `ASoftware-iOS-Android-<version>.apk` from [Releases](https://github.com/alpersamur3/asoft-ios-android/releases/latest) and install it. Android asks once to allow installs from your browser or file manager.
2. Open the app and pick a system: tap **Set up** on it. macOS asks for the name and password of its account first, iOS 7 for the key of Apple's file.
3. Leave the phone on its charger and on Wi-Fi, with the app open. If it waits for you, tap **Resume**: what is done stays done. When it is done, tap the system on the home screen to start it.

More: [install in detail](docs/install.md) (how long it takes, what stops a setup), [using it](docs/using.md).

## Updating from 0.1.x

Version 0.2.0 has no QEMU any more, and iOS 26 is gone. Every system now runs as a program of the app on Android's own Linux kernel: with root it can take the screen over, without root it runs inside the app.

- **iOS 16, iOS 26 and watchOS from 0.1.x cannot be opened by 0.2.0.** Nothing is moved over. Before you update, take out any photos and files you want from them. After the update the app tells you to delete them; the space comes back.
- **iOS 26 is not coming back.** It was not replaced by another version.
- A system you want from 0.2.0 on is set up again from Apple's own files, on the phone.
- iOS 27 from 0.1.x keeps its data. Its card may say **Update needed** once: that remakes only its kernel.

## What works today

**Works**
- iOS 27, without root: touch, iOS's keyboard, the side button and the volume keys, sound, and the network through the phone's own connection. It is experimental.
- macOS 27.2.1, set up on the phone from Apple's own restore file: it runs with and without root. Touch lands on what is under the finger, there is an on-screen keyboard with the Mac's keys, and a keyboard and a mouse that Android sees work too. In the rooted mode the screen can act as a trackpad. Only the Galaxy S25 Ultra has run it.

**Partly**
- iOS 27 with root (it takes the whole phone over, and Android's framework stops while it runs): on the Galaxy S25 Ultra the display, touch, 3D graphics, calls, SMS and mobile data work, sound partly. Owners have started it on about 30 other models, with a port or with settings the app makes up from the phone; what works there differs a lot ([list](DEVICES.md)). [Details](docs/rooted-mode.md).
- macOS with root on the Galaxy S25 Ultra: a Bluetooth mouse and keyboard have worked, and so has a monitor on the USB-C port (as a second display or mirrored). Without root a monitor does not become the Mac's display.
- The App Store in iOS 27 can be browsed without an Apple ID.
- Speed: both systems are slow next to the real devices.

**Not yet**
- Apple ID sign-in, App Store downloads and purchases.
- The camera and the mobile network in iOS 27 without root.

New in iOS 27 in 0.2.0: phones whose CPU has no pointer authentication (PAC) are let through, because the engine makes iOS's code plain; more Adreno GPUs (710, 720 and 825 were added); two switches in iOS 27's menu for smoother frames (frame pacing, and locking to the panel's refresh), both off until you turn them on; a frame rate choice, 60 Hz until you switch to the panel's rate (the **60 Hz** link under the Start button); smoother scrolling on Adreno phones (the GPU driver waits for any of its frames at once).

[What each system does](docs/systems.md), in detail.

## More systems

- **watchOS** (preview): watchOS 27.2 as an Apple Watch Series 9. Like the others it runs as a program of the app, and the phone sets it up from Apple's own file. The face, the Smart Stack, the app grid and the Digital Crown work; two known problems are in [the details](docs/systems.md#watchos-preview).
- **iOS 16**: iOS 16.7.16 as an iPhone X. Like the others it runs as a program of the app, and the phone sets it up from Apple's own file. Safari opens pages, but heavy ones, such as Google search results, can close.

Three experiments, each set up on the phone from Apple's own file too:

- **iOS 7**: iOS 7.1.2 as an iPhone 5s, with its Home button. Apple's file is encrypted and the app has no key for it: **Find the key** opens a wiki page in your browser, and you paste the key in. It has no sound yet.
- **iPhone Duo**: iOS 27.3 with both of its screens. You fold it with a tab on the screen, or with the phone's own hinge on a phone that folds like a book. The first picture came after about 45 seconds on a Galaxy S25 Ultra. It has no face unlock.
- **visionOS**: visionOS 27.2. The phone is a window into the room: turn it to look around. Turn **Walking** on and you can lean, crouch and walk in it too, tracked with the camera by ARCore (the phone needs Google Play Services for AR). A goggles view draws one picture for each eye, and a game controller works. On mobile data Safari's pages can stay blank; use Wi-Fi.

What is known about each is in [the details](docs/systems.md#the-experiments).

## More

- [asoftware.tr](https://asoftware.tr): the project's site
- [Windows version](https://github.com/alpersamur3/asoft-ios): the systems on a PC, kept in its own repository
- How it works: [the setup and the engine](docs/how-it-works.md), [the rooted mode](docs/rooted-mode.md)
- If something goes wrong: [troubleshooting](docs/troubleshooting.md)
- [Changes by version](docs/changes.md) · [Building the app](docs/build.md)
- [Credits](CREDITS.md): the projects this is built on and the people who helped
- [Licenses](#licenses)

## Licenses

The app's code is MIT ([LICENSE](LICENSE)). The APK also carries other projects' code under their own licenses (Mesa's Turnip, OneiOS's engine and more): the full list, with where each source is, is in [docs/licenses.md](docs/licenses.md). Who built what this stands on is in [CREDITS.md](CREDITS.md).

Not affiliated with Apple Inc. Apple, iOS, macOS, watchOS and visionOS are trademarks of Apple Inc. Android is a trademark of Google LLC.
The Android robot is reproduced or modified from work created and shared by Google and used according to terms described in the Creative Commons 3.0 Attribution License.
