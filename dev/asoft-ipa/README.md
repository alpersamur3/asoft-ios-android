# asoft-ipa

The installer of .ipa apps inside hosted iOS 27 (the mode without root). The app ships it as
`app/src/main/assets/hosted/asoft-ipa` and adds it to the boot add-on beside the kernel while any .ipa app is
queued or installed (`Ipa27.java`). It runs as a OneiOS service (`oneios/services.d/asoft-ipa.conf`, keepalive 0).

What it does at each start:

- reads the inbox disk (the app's `files/hosted27/ipa/inbox.img`, the last read-only disk): a 1 MiB header
  `ASOFTIPA`, u32 version 2, u32 JSON length, `{"items":[...]}`; each item has its id, bundle, app folder, the
  .ipa's offset and size in the disk, and the files the phone signed again (path, offset, size);
- skips an item it already ended (`/private/var/oneios/state/asoft-ipa/done/ID` or `failed/ID`): nothing is tried twice;
- checks the free room (unpacked size + 256 MiB), unpacks the .ipa into a MobileContainerManager bundle
  container, writes the signed files over the unpacked ones, and registers the app with LaunchServices as
  mobile (501), as installd would;
- while it unpacks, iOS's home screen shows the app as the App Store and TestFlight do: its icon dimmed, with a
  ring that fills (an InstallCoordination placeholder and an asset promise whose progress follows the unpack; the
  coordinator is cancelled with the placeholder disposition "retain" once the app is registered in its place). The
  installer needs `com.apple.private.InstallCoordination.allowed` and `.overridePlaceholderDisposition` for it; when a
  step of it fails the app installs as before, without the ring;
- prints one console line per step (`asoft-ipa: @ ID start|unpack|kept|register|installed|failed ...`, `@ - begin N`,
  `@ - end`), which the app reads from xnuhost.log for its notification and its page;
- then follows each recorded app's `tmp/asoft-stdio.log` and copies its lines to the console
  (`asoft-ipa: [EXE] ...`), for apps that write their output there.

Build: `build.sh` (needs the ios toolchain). Its CDHash must equal `Ipa27.INSTALLER_CDHASH`.
