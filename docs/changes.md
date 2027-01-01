# Changes by version

What changed in each release since 0.1.8, as the README said it before it was shortened. The newest is
first; the 0.1.x entries below it are in the order they came.

New in 0.2.4:

- **The iPhone Duo folds much more smoothly.** In one run each on a Galaxy S25 Ultra the picture settled after 1.3 s
  instead of 1.9 s, and the longest standstill of a fold was 0.15 s instead of 0.77 s on average. Upright it is now
  folded by a tab on the Duo itself, sideways by a track next to it. A Duo that is set up already needs the app's
  small update (about 20 MB) for this; its data stays.
- **Rooted mode: iOS 27 gets 3 GB of memory on an 8 GB phone**, as it does without root. It got about 2 GB (#1222).
- **Android's memory squeeze takes less from the running system.** What Android had swapped out counted as a shortage
  even while the phone had memory free, and up to 1 GB was then taken back from the system for no need.
- **The memory choice can be undone.** On some 8 GB phones 3 GB, the app's own choice, could not be picked again once
  6 GB had been chosen (#1577).
- **A crash at the moment a service starts is fixed** ("ForegroundServiceDidNotStartInTimeException", #1588). It was
  found by reading the code; it could not be brought about here.

- **iOS 7: the IPSW file you pick is used.** The app copies it first, and Set up could be pressed before the copy
  was done: it then downloaded Apple's file instead. Set up now waits, the page shows how far the copy is, and
  while the setup reads your file it no longer says "Downloading from Apple". A file that is not taken now says
  why; before, an older setup error on the page hid that (#1530).
- **A crash of iOS no longer turns the GPU off.** When the system itself crashed, the app took the end of its GPU
  process for a GPU failure, and the next start drew on the CPU, which is slow (#1531).
- **Rooted mode: a crash of the phone no longer blocks Set up.** The note of who owns iOS's data could be left empty by
  the crash, and Set up then stopped with "the Data store could not be given back to the app" every time. The app
  now takes the owner of its own folder when the note is no use, also after the app was installed again (#1007).
- **When the GPU process of a phone without Adreno crashes, the log says where** (#1571). That crash itself is not fixed.
- **The port request is gone.** A phone without a port is tried with one the app makes up; "How did it go?" then
  sends the phone's facts with the answer. Ports and "Check for a port" stay.
- **All screens are ready for translation**: the last seven parts (#1554, #1578, #1587, #1592 to #1595).
- **More phones in the list of tested phones.**

New in 0.2.3:

- **iOS 27 starts on phones without pointer authentication (PAC).** 0.2.0 to 0.2.2 let these phones in, but
  the iOS 27 kernel stopped after about ten seconds (exit 4, "logd exited"): the engine left the first 16 KiB of
  every iOS program unchanged, and logd has code there (#1490, #1498, #1502, #1510). The PAC of a Galaxy S25
  Ultra was switched off to try it; no phone whose CPU has none was at hand.
- **The iPhone Duo keeps to Android's rotation lock** (#1513), and its picture gets the whole screen of a folding
  phone: the side bar lies over it. Neither was tried on a folding phone.
- **visionOS's Room: Phone's camera shows the camera**, which was black in 0.2.0 to 0.2.2, and the Home button no
  longer closes Home while visionOS is still opening it after a start.
- **More of the app's texts are ready for translation**: the .ipa installer (#1500), the child process limit
  screen (#1508), iOS 27's display screen (#1514), the controller screens (#1515), visionOS's dialogs (#1519), the
  running screen with its side bar (#1521), the Duo's Details rows (#1523) and the setup's progress view with the
  dialogs before a start (#1524).

New in 0.2.2:

- **A works report for every system.** After ten good minutes a system's menu has **Send a works report**,
  which opens a prefilled GitHub issue for the list of [tested phones](../DEVICES.md). Until now only iOS 27
  had it, by mistake. It is there for macOS (inside the app and in the rooted mode, each with a report of its
  own), iOS 16, watchOS, iOS 7, the iPhone Duo and visionOS too.
- **A rooted macOS session is no longer kept as an iOS 27 run**, and a crash of another system no longer marks
  iOS 16's.
- **The list of tested phones has a part for each of these systems.**

New in 0.2.1:

- **iOS 16 and iOS 7 on phones without pointer authentication (PAC).** 0.2.0 let these phones download
  every system and then refused to start any of them while iOS 27 was not installed. iOS 16 and iOS 7
  start now: their programs need no PAC, so the engine makes only the kernel plain and leaves the
  programs as they are. The PAC of a Galaxy S25 Ultra was switched off to try it; no phone whose CPU
  has none was at hand.
- **macOS, watchOS, visionOS and the iPhone Duo say so before the download** when the phone's CPU has no
  PAC: they need it in this version. iOS 27 is as it was.

New in 0.2.0: **ASoftware is an Android app that runs iOS 27 and macOS on the phone itself, and no system
runs in QEMU any more.** Every system now runs as a program of the app on Android's own Linux kernel,
on the phone's own CPU and GPU: without root inside the app, or with root taking the screen over. iOS 26
is dropped entirely, and it was not replaced by another version. A system of 0.1.x (iOS 16, iOS 26 or
watchOS) cannot be opened by 0.2.0 and nothing is moved over: the app shows a notice to delete it, and
the systems 0.2.0 has are set up fresh from Apple's files on the phone. Take out your photos and files
before you update ([Updating from 0.1.x](systems.md#updating-from-01x)).

- **macOS 27.2.1 (26B131)** is new: it is set up on the phone from Apple's own restore file (Set up asks
  for the Mac's account name and password first), runs with and without root, and has a screen
  keyboard with the Mac's keys, a hardware keyboard and mouse that Android sees, and in the rooted mode
  a trackpad mode (a tap clicks, two fingers scroll) and Bluetooth. The desktop starts with the Sequoia
  wallpaper. **Remove macOS from this phone** deletes it in one go. It has run on a Galaxy S25 Ultra only.
- **One engine** runs iOS 27 and macOS (OneiOS's xnuhost with our changes), and the phone check is the same
  for both: an Adreno GPU, the engine's own check of the CPU and of the GPU driver's memory import, memory
  as a note. Android's limit on an app's child processes counts for both (macOS runs as about 500).
- **iOS 27 on phones without pointer authentication (PAC).** Older CPUs have none. The engine makes iOS's
  code plain when it loads it, with a code map that the app checks against the set it installed; an old
  GPU driver that refuses the guest's memory is handled by an import thread of the engine.
- **More Adreno GPUs**: the Turnip the app brings knows the Adreno 710, 720 and 825 (#1056). iOS 27's GPU
  plug-in is the new stack's (metal2vulkan d3a4b9270, with an icon cache and a list of services that start
  only when asked for), and chronod no longer aborts on an early display query.
- **Smoother frames**: two switches in iOS 27's menu, **Frame pacing** and **Lock to the panel's refresh**,
  both off until you turn them on.
- **A memory bridge** in the engine lets a system give memory back to Android when the phone is short. On the
  Galaxy S25 Ultra iOS 27 was seen to hand back about 250 MB this way.
- **The new home**: one stage per system, one state line, one button, details in a sheet; a first run
  where the phone check grows a tree with an apple for each system (shaken twice, the three experiments fall too); setup as a ring; the name is **ASoftware** everywhere, with a new icon,
  boot screens and notification mark; the rooted pages restyled the same way.
- The rooted mode's ports may name a Bluetooth service as `aidl` or `auto`; the Galaxy S25 Ultra's port
  names `aidl`; the Galaxy S24 Ultra, S25, S26 Ultra and Phone (3a) Pro say `auto` (AIDL first, then HIDL).
- Crash reports hide `/Users/NAME` also without a path behind it.
- **watchOS 27.2** (24S118, as an Apple Watch Series 9) runs as a program of the app like the others, set up
  on the phone from Apple's own file. It draws on the phone's GPU; a drag on the drawn Digital Crown turns it,
  and so do the volume keys. Two known problems are in [the details](systems.md#watchos-preview).
- **iOS 16.7.16** (20H392, as an iPhone X) runs as a program of the app like the others, set up on the phone
  from Apple's own file. It draws on the phone's GPU.
- **Three experiments**, each set up on the phone from Apple's own file and tried on a Galaxy S25 Ultra only:
  **iOS 7.1.2** (11D257, as an iPhone 5s; Set up asks for the file's key, which the app does not have; **Find the key**
  opens the page it is on; no sound yet),
  the **iPhone Duo** (iOS 27.3, 24C69, with both of its screens and a fold bar) and **visionOS 27.2** (24N120:
  the phone's motion turns the view; it needs an Adreno GPU; on mobile data Safari's pages can stay blank).
  Known gap: **the iPhone Duo has no face unlock**. With a passcode set, its Settings may still offer
  "Unlock with Front Camera", but a face cannot be enrolled.
- **On a phone that folds like a book** the first run and What's new show the iPhone Duo first, bending with
  the phone's own hinge. It has not been tried on a folding phone yet.
- **Smoother iOS 27 on Adreno phones.** The GPU driver iOS 27 brings waits for any of its frames at once
  instead of asking for each in turn (new kernel kit and GPU plug-in: an iOS 27 set from an earlier 0.2.0 build
  or from 0.1.x says **Update needed** once). On the Galaxy S25 Ultra, without root, scrolling the home screen's
  pages went from 71 to 108 frames a second (three runs) to 109 to 112, at the panel's rate. The engine also no longer queues an
  unmap of pages it never mapped, and on a guest of 4 GB or more the GPU's idle pool is larger.
- **iOS 27 without root starts at 60 Hz.** The rate is under the Start button (**60 Hz**) and in **iOS 27
  settings**; one tap switches to the panel's rate, which is smoother on a 120 Hz screen and warmer.
- **The App Store's signing service gives up** after eight tries with growing waits when it cannot reach
  Apple, instead of trying every 30 seconds for as long as iOS runs.
- **A phone without an Adreno GPU** draws iOS 27 through its own Vulkan driver (Vulkan 1.1 or newer; the first
  such start downloads a library of about 20 MB), and on the CPU when that fails. It has run only on a Galaxy
  S25 Ultra standing in for such a phone.
- **A finger near the top or bottom edge** of iOS 27 and iOS 16 goes down on the edge, so the Notification
  Centre and the Control Centre open with a normal swipe.
- **Engine fixes from other phones' reports**: the little cores are found from the phone's own layout, a GPU
  driver that refuses the guest's memory is served by address, a stalled CPU thread is noted and kicked again,
  the display path no longer waits under its lock, and the rooted mode notes what the system changed in the
  modem's settings.
- **Rooted macOS starts at 60 Hz** (cooler: about a tenth less power on the Galaxy S25 Ultra); the frame rate
  row can raise it.
- **A folding phone's cover screen** can show the system in the rooted mode (a Display row; #1185).
- **Setup** (by R316N-BD, #1371): a download whose file went missing or short is fetched again instead of
  being taken as done, the "not enough room" answer says how much is missing when both numbers round the same,
  and the app's own answers and pauses are no longer offered as crash reports. The Wi-Fi switch is in plain
  view, and **Install apps** and **Display** sit under iOS 27's button.
- **The boot pictures** are AV1 video, run by the clock, with a wait loop for every system.

New in 0.1.8: **iOS 27 runs natively**, on the phone's own CPU and GPU with no QEMU and no CPU translation:
without root as an app, or with root taking the whole phone over. It is experimental and has run on a
Galaxy S25 Ultra only ([more](systems.md#ios-27-experimental)).

0.1.9 fixes its start without root: in 0.1.8 iOS 27's kernel panicked a few minutes after Start on
phones other than ours ("no task process or thread").

0.1.9.1 fixes the next start after Android closed the app under iOS 27 ("data is in use by another
xnuhost"), carries the rooted-mode port for the Galaxy S23 Ultra, lets a rooted phone without a port
try the mode, adds ways to remove iOS 27 and the rooted copy from the phone, and draws iOS 27 for the
phone's own screen, with a Display page for the screen size and the UI size (by itsAllexB).
