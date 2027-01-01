# Credits

ASoftware is built on other people's work, and a good part of what got fixed was found by the
people who use it. This page names both. It covers the Android app (this repository) and the Windows
version ([asoft-ios](https://github.com/alpersamur3/asoft-ios)). The licenses are in the
[README](README.md#licenses).

## Built on

| Project | By | What it is here |
| --- | --- | --- |
| [XNU](https://github.com/apple-oss-distributions/xnu) and [hfs](https://github.com/apple-oss-distributions/hfs) | Apple, open source | The iOS 16 kernel of 0.1.x was XNU 8796 built with ios-sweet's patches and ours. The kernel of every system in 0.2.0 is XNU 12377 built with UniXNU's, OneiOS's and our changes, with parts of Apple's [libpthread](https://github.com/apple-oss-distributions/libpthread) and [libdispatch](https://github.com/apple-oss-distributions/libdispatch). |
| [darwin-xnu-build](https://github.com/blacktop/darwin-xnu-build) | blacktop | The build scripts our CI compiles that kernel with. |
| [reims-vgpu](https://github.com/steelbrain/reims-vgpu) and [metal2vulkan](https://github.com/steelbrain/metal2vulkan) | steelbrain | The host side of Apple's paravirtual GPU and the Metal to Vulkan translator. The Metal plug-ins of iOS 27, iOS 16, watchOS, visionOS and macOS carry metal2vulkan. Our Android and Windows ports of both were linked into QEMU (on Android in 0.1.x; the Windows version still does). |
| [Mesa Turnip](https://gitlab.freedesktop.org/mesa/mesa) | the Mesa project | The Vulkan driver the app brings for Adreno GPUs, built with our patches. It is also inside every system's GPU plug-in, and iOS 7's OpenGL ES is made from Mesa. |
| [ipsw](https://github.com/blacktop/ipsw) | blacktop | The Windows installer uses it, and the app reads the key list it carries when Apple's key service does not answer. |
| [apfs-fuse](https://github.com/sgan81/apfs-fuse) | sgan81 | Mounts Apple's disk images in the small helper VM that builds the disks during setup. |
| Linux 6.12 and Ubuntu 24.04 packages | kernel.org, Ubuntu | That helper VM. |
| [lzfse](https://github.com/lzfse/lzfse), [Conscrypt](https://github.com/google/conscrypt), the [Vulkan loader](https://github.com/KhronosGroup/Vulkan-Loader) | Apple, Google, Khronos | Decoding Apple's archives during setup, TLS 1.3 for Wireless debugging pairing, and loading Turnip. |
| [OneiOS](https://github.com/akshaynexus/OneiOS) | akshaynexus | Every system of 0.2.0 on the phone. Its engine (xnuhost) and sound helper run them in the app without root; the rooted mode adds its display and camera helpers. The setups download its helper and kernel kits, and a start its GPU plug-in. We build them from its source as of 2026-12-06, the engine with our changes. OneiOS is under the MIT License; its notice is at the end of this page. |
| [UniXNU](https://github.com/UniXNU/UniXNU) and [Droid-VM's fork](https://github.com/Droid-VM/UniXNU) | UniXNU, Droid-VM | The patches, platform drivers, prelink method and OS profile behind the systems' kernel, and their Adreno Metal driver: [NativeMetal](https://github.com/Droid-VM/NativeMetal), [NativeAdreno](https://github.com/Droid-VM/NativeAdreno), [NativeMobileDisplay](https://github.com/Droid-VM/NativeMobileDisplay), [AdrenoPM4](https://github.com/UniXNU/AdrenoPM4) and Droid-VM's [Mesa fork](https://github.com/Droid-VM/mesa), Turnip for iOS. |
| [dash](https://git.kernel.org/pub/scm/utils/dash/dash.git) and [Dropbear](https://github.com/mkj/dropbear) | the dash project, mkj | The shell and the SSH server in iOS 27's helper kit. |
| OneiOS's sapd and [ipatool](https://github.com/majd/ipatool) | akshaynexus, majd | The App Store's signing service in iOS 27's boot add-on: OneiOS's Rust port of ipatool v2.7.0's SAP code (both MIT). It signs the App Store's requests on the phone with Apple's own CoreFP, which it fetches from Apple; no Apple file is shipped. |
| [Unicorn](https://github.com/unicorn-engine/unicorn) | the Unicorn project | The CPU emulator sapd runs Apple's CoreFP in (2.1.4, GPL v2, linked into sapd). |
| [hakios-xnu-kernel](https://github.com/oosexgang/hakios-xnu-kernel) | oosexgang | Its two hook libraries (inject_mescal, inject_store) send the App Store's signing to sapd. In ours inject_store reads its switch file from the add-on, and inject_mescal reports to sapd and waits for AppleMediaServices. MIT. |
| HakiOS and [iOSPlus10](https://github.com/akshaynexus/iOSPlus10) | the HakiOS authors, akshaynexus | The capture device behind the iPhone Duo's camera, in OneiOS's version with our changes. MIT. |
| [iDroid](https://github.com/tiann/iDroid) | tiann | Its metal2vulkan patches (gpu/patches, 37 of them, dual licensed GPL-2.0-or-later or LGPL-3.0-or-later, as metal2vulkan is) are in the GPU plug-ins of iOS 27, the iPhone Duo, iOS 16, watchOS, visionOS and macOS; the authors are named in each commit. None of its code is in the app. |

### Earlier versions (0.1.x)

The QEMU route: 0.1.x ran iOS 16, iOS 26 and watchOS in QEMU, and iOS 26 is gone since 0.2.0. These credits stay.

| Project | By | What it was here |
| --- | --- | --- |
| [QEMU](https://github.com/qemu/qemu) | the QEMU project | The machine iOS 16, iOS 26 and watchOS ran in until 0.1.9.x. We built it from our fork with our patches. 0.2.0 runs no system in it. |
| [qemu-sptm](https://github.com/jprx/qemu-sptm) | jprx | QEMU with Apple's SPTM, TXM and GXF: the machine iOS 26 and watchOS booted on, and the base of our fork. |
| [darwin-vm](https://github.com/jprx/darwin-vm) | jprx | Its sysroot (a shell and file tools) ran the disk steps of the iOS 26 and watchOS setup (0.1.x). |
| [ios-sweet](https://github.com/dipa-studio/ios-sweet) | dipa-studio | The XNU port iOS 16 booted on in 0.1.x. Our iOS 16 kernel patches and the Windows version descend from it. |
| [vphone-cli](https://github.com/Lakr233/vphone-cli) | Lakr233 | Its GraphicLoader, the Metal compiler plugin inside iOS 26 (0.1.x), built by our CI with one patch. GraphicLoader is based on [0xjohnnydev](https://github.com/0xjohnnydev/0xjohnnydev.github.io)'s clean-room metal-patch. |
| [Termux packages](https://github.com/termux/termux-packages) | Termux | The libraries QEMU links on Android. On Windows the same job is done by MSYS2's packages. |

## Learned from

Read while building this. They showed the way more than once.

### The iOS 26 research (0.1.x)

- [vphone-cli](https://github.com/Lakr233/vphone-cli) (Lakr233): the research on Apple's vphone600
  guest, from Setup Assistant and activation to the guest's GPU driver.
- [orchard](https://github.com/yaelliethy/orchard) (yaelliethy): an Apple arm64 guest on an x86 host
  under TCG, with reims drawing on the host's Vulkan GPU.
- [MAXZVER's reims-vgpu fork](https://github.com/MAXZVER/reims-vgpu): a Windows port of reims before
  ours, and what it took to share the guest's memory with the GPU there.
- [OpenSEP](https://github.com/owngoal-dev/OpenSEP) and OpenAVB (owngoal-dev): what the vresearch1
  platform expects from its host.
- [vphone-linux](https://github.com/YahiaAngelo/vphone-linux) (YahiaAngelo): the same guest and GPU
  stack on Linux, and its route to the GPU driver.
- [super-tart-vphone-writeup](https://github.com/wh1te4ever/super-tart-vphone-writeup) (wh1te4ever):
  why iOS 26 stays on a black setup screen without the Metal driver.

### Also

- AOSP's adb and BoringSSL: the app's own adb client is written after them.
- [termux-app](https://github.com/termux/termux-app)'s documentation of Android's child process
  limit.
- [OneOS](https://github.com/akshaynexus/OneOS) (akshaynexus, a fork of
  [fahadalijaved's](https://github.com/fahadalijaved/OneOS)) and [OneLineage](https://github.com/WeWaffles/OneLineage)
  (WeWaffles): how a rooted phone hands itself over to iOS and back, which of Android's services stop
  and come back in which order, the waits, and a phone restart whenever something is unsure. The
  rooted mode's scripts are our own; the way they behave comes from these. What it still shares with
  OneOS (the root managers' names, the two phones, the engine's log lines) is in
  [ROOTED-MODE-CREDITS.md](ROOTED-MODE-CREDITS.md).
- The phone records of [OneiOS](https://github.com/akshaynexus/OneiOS) (akshaynexus) and the forks
  that read those phones: [YMGPwcca's](https://github.com/YMGPwcca/OneiOS) for the Galaxy S26 Ultra,
  [NoNameBuilder's](https://github.com/NoNameBuilder/OneiOS) and
  [xaxaapple's s25ver](https://github.com/xaxaapple/s25ver) for the Galaxy S25. The rooted mode's
  ports for these two phones (0.1.8) are made from those facts, among them the S26 Ultra's two CPU
  zones that are trip values, not sensors.
- The people who sent their phone's facts as a port request, the first from phones of other makers:
  zaidanfaiz (POCO F7 Ultra), ArturGG (POCO F8 Ultra), mls0x1 (Xiaomi 14 Ultra), MattTheTekie
  (OnePlus 12R), roxonpl (OnePlus Nord 6) and Malo1301 (Fairphone 6).

## People

Listed here: a patch, a test build run and reported back, or a report that a release's notes or a
fix's commit names. Names are GitHub logins. Everyone who sent a "works" report is behind the
[tested phones list](DEVICES.md).

### Patches

- [JONIMONI09](https://github.com/JONIMONI09): Wireless debugging's own-address check on Android 14 and
  later, guards for zero-size screens and for a setup screen that is closing, scrolling Logs buttons
  (#391, #392, #393, #395, in 0.1.8). Pause after this step, typing the pairing code in the app, the
  saves screen and the app category are ideas from #371 and #372, written anew for 0.1.8.
- [southstar21dev](https://github.com/southstar21dev): the rooted mode's port for the Galaxy S23 Ultra,
  written and run on their own phone, with what was seen in it (#694).
- [poohpiggy](https://github.com/poohpiggy): the credits screen, the hosted bar and the logs screen take
  their text from strings.xml, the first steps towards translations (#715, #741), and the settings
  rows the same way (#843, in 0.1.9.2), then the port request page (#984) and the setup screen (#1124,
  in 0.2.0), the .ipa installer screen (#1500), the child process limit screen (#1508),
  iOS 27's display screen (#1514), the controller screens (#1515) and visionOS's walking, room, VR controller
  and goggles dialogs (#1519), the running screen with its side bar (#1521), the Duo's Details rows
  (#1523) and the setup's progress view with the dialogs before a start (#1524, all eight in 0.2.3),
  and in 0.2.4 all that was left: the home screen's remaining texts with the save and battery dialogs (#1554),
  the hosted setup (#1578), the home panels, Details sheets and Works report (#1587), the rooted mode (#1592),
  the first run (#1593), the background services and notifications (#1594) and the last dialogs (#1595).
- [babyharpsea](https://github.com/babyharpsea): iOS 27's memory choice in the card's menu (#907) and the
  rooted port for the Nothing Phone (3a) Pro (#906), in 0.1.9.2; the memory sheet's swap line (#967) and the app
  log's GPU line (#966), in 0.1.9.3.
- [itsAllexB](https://github.com/itsAllexB): iOS 27's Display page (the screen in use, a custom size,
  the UI size), so iOS 27 fills a phone of another shape and a foldable's inner screen, and a denser
  Home swipe, written and run on their Galaxy Z Fold 7 (#782).
- [YMGPwcca](https://github.com/YMGPwcca): two display fixes made in OneiOS that iOS 27's engine carries
  as they are since 0.1.8 (the test square's damage in one flush a frame, no takeover in the
  non-disruptive display test; OneiOS b01f14ac, 7f66b7a6).
- [Cod3Uchiha](https://github.com/Cod3Uchiha) and [Palexi-Debug](https://github.com/Palexi-Debug): ideas from
  their forks, written anew for 0.1.8: the download syncs its progress every four chunks, and no wait
  for an mDNS announcement while Wireless debugging is off.
- [Hubitski](https://github.com/Hubitski): setup logs at any time, the memory sheet, keep the screen
  on, the thermal text (#184, in 0.1.7); iOS 27's screen in R,G,B,X on Android 16, found and run on their
  Galaxy S22 Ultra, where surfaceflinger aborted on its B,G,R,A buffers and Android's framework restarted
  (#988, in 0.1.9.3); the Adreno 730's GPU found again by keeping its chip id's last byte, which left the
  Galaxy S22's iOS 27 with no Metal device and drawing on the CPU (asoft-hosted #1, in 0.1.9.3).
- [gangg111](https://github.com/gangg111): the first .ipa of a phone no longer fails with "installer.addon.part:
  ENOENT", the folder is made before the installer's part is kept, run on their Galaxy Z Fold7 (#1043, in 0.1.9.3).
- [R316N-BD](https://github.com/R316N-BD): Logs reports no longer take the app's own stops or a routine
  pause of the setup as their title, "Not enough room" names the missing megabytes when both amounts round
  to the same GB, and a download's marker file no longer stands in for a missing or cut file of the IPSW
  (#1371, in 0.2.0).
- fasilfaezi: ran iOS 26 on a Mali GPU with our engine and sent what it took, and the cache
  maintenance for the GPU check on such GPUs (#82, in 0.1.6).
- [ItzPriyatanuDas](https://github.com/ItzPriyatanuDas): found that AMD's Vulkan driver needs one
  extension hidden. The fix in the Windows version 0.3.0 is that diagnosis (asoft-ios #2).

### Test builds

Ran a test build on their own phone and sent the result back:
[Pronian](https://github.com/Pronian) (#96), [ARDACD](https://github.com/ARDACD) (#148),
[DarkXonline](https://github.com/DarkXonline) (#37).

### Reports that led to a fix

| What changed | In | Reported by |
| --- | --- | --- |
| Compatibility mode for Adreno 740 and 750 | 0.1.4 | senna1992 (#1) |
| First boot on CPUs without SSBS | 0.1.6 | adamk324 (#18), appleckae2510 (#42), fu893703-droid (#57) |
| A setup boot that ended with "guest did not answer sync" | 0.1.6 | ArturGG (#19), DarkXonline (#37), Dinsuljevic336 (#50) |
| iOS 26 running out of memory mappings in DataMigration | 0.1.6 | jameskeller08 (#6), mihail3123 (#10) |
| The memory question before a start | 0.1.6 | fars20092020 (#8), Raj3EAH (#17) |
| A render pipeline format iOS 26 could not create | 0.1.6 | Majed487 (#11) |
| iOS 16 on Android 10 | 0.1.6 | SharkZubat (#23) |
| iOS 16's first start giving up after two hours | 0.1.6 | lewalexzy (#59) |
| A notification Android refuses taking the setup down with it | 0.1.6 | Jabjubinski (#43) |
| Android closing the app for memory during a disk build | 0.1.6 | Jay-Jayismyname1 (#67) |
| A setup held as "hot" that was the battery rule | 0.1.6 | LukeGTH (#63) |
| Crash reports that name the line that matters | 0.1.6 | youssefbenagida-star (#53), wim69573-gif (#58) |
| Adreno 825 in the GPU table | 0.1.6 | StealthTensor (#4) |
| Adreno 600-series phones on older Android kernels | 0.1.7 | ARDACD (#148), nateamog-oss (#281) |
| Newer Malis stopping with "unsupported HostMemory" | 0.1.7 | Pronian (#96), Ricca665 (#167), unique2003228 (#275), igordengi68-a11y (#277) |
| Resume after an interrupted decrypt, and waiting for heat during it | 0.1.7 | mattgit-stuff (#247, #258, #261) |
| Settings freezing while wireless adb connects | 0.1.7 | Ajbevan-create (#234), patchon-t (#297) |
| The setup console typing over itself in DataMigration | 0.1.7 | be3uchii (#259), pegioos (#284) |
| The GPU check's mode lost on an app update | 0.1.7 | fandroid7 (#296) |
| "Apple's server not found" now names Private DNS and VPN | 0.1.7 | jeanblouloud2003-crypto (#262, #263) |
| A tap cancelling the automatic wake | 0.1.7 | SuperMarioYAHOOYAHOO2 (#95), pegiooos (#122) |
| iOS 16 closed by Android on phones with 8 GB or less: 2 GB by default | 0.1.7 | pranayraikwar19-hub (#89), vvautosalescrm-design (#104), withmast49-afk (#115), mariobg099-svg (#164) |
| What a failed iOS 16 first start records | 0.1.7 | pushstorm (#100), TheGuyWhoIsIdiot (#163) |
| A helper job killed for memory is told as that | 0.1.7 | ql249998-create (#282) |
| Picking a file that is not a setup bundle | 0.1.7 | stena11092010-jpg (#171), dungmaxl123-cmd (#289), manaloken44-dot (#290), baoanf11-pixel (#293) |
| A paused download is not an error; the setup's own run is off the Save and Turn off buttons | 0.1.7 | Talibbaidar (#155, #172) |
| A crash on Unpair | 0.1.7 | Zetbus (#110) |
| Logs that keep their last lines over a phone restart, with the engine's GPU steps in them | 0.1.8 | kralrindo (#92) |
| The setup notification's Cancel asks first | 0.1.8 | worithelegendary (#92) |
| A setup step cut by a restart no longer leaves Resume a half-written disk | 0.1.8 | JONIMONI09 (#367) |
| A phone maker's game assistant crashing inside the app ends only its own thread | 0.1.8 | JONIMONI09 (#365) |
| Logs reports that took a routine line as their cause or title | 0.1.8 | Danilka0550 (#300), jeromeheinen070-hue (#338), be3uchii (#350) |
| The setup says when only slow cores are running it | 0.1.8 | be3uchii (#350) |
| A kill with memory free no longer called a memory kill below Android 12 | 0.1.8 | nateamog-oss (#346) |
| A GPU name with or without "Turnip" in front matches the tested list | 0.1.8 | Gabrielwui33 (#363), MuhammedAliMizrakTR (#454), trickspert (#467), Omar2014isa (#468) |
| A zip or gzip picked as the setup file is named as such | 0.1.8 | rskhsk455-create (#413, #414) |
| The known DataMigration stall ends two hours after it begins, with launchd's log in its record | 0.1.8 | gaijin213 (#16), Hubitski (#65) |
| iOS 27 inside the app without root, asked for as "XNU like UML" | 0.1.8 | realahmed7777 (#248) |
| iOS 16's disk build no longer shrinks its helper to 1 GB, where the copy never finished | 0.1.8 | mariobg099-svg (#144), mattgit-stuff (#374), tangtang585 (#433), neonjava (#481) |
| The disk build's copy line shows the total and what is left | 0.1.8 | mattgit-stuff (#374) |
| A setup can go on when Android calls the phone hot (a switch in Settings) | 0.1.8 | MythicalSHUB (#419), enzomanoelsantosaraujo15-star (#446, #449), Lucidik (#479) |
| A close by the phone's own battery manager or cleaner is named as that | 0.1.8 | LP772286 (#240), only-about-tech16 (#441), mrafihariyanto8-lang (#451), wrusbi (#456) |
| An iOS left running by an earlier run of the app no longer blocks the next start | 0.1.8 | 43l0v3k (#480) |
| Resume repairs an iOS 26 or watchOS setup whose finished steps left bad files | 0.1.8 | rjvrydv112-design (#555), mukeshrajrathod8511-bit (#571), farzinmirzaie (#576) |
| HyperOS's memory cleaner is named when it closes the app | 0.1.8 | player2456 (#582, #583) |
| An Android emulator on a PC is told plainly instead of a helper's exit 127 | 0.1.8 | khrab4650-cell (#574) |
| The update check stays quiet when GitHub rate-limits a shared address | 0.1.8 | vaiayan585-lab (#563) |
| iOS 27 without root no longer panics a few minutes after Start (Linux's limit on a process's mappings, which the app cannot raise) | 0.1.9 | Jekite1 (#652), Ivan-Malinovski (#653), AthenaDH (#654), zaidanfaiz (#657, whose log named the limit), MattTheTekie (#658), lastsoldi (#659), Edoardo001 (#662), paullovinicius (#663), flloyd401-jpg (#664), mls0x1 (#666), tahirwrth (#669), tototomi9000-art (#670), banks047 (#671), milankkk (#672), babyharpsea (#673), Daexxxx (#675), MutzelKater (#676), qabih (#680), blackeyeson (#681) |
| iOS 27 left running by an earlier run of the app ("data is in use by another xnuhost") is found and ended before a Start, and iOS 27 ends with the app | 0.1.9.1 | be3uchii (#698), Giolaboman (#702), milkywayfarer (#731), kaustik-t (#732), iamfercatapang (#754) |
| A lost Vulkan device is told as the GPU faulting or hanging, not as something this version cannot do | 0.1.9.2 | Alikhider0 (#892) |
| The rooted display helper gets the port's panel size when the phone's display modes cannot be read | 0.1.9.2 | XiaoGanCN (#908) |
| The rooted return checks for the home app that was in use at the switch | 0.1.9.2 | TheBrokenG0d (#802) |
| A missing FCS key says what each of Apple's key addresses answered | 0.1.9.2 | Majed487 (#796) |
| An app closed by Android during iOS 27 says whether the phone, Android's framework or only the app restarted | 0.1.9.2 | be3uchii (#820), iamfercatapang (#846), TerminalTorture (#859), sumairrahmed (#886), nagasramazan-gif (#913), Giolaboman (#920) |
| Android's framework no longer restarts when iOS 27 starts on Android 16 (surfaceflinger could not compose the screen's B,G,R,A buffers) | 0.1.9.3 | be3uchii (#820), null00null (#979), Computershik73 (#992), Technogen59 (#973), borygo77 (#1028, who ran 0.1.9.3 and said it was gone) |
| iOS 27 finds the GPU of an Adreno 730 (Galaxy S22 and others with an SM8450): it had no Metal device and drew on the CPU | 0.1.9.3 | Hubitski (asoft-hosted #1) |
| The works report says whether iOS 27 ran rooted or without root | 0.1.9.3 | TheMispeled (#997) |
| The first .ipa of a phone no longer fails with "installer.addon.part: open failed: ENOENT" | 0.1.9.3 | Noel1703 (#987), kaustik-t (#1024) |
| The Turnip the app brings knows the Adreno 710, 720 and 825 | 0.2.0 | kosei9987aaa (#1056) |
| Rooted mode: a folding phone's cover screen can show iOS 27 (a row on the Display page) | 0.2.0 | tongucling (#1185) |
| iOS 27 no longer dies of signal 11 at Linux's limit on memory mappings | 0.2.0 | xidoc (#1101, whose log had the trace) |
| Touches land where the picture is on a folding phone's wide inner screen | 0.2.0 | sieergi0 (#689) |
| "Not enough room" names the missing megabytes when free and needed round to the same GB | 0.2.0 | khankhanjan7575-beep (#1216) |
| iOS 27 starts on phones without pointer authentication | 0.2.3 | TheKingKerellos (#1490), abhishek0prajapati088-source (#1498), carwin0425-web (#1502), BSL-85 (#1510) |
| The iPhone Duo's screen keeps to Android's rotation lock and fills a folding phone's screens better | 0.2.3 | johnomon (#1513) |
| The iPhone Duo folds more smoothly | 0.2.4 | johnomon (#1513) |
| Rooted mode: iOS 27 gets 3 GB of memory on an 8 GB phone | 0.2.4 | 3801sadas (#1222) |
| The phone's own memory choice can be picked again | 0.2.4 | Nevco123 (#1577) |
| iOS 7 is set up from the IPSW file that was picked | 0.2.4 | adammg-tech (#1530) |
| A crash of iOS no longer turns the GPU off | 0.2.4 | natdanai0634-ui (#1531) |
| Rooted mode: a crash of the phone no longer blocks Set up | 0.2.4 | RoyaleOne (#1007) |
| The app's services no longer stop under a start that is on its way | 0.2.4 | arfidasusilawati14-max (#1588) |
| Logs reports no longer take the app's own stops (no room, a wrong file) or a routine pause of the setup as their title | 0.2.0 | fabin840281-gif (#1337), pramodkumar2131990-byte (#1334), senoloksuz486-dot (#1278, #1279), orhanafridi2020-stack (#1231), leee26118-design (#1225), jick111 (#1212) |
| Windows: a stop when the GPU is lost | 0.3.1 | senna1992 (asoft-ios #12) |
| Windows: WSL without a distro counts as installed | 0.3.1 | stormerxd (asoft-ios #6), cchunk357 (asoft-ios #11) |
| Windows: the disk check repeats until it is clean | 0.3.1 | Superedsyt (asoft-ios #13) |
| Windows: visionOS's first boot waits for the folder its next step needs | 0.3.1 | windowsglass44 (asoft-ios #10) |

Missing, or want your name changed or taken off? Open an issue, it is a one-line edit.

## License notices

The app carries programs built from OneiOS's source (iOS 27's engine and its sound, display, camera
and network helpers), and the iOS 27 setup downloads kits and a GPU plug-in built from it. OneiOS's
license asks that this notice travels with them:

MIT License

Copyright (c) 2026 akshaynexus and OneiOS contributors

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and
associated documentation files (the "Software"), to deal in the Software without restriction,
including without limitation the rights to use, copy, modify, merge, publish, distribute,
sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or
substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM,
DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT
OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

The licenses of everything else the app carries are in the [README](README.md#licenses).
