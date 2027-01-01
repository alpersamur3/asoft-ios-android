# What each system does

Since 0.2.0 every system runs the same way: its kernel is a program of the app on Android's own
Linux kernel, and its processes run directly on the phone's CPU and GPU ([How it works](how-it-works.md)).
There is no QEMU and no emulated CPU. Without root the system runs inside the app; with root it can
take the whole phone over ([the rooted mode](rooted-mode.md)). Coming from 0.1.x:
[Updating from 0.1.x](#updating-from-01x).

## iOS 27 (experimental)

iOS 27.0.1 (24A446, as an iPhone18,2): iOS's kernel runs as a program on Android's own Linux kernel
and iOS's processes run directly on the phone's CPU and GPU ([How it works](how-it-works.md)). It has
run on a Galaxy S25 Ultra only. Both modes use the same image set and the same data, so what you did
in one is there in the other.

*Native* here means that iOS's own code, its kernel included, runs on the phone's CPU untranslated.
It is not bare metal: iOS's kernel is a program on Android's Linux, and the engine stands in for the
hardware around it (the timer, the interrupt controller and the devices).

- **Without root**, from the card on the home screen: touch, iOS's keyboard, the side button
  and the volume keys, sound, and the network through the phone's own connection. A new iPhone gets
  32 GB of storage unless you choose another size (16 to 256 GB) before its first start, and the phone
  holds only what iOS really uses. Not there: the camera and the mobile network. iOS 27 runs as
  about 250 small processes of the app, and Android 12 and later end an app's child processes past
  a limit of 32, so the app starts it only once that limit is lifted (*Disable child process
  restrictions* in Developer options on Android 14 and later; the Start question shows the way for
  each Android version).

- In both modes the App Store can be browsed without an Apple ID: its Games, Apps and Search pages
  load, their requests signed on the phone. Apple ID sign-in, downloads and purchases do not work.

- With root, iOS 27 takes the whole phone over: see [the rooted mode](rooted-mode.md).

- **.ipa files** can be installed: the app signs them again on the phone and iOS 27 installs them at its
  next start.

New in 0.2.0:

- **Phones without pointer authentication (PAC).** An older CPU has no PAC. The engine then makes
  iOS's code plain when it loads it, which needs a code map made for the very set and GPU plug-in the
  app installs; the app checks that the map fits before it starts.
- **More Adreno GPUs.** The Turnip the app brings now knows the Adreno 710, 720 and 825 (#1056).
- **Frame pacing and a lock to the panel's refresh.** Two switches in iOS 27's menu, both off until you
  turn them on. Frame pacing holds back a frame that would share a refresh of the panel with the one
  before it, so frames are not shown twice in one refresh and skipped in the next. The lock puts the
  guest's display tick on the panel's refresh grid.
- **Frame rate.** Without root iOS 27 draws at most 60 frames a second until you choose the panel's rate
  (the **60 Hz** link under the Start button, or **Frame rate** in iOS 27 settings). Used from the next start.
- **Smoother scrolling on Adreno phones.** The GPU driver iOS 27 brings waits for any of its frames at once.
  It came with a new kernel and GPU plug-in, so a set made before it says **Update needed** once.
- **A phone without an Adreno GPU** draws iOS 27 through its own Vulkan driver, and on the CPU when that
  fails. Neither was run on such a phone yet.

## macOS (experimental)

macOS 27.2.1 (26B131, as a VirtualMac2,1), the same engine as iOS 27. Its image set is made on the
phone from Apple's own restore file: Set up asks for the name and password of the Mac's account
first, downloads about 14 GB from Apple's servers, decrypts the OS image on the phone and makes the
Mac's data in a small helper that comes with the app. A setup needs about 25 GB free at the start.
Without root the Mac gets 4 GB of memory; with root it gets what is left above the 6.3 GB that
Android keeps (4.5 GB on the Galaxy S25 Ultra).

- **Without root**, in the app: the desktop on the phone's GPU, touch (a touch lands on what is under
  the finger), an on-screen keyboard with the Mac's keys, and a hardware keyboard and a mouse that
  Android sees. The screen is held in landscape (the other systems stay upright): the Mac's wide desktop
  fills the window instead of sitting as a band in a portrait one. The turn follows the set's
  `rotate=` (90 is the usual landscape, 270 the other one); turning the phone does not restart the Mac.
  macOS runs as about 500 processes of the app, so Android's limit on an app's child
  processes has to be lifted here too.
- **With root**, the same Mac takes the phone over. The screen can act as a trackpad (a tap clicks,
  two fingers scroll), with a pointer speed; the settings are on the rooted page, under its Details link. The engine also
  speaks to the phone's Bluetooth chip itself, so a Bluetooth mouse and keyboard can be paired; these
  have worked on the Galaxy S25 Ultra. A monitor on the USB-C port becomes the Mac's second display
  (extended or mirrored); without root it does not.
- It has run on a Galaxy S25 Ultra only; on another model the app says so. A phone with less than
  about 10 GB of memory gets a note, as for iOS 27. With root, a phone that would leave the Mac
  less than 1 GB (most 8 GB phones) cannot start it, and under 4 GB the start says so first.
- **Remove macOS from this phone** (its menu) deletes its image set and the Mac's data in one go.

## Updating from 0.1.x

0.2.0 has no QEMU. iOS 16, iOS 26 and watchOS of 0.1.x ran inside it, and 0.2.0 cannot open them:
nothing is migrated.

- Before you update, take out any photos and files you want from the old iOS 16, iOS 26 or watchOS.
- After the update the app shows a notice to delete the old systems. The space comes back.
- iOS 26 is dropped for good; it was not replaced by another version.
- The systems 0.2.0 has are set up fresh from Apple's files, on the phone.
- iOS 27 from 0.1.x keeps its data. After an update that brings a newer kernel its card says
  **Update needed**: that remakes only the kernel (under a minute, with an 8 MB download).

## watchOS (preview)

watchOS 27.2 (24S118, as an Apple Watch Series 9). Like iOS 27 and macOS it runs as a program of the app,
with no QEMU, and the phone sets it up from Apple's own file: about 5 GB to download, about 13 GB free
while it installs. It draws on the phone's GPU and gets 3 GB of memory. A drag on the drawn Digital Crown
turns it, and the volume keys turn it a notch. It has run on a Galaxy S25 Ultra only.

Known in 0.2.0:

- While the phone charges or is on a USB cable, the watch goes into its Nightstand mode; after its
  side button turns the screen off, the screen can stay dark when it wakes. Seen only with the cable
  in; not tried without it.
- The first start, and each screen the first time it is shown, stutters while the GPU's programs are
  built. From the second start on it does not.

## iOS 16

iOS 16.7.16 (20H392, as an iPhone X). Like iOS 27 and macOS it runs as a program of the app, with no QEMU,
and the phone sets it up from Apple's own file: about 6 GB to download, about 17 GB free while it installs.
It draws on the phone's GPU and gets 3 GB of memory. It has run on a Galaxy S25 Ultra only.

## The experiments

Three more systems, which run the same way: as a program of the app, set up on the phone from Apple's own file.
All three have run on a Galaxy S25 Ultra only, and less than the others.

### iOS 7

iOS 7.1.2 (11D257, as an iPhone 5s): about 1.5 GB to download, about 6 GB free while it installs. The drawn
phone has its Home button. It draws on the phone's GPU, and Safari has opened a page.

- Apple's disk image is encrypted and the app has no key for it. Set up asks for the key; **Find the key** opens
  The Apple Wiki's page in your browser, where you copy the Key under Root Filesystem. The app reads nothing from
  that page itself, and deletes the key once the image is open.
- It has no sound yet.

### iPhone Duo

iOS 27.3 (24C69, as an iPhone19,4) with both of its screens: about 12.6 GB to download, about 24 GB free while it
installs. A tab on the screen folds it. On a phone that folds like a book it follows the phone's own hinge; one owner has
shown that on a Galaxy Z Fold 8 (#1513). For speed, pick iOS 27.

- It draws at two thirds of its size, which is lighter on the phone; **Sharper picture** in its settings draws it full size.
- It has no face unlock. With a passcode set, its Settings may still offer "Unlock with Front Camera", but a face
  cannot be enrolled.

### visionOS

visionOS 27.2 (24N120, as an Apple Vision Pro): about 12.6 GB to download, about 24 GB free while it installs. The
phone is a window into the room: turn it to look around, or use a game controller. The drawn Digital Crown turns, and
the rooms come from Apple too. It needs an Adreno GPU (it has no CPU drawing) and gets 4 GB of memory; 5 and 6 GB are
in its menu.

- **Walking** (off at first, in its settings): lean, crouch and walk, and you move in visionOS too. ARCore follows the
  phone with the camera, so it needs Google Play Services for AR and the camera permission. The app does not store or
  send the camera's pictures. The phone gets warmer and the battery lasts less. Without it, turning still works.
- **Goggles** (a button in the bar): one picture for each eye, for a phone in goggles. It was tried on the phone's
  screen, not in real goggles yet.
- On mobile data Safari's pages can stay blank. Use Wi-Fi.
- With 4 GB, opening Safari first and then White Sands can turn the picture black. Open White Sands first,
  then Safari: that order worked.
- The sound can stutter while a room loads.
