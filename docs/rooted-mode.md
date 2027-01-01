# The rooted mode (iOS 27 and macOS with root)

Moved here from the README's iOS 27 section. The other notes are in [systems.md](systems.md).

macOS runs in the rooted mode too, from its own card: Start asks each time whether to run with root or without. Its rooted settings
(on the rooted page, under its Details link, in "When macOS starts") are the keyboard on the screen, the screen as a trackpad (a tap clicks, two fingers scroll) and the pointer
speed. The engine talks to the phone's Bluetooth chip itself in this mode (the port's `[bluetooth]` section names the
service), so a Bluetooth mouse and keyboard can be paired; they have worked on the Galaxy S25 Ultra. A monitor on the
USB-C port (DisplayPort) becomes the Mac's second display, also when it is plugged in while macOS runs; macOS can extend the
desktop onto it or mirror to it, and the phone's screen stays on and keeps the touch. This has worked with a 1920x1080 monitor
on the Galaxy S25 Ultra; the phone's screen goes dark for a few seconds at each plug, and the monitor's speakers have not been
tried. Only the Galaxy S25 Ultra has run macOS. Everything below was written for iOS 27.

- **With root**, iOS runs on the phone's own kernel and takes the phone over. Android's framework
  stops while it runs, so there are no calls, SMS, alarms or notifications from Android, emergency
  calls included. Holding both volume keys for 3 seconds brings Android back; if it cannot come back
  in place, the phone restarts. On the Galaxy S25 Ultra the display, touch, 3D graphics, calls, SMS
  (with its banner and sound) and mobile data work, sound partly, the camera does not, and Wi-Fi was
  not tried. Settings > Cellular shows every app's switch greyed and off there, although apps use the
  mobile network.
- The rooted mode needs a port, a data file that names one phone model's panel, touch, clocks and
  heat limits ([ports/](../ports/README.md)). The Galaxy S25 Ultra's was made and tested on that phone
  here. The ports of the Galaxy S23 Ultra, S24 Ultra, S25 and S26 Ultra have been run by owners of those
  phones: iOS 27 starts on all four, and what else works differs from phone to phone. The Nothing
  Phone (3a) Pro's was read on a phone without root and has not been run in this mode.
- **Other phones.** On a rooted phone without a port, starting iOS 27 or macOS with root offers an
  experimental way first: **Check this phone** reads whether the phone can run the mode, and the app then
  makes the settings up from the phone itself. Owners have started iOS 27 this way on many models of
  Samsung, Xiaomi, OnePlus and other makers. Starting is not the same as working well: some are very
  slow, calls work on few of them, no report has a working camera, and on some the way back to Android
  needs a restart. [DEVICES.md](../DEVICES.md) has the list, model by model: look at its Back to Android
  column before you try. After the session the app asks what worked,
  and one GitHub issue carries your answers and, if you agree, the phone's facts a real port can be
  written from. You read it all first and submit it yourself. A phone whose CPU has no pointer authentication (PAC) cannot use the rooted mode.
