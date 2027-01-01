# Ports of the rooted mode

The rooted mode (iOS 27 on the phone's own kernel, Android stopped while it runs) is offered on the phones that have a port
here (and, marked experimental, on a rooted phone with none that passes the hard checks: "A phone with no port" below). A port is a data file: it says which phone it is for, what state it is in and what was tested. It holds no command and
no path to write to.

```
ports/
  schema/port-1.toml                   the format of a port file; the app and its tests read it
  device/<maker>/<device>/port.toml    one phone: samsung/pa3q (Galaxy S25 Ultra), samsung/e3q (Galaxy S24 Ultra),
                                       samsung/pa1q (Galaxy S25), samsung/m3q (Galaxy S26 Ultra),
                                       samsung/dm3q (Galaxy S23 Ultra), nothing/Asteroids (Phone (3a) Pro)
  vendor/<name>/rom.toml               what the phones of one maker's ROM share (vendor/samsung-oneui)
  soc/<name>/_family.toml              what the phones of one SoC family share (soc/qcom)
  bundle.json                          the device, vendor and soc files in one file, read from GitHub (below); made by
                                       tools/ports-bundle.py
  flags.json                           the maintainer's warnings and stops, read from GitHub at Start (below)
  requests/<maker>/<device>/*.md       port requests sent as pull requests (apps before 0.2.0), and the summary and draft made from each
                                       after its merge (requests/README.md); the app does not read them
```

What reads these files:

- The app. The build copies the folder into the app (`PortData`, made by `app/build.gradle`); `RootedDevice` takes a phone
  when a port's `[match]` agrees with it (model starts with a `model_prefix`, `device` and `soc` the same). The ports the app
  read from GitHub count too ("A new port without a new app", below).
- The session script holds no list of phones. It accepts a phone by the stage's `port.conf` alone: `pf_port` checks that the
  file's device and SoC are this phone's (a file for another phone is refused), next to every other check of the preflight.
- The rooted mode itself. The app resolves the phone's port (the phone's own file, then the vendor layer, the SoC layer, the
  format's default) into one flat file, `port.conf`, and puts it into the stage (`put port.conf`). The session script reads it
  with a strict reader (never sourced), the way back reads its copy, and the engine gets it as `ASOFT_PORT`. Section "What a
  port says about the phone's nodes" below.
- The Start question: the tier when it is not `works`, every `[status]` row that is not `ok`, an Android version outside
  `tested_sdk`, and a maintainer's `needs_update` (no Start until the port is updated).

To add a phone, start the rooted mode on it with the port the app makes up (below), then answer "How did it go?" and add the
phone's facts: they go to GitHub with the answers after you have read them, as an issue; the app sends nothing itself. A
workflow writes the facts out readably on its run's page, with a draft `port.toml` (`tools/port-request/ci.py issue`). Apps
up to 0.2.3 could also send the facts without trying ("Request a port for this phone"), and apps before 0.2.0 as a pull
request under `requests/`; those are still read and drafted (requests/README.md).
`tools/port-request/decode.py` does the same by hand for a request's file or an issue's text. Or copy a port file, change
`[match]`, `[panel]`, `[status]` and `tested_sdk` to what you saw, change `uses` and the data tables to the names your
phone has (below), and keep the folder's name equal to `device`. Everything in `[status]` that nobody ran is `untested`.

A file with a mistake takes only its own phone away; the tests name the line. A mistake in a layer file takes away the phones
that use it, and only those.

## What a port says about the phone's nodes

Below `[port]`, `[match]`, `[panel]` and `[status]` a port file (or a layer file) may have the data tables `[thermal]`,
`[battery]`, `[brightness]`, `[sensors]`, `[touch]`, `[haptics]`, `[gpu]`, `[clocks]`, `[watchdog]`, `[back]`, `[bluetooth]`,
`[wifi]` and `[modem]`: the names and numbers the rooted mode used to carry in its engine and scripts (the thermal zones
and the case thermistors, the heat steps iOS is told about, the touch controller's wake node, the light sensor and the
vibrator, One UI's clock caps, the watchdog, the services the way back restarts, the KGSL nodes, the modem's bind ids, the
Bluetooth HAL, the Wi-Fi interface). Every key is in `schema/port-1.toml` with its role (what the value is for), its range and its
default; the file says only what differs from the default or from the layers it uses:

```toml
[port]
uses     = ["vendor/samsung-oneui/rom", "soc/qcom/_family"]   # files of ports/ without .toml, one of each kind at most
reviewed = ["thermal"]                                        # see below

[back]
launcher = "com.sec.android.app.launcher"
```

- A key's value is the phone's own, else the vendor layer's, then the SoC layer's, then the schema's default. The defaults of
  the keys that name a node or a service of one maker are empty: a phone that does not say it has such a node does not get one.
- The roles tell what a value may be: a name that is only looked for, a node that is only read, or a node that root writes to
  (`write-limit`, `write-switch`, `write-restore`, `write-feed`). A write role has a pattern that fixes where (under
  `/sys/class/<n>`, `/dev/<n>`, ...); `..` and `//` are refused everywhere, and so is a number outside its range.
- A temperature step that is looser than the default (`thermal.skin`, `skin_on_power`, `soc`, `battery`) needs `reviewed =
  ["thermal"]` in `[port]`: a maintainer reads those in the pull request.
- Nothing here is a command. A name that is not in the format needs a new format number and a change of the engine.
- **Formats 1 and 2.** Format 2 is format 1 plus the keys the schema marks `since = 2` (today `thermal.zone_skin`: the thermal
  zone types that are the case's temperature on a phone with no case node; `case_charger` and `case_board` win when they can be
  read, else the hottest of the named zones counts; default none). A file that says `format = 1` may not carry such a key; a
  port must say a format at least as high as any layer it uses; `port.conf` says the highest of them. Every port in `device/`
  stays format 1 until someone has checked the key on the phone. An app of an older build refuses a file of format 2 with the
  message to update the app (it never reads half of it), so a format-2 file can be pushed to the bundle without breaking it. The
  bundle's and the flags' own `format` stay 1.

`PortConf` (app) writes the resolved file, one `table.key=value` line per key in the schema's order, and the scripts and the engine
read exactly that; a copy of the S25's is the test resource `app/src/test/resources/com/asoft/ios/s25-port.conf`.

## A new port without a new app

The app reads `ports/bundle.json` from the `main` branch on GitHub: one plain GET of that one file (no data about the phone or
the person goes with it, at most 512 KB, no sign-in), together with its daily update check (the same switch) and when the
person taps **Check for a port** on the rooted screen of a phone that has no port. The last good file is kept on the phone with
the time it was read. So a port merged here reaches phones that already have the app.

```json
{"format": 1, "files": {"device/samsung/pa3q/port.toml": "<text>", "vendor/samsung-oneui/rom.toml": "<text>", "soc/qcom/_family.toml": "<text>"}}
```

- **Regenerate it when a port changes.** `python tools/ports-bundle.py` writes the file from the folder (device files, vendor,
  soc, gpu and modem layers only: never the schema, `requests/`, `flags.json` or this README), the same bytes for the same
  folder. Commit it with the change. `PortBundleFileTest` fails, and names the command, when the file differs from the folder.
  A pull request that changes a port file may change `bundle.json` with it (the port request check allows that).
- **The schema never comes from the network.** Every file of the bundle is read with the schema the app was built with. A port
  or layer that does not read is ignored (the app's log names it), never used. A port of another `[port] format` than the app
  reads (it reads 1 and 2) gives the person the message to update the app.
- **`[port] revision`** (optional whole number, 1 to 100000, 1 when the file has none). A port read from GitHub is used when the
  app has no port for that phone's folder, or when its revision is higher than the port of the same folder that came with the
  app; with the same or a lower revision the app's own port stays. Raise the revision when you change a port that phones may
  already have. A port from the bundle is resolved against the bundle's layer files (the app's layer where the bundle has none
  of that name); a port that came with the app is resolved against the app's layers.
- **What a port from GitHub may not do.** It may not carry `reviewed = ["thermal"]` (a maintainer's review of temperature steps
  looser than the default belongs to a build): the person is told it needs a version of the app that carries it. A temperature
  step looser than the default without that word is refused as for any port. It cannot change the schema, the scripts or the
  engine; it is data of the same format, with the same ranges and write patterns.
- **The person is told.** The Start question and the rooted screen say that the port did not come with the app, when it was read
  from GitHub, and its revision.

## How did it go: reports with answers

After a rooted session was started on a phone (a start that failed counts), the rooted screen's corner menu has **Report how it
went**, and a quiet line says the same once a session has ended. The app asks, in the app, how each part went (boot, touch,
3D graphics, sound, Wi-Fi, calls, SMS, mobile data, camera, back to Android: Works, Partly, Does not work, Did not test) and one
free line; only then it writes a GitHub issue ("Rooted mode report: <model>") that the person reads and submits. The app sends
nothing. The issue holds a table, the phone, Android, app and port (id, tier, revision, from the app or from GitHub) and one
machine line:

```
asoft-port-status-1: boot=ok touch=ok gpu3d=partial audio=untested wifi=untested calls=ok sms=ok data=ok camera=no return=ok
```

`python tools/port-request/status.py issue.txt` finds the line, checks it and prints the `[status]` block for `port.toml`. It is
one person's answer for one phone: read the issue's other lines and decide before changing a file. No serial, IMEI, MAC, phone
number or account goes into the issue (a free line that looks like one is left out).

## A phone with no port: a port the app makes up

A rooted phone that has no port of its own (not in the app, not on GitHub) and passes the hard checks (pointer
authentication, memory pages of 16 KB or smaller, an address space of 39 bits or more, system-call trapping, an Adreno GPU through
KGSL, root; the engine's check plus one read of the GPU as root, the same evaluation `PortRequest.floors` makes) can start the
rooted mode with a port the app builds in memory (`MadePort`). The rooted screen says so and asks first; the first question asks
for root and reads the checks, nothing is changed. A phone that fails one keeps "Not supported on this phone yet", now naming the
check; one that cannot show a check counts as not passed.

- `[match]`: the phone's model (its longest leading part of 2 to 31 letters, digits, `_` and `-`), `ro.product.device`,
  `ro.soc.model`. `[panel]`: the display's physical size, its highest refresh rate (24 to 240), scale 3. `[port]`: format 1, name
  from the model, tier `experimental`, `tested_sdk = []`, `uses = ["soc/qcom/_family"]` on a Qualcomm SoC only, never a
  vendor layer, never `reviewed`; `[bluetooth] hal = "aidl"` where the phone's Bluetooth service is AIDL (without it the guest
  gets no controller there); the maintainer and runtime values the schema requires are placeholders the app never shows.
  `[status]`: every row `untested`. No data tables of its own.
- Its id is `auto/<device>` (the folder `auto` is for these only), its flags key is `auto/<device>-<soc>`, and a real port for the
  same phone, built in or read later from GitHub, always wins. It is never in the lists of phones the mode is made for.
- The Start question and the rooted screen say what is known (no port, nobody has run it on this model, the case temperature is
  not read, touch may stay asleep after the screen slept, no calls, SMS or mobile data expected, a restart of the phone is the worst
  expected). After a session on one (a failed start counts) the app asks "How did it go?" once when the rooted screen is next
  shown; the answers and the phone's facts then go as one issue, a rooted mode report. Who
  does not want the facts read sends the answers alone, the report below, which says the port was made up and carries its
  `[match]`, `[panel]` and `[port]` values. "Not now" ends the question for that session.

## flags.json: warn or stop a port without a new app

When a port breaks with a new Android or a new app, a new APK is slow. `flags.json` on the `main` branch is read by the app
when a rooted Start is asked for (one plain GET of this file, a few seconds at most, no data about the phone or the person):

```json
{ "format": 1, "ports": { "samsung/pa3q": { "block": "the return fails after the June update", "warn": "sound may stop" } } }
```

- The key is the port's folder under `device/`. `block` stops the rooted mode on that phone: the person sees the reason. `warn` shows a warning with "Try anyway".
- It can only restrict. It cannot start a phone that has no port, cannot clear a `needs_update` that the port file has, and
  every other key is ignored. A text is one short line (300 characters).
- **Ports the app makes up.** A rooted phone that has no port but passes the hard checks may start the mode with a port the app
  makes up from the phone itself (section below). Two more keys address those, with the same `block` and `warn`:
  `auto/all` for every made-up port, and `auto/<device>-<soc>` for one phone (`ro.product.device`, a hyphen, `ro.soc.model`, as
  they are, case kept: `auto/OP594DL1-SM8650`). The folder `auto` is refused to a real port (the app and its tests), so these
  keys cannot be a real port's. The phone's own entry wins over `auto/all` for the same part (`block`, `warn` each); a block
  of either is shown before the app asks for root. A key after `auto/` is up to 63 characters (31 + hyphen + 31).
  An app built before these keys read `auto/all` and short phone keys as entries that no port looks up (so they do nothing there),
  and skip the longer ones; they never fail on them. They do count towards the file's 100 entries.
- When it cannot be read (no network, a file that is not format 1) the flags of the port files in the app are what counts, and
  an earlier answer is not kept.
- Once the cause is fixed, take the entry out; when the fix is in a port file, put `needs_update` away in the same change.
