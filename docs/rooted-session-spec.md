# Rooted mode: root script, session script, return script. Behaviour specification

Status: written 2026-11-23 for the clean-room implementation. The implementer sees this file and nothing else.
Everything here is a requirement (`R-<section>.<n>`), a fact about the phone, an interface, a number or an order.
Where a requirement says "must convey", the exact wording is the implementer's; the facts in it are not.
Section 12 names working papers of the writing (the inventories of the earlier behaviour, DESIGN-DECISIONS, PROGRESS, the D-numbers); they are not part of this repository.
"Phone" means the Samsung Galaxy S24 Ultra / S25 Ultra with KernelSU. "Android" means the stock One UI the phone runs when no session is open.

## 1. Purpose, parties, limits

R-1.1 The app "ASoftware iOS" (package `com.asoft.ios`) has a rooted mode. In it the phone's Android framework is stopped and an iOS 27 guest runs on the phone's own kernel inside one process, `xnuhost` (the engine, from another project: it stays as it is). There is always a way back to Android.

R-1.2 Parties:

| Party | What it is |
|---|---|
| app | the Java side; runs each root verb as one `su -c` carrying the launcher text; parses the answers |
| launcher | a fixed text (section 3), not a file; decides whether the root script may run |
| root script | `bin/asoft_root.sh`: the verbs of section 4; small; no session logic |
| session script | `bin/asoft_session.sh`: the preflight, the switch into the guest (the "session") and every long-lived helper of it (modes of one file) |
| return script | `bin/asoft_return.sh`: ends the guest and starts Android's framework again, or restarts the phone |
| engine | `xnuhost` and the tools in the set's `runtime/`; written elsewhere; its contract is section 6 here plus the facts restated in sections 6 to 8 |
| display helper | `runtime/bin/oneios-display`, a runtime file: shows the guest's frames on a surfaceflinger layer, from Android's side |
| boot screen | the app's class `com.asoft.ios.RootedBootScreen`, run as root through `app_process`: logo and boot progress between the framework's stop and the guest's first frame |
| dev script | `asoft_dev.sh` (section 13): tools of development builds only; never staged; shares the stage path, the state words and `ASOFT_TEST_ROOT` |

R-1.3 Never touched by anything in this specification: Android's `/data` outside our stage and the set; vold, keystore2, gatekeeper, weaver and the lock-screen files; SELinux's mode; any `persist.*` property; the kernel's thermal zones, trips and cooling devices; anything under `/sys/power` except `wake_lock` and `wake_unlock`; the set's `runtime/` and `image/` (read only). The set's `data/` is written only by the guest (and created empty if missing, R-6.7).

R-1.4 What a session does change, all undone by the return or by a restart of the phone: zygote, zygote_secondary, system_server and every app are stopped; the kernel wakelock `asoft_session` is held; Samsung's software watchdog is closed and then fed; the cgroup `/sys/fs/cgroup/asoft_session` exists; CPU and GPU clock limits are lifted and put back; the panel backlight is put back; with USB debugging on, USB repairs (only when switched on) are put back to Android's own values; the display composer and surfaceflinger and the audio and camera services are restarted by the return.

R-1.5 Shells and tools on the phone.
- The scripts run under `/system/bin/sh` (mksh). First line of each script is exactly `#!/system/bin/sh`. Files are LF only, end with an LF. The app refuses a script with a CR in it.
- toybox is the default toolbox: `cat cut date df find grep head id kill ls mkdir mount mv nsenter od printf ps pidof readlink renice rm sed sleep sort stat sync tail timeout tr uniq cp chmod chown sha256sum comm` are available. `sleep` takes fractions (0.2, 0.25, 0.5). `timeout` and `env` exist. A size is read with `stat -c %s`, never with `wc` (not on this list).
- The root manager's busybox, first executable of `/data/adb/ksu/bin/busybox`, `/data/adb/ap/bin/busybox`, `/data/adb/magisk/busybox` (the "busybox"), is the source of the applets `mount unshare nsenter setsid awk`. Required applets: `sh mount unshare nsenter setsid awk grep sed`. It has no `reboot` applet (KernelSU): none is required. `awk` is the system's own where `/system/bin/awk` exists (Android 10 and later have one) and the busybox's otherwise: the layer gives every script an `awk` either way (when no `awk` command is found and a busybox was, `awk` is a shell function that runs the busybox's; an `awk` counts only when it runs: the layer proves it once, `awk 'BEGIN { print 6 * 7 }'` must print `42`, before it says there is one). A script must never go on judging things with no `awk` at all: the preflight refuses (R-5.9), the return is failsafe F-25 (R-7.3).
- resetprop, first executable of `/data/adb/ksu/bin/resetprop`, `/data/adb/ap/bin/resetprop`, `/debug_ramdisk/resetprop`, `/sbin/resetprop`. Required before a session starts; used only by the return.
- No bash features, no arrays, no `[[`, no `local`, no process substitution, no `$(( ))` on values that can pass 2^31. The scripts must run unchanged under dash and bash too (tests do).

R-1.6 Shell and phone pitfalls found on the phone. Each is a rule; the reason is part of the rule.
1. R-1.6.1 Numbers past 2^31 (byte sizes, products, times in milliseconds) are computed and compared with `awk`, never with shell arithmetic: mksh counts in 32 bits and wraps. Epoch seconds may be used in shell arithmetic (below 2^31 until 2038).
2. R-1.6.2 Never write `:` (or any special builtin: `.` `eval` `exec` `export` `set` `shift` `unset` `trap`) with a redirection that can fail. mksh ends the whole script silently when such a redirection fails. Use `true > file`, `cat`, or `printf`.
3. R-1.6.3 `mount -o remount,bind,ro <path> <path>` always names both paths. Given one path, busybox looks it up in `/proc/mounts` through a 512-byte buffer that passes over any longer line; on the S25 Ultra a bind of `/data` with its options makes a line of 512 bytes, so the lookup fails ("can't find ... in /proc/mounts").
4. R-1.6.4 The root manager's busybox lives under `/data/adb`, which the session's `/data` cover hides. The session script copies it to `bin/busybox` before any mount is made and uses that copy (called by that name: it is multi-call by `argv[0]`) for every mount, `setsid` and `nsenter` after that. The inner shell prints `busybox <path>` (the one its mounts will use) before its first mount.
5. R-1.6.5 Read `/proc/<pid>/cmdline` as `cat` into `tr`, never `tr < file`. When the process ends between open and read, the read fails and toybox's `tr` then reads for ever.
6. R-1.6.6 `reboot` (Android's command) waits for init for ever once `sys.powerctl` is set: run it in the background with stdin, stdout and stderr on `/dev/null`. Busybox's `reboot -f` may not exist (it only prints that).
7. R-1.6.7 `$!` of a background `setsid` is the helper's real pid only when setsid does not fork (a plain `&` job, not a group leader). Every shell helper writes its own pid as its first act. For a helper that cannot (display helper, boot screen) the recorded pid is a hint and any kill checks the command line first.
8. R-1.6.8 Nothing is signalled by a pid alone: a pid in a pid file may be dead and reused. A kill first checks that `/proc/<pid>/cmdline` contains the words that identify the process (R-6.30).
9. R-1.6.9 One `ls -l /proc/[0-9]*/ns/mnt` serves all processes; a `readlink` per process takes over a second a round on a phone with a few hundred processes.
10. R-1.6.10 Every `getprop` and every `sleep` is a process start, and each start kicks the CPU cluster's clock. Loops that run for the whole session keep their cadence at the numbers given in R-6.
11. R-1.6.11 `settings get ...` needs the running framework: it is used only in the baseline, before the stop.
12. R-1.6.12 Detached helpers (`setsid ... &`) have all three standard descriptors redirected to a file or `/dev/null`; otherwise `su -c` waits for them for ever.
13. R-1.6.13 A script that runs the session or the return ignores `SIGHUP` and `SIGPIPE`: they must finish even if whatever started them goes away.
14. R-1.6.14 One-word control files (`control/state` above all) are rewritten in place (`printf '%s\n' word > file`), never replaced by a rename: an open descriptor on the file (R-6.31) must see the new word. A reader that finds such a file empty reads once more after 0.1 s before it decides "unreadable".
15. R-1.6.15 Values written to sysfs, proc and device nodes use `printf '%s'` (no `echo -n`, no `echo -e`). Every such write may fail; unless a requirement says otherwise a failed write is logged, not fatal.
16. R-1.6.16 Helpers are started with `setsid` so each leads its own process group: the return ends a key reader, its `getevent` and its timer subshells with one group kill.
17. R-1.6.17 A path in `mountinfo` is compared as text: field 4 is the root inside the filesystem, field 5 the mount point. `/data` is a filesystem of its own with root `/`, so a path `/data/x` has root `/x`.
18. R-1.6.18 Android's `getprop` dump lines are `[name]: [value]`.
19. R-1.6.19 `getevent -lq <dev>` prints events and never grabs the device. `getevent -pl <dev>` asks the device for its current key state and prints `*` right after the name of a key that is down; a program that grabs the device (EVIOCGRAB) takes events from other readers but not this state read.
20. R-1.6.20 `readlink /proc/<pid>/ns/mnt` prints `mnt:[<number>]`. Two processes are in one mount namespace when the texts are equal.
21. R-1.6.21 A command that asks a service or runs another program can hang, above all while the framework is down: `settings`, `am`, `service`, `lshal`, `vdc`, `wifictl`, a one-shot `getevent -pl`, the engine's `--help`. Each is run under `timeout` (10 s unless a requirement names another bound; `getevent -pl`: 5 s), and a timeout counts as that command's failure or empty answer. The streaming `getevent -lq` of a key reader is the one exception (it runs for the whole session).
22. R-1.6.22 Android's `tr` (toybox 0.8.13 on the S25 Ultra) takes a single octal escape in a set (`\0`, `\11`) but makes no range of two: given `-c '\11\12\40-\176\200-\377'` it kept only the space, `1`, `2` and `-`, so the `outcome` row of `status` and every row of `logs` and `logfile` read as question marks on the phone (seen 2026-11-27; GNU and busybox `tr` take that set). A set for `tr` therefore has ranges of literal bytes only; bytes above 127 are handed over as bytes (`$(printf '\200-\377')`), never as escapes.
23. R-1.6.23 Android's regex (bionic's, under toybox's and busybox's `grep`, `sed` and `awk` on the S25 Ultra) refuses a repetition count above 255: `grep -E '[ -~]{1,400}'` stops with "invalid repetition count(s)" and matches nothing, where glibc takes it (seen 2026-12-11: every app line of the .ipa apps was left out of the trust list). A pattern in the scripts therefore has no count above 255; a longer bound is a `+` and an `awk` length test.

R-1.7 Removed 2026-12-09. The scripts keep no list of phones (it was a block between `# DEVICES-BEGIN` and `# DEVICES-END`). A phone is accepted by the stage's `port.conf` alone: `pf_port` (R-15.3) compares the file's `port.device` and `port.soc` with `ro.product.device` and `ro.soc.model`. The app decides which phones it offers from the ports it has (the build's, and the one read from GitHub), and writes the file for the phone it runs on.

R-1.8 Constants used everywhere.

| Name | Value |
|---|---|
| stage | `/data/adb/asoft-ios` |
| set | `/data/local/tmp/oneios` (the one known place for now; one constant in the session script) |
| session ABI the scripts speak | `1` |
| session cgroup | `/sys/fs/cgroup/asoft_session` |
| wakelocks | `asoft_session` (session), `asoft_return` (return) |
| reboot reason words | `asoft-return`, `asoft-return-failsafe`, `asoft-return-guard`, `asoft-watcher-failsafe` |
| boot id | contents of `/proc/sys/kernel/random/boot_id` |
| epoch | `date +%s` (seconds) |
| log line prefix | `YYYY-MM-DD HH:MM:SS ` (local time) |

## 2. Places

R-2.1 The ownership rule ("root's"): a path is root's when it is not a symbolic link, its owner is uid 0, and neither the group-write nor the other-write bit is set (`stat -c '%u %A'`: the 6th and 9th characters of the 10-character mode string are not `w`). On a phone the uid is 0. In test mode (section 9) the uid is the invoking user's. A failed `stat` is "not root's". The same test applies to directories.

R-2.2 The rule applies to: the stage; `bin/` and its scripts, `boot.path`; the set's folder; `runtime/`, `image/`, `data/` (if it exists) and every directory below `runtime/` and `image/`; every listed file of the runtime and the image; `runtime.sha256`, `image.sha256`, `image.ids`; the xnuhost file. It is checked in the preflight (R-5), by `start`, and by the launcher for stage, `bin/` and the root script.

R-2.3 Our stage `/data/adb/asoft-ios`: owner root:root, mode 0700. Written only by our scripts and the launcher; the guest sees only `session/` of it (R-6.31). Why there: `/data/adb` is root's alone (mode 0700, made by Android itself and used by the root managers), so nobody but root can make, rename or exchange the stage. `/data/local/tmp` will not do: the shell user (adb) can write it, and could exchange the stage between a check and the use of what was checked. The launcher and the root script therefore also require the stage's parent folder to be root's (R-3.3). The set still lives in `/data/local/tmp` (it is another tool's place): R-6.31 pins and re-verifies it before the engine runs.

| Path | Kind | Written by | Notes |
|---|---|---|---|
| `bin/asoft_root.sh` | file 0700 | launcher | the app's copy, pinned by SHA-256 |
| `bin/asoft_session.sh`, `bin/asoft_return.sh` | files 0700 | `put` | pinned by the SHA-256 given to `put` |
| `bin/boot.path` | file 0600 | `put` | one line: the path of this app's apk |
| `bin/busybox` | file 0700 | session, step 1 | copy of the root manager's busybox |
| `control/` | dir 0700 | session | rebuilt from nothing for each session; the way back's own folder; never visible to the guest |
| `session/` | dir 0700 | session creates; engine writes | what the engine and the session share (below) |
| `view/` | dir 0700 | `setup` | empty; mount point of the session's private tmpfs, used only inside the session's mount namespace |
| `logs/` | dir 0700 | session | earlier sessions' `xnuhost-<epoch>.log`, the 5 newest |
| `start.log` | file 0600 | root script, session | the start verb's header and the session script's output |
| `return.log` | file 0600 | return, watcher, key readers | appended |
| `return.outcome` | file 0600 | return, watcher | how the last return ended (R-7.40) |
| `return.cause` | file 0600 | return | why the last session came back and whether iOS had drawn (R-7.40a); removed by the next session |
| `return.run` | file 0600 | return | the numbers of the last session for the app's works report (R-7.40b); removed by the next session |
| `usb-repair` | optional empty file | a person | switches the USB repairs on (R-6.27) |
| `ram-floor.dev` | optional file of root's, one line `<digits>M` | a person | a development build's memory floor for the engine (R-6.31 step 15); a release build ignores it |

R-2.4 `session/` holds: `xnuhost.log` (engine stdout and stderr, plus lines of the session's inner shell), `xnuhost.pid` (written by the inner shell), `ready` (created by the engine, existence only), `return.request` (anyone may create; existence is the signal), `display.sock` (engine and display helper), `tmp/` (the engine's `TMPDIR`), and engine files such as `wifi.state`. The guest can write all of it. Nothing the way back trusts lives here except `ready` and `return.request`. Because the guest can write this folder, no script follows a link in it: `return.request` is made only when no entry of that name exists in any form (`-e` or `-L`: the request is then there already and nothing is written), and then with an exclusive create (in a subshell with `set -C`; by itself `set -C` still writes through a link to a device or a FIFO, hence the test first), and it is read only when it is a regular file that is not a link; `ready` is tested for existence only; `xnuhost.log` is read (its last lines) only when it is a regular file that is not a link. Every read of a file in `session/`, by any script (the root script's `logs` and `logfile` for the id `session` included), runs under `timeout 2` and takes a bounded number of bytes (`head -c`, `tail -c`; never `cat`): an entry exchanged for a FIFO or for a link between the test and the open must not block a helper or a verb, and can show at most that many bytes. A read that times out counts as an empty file.

R-2.5 `control/` holds (every file is the session's, rebuilt each session; "w" = written by):

| Path | Content and writer |
|---|---|
| `state` | one word, R-2.7 |
| `boot` | boot id of the session's boot; w session step 1 |
| `base/` | the baseline, R-6.9 to R-6.13; w session step 1 |
| `keys/session`, `keys/pids`, `keys/up`, `keys/down`, `keys/hold.<pid>` | key reader token; one pid per line; the words `UP`/`DOWN`; a reader's mark that its hold timer runs; w session, readers, return (truncates `session`) |
| `watcher.pid`, `usb-watch.pid`, `stop-loop.pid`, `feeder.pid`, `inner.pid` | the helper's own pid, written by the helper itself |
| `display.pid`, `bootscreen.pid` | pid hint written by the session |
| `xnuhost.pid`, `mntns` | the session's own record of the engine's pid and mount namespace (`mnt:[n]`); w session step 4 only |
| `stopped` | epoch seconds; "Android's framework was stopped"; w session before the stop commands |
| `stop.lock/` (+ `return` inside) | directory lock, R-6.20 / R-7.9 |
| `softdog_nodes` | one watchdog device path per line; w session step 3 |
| `clocks.set` | epoch; "limits were lifted, put them back"; w session |
| `usb-watch.off`, `stop-loop.off`, `feeder.off`, `bootscreen.stop` | empty marks; w return; each ends its helper |
| `returning.lock/` (+ `pid`), `return.guard`, `return.step`, `return.watch`, `guard.pid` | the return's lock, guard token, current step, `<limit> <title>` (w return); the guard's own pid (w guard) |
| `display.log`, `feeder.log`, `usb.log`, `bootscreen.log` | helper logs, appended |

R-2.6 The set `/data/local/tmp/oneios`, used where it is, never written by us except that the guest writes `data/`:

| Path | Content |
|---|---|
| `runtime/` | the unpacked runtime package: `runtime.json`, `bin/xnuhost`, tools |
| `image/` | the unpacked image set: `manifest.json`, `os.img`, ... |
| `data/` | the guest's writable state; survives new runtimes and images |
| `runtime.sha256`, `image.sha256` | `sha256sum` lists: `<64 lowercase hex><one or two spaces or ` *`><name>` per line; the runtime list covers every file of `runtime/` including `runtime.json`; the image list every file of `image/` including `manifest.json` |
| `image.ids` | one line per image file: `<dev>:<inode>:<size>:<mtime> <name>` (the output of `stat -c '%d:%i:%s:%Y'`) |

File names in the lists: each `/`-separated segment matches `[A-Za-z0-9_][A-Za-z0-9._+-]*`, no `..`, no duplicates, at most 200 characters. `runtime.json` and `manifest.json` are JSON objects as the engine's contract describes (`xnuhost` key naming the engine file relative to `runtime/`, `session_abi`, `image_formats`; `format`, `version`, `build`, `device`). The shell never parses JSON: the app does (R-4.4).

R-2.7 State words of `control/state`: `starting`, `running`, `failed`, `returning`, `returned`. Who writes which and when: R-6.33. The session is "open" when either (a) `control/boot` equals this boot's id and the state is `starting`, `running` or `returning`, or (b) `control/xnuhost.pid` and `control/mntns` exist and the mount namespace link of that pid still equals the recorded one. `failed` and `returned` alone are not open. A state from another boot is ignored.

## 3. The launcher

The launcher is a fixed text the app hands to `su -c`. Only the verb and its arguments, the root script's SHA-256 and byte length, and the layout values (stage path, shell path, proc path, owner uid and `uid:gid`) are filled in. The layout values default to the phone's and are replaceable in tests (a fake root).

R-3.1 Each verb argument is one plain word: `[A-Za-z0-9][A-Za-z0-9._+,/-]{0,199}`. The launcher is never built from anything else.

R-3.2 The launcher starts with `umask 077`.

R-3.3 It runs the root script, with `exec /system/bin/sh <stage>/bin/asoft_root.sh <verb> <args>`, only when all hold: the stage's parent folder, the stage, `bin/` and `bin/asoft_root.sh` are root's (R-2.1) and the file's SHA-256 equals the app's copy's. (With a parent that only root can write, nobody else can exchange the stage between this check and the `exec`.) Standard input is passed through untouched (`put` reads it).

R-3.4 Otherwise:
- `status` with no stage at all (the path does not exist and is not a link) answers `@@RESULT stage none` then `@@OK status` and exits 0. It makes nothing.
- `setup` and `status` (when the stage folder exists) may install the root script from standard input (R-3.5). Every other verb refuses with `@@REFUSED` (exit 2): the root script is not in place or has changed; set the mode up again.

R-3.5 Installing, in this order, each failure being the stated answer:
0. The stage's parent folder must be a directory, not a link, and root's (R-2.1); else refuse: the rooted mode needs `/data/adb` as root made it. Nothing is made or changed in a parent that is not root's.
1. Both `/proc/1/mountinfo` and `/proc/self/mountinfo` must be readable (a mount point `/` line exists); else refuse (could not read them).
2. If either table has the stage as a mount point or a mount point under it: refuse; the stage has a mount on it or below it; a restart of the phone clears it.
3. A stage that is a link, or exists and is not a directory: refuse.
4. Make the stage if missing (0700), set owner root, mode 0700; failure `@@FAILED` exit 4.
5. If `bin` exists and is a link, not a directory, or not root's: rename it to `bin.old-<epoch>-<pid>`; never write into it. Make `bin` (0700, root); failure `@@FAILED`.
6. Read exactly the given number of bytes of standard input into `bin/asoft_root.sh.new`; if the SHA-256 differs: remove it, refuse (the script came in damaged or short), exit 2.
7. Set owner root, mode 0700, rename over `bin/asoft_root.sh`, then `exec` the root script as in R-3.3.

R-3.6 A test must be able to run the launcher against a fake root with the layout values replaced; the refusals above are testable that way (R-10).

R-3.7 Delivery form. The launcher is delivered as one text file, `asoft_launcher.sh.in`, LF only, no `#!` line (it is a command text, not a staged file). The app keeps a copy of exactly this text and fills in these placeholders, each of which may appear more than once: `@STAGE@` (the stage path; phone: `/data/adb/asoft-ios`), `@SH@` (the shell that runs the root script; phone: `/system/bin/sh`), `@PROC@` (phone: `/proc`), `@UID@` (the owner uid of R-2.1; phone: `0`), `@OWNER@` (the `uid:gid` for `chown`; phone: `0:0`), `@SHA256@` (64 lowercase hex: the app's copy of the root script), `@BYTES@` (its length in bytes, decimal), `@ARGS@` (the verb and its arguments, each wrapped in single quotes and separated by one space, for example `'put' 'boot.path' '61' '<hash>'`). Nothing else in the text depends on the app. The text uses no other `@...@` token. The launcher has no test variable of its own: a test fills the layout placeholders with a fake root's paths and the invoking uid, and `chown` to `@OWNER@` is then a change to oneself.

## 4. The root script

R-4.1 General. `bin/asoft_root.sh` takes a verb and arguments. It is small: it parses arguments, answers, and starts the session script or the return script; it holds no session logic. Verbs: `setup`, `status`, `put`, `preflight`, `start`, `return`, `logs`, `logfile`.

R-4.2 Answer format (the app's reader already exists; it must not change). Standard output carries only these line kinds, each ending in LF, no CR, one line; `@@STEP`, `@@RESULT` and the closing line carry at most 500 bytes of text after the tag, data rows as their own requirement says (1000 for a JSON chunk, 400 and 2000 for log lines):
- `@@STEP <text>`: progress; zero or more.
- `@@RESULT <row>`: a result row; rows are words separated by single spaces.
- `| <text>`: a data row (`|`, one space, text; an empty row is `|`), at most 4000 per answer.
- exactly one closing line, and nothing after it: `@@OK <what>` (exit 0), `@@REFUSED <why>` (exit 2, a condition of the phone or its files said no; nothing was changed unless the message says so), `@@FAILED <why>` (exit 4, something that should have worked did not).
- Usage errors (unknown verb, wrong number or shape of arguments) are `@@REFUSED usage: <the verb's argument shape>` with exit 3.
Anything a helper command prints is discarded or turned into a row; never passed raw.

R-4.3 Environment and namespace.
1. R-4.3.1 With `ASOFT_TEST_ROOT` set and uid 0: `@@REFUSED ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)`, exit 3, before anything else. Without it and not uid 0: `@@REFUSED` not root, exit 2.
2. R-4.3.2 `preflight`, `start` and `return` must run in init's mount namespace (`readlink /proc/self/ns/mnt` equals `/proc/1/ns/mnt`). If they do not, the root script runs itself once again through `<busybox> nsenter -t 1 -m --` with `ASOFT_NS_REENTERED=1` set; if the namespaces still differ, or either link is unreadable (the shell's own included: no re-entry is tried then), refuse (this shell is not in init's mount namespace). A re-entry command that fails by itself (no closing line came from the second run) is `@@FAILED` could not enter init's mount namespace, exit 4: no verb ever ends without its closing line or with another exit code.
3. R-4.3.3 The other verbs read and write only stage files and need no re-entry.
4. R-4.3.4 Every verb finds the tools first (the layer's `find_tools`), so that the `awk` fallback of R-1.5 is there before the first use; with no `awk` at all the answer is `@@REFUSED` (no `awk` on this phone: a root manager's busybox is needed), exit 2.

R-4.4 `status` (no arguments). Read only except that it makes nothing. Rows, in this order:
1. `@@RESULT stage present`.
2. `@@RESULT script <name> <sha256|none>` for `asoft_session.sh`, `asoft_return.sh`, `boot.path` (the SHA-256 of the file when it is root's, else `none`). The app compares the hashes with its own copies.
3. `@@RESULT tools busybox <path|none> resetprop <path|none>`.
4. `@@RESULT device <ro.product.model|unknown> <ro.product.device|unknown> <ro.soc.model|unknown>`.
5. `@@RESULT runtime present|none` and `@@RESULT image present|none`: present when `runtime/runtime.json` (resp. `image/manifest.json`) is a regular file.
6. For `runtime.json` and then `manifest.json`: `@@RESULT json <file> none` (absent), `@@RESULT json <file> untrusted` (not root's), `@@RESULT json <file> toolarge <bytes>` (more than 65536 bytes), else `@@RESULT json <file> <bytes>` followed by rows `| <file> <chunk>`. The file's text is passed with every LF, CR and tab turned into a space and every byte above 127 turned into `?`, cut into chunks of at most 1000 bytes, in order; the app concatenates the chunks with nothing between them. Integrity is not checked here (that is `preflight`); the app uses the JSON only to choose the arguments it gives `preflight` and `start`.
7. `@@RESULT session open <state>` or `@@RESULT session none <state|never>` (R-2.7; `<state>` is the control state, `unknown` when open only by rule (b), `never` when there is no control state).
8. `@@RESULT outcome <line>`: the first line of `return.outcome` cut to 200 characters, only when it starts with `inplace `, `failsafe ` or `reboot `; otherwise `@@RESULT outcome none`.
9. `@@RESULT cause <line>`: the first line of `return.cause` (R-7.40a) cut to 200 characters, only when the file is root's and the line starts with one of the nine cause words and a space; otherwise `@@RESULT cause none`.
10. `@@RESULT run <line>`: the first line of `return.run` (R-7.40b), only when the file is root's and the line is exactly three words of digits; otherwise `@@RESULT run none`. It comes after the cause row.
Closing `@@OK status`. There is no `ready` row: readiness is the `preflight` verb's answer.

R-4.5 `setup` (no arguments). Makes `logs/` and `view/` (0700, root) when missing; checks that `bin`, `logs`, `view` are real directories and root's, and that `control` and `session`, if present, are not links. `start.log`, `return.log`, `return.outcome` and their `.new` forms, and `return.cause`, when present, must be regular files with one link, not links and not special files (refuse, naming it). Everywhere in the root script: a file of the stage is read only when it is a regular file that is not a link (a FIFO or a link reads as absent, so no verb can block or be led elsewhere), and a `.new` file is made with an exclusive create (`set -C` in a subshell) after removing an old one. A link or a file where a folder belongs: refuse (name it). Idempotent; touches no content. A failed `mkdir` or `chmod`: `@@FAILED`. Rows: `@@RESULT stage present`. Closing `@@OK setup`.

R-4.6 `put <name> <bytes> <sha256>`.
- Shapes: name is exactly `asoft_session.sh`, `asoft_return.sh` or `boot.path`; bytes is a decimal 1 to 1048576 (for `boot.path` 1 to 512); sha256 is 64 lowercase hex digits.
- Refuses (exit 2): a session is open (R-2.7) (scripts are never replaced under a running session); `bin` is not root's.
- Reads exactly `<bytes>` bytes from standard input into `bin/<name>.new`; a short read, or a SHA-256 that differs: remove it and refuse (the file came in damaged or short).
- Content rules, refusing and removing on failure: a script starts with the line `#!/system/bin/sh`, contains no CR byte, and ends with an LF; `boot.path` is one line (an LF at its end is allowed) that is a plain path (`[A-Za-z0-9._/=~+-]`, no `..`, at most 300 characters) and matches `/data/app/*/com.asoft.ios*/base.apk`.
- Then owner root, mode 0700 (0600 for `boot.path`), rename over the old file. `@@RESULT put <name> <bytes> <sha256>`, `@@OK put`.

R-4.7 `preflight <xnuhost> <abi> <render>`. Runs the session script's preflight in init's namespace (R-4.3.2) and passes its answer through (R-5.1). `<xnuhost>`: the engine's file name relative to `runtime/`: segments as in R-2.6, no leading `/`, at most 200 characters. `<abi>`: decimal 1 to 4 digits. `<render>`: the start's word: `full` or `fast` (the render size), then `,hz60` (iOS is told the panel runs at 60 Hz), `,fps` (the engine's frame counter) and `,cell` (iOS gets the phone's modem) when wanted, in that order and each once at most; sixteen words in all, from `full` to `fast,hz60,fps,cell`. Refuses when the session script is missing or not root's: put the scripts again.

R-4.8 `start <versionCode> <ack> <xnuhost> <abi> <render> <returnMax>`.
- Shapes: `versionCode` decimal 1 to 10 digits (only recorded); `ack` is `0` or `1`; xnuhost and abi as in R-4.7; `returnMax` decimal 30 to 600 (the watcher's limit for the engine's `ready`, seconds). Shape errors are usage errors (exit 3).
- Refusals in this order: `ack` is `0` (the experimental step was not confirmed); the session script or the return script is missing or not root's (put the scripts again); then the session script's preflight (R-4.7) refuses: its refusal is the answer, passed through unchanged, exit 2.
- Then, and only then: rotate (R-4.9), remove a leftover `control/state` (no session is open: the preflight just said so, and the session rebuilds `control/` anyway; without this an old `returned` or `failed` would pass for the new session's first sign of life), write the header `=== start <YYYY-MM-DD HH:MM:SS> epoch <n> versionCode <v> render <r> returnMax <m> ===` to `start.log`, and start the session detached with the command shape
  `<busybox> nsenter -t 1 -m -- <busybox> setsid /system/bin/sh <stage>/bin/asoft_session.sh --session <xnuhost> <abi> <render> <returnMax>`
  in the background, stdin `/dev/null`, stdout and stderr appended to `start.log`, started through `env -i` so that its environment is exactly: `PATH=/system/bin:/system/xbin`, `ASOFT_APP=1`, `ASOFT_ACK=1`, and `ASOFT_TEST_ROOT` only when it is set here. Nothing else of the caller's environment reaches it (no `ONEIOS_*`, no other `ASOFT_*`), except Android's runtime variables `BOOTCLASSPATH`, `DEX2OATBOOTCLASSPATH`, `SYSTEMSERVERCLASSPATH`, `STANDALONE_SYSTEMSERVER_JARS`, `ANDROID_ROOT`, `ANDROID_DATA`, `ANDROID_STORAGE`, `ANDROID_ASSETS`, `ANDROID_ART_ROOT`, `ANDROID_I18N_ROOT`, `ANDROID_TZDATA_ROOT`: each one that is set here with a value of only letters, digits and `/ . _ : + -` is passed on, after the others. The session's `app_process` helpers (the boot screen, the display helper) need them: without them `app_process` starts nothing and prints nothing (S25 Ultra, 2026-11-24: the first switch had a working guest, touch and sound, and a display that kept showing the boot logo). The engine never sees them (R-6.31.14).
- It runs outside the app's cgroup: the session script moves itself to the root cgroup first thing (R-6.1); a root script that is not in init's namespace has already re-entered (R-4.3.2).
- Waits up to 25 rounds of 0.2 s for `control/state` to exist. If it never does: `@@FAILED` the session did not begin (see start.log). Otherwise `@@RESULT started`, `@@OK start`, exit 0. It does not wait for the switch to finish: the app watches `status` and `logs`.

R-4.9 Rotation: before a start, a `start.log` or `return.log` larger than 524288 bytes is replaced by its last 131072 bytes (whole lines; size compared with `awk`).

R-4.10 `return` (no arguments). If no session is open (R-2.7): `@@OK return nothing`, exit 0. Otherwise, in init's namespace (R-4.3.2), start `<stage>/bin/asoft_return.sh app` detached with the command shape `<busybox> nsenter -t 1 -m -- <busybox> setsid /system/bin/sh <stage>/bin/asoft_return.sh app`, stdin `/dev/null`, output appended to `return.log`, environment as in R-4.8 (`env -i`, `PATH`, plus `ASOFT_TEST_ROOT` if set, and Android's runtime variables by R-4.8's rule: the return's screen of R-7.14a is an `app_process` program too). Rows: `@@RESULT return started`; closing `@@OK return started`. A return script that is missing or not root's: refuse, saying that the phone must be restarted to leave iOS. If no busybox exists, the detach uses toybox `setsid`/`nsenter` when present, else a plain background job; it must still start.

R-4.11 `logs` (no arguments). Rows: first `@@RESULT session open <state>` or `@@RESULT session none <state|never>` (as in R-4.4 item 7). Then, for each log that exists, in this order: `session` (`session/xnuhost.log`), `start` (`start.log`), `return` (`return.log`), `display` (`control/display.log`), `feeder` (`control/feeder.log`), then `xnuhost-<epoch>` of `logs/` newest first: `@@RESULT log <id> <size> <mtime>` (bytes, epoch seconds), then the log's last 60 lines as rows `| <id> <line>`, at most 16384 bytes per log (taken from the tail; when those bytes hold no line end, they are given as one cut row instead of nothing), each line cut at 400 bytes, NUL, CR and other control characters except tab removed or turned into `?`. A log counts only when it is a regular file with one link and its folder is not a link. Closing `@@OK logs`. Ids are exactly `session`, `start`, `return`, `display`, `feeder`, `xnuhost-<1 to 18 digits>`.

R-4.12 `logfile <id> <end> <bytes>`. `<id>` as above; `<end>` decimal up to 18 digits (a byte offset; `0` means the file's end; above the size it is the size); `<bytes>` decimal 1 to 1048576. Gives whole lines of the window of at most `<bytes>` bytes that ends at `<end>`: a first line cut by the window's start is dropped unless the window starts at 0; the window is first moved back to the last line end at or before `<end>` unless `<end>` is the file's end; the last line of a file without a final LF counts as a line. If more than 4000 lines fit, the last 4000 are kept. When the window holds no whole line (one line is longer than the window), the window's bytes are given as one cut row and `start` is the window's first byte, so that paging backwards never loops (such a line cannot be shown whole: the row holds the window's bytes, and the next page starts before the line). Rows: `@@RESULT chunk <id> <size> <start> <end>` (size of the file; start and end are the byte offsets of the first returned line's first byte and of the byte after the last returned line), then `| <line>` per line (control characters and over-long lines as in R-4.11, but cut at 2000 bytes). The app pages backwards by passing `<start>` as the next `<end>`. A missing or unsuitable log: `@@REFUSED` no such log. Closing `@@OK logfile`.

R-4.13 Exit codes: 0 ok, 2 refused, 3 usage (and test-mode misuse), 4 failed. No verb exits any other way except through a signal.

## 5. The preflight

R-5.1 The preflight is `asoft_session.sh --preflight <xnuhost> <abi> <render>`. It is read only: it writes no file and changes nothing. Its answer is in the wire format of R-4.2: rows `@@RESULT ...` then `@@OK preflight`, or one `@@REFUSED <why>` (exit 2) at the first check that fails. The checks run in the order below. The numbers are exact.

R-5.2 Arguments and user. (1) arguments as in R-4.7; the ABI must equal `1`, else refuse (the runtime's session ABI is another than this app's; update the older of the two). (2) Uid 0 (not in test mode) and `sha256sum` exists.

R-5.3 Phone. `ro.product.model`, `ro.product.device` and `ro.soc.model` go into the answer's row (R-5.18). Whether this is the phone the stage's `port.conf` is for is `pf_port`'s check (R-15.3); there is no list of phones (R-1.7).

R-5.4 Our stage. `bin/asoft_session.sh` and `bin/asoft_return.sh` are regular files, root's, executable. The stage and `bin` are real directories and root's. `bin/boot.path` is not a requirement here (R-6.24).

R-5.5 The set's folders. The set folder, `runtime/`, `image/` are real directories and root's; `data/` is absent or a real directory and root's. Absent `runtime/`: refuse (no runtime installed; the engine comes with it). Absent `image/`: refuse (no iOS image set installed).

R-5.6 The engine file. `runtime/<xnuhost>` is named in `runtime.sha256`, a regular file, not a link, root's, executable by `-x`. Its first 5 bytes are `7f 45 4c 46 02` and the 2 bytes at offset 18 are `b7 00` (ELF, 64-bit, AArch64; read with `od`); else refuse (not an arm64 program).

R-5.7 Integrity of the runtime (the whole runtime is hashed every time). `runtime.sha256` is a regular file, root's, not empty; every line is `<64 hex> <name>` (R-2.6) with a valid, unique name (a malformed line: refuse, showing the first three line numbers and texts); `runtime.json` is among the names; every listed file exists as a regular non-link file, is root's, and its SHA-256 equals the list's; no non-directory entry under `runtime/` is unlisted (`find ... ! -type d`: a link counts; refuse, naming the first three); every directory under `runtime/` is root's.

R-5.8 Integrity of the image. Same list rules for `image.sha256` (with `manifest.json` among the names), plus `image.ids`: regular, root's, one line per listed file in the form of R-2.6 (a listed file without an id line: refuse as changed). For each listed file the current `stat -c '%d:%i:%s:%Y'` must equal the recorded id (else refuse: the image changed since it was installed). The SHA-256 is recomputed only for files of size below 67108864 bytes (size compared with `awk`), or for all files when `ASOFT_VERIFY_IMAGE=1` is set (a manual run; minutes). No unlisted non-directory entry; every directory root's.

R-5.9 Root tools. The busybox (R-1.5), else refuse (no busybox in any root manager's folder); its applet list (`<busybox> --list`) must hold `sh mount unshare nsenter setsid awk grep sed`, else refuse naming the missing ones. resetprop, else refuse (without it the return cannot restore Android's boot counters). No requirement for a `reboot` applet.

R-5.10 Init's mount namespace: R-4.3.2's check; the preflight itself refuses (it is already run in init's namespace by `preflight` and `start`).

R-5.11 Android is whole. `sys.boot_completed` is `1`; `init.svc.zygote` is `running` and a process named `system_server` exists; `init.svc.surfaceflinger` is `running`. Else refuse: Android's framework is down (a session is open or a return is still running); a restart of the phone is needed first.

R-5.12 No session left. In order, each a refusal that says a session is open or never returned and that the phone must be restarted first:
1. `/proc/self/mountinfo` has a mount point (field 5) equal to or under the stage, or a mount point under the set's folder (up to 3 named), or a root (field 4) equal to or under `/adb/asoft-ios` or `/local/tmp/oneios`;
2. `control/boot` equals this boot's id and `control/state` is `starting`, `running` or `returning`;
3. `control/xnuhost.pid` and `control/mntns` exist and `/proc/<pid>/ns/mnt` still equals `mntns`;
4. any of the first 3 pids of `/sys/fs/cgroup/asoft_session/cgroup.procs` still has a `/proc/<pid>`.

R-5.13 The ways back. `getevent` and `ps` exist. `getevent -pl` mentions `KEY_VOLUMEUP` and `KEY_VOLUMEDOWN` (two refusals). The key devices are the device paths (last word of each `add device` line) that precede a line mentioning either key, sorted unique; at least one. `/sys/class/power_supply/battery/capacity` is an integer and `temp` an integer (leading minus allowed, tenths of a degree C), else refuse (battery not readable). Capacity below 30 and `status` neither `Charging` nor `Full`: refuse (battery too low and not charging). Temperature 420 or more: refuse (battery too warm; say the degrees).

R-5.14 Free space. `stat -f -c '%a %S' /data`: free blocks times block size, computed with `awk`, at least 2147483648 bytes (2 GiB), else refuse. The stage is on that filesystem.

R-5.15 `/sys/power/wake_lock` is writable, else refuse (without it the phone could fall asleep while Android's framework is stopped).

R-5.16 The experimental step (only when the environment has `ASOFT_APP=1`): `ASOFT_ACK` must be `1`, else refuse. (The `preflight` verb runs the preflight with neither `ASOFT_APP` nor `ASOFT_ACK` in its environment, so this check does not apply to it: it answers whether the phone and its files would allow a start. `start` runs its preflight and the session with `ASOFT_APP=1 ASOFT_ACK=1`, after it refused an `ack` of `0` itself. A manual run without `ASOFT_APP` needs no tick.)

R-5.17 Render size: the third argument is `full` or `fast`.

R-5.17a Memory. The guest's RAM as the engine's `ram=auto` will size it (R-6.31 step 15): the least of 90 % of `/proc/meminfo`'s MemTotal and MemTotal less the floor of the system `bin/guest.set` names (`6500M` for macOS, `4960M` for iOS 27 and when the stage does not say, less on an "8 GB" phone as in step 15; a development build's `ram-floor.dev` as in step 15), down to 256 MiB steps, computed with `awk`. Under 1 GiB, refuse: the engine refuses that itself, but only after Android's framework has stopped. A `/proc/meminfo` without a MemTotal is left to the engine and gives no row.

R-5.18 Success rows (facts, each one row, in this order): `@@RESULT preflight model <m> device <d> soc <s>`, `runtime <n files> hashed`, `image <n files> checked <k> rehashed`, `busybox <path>`, `selinux <getenforce>`, `battery <capacity> <temp>`, `free <MiB>`, `memory <guest MiB> <floor MiB> <MemTotal MiB>` (only when R-5.17a could read MemTotal), `render <r>`, `keys <devices comma separated>`. Then `@@OK preflight`.

R-5.19 Group A is checks R-5.2 to R-5.10 (about the phone and its files; includes all hashing); group B is R-5.11 to R-5.17a (about the state of the phone now). The session script repeats group B, not group A, at its start (R-6.1).

## 6. The session

R-6.0 Modes of `asoft_session.sh`: `--preflight`, `--session`, and the helpers `--inner`, `--watch`, `--keys`, `--keys-poll`, `--stop-loop`, `--feed`, `--usb-watch`. Anything else: print a usage line, exit 3. Helper modes are started only by the session itself; in test mode a test starts them by hand (R-9.8). In every mode `ASOFT_TEST_ROOT` as uid 0 is refused (exit 3).

### Timeline

R-6.1 Step 0: start. `asoft_session.sh --session <xnuhost> <abi> <render> <returnMax>`, started by `start` (R-4.8), in init's mount namespace, as root, with the environment of R-4.8. Its arguments are checked like `start`'s. Order:
1. Move itself into the root cgroup (write its pid to `/sys/fs/cgroup/cgroup.procs`) and set `oom_score_adj` to `-1000` (when an app dies Android kills every process of the app's cgroup, and a switch killed halfway leaves Android stopped). Ignore `SIGHUP` and `SIGPIPE`. Find the busybox and export its path to every helper.
2. Repeat group B of the preflight (R-5.19) and the tick (R-5.16). A refusal is written to `start.log` as one line and the script exits 2 with nothing changed; no `control/` exists yet.
3. Print the banner `=== [1/5] <time> <title> ===` before each of the five steps below; titles are the implementer's, the numbering is fixed.

R-6.2 Everything the script prints goes to `start.log` through the caller's redirection (lines with the prefix of R-1.8).

R-6.3 Step 1: session folder and baseline.
1. R-6.3.1 If `session` or `control` is a link (or `logs` is): refuse before anything is touched; nothing is moved or deleted.
2. R-6.3.2 Make `logs/` (0700). If `session/xnuhost.log` is not empty, move it to `logs/xnuhost-<epoch>.log`; a move that fails is printed (the old log is then lost with the rebuild; never a reason to stop). Keep the 5 newest `xnuhost-*.log` by modification time; delete the rest.
3. R-6.3.3 `rm -f return.cause` (it is the last session's, R-7.40a), then `rm -rf session control`. Make `control/base`, `control/keys`, `session/tmp` (owner root, mode 0700). The set's `data/` is made only when it is missing (owner root, mode 0700); an existing one is left exactly as it is, owner and mode included (R-1.3).
4. R-6.3.4 Copy the busybox to `bin/busybox`, mode 0700; on failure print the reason as one log line and exit 4 (nothing of Android has changed).
5. R-6.3.5 Create an empty `session/xnuhost.log`; write the boot id to `control/boot`; write `starting` to `control/state`. From here the session is open (R-2.7).
6. R-6.3.6 Write the baseline (R-6.9 to R-6.13) and print one summary line per kind (clocks, USB, boot id, SELinux, daemon pids).

R-6.4 Step 2: arming the way back. Everything here happens before the framework is touched, in init's namespace and the root cgroup, before the guest's namespace and cgroup exist, so no helper belongs to either.
1. Start the watcher: `<busybox> setsid /system/bin/sh <stage>/bin/asoft_session.sh --watch <returnMax>`, background, stdin `/dev/null`, output appended to `return.log`.
2. Write the key token `<session pid>.<epoch>` to `control/keys/session`; write `UP` to `control/keys/up` and `control/keys/down`.
3. For each key device (R-5.13) start a key reader: `<busybox> setsid /system/bin/sh <script> --keys <device> <token>`, output to `/dev/null`. Start one poll reader: `<busybox> setsid /system/bin/sh <script> --keys-poll <token> <device...>` (all devices, one process), output to `/dev/null`. The expected reader count is the number of devices plus 1.
4. Hold the wakelock: write `asoft_session` to `/sys/power/wake_lock`.
5. Wait up to 25 rounds of 0.2 s until `control/watcher.pid` is not empty and `control/keys/pids` has exactly the expected number of lines.
6. Verify, collecting faults: the watcher pid has no `/proc/<pid>`; the number of key pid lines is not the expected one; a listed key pid has no `/proc/<pid>`; `asoft_session` is not in `/sys/power/wake_lock`.
7. Any fault: print that arming the way back failed and that Android was not stopped, naming the faults; write `failed` to `control/state`; run `<shell> bin/asoft_return.sh switch-not-armed` (it only ends the helpers and releases the wakelock: there is no stop mark); exit 4. Principle: Android is stopped only with the way back armed.
8. Otherwise print the user's way back (volume up plus volume down held 3 s; the key devices; the pids) and the last resort (power and volume down kept pressed; the phone restarts after about 7 s).
9. Check `return_requested` (R-6.5) with the context "before Android's framework is stopped".

R-6.5 `return_requested` is true when `session/return.request` exists, or `control/state` is anything but `starting` (an empty or unreadable state counts, after the re-read of R-1.6.14). `close_for_return <what>`: print that the return request came before `<what>` (with the first 200 bytes of the request), that this session stops here and that the return brings Android back; release the stop lock if this process holds it (R-6.20); exit 4. Each of these checks has its own context text.

R-6.6 Step 3: stopping the framework, in this order:
1. R-6.6.1 Boot screen (R-6.24). It is never a reason to stop.
2. R-6.6.2 Record the watchdog nodes: for each pid of `system_server`, the targets of `/proc/<pid>/fd/*` that start with `/dev/watchdog` or `/dev/softdog`; sorted unique into `control/softdog_nodes` (an empty file if none). Must precede the stop: the descriptors vanish with the process.
3. R-6.6.3 Take the stop lock (R-6.20). 
4. R-6.6.4 `return_requested` check; if asked, `close_for_return` (it releases the lock).
5. R-6.6.5 Write the epoch to `control/stopped`. This mark comes before the stop commands. The write is checked (the file read back holds the epoch). When the mark cannot be written nothing is stopped: release the stop lock, write `failed` to `control/state`, print why, run the return as for a fault of R-6.4 (`switch-not-armed`: Android is whole) and exit 4. This keeps the invariant of R-6.20.
6. R-6.6.6 `setprop ctl.stop zygote`; `setprop ctl.stop zygote_secondary` when `init.svc.zygote_secondary` is not empty. Wait up to 50 rounds of 0.2 s until no `system_server` exists. Then `kill -9` every `system_server`, `zygote64` and `zygote` pid. Release the stop lock (`rmdir control/stop.lock`; it fails harmlessly when the return has put its `return` file in it).
7. R-6.6.7 Lift the clock limits (R-6.14).
8. R-6.6.8 Start the stop loop (R-6.25).
9. R-6.6.9 USB watcher (R-6.27) when the baseline says adb is on; otherwise print that it was not started.
10. R-6.6.10 Software watchdog: for `/dev/watchdog`, `/dev/softdog` and each node of `control/softdog_nodes` that is a character device, write `V` once and print the result per device; then start the feeder (R-6.26).
11. R-6.6.11 Print zygote's state, the `system_server` pids (or gone) and that surfaceflinger is kept. surfaceflinger, servicemanager, vold, keystore2 and the vendor composer are never stopped.
12. R-6.6.12 `return_requested` check (context: "the guest was started"); on yes, `close_for_return`.

R-6.7 Step 4: the guest.
1. R-6.7.1 Start the session's mount namespace and the engine's start: `<busybox> setsid <busybox> unshare -m /system/bin/sh <stage>/bin/asoft_session.sh --inner <xnuhost> <render>`, background, stdin `/dev/null`, stdout and stderr appended to `session/xnuhost.log`. A mount namespace only (no pid or other namespaces).
2. R-6.7.2 Wait for progress, not for a fixed time: up to 150 rounds of 0.2 s until `session/xnuhost.pid` is not empty. From round 10 on, also read `control/inner.pid`: if it is empty or its process is gone, stop waiting (the inner shell ended; its last log line says where).
3. R-6.7.3 `XP` = the pid in `session/xnuhost.pid`, read once; `XNS` = `readlink /proc/<XP>/ns/mnt`.
4. R-6.7.4 If `XP` or `XNS` is empty, or `XNS` equals init's namespace: print that the engine did not start (the elapsed seconds, pid, namespace and the last 6 lines of `session/xnuhost.log` joined with `|`), write `failed`, run `asoft_return.sh switch-failed`, exit 4. (Android's framework is down: it is never left so.)
5. R-6.7.5 Write `XP` to `control/xnuhost.pid` and `XNS` to `control/mntns`: the session's own record, which the watcher and the return trust instead of anything in `session/`.
6. R-6.7.6 Late return check: `return_requested`; if asked, `close_for_return` (the return restores Android; it now finds the record of 6.7.5).
7. R-6.7.7 State: write `running` only if `control/state` is `starting` and `control/returning.lock` does not exist; then check `control/returning.lock` once more and, if it now exists, write `returning` back. Never overwrite another word.
8. R-6.7.8 Display helper (R-6.28).

R-6.8 Step 5: print the banner, the automatic return rules (the engine ends; `session/return.request`; no `session/ready` within `<returnMax>` seconds), and the last line `=== SESSION LAUNCHED ===`. The script ends with exit 0; everything started stays.

### The baseline

R-6.9 Written in step 1, all under `control/base/`, while Android is whole. Nothing in it is changed by the session; the return compares and restores from it.
- `boot_id`: the boot id. `selinux`: the output of `getenforce`. `props`: the full `getprop` output.
- `pids`: four lines `<name> <pid[,pid...]>` for `vold`, `keystore2`, `surfaceflinger`, `servicemanager` in that order; `<name> -` when none runs.
- `mounts`: the mount points (field 5) of `/proc/1/mountinfo`, `LC_ALL=C sort -u`.
- `backlight`: per `/sys/class/backlight/*/brightness`: `<path> <value>` (path without any test-root prefix).
- `clocks`, `usb`: R-6.10 to R-6.13. `launcher`: R-6.14a, only when a home app was found.
(No Wi-Fi setting is recorded: nothing restores it.)

R-6.10 `base/clocks`: truncated and created even when nothing is found. Lines are `<node> <Android's value> <the session's value>`, nodes without test-root prefix, written in exactly this order (the return restores in reverse):
1. For `cpufreq_max_limit` and then `cpufreq_min_limit` under `/sys/devices/system/cpu/cpufreq_limit/`: only if the value is an integer (leading `-` allowed): `<node> <value> -1`. Samsung's `cpufreq_limit` keeps a single value for all clusters, a request that sits above `scaling_max_freq`/`scaling_min_freq`: writing those two leaves it in force. It is first so it is released first and put back last.
2. For each directory `/sys/devices/system/cpu/cpufreq/policy*` whose `cpuinfo_min_freq`, `cpuinfo_max_freq`, `scaling_min_freq`, `scaling_max_freq` are all integers: `<policy>/scaling_min_freq <current min> <cpuinfo_min>` then `<policy>/scaling_max_freq <cpuinfo_max> <cpuinfo_max>`. Android's recorded maximum is the hardware's `cpuinfo_max_freq`, not what `scaling_max_freq` reads: a throttled moment would otherwise be written back by every return (measured: 3532800, 2745600, 1785600 over three sessions).
3. `/sys/kernel/gpu/gpu_max_clock`: `<node> <value> <top>` when the value is an integer and `gpu_freq_table` exists; `<top>` is its largest all-digit word.
4. `/sys/class/kgsl/kgsl-3d0/max_gpuclk`: the same, with the top from `gpu_available_frequencies`.
Print one line `<node> <value>, ...` of Android's values, and `thermal_pwrlevel` of `kgsl-3d0` if the file exists (only read).

R-6.11 `base/usb`: `key=value` lines in this order: `adb`, `config`, `state`, `persist`, `controller`, `udc`, `adbd`, `configfs`, `repair`. `adb` is `1` when `sys.usb.config` has the token `adb` in its comma list, or `persist.sys.usb.config` has it, or `settings get global adb_enabled` prints `1`; else `0`. `config` = `sys.usb.config`; `state` = `sys.usb.state`; `persist` = `persist.sys.usb.config`; `controller` = `sys.usb.controller` if it is one safe path component (not empty, not `.` or `..`, no `/`, only `A-Za-z0-9._:-`), else empty; `udc` = the first 64 bytes of `/config/usb_gadget/g1/UDC` with newlines removed (empty when unbound; `none` counts as unbound); `adbd` = `init.svc.adbd`; `configfs` = `sys.usb.configfs`; `repair` = `1` when `<stage>/usb-repair` exists or `ASOFT_USB_REPAIR=1`, else `0`.

R-6.12 The USB state line used in logs ("usb_now"): `sys.usb.state=<sys.usb.state> sys.usb.config=<sys.usb.config> udc=<controller|?>/<state of /sys/class/udc/<controller>/state|?> bound='<UDC file>' adbd=<init.svc.adbd> ffs.ready=<sys.usb.ffs.ready> cable=<power_supply/usb/online>`. `/sys/class/udc` is never listed.

R-6.13 What is ever written for USB: `sys.usb.config` (Android's value), `ctl.start adbd`, and the UDC file of the USB gadget (Android's controller name in it). Nothing else.

R-6.14a `base/launcher`: the home app's package, one line, written after `base/usb` while the framework is up (`base_home`). First `timeout 10 cmd role get-role-holders --user 0 android.app.role.HOME` (its first line, CR and blanks at the ends cut); when that is not a plain package name, `timeout 10 cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME` (its last non-empty line, the part before the first `/`). Both need the framework and can hang: a timeout is an empty answer, as for `settings get` (R-6.11). A plain package name is `A-Z a-z 0-9 _` and dots, 2 to 7 parts split by dots, each starting with a letter, and not `android` (the chooser). When neither gives one, no file is made and one line says so (`baseline home app: none found ...`); a found one is said with its source. Never a reason to stop or refuse the start.

R-6.14 Lifting the clocks, right after system_server is gone: write the epoch to `control/clocks.set` first (an interrupted switch is still restored). When that mark cannot be written the clocks are not lifted (one line says so) and the session goes on: a limit is never lifted without the mark that puts it back. Then, for each line of `base/clocks` whose node matches the allow list `/sys/devices/system/cpu/cpufreq/policy*/scaling_m??_freq`, `/sys/kernel/gpu/gpu_max_clock`, `/sys/class/kgsl/kgsl-3d0/max_gpuclk`, `/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit`, `.../cpufreq_min_limit`, and both of whose values are integers: write the third column, and print `<node> <old> -> <new> (reads <value read back>)` or `... not written (left at <value>)`. A failed write is not fatal. Afterwards print `limit_stat` of `cpufreq_limit` (lines joined by spaces, cut at 300) if it exists, and `thermal_pwrlevel` and `max_gpuclk` of KGSL if they exist. Never write thermal zones, trips, cooling devices, or anything under `/sys/power`.

### The helpers

R-6.15 The watcher: `--watch <returnMax>`. First act: write its own pid to `control/watcher.pid`; then the way-back placement of R-6.16. `<returnMax>` non-numeric or empty counts as 600; 0 means no limit. It holds the wakelock again (R-6.19). Function `go <code> <why>`: print `<time> watcher: <why>; returning`, write `<code>` as the one line of `control/watch.why` (a failed write is ignored), kill the display helper (R-6.28 end), run `<shell> bin/asoft_return.sh watcher` as a child (not exec) with the watcher's own output (`return.log`); exit 0 if the return exits 0; otherwise `hard reboot` (R-7.39) with word `asoft-watcher-failsafe` and the text "the return ended with <rc> in state '<state>'". A hung return is the return's own guard's to end.

R-6.15.1 Phase 1, while `control/state` is `starting` (one pass per second): `session/return.request` exists: `go` (return asked before the guest started, with the first 200 bytes of the request). At 120 passes (seconds): `go` (the session did not start the guest within 120 s). The limit is 120, not 60: the waits inside steps 2 to 4 can add to 60 s by themselves (5 + 15 + 10 + 30) and the commands between them need slack.
R-6.15.2 After phase 1: state `running`: phase 2. State `returning` or `returned`: print that a return has begun or finished, exit 0 (someone else's return). Any other state (`failed`, empty after the re-read of R-1.6.14, anything): `go` (the session ended in state '<state>').
R-6.15.3 Phase 2, one pass per second, `t` counts from 0, in this order: (1) state `returning` or `returned`: exit 0 as above; any other word still counts as this session. (2) `session/return.request` exists: `go` (return asked, first 200 bytes). (3) The engine is alive when `control/xnuhost.pid` is not empty and `readlink /proc/<pid>/ns/mnt` equals `control/mntns`; if not: `go` (engine `<pid>` ended, with the last 3 lines of `session/xnuhost.log` joined with `|`, cut at 300). (4) `<returnMax>` greater than 0, `session/ready` absent and `t >= <returnMax>`: `go` (no ready sign from the guest after `<returnMax>` s); once `ready` exists this limit is off for good. (5) Every 10th pass, including the first: hold the wakelock again. (6) `sleep 1`.
R-6.15.4 The four reasons of a watcher return are therefore: a return request; the engine's end; no `ready` in time; the guest not started in time (plus the state not being `starting`/`running` after phase 1). Their codes for `control/watch.why`, in that order: `request`; `engine`; `noready <returnMax>`; `nostart`; and `failed state <state>` (`none` for an empty state).

R-6.16 Way-back placement ("out of the way"), done first by the watcher, each key reader and the poll: write the own pid to `/sys/fs/cgroup/cgroup.procs` (root cgroup: cannot be frozen, has no limits, is not killed with an app's group); `oom_score_adj` `-1000`; write the pid also to `cgroup.procs` of `/dev/cpuset` and `/dev/cpuctl` when writable (runs on every core); `renice -n -10 -p <pid>`. All errors swallowed; always succeeds.

R-6.17 Key readers.
- `--keys <device> <token>` (missing argument: exit 3). On start: append the own pid to `control/keys/pids`; if the own process group id equals the own pid, remember "own group"; do R-6.16. Run `getevent -lq <device>` (never `EVIOCGRAB`) and read its lines as fields `type code value rest`.
- On every line of the device (any event): if `control/keys/session` is not the token, end (R-6.17.3).
- Only the codes `KEY_VOLUMEUP` and `KEY_VOLUMEDOWN`: a value `DOWN` or `00000001` means down; `UP` or `00000000` means up; anything else, `REPEAT` above all, is ignored (a repeat is not a release). Write `DOWN` or `UP` into `control/keys/up` or `control/keys/down`.
- A down event with both files saying `DOWN` starts a timer subshell: up to 12 samples, one every 0.25 s (3 s); a sample with both files `DOWN` clears the miss counter, otherwise the counter grows; 2 consecutive misses (0.5 s without both keys) end the hold. The one rocker of the S24 Ultra chatters (6 events in 3 s, never 3 s without a release): releases shorter than 0.5 s must not end the hold. If the loop ends with fewer than 2 misses and the token still matches: `request_return` with the text `keys: both volume keys held for 3 s`.
- `request_return <why>`: create `session/return.request` containing `<why> at <YYYY-MM-DD HH:MM:SS>` if it does not exist (the first reason wins); `sleep 5`; read the state: if it is still `starting` or `running` (no watcher acted), append a line to `return.log` saying so and start `<busybox> setsid <shell> <stage>/bin/asoft_return.sh keys-direct` detached through the layer (`SPAWN return`), output appended to `return.log`; the setsid is required because the return ends the readers by process group and the caller is one (without a busybox: the system's `setsid` when there is one, else a plain background job; it must still start). The reader itself goes on: the return ends it with the others, and if that return leaves early the keys still work (a later hold asks again). In any other state return and go on.
- End (R-6.17.3): with "own group" kill the whole group (`kill -9 -- -<pid>`), then exit 0.
- It exits 0 when `getevent` ends.

R-6.18 The poll `--keys-poll <token> <device...>` (missing token or no device: exit 3). On start as the readers. While `control/keys/session` equals the token: the state text is the output of `timeout 2 getevent -pl` for every device concatenated; "held" means it contains both `KEY_VOLUMEUP*` and `KEY_VOLUMEDOWN*` (the key name directly followed by `*`; up and down may come from different devices). Held: counter `n` + 1, `miss` = 0. Not held while `n` > 0: `miss` + 1; two consecutive misses reset `n` and `miss`. When `n` reaches 7 (about 3 s at 0.5 s a sample): reset and `request_return` with `keys: both volume keys seen down for 3 s (poll)`. `sleep 0.5` per round. It exits 0 when the token changes or disappears. It exists because a device grab starves the event readers but not this state read.

R-6.19 Wakelock: `asoft_session` written to `/sys/power/wake_lock` in step 2 and again by the watcher every 10th pass ("whoever released it").

R-6.20 The stop lock. Directory `control/stop.lock`. The session takes it with `mkdir`, retrying every 0.2 s up to 75 times (15 s); when it cannot, `close_for_return` (a return holds the lock; no release then). It keeps it from the moment it last reads the state until the stop has finished. The return takes it too and keeps it (R-7.9). The invariant: a return either sees the stop mark (`control/stopped`) and restores in place, or the session never stops anything. Every exit of the session between taking and releasing the lock releases it first (`rmdir`), unless `control/stop.lock/return` exists (the return's, then it stays). (A return seen right after the lock was taken used to leave the lock behind and made the return wait 15 s.)

R-6.21 Evidence for R-6.20 (2026-11-12 11:04): a return that ran during step 3 saw no stop mark, cleaned up and exited; the session then stopped the framework, the engine did not start, and nothing returned.

R-6.22 The stop loop `--stop-loop` (always no output; `ASOFT_TEST_ROOT` only traces): first act writes its own pid to `control/stop-loop.pid`. Runs until `control/stop-loop.off` exists. A counter `n` cycles 0 to 4. Every pass: if `init.svc.zygote` is `running`: `setprop ctl.stop zygote`. When `n` is 0 (every 5th pass): if `init.svc.zygote_secondary` is `running`: `setprop ctl.stop zygote_secondary`; if `init.svc.bootanim` is `running`: `setprop ctl.stop bootanim`. Then `n` = (`n` + 1) mod 5 and `sleep 0.5`. Reason: init restarts zygote from other services' `onrestart`; a started zygote brings system_server back beside the guest. zygote is checked twice a second since forking system_server takes it longer than half a second; the other two only every 2.5 s, since checking 5 times a second used a tenth of a core and raised the cluster's clock (S25 Ultra, 2026-11-14). It exits 0.

R-6.23 The feeder `--feed`: first act writes its own pid to `control/feeder.pid`; log `control/feeder.log`. Why: system_server had opened Samsung's software watchdog (a 100 s timer); once it is stopped the timer runs out and the phone panics ("Software Watchdog Timer expired 100s"). Every 2 s until `control/feeder.off` exists: list 1 is `/dev/watchdog`, `/dev/softdog` and each node of `control/softdog_nodes`; list 2 is `/dev/<name>` of each `/sys/class/watchdog/watchdog*` whose `state` is `active` and whose `identity` contains `soft` or `Soft`. Each of these that is a character device gets the single character `V` written (a magic close where the driver allows it, otherwise a kick). Record the per-device results (`<dev>:written` or `<dev>:refused`; a script cannot tell a kick from a magic close); append a line `<time> <records>` to `control/feeder.log` only when the combined text differs from the previous round (the first round always logs). Exit 0.

R-6.24 The boot screen. Skipped, with one printed line, when `ASOFT_BOOTSCREEN=0`, or `bin/boot.path` is not a regular file and root's, or its first line (CR removed) is not a plain path (`[A-Za-z0-9._/=~+-]`, no `..`) matching `/data/app/*/com.asoft.ios*/base.apk`, or the apk is not a regular non-link file, or `app_process` is not found. Each line ends saying the display stays dark until iOS draws; the function returns success in every case. Otherwise: remove `control/bootscreen.stop`, run in the background, stdin `/dev/null`, output appended to `control/bootscreen.log`: `CLASSPATH=<apk> <busybox> setsid <app_process> /system/bin com.asoft.ios.RootedBootScreen <apk> <stage> 1800`; write the job's pid to `control/bootscreen.pid`; print that it started. Started in step 3, before the stop lock, so it is up when Android's windows go. Its layer is over the display helper's (R-6.28), so the guest's black console frame is not seen. It leaves by itself 1.5 s after the engine's ready sign `session/ready` (written at the first frame iOS's compositor shows of its own), 20 s after a `returning`/`returned`/`failed` state, at `control/bootscreen.stop`, or after 1800 s. The return ends it (R-7.14).

R-6.25 Start of the stop loop, the feeder, the USB watcher: `<busybox> setsid /system/bin/sh <script> --stop-loop` (and `--feed`, `--usb-watch`), background; the first two with all output to `/dev/null`, the USB watcher's appended to `control/usb.log`.

R-6.26 Pid files of helpers are written by the helpers (R-1.6.7); the session never writes them for shell helpers.

R-6.27 The USB watcher `--usb-watch` (only started when `base/usb` says `adb=1`). All lines `<time> usb: <text>` to `control/usb.log`. First act: write the own pid to `control/usb-watch.pid`. Reads `base/usb`; `adb` not `1` or no file: log it and exit 0. Keeps: `CFG` = recorded `config` if it contains `adb`, else recorded `persist` if it contains `adb`, else `adb`; `CTRL` = recorded `controller`; `BOUND` = recorded `udc` (`none` is empty); repairs on only when recorded `repair` is `1`. With repairs off every repair is only logged (the text says repairs are off and where the marker is) and nothing is written. Log first `watching every 3 s: ...`. Loop, ending (exit 0) when `control/usb-watch.off` exists: per iteration `n`: (1) state `returning`, `returned` or `failed`: log and exit 0. (2) Log the gadget line (R-6.12) when it changed. (3) A cable edge (`power_supply/usb/online` becomes `1`) sets `plug = n`, `tries = 0`. (4) At most once per 7 iterations (21 s) since the last repair, the first matching branch only, and each sets the repair mark: (a) `init.svc.adbd` is not `running`: `setprop ctl.start adbd`; (b) `adb` is not in the current `sys.usb.config`: `setprop sys.usb.config <CFG>`; (c) `CTRL` is known, `BOUND` was not empty and the UDC file is now empty: write `CTRL` into it; (d) cable in, `CTRL` known, fewer than 2 tries since this plug-in, at least 5 iterations (15 s) since the plug-in, and `/sys/class/udc/<CTRL>/state` is exactly `not attached`, `attached` or `powered`: `tries` + 1, `setprop sys.usb.config none`, `sleep 1`, `setprop sys.usb.config <CFG>`, `sleep 2`, and write `CTRL` into the UDC file when `BOUND` was not empty and it is empty. (5) `sleep 3`, `n` + 1. The way back does not depend on it.

R-6.28 The display helper. Path `<set>/runtime/bin/oneios-display`; started only if it is a regular non-link file, executable and root's. Command: `<busybox> setsid <helper> --session <stage>/session --takeover --wait 60 [--logical WxH]`, background, in init's mount namespace (not the engine's), stdin `/dev/null`, output appended to `control/display.log`. Write the job's pid to `control/display.pid`. Only when `/proc/<pid>/cmdline` of that pid contains `oneios-display` (R-1.6.7, R-1.6.8: the pid is a hint, and a helper that died at once may have left it to another process; looked at up to 10 times, 0.1 s apart, because until its `exec` a new job still shows the shell's own command line): set its `oom_score_adj` to 0 and add it to `/sys/fs/cgroup/asoft_session/cgroup.procs` (so the cgroup kill ends it with the guest); otherwise print that the helper is not there. Print its pid and log. Missing or unsuitable: print that the runtime has none, so the guest's screen is not shown; the session goes on. It waits up to 60 s for `session/display.sock`, draws, and leaves when the socket closes. Ending it (watcher and return): for each pid in `control/display.pid` whose `/proc/<pid>/cmdline` contains `OneiOSDisplay` or `oneios-display`: `kill -9`; never wait for it. `--logical` is the port's `panel.width`x`panel.height` when both are 3 or 4 digits: the size the helper takes when it cannot read surfaceflinger's modes (A#908).

R-6.29 Hard order of what the session starts: watcher, key readers, poll, wakelock (step 2); boot screen, stop lock, `stopped`, stop commands, clocks, stop loop, USB watcher, feeder (step 3); inner shell and engine, record, `running`, display helper (step 4).

R-6.30 Process identification. The return and the watcher recognise a process only by command-line substrings: `asoft_session.sh --watch`, `asoft_session.sh --keys` (this also matches `--keys-poll`), `asoft_session.sh --usb-watch`, `asoft_session.sh --inner`, `asoft_session.sh --stop-loop`, `asoft_session.sh --feed`, `asoft_return.sh` (the return lock's holder), `oneios-display` or `OneiOSDisplay`, `RootedBootScreen`. So these names are fixed. The shell path and the script path come first on the command line, so each substring is `asoft_session.sh <mode>` with one space.

### The guest's start (the inner shell)

R-6.31 `asoft_session.sh --inner <xnuhost> <render>` runs inside the namespace `unshare -m` made, still root and in init's cgroup and SELinux context. Its trace: every step records its name; an EXIT trap prints `asoft inner: exit status <n>, last step <step>` to the log (so whatever way it dies before the engine, the last line says why). Its failures print `asoft inner: <message>` and exit 70; a failed `exec` prints and exits 71. Order:
1. Write the own pid to `control/inner.pid` (real path). Print the pid and `readlink /proc/self/ns/mnt`.
2. `bin/busybox` must be an executable file; the namespace link must differ from `/proc/1/ns/mnt`, else die (still in init's mount namespace: nothing may be mounted).
3. `mount --make-rprivate /` through `bin/busybox` (mounts here do not propagate back).
4. Mount a tmpfs on `<stage>/view` (`mount -t tmpfs -o mode=0755,size=1m,nosuid,nodev tmpfs <stage>/view`). Make `runtime`, `image`, `data`, `session` in it.
5. Bind (`mount --bind`): `<set>/runtime` to `view/runtime`; `<set>/image` to `view/image`; `<set>/data` to `view/data`; `<stage>/session` to `view/session`.
6. Make the runtime and image binds read only: `mount -o remount,bind,ro <view>/runtime <view>/runtime` and the same for `image`; both paths named every time (R-1.6.3). Failure: die (could not make it read only).
7. Prove `view/data` and `view/session` writable: create and remove a file in each; failure: die.
7a. Verify the set again, now through the view. The binds pin the folders: from here on no rename or exchange in `/data/local/tmp` (which the shell user can write) changes what the engine will see, so what is checked here is what runs. Through `<stage>/view/runtime` and `<stage>/view/image`: every check of R-5.6 and R-5.7 (the engine file; ownership of every folder and file; every line of `runtime.sha256` recomputed; no unlisted file) and the ownership and `image.ids` checks of R-5.8 (not the image hashes). `<stage>/view/data`, seen through the view, must be a real directory that is root's. A verification counts as passed only on its explicit pass answer: an empty or any other answer is a difference. The two lists are read from the set as in the preflight and must be root's. Any difference: die (the set changed between the preflight and the mounts; the engine is not started). In test mode the layer makes the view readable from the first bind on: each traced `--bind <source> <stage>/view/<name>` links `$T/.asoft/view/<name>` to the source, and the layer's `view_path <name>` gives the path to read (`<stage>/view/<name>` on a phone).
8. Open `control/state` for reading on descriptor 3 (R-6.31.1). Read it now (R-1.6.14: an empty text is read once more after 0.1 s): it must be `starting` or `running`, else die (the session was given up on; the engine is not started).
9. Put the view over `/data` so that `/data` shows exactly `runtime`, `image`, `data`, `session`: first `mount --move <stage>/view /data`; only if that fails, `mount --rbind <stage>/view /data` (print which one was used). This is the last mount and the last use of the busybox: after it nothing of Android's `/data` is reachable (not our stage, not `control/`, not `bin/busybox`, not the root manager's busybox), so every later step uses only the shell's builtins and the system's own tools (`/system/bin`).
10. Check: `ls -A /data` is exactly those four names; `/data/local`, `/data/adb`, `/data/system`, `/data/misc`, `/data/user`, `/data/control` do not exist; `/data/runtime/<xnuhost>` is executable; creating a file in `/data/runtime` and in `/data/image` fails (the read-only state survived the cover; use `true > <file>` with its error discarded, never `:`), and a file made by mistake is removed before dying. Else die. `cd /data`.
11. Session cgroup (when `/sys/fs/cgroup/cgroup.controllers` exists): `mkdir -p /sys/fs/cgroup/asoft_session`, write the own pid to its `cgroup.procs`, print it. Not fatal if it fails (print that the return will then end the session through its mount namespace). This is done before the pid file is written, so "pid present" implies "in the cgroup".
12. Write the own pid to `/data/session/xnuhost.pid`.
13. `oom_score_adj` 500 (the session itself is exempt, -1000, and the engine would inherit that: under memory pressure the kernel would kill Android's daemons or panic first; the guest goes first, and its end is a return).
14. Environment: the engine's environment is exactly `ONEIOS_SESSION_ABI=1`, `ONEIOS_MODE=takeover`, `ONEIOS_RUNTIME=/data/runtime`, `ONEIOS_IMAGE=/data/image`, `ONEIOS_DATA=/data/data`, `ONEIOS_SESSION=/data/session`, `TMPDIR=/data/session/tmp`, and `PATH=/system/bin:/system/xbin`. Nothing else (no other `ONEIOS_*`, no `ASOFT_*`, no busybox path). Use `exec env -i NAME=value ... <command>` so the pid stays.
15. First, always, `--set ram-host-floor=<floor>` and a line that says so, the floor being the system's: `4960M` for iOS 27 (and when `bin/guest.set` does not say), `6500M` for macOS: what the engine's `ram=auto` leaves Android (the guest gets the least of 90 % of MemTotal and MemTotal less this floor, in 256 MiB steps; a bare number would be bytes). The engine's own floor, 1.5 GiB, gave iOS 9.25 GiB of the Galaxy S25 Ultra's 10.9; iOS fills what it is given, the guest's GPU memory outside it grew to 1.7 GB, Android was left 0.4-0.65 GB and the engine was gone 17 s after a call started (2026-12-08). 3.5 GiB was still tight: the guest held 7393 of its 7424 MiB, about 1.7 GB of it in zram, and Android had 626-690 MiB available. With 4960 MiB the guest gets 6 GiB there (MemTotal 11112 MiB); with App Store use Android had 970-1090 MiB available, swap was about 0.6 GB instead of 2.6 and nothing was killed (2026-12-08). With a MemTotal from 6912 MiB to 8031 MiB (an "8 GB" phone) the floor for iOS 27 is MemTotal less 3072 MiB instead, so the guest gets the 3 GiB it gets there without root and Android keeps 3840 MiB or more: with 4960M a Galaxy S22 gave it 2048 MiB, 13-68 MiB of it free, up to 921 MiB in its compressor (#1222, 2027-01-01; the new floor has not been run on such a phone yet). Under 5984 MiB the guest would be less than 1 GiB and the engine does not start. macOS touches all of its RAM within about 30 s of the desktop and its host page tables grow with it: at 4960M the S25 Ultra gave it 6144 MiB, the RAM lock kept all of it in the host's RAM, the page tables grew to about 0.9 GB and the kernel's OOM killer ended the engine about 2 minutes after the desktop, twice; at 6500M it got 4608 MiB, MemAvailable stayed 2.3-3.0 GB, the page tables about 270 MB, and it ran until it was shut down (2026-12-14). An "8 GB" phone gives macOS 768-1024 MiB (refused under 1 GiB: R-5.17a). The floor of the image set's own `xnuhost.conf` is never used: this `--set` comes first. A development build only (the staged app, `bin/app.path`, is `com.asoft.ios.dev`) takes another floor from the stage's `ram-floor.dev`, read right after `app_load` while the stage is still in reach: a regular file of root's that only root can write, whose first line is `<digits>M` without a leading 0, from `1536M` to `8192M`; the line says which floor it is and the default. Any other file (a link, writable by others, another text, a release build) is not used and a line says why; no file says nothing. Then the start's word (R-4.7), checked again (a usage error otherwise). `fast` (alone or with more after it): run `/data/runtime/<xnuhost> --help` (stderr merged); if it contains the text `--render full|fast`, add `--set render=fast` and print that; if not, print that the runtime has no render setting and full size is used. `full` adds nothing and asks nothing. Then `,hz60`: add `--set hz=60` and print that; `,fps`: add `--set display-fps=1` and print that; `,cell`: add `--set baseband=auto` and print that (the engine's own default is `baseband=off`: without the word iOS has no mobile network and shows no signal; seen on the S25 Ultra 2026-11-27, where every session since the stage stopped taking an `xnuhost.conf` said "baseband off"). They come in that order, after `--session` and the memory floor.
16. Last look at the state through descriptor 3 (read `/proc/self/fd/3`; the file is rewritten in place so the descriptor sees it): it must be `starting` or `running` (the outer writes `running` as soon as it has recorded the engine's pid and namespace, which can be before this look: from then on a return ends the engine by its namespace); any other word, or a text still empty after one more read 0.1 s later, and the guest is not started (die). Close descriptor 3. Print `<time> starting /data/runtime/<xnuhost> (pid <pid>)`.
17. `exec` the engine with exactly:
`/data/runtime/<xnuhost> --session-abi 1 --mode takeover --runtime /data/runtime --image /data/image --data /data/data --session /data/session` followed by the optional `--set` words of step 15 in their order; working directory `/data`, stdin `/dev/null`, stdout and stderr as the outer set them (appended to `session/xnuhost.log`).

R-6.31a (steps above are cited as R-6.31.<n>) A guard against a late switch: steps 8 and 16 make a session that was given up on by its outer (state neither `starting` nor `running`) start nothing. A return that finishes before the outer has recorded the engine could not kill it by namespace; the two reads keep that window to a few instructions.

R-6.32 What the engine is expected to do (its contract, restated): stay in its mount namespace with every process it starts; write only under `/data/data` and `/data/session`; create `/data/session/ready` when the guest's first frame is on screen; create `/data/session/return.request` to ask for a return; exit means return (exit code 0 = the guest shut down, anything else is a failure to log); restart the guest in place (same pid, cgroup, namespace; `ready` stays) up to 8 times in a row without ready, then end with exit code 3; never grab the volume-key devices (the poll reader works if it does anyway); its stop: SIGTERM, 20 s to flush and end tasks.

R-6.33 State words, who writes them and when.

| Word | Written by | When |
|---|---|---|
| (none) | | before step 1 |
| `starting` | session | step 1 (R-6.3.5) |
| `failed` | session | arming the way back failed (6.4.7), or the engine did not start (6.7.4) |
| `running` | session | step 4, only from `starting` and with no `returning.lock` (R-6.7.7) |
| `returning` | return | right after it took its lock (R-7.8); also the session's repair in R-6.7.7 |
| `returned` | return | the very last write of both success paths (R-7.41) |
A failsafe return writes no state: it stays `returning` and the phone restarts.

## 7. The return

R-7.1 `asoft_return.sh [who]` ends the guest, proves no trace of the session remains and that Android's boot-time daemons are intact, restarts the display and audio stack, starts Android's zygote again, waits until system_server is up and the user is unlocked, and records the result. Any failed check restarts the phone ("failsafe"): a restart is always a correct way back, because nothing of the session survives it and nothing of Android's was written. A separate guard process restarts the phone when the return hangs. It runs as root in init's mount namespace, detached or not.

R-7.2 Callers and their words (`who`; only logged, except as R-7.6 says; a word outside `[A-Za-z0-9._-]{1,40}` becomes `manual`):

| Word | Caller |
|---|---|
| `app` | the root script's `return` verb |
| `watcher` | the watcher, as a child, after it ended the display helper; a non-zero exit makes the watcher restart the phone itself |
| `keys-direct` | a key reader that found the watcher silent 5 s after a request |
| `switch-not-armed` | the session, step 2 fault (Android's framework not yet stopped) |
| `switch-failed` | the session, step 4 failure (the framework is down) |
| `reboot` | straight restart (R-7.5); no session needed |
| `manual` (default) | a person over adb |
| `--guard <token>` | the return's own guard (R-7.35) |

R-7.3 Hygiene, before anything: with `ASOFT_TEST_ROOT` as uid 0: if `/system/build.prop` exists (a real phone) the variable is ignored and the return goes on as on a phone (a return never refuses on a phone); otherwise print that it is for tests and exit 3. Without the variable and not uid 0: print not root, exit 2. Ignore `SIGHUP` and `SIGPIPE` (not `SIGTERM`/`SIGINT`). Write the own pid to `/sys/fs/cgroup/cgroup.procs` and `-1000` to `/proc/<pid>/oom_score_adj`. The guard process does the same. Find the busybox and resetprop; a missing one is tolerated (R-7.22 logs it). With no `awk` at all (no command and no busybox) the return cannot check anything: once R-7.6 has said to go on, that is failsafe F-25, before any other step. The same failsafe when a tool the proofs' searches rest on does not work: `grep -l -F / /proc/self/mountinfo` must name that file and `ls -l /proc/self/ns/mnt` must print the link.

R-7.4 Output. Lines are `say <text>`: prefix of R-1.8, to standard output, and also appended to `return.log` unless standard output already is `return.log` (compared with `-ef`; the watcher, the root script and the key readers redirect to it). The start line is `=== return to Android, asked by <who>; state '<state>'; boot <boot id> ===`. Each step has a banner `=== [n/5] <title> ===`; entering a step writes its title to `control/return.step` and `<limit> <title>` to `control/return.watch`. Limits in seconds: step 1 `90`, step 2 `45`, step 3 `120`, step 4 `45`, step 5 `290`. The whole return is also bounded by the guard (R-7.35).

R-7.5 `reboot` mode (`asoft_return.sh reboot`): print that a restart was asked, write `reboot <epoch> asked` to `return.outcome`, run the reboot procedure (R-7.39) with word `asoft-return`. No lock, no state, no guard.

R-7.6 Decide by `control/state` (after the re-read of R-1.6.14):
- first, whatever the state says: when `control/boot` is missing or is not this boot's id, the files in `control/` are another boot's (or half made). Nothing of that session can be alive, and nothing recorded there (a pid, a namespace number) may be used as a target. Handle it exactly as the empty state below.
- `returned`: if `control/stopped` exists and Android's framework is down (`init.svc.zygote` is not `running` and no `system_server`), print that the state says returned but the framework is down since the stop and that it returns again, and go on. Otherwise print that there is no open session and exit 0 (no restart, no change).
- empty or unreadable: for `who` `watcher` or `keys-direct` (they exist only in a session, so a vanished control folder is a lost session) with the framework down: failsafe F-1. For any `who`: print that there is no open session and exit 0.
- any other word (`starting`, `running`, `returning`, `failed`, anything): go on.

R-7.7 The return lock: `mkdir control/returning.lock`. If it exists: when `control` is not a directory, print that there is no session folder and exit 0; read `returning.lock/pid`; if it is not empty and that process is a return (`/proc/<pid>/cmdline` contains `asoft_return.sh`, read as in R-1.6.5): print that another return is running and leave it to it, exit 0. An empty pid file (a return that just made the lock): `sleep 2`, read again, test again. Otherwise print that the return that took the lock has died and go on in its place (reuse the directory).

R-7.8 Write the own pid to `returning.lock/pid`; write `returning` to `control/state`.

R-7.8a The record of why, right after R-7.8: when `return.cause` does not exist in any form, write it (R-7.40a); when it exists, leave it (the first return of a session says why; one that goes on in a dead return's place does not). The cause, by `who`: `app` gives `app`; `keys-direct` gives `keys`; `switch-not-armed` and `switch-failed` give `failed` with the word as detail; `watcher` gives what `control/watch.why` says (R-6.15.4): `request` is `asked`, `engine` is `engine` (unless the engine's own log shows the guest's requested halt: then `guest` with the detail `shutdown` or `restart`, below), `nostart` is `nostart`, `noready <n>` is `noready` with detail `<n>`, `failed <text>` is `failed` with that detail, and anything else (the file missing too) is `failed`; any other `who` gives `manual`. Then the request decides when there is one: `session/return.request` as a regular file that is no link, its first 200 bytes read under `timeout 2`, bytes outside printable ASCII turned into spaces: text starting with `keys:` makes the cause `keys`, text starting with `the guest asked` makes it `guest` (both without detail), and any other text makes `asked` or `manual` into `asked` with the text as detail. The guest's own halt: for `engine` the return reads the last 64 KiB of `session/xnuhost.log` (a regular file that is no link, under `timeout 5`, bytes outside printable ASCII turned into spaces, no shell arithmetic on sizes) and looks for launchd's `Will be calling reboot(2) with flags: 0x<hex>` and, after the last such line, the kernel's `IOServicePH::systemHalt`; when both are there the cause is `guest` with the detail `shutdown` when the last hex digit of the flags is 8 to f (RB_HALT, 0x8, set: macOS's Shut Down) and `restart` otherwise (flags 0x0), whatever the engine's exit code was (exit 4 after a kernel panic that follows the halt, exit 0 once the kernel does not panic). A `systemHalt` before the last `reboot(2)` line, no `systemHalt`, or no such log leaves `engine`. When the cause is still `engine`, the return reads the kernel log (`dmesg` under `timeout 2`, its last 4000 lines) for `Killed process <pid>` followed by a non-digit or the line's end, where `<pid>` is the engine's pid in `control/xnuhost.pid` (a number; else nothing is read), as in `Out of memory: Killed process 21253 (xnuhost) total-vm:...`: on a match the detail is `oom` (`engine <epoch> booted oom`), else there is none. `booted` when `session/ready` is a regular file that is no link, else `notbooted` (the engine makes `ready` at iOS's first own picture). Nothing here is a reason to stop: a write that fails is ignored.

R-7.9 The stop lock: `mkdir control/stop.lock` repeated until it succeeds; if `stop.lock/return` exists, stop trying (an earlier return's: the session can stop nothing any more); after 75 rounds of 0.2 s print that the session's lock is still held after 15 s and take it over. Then write the own pid to `stop.lock/return`. That file keeps the session's `rmdir` from working and makes the session give up. The return never releases this lock. A `mkdir` that fails although the lock is not held (the folder cannot be written), or a pid file here or in `returning.lock` that cannot be written: failsafe F-26.

R-7.10 Take the wakelock `asoft_return` (write it to `/sys/power/wake_lock`). Arm the guard: token `<own pid>.<epoch>` into `control/return.guard`; start `<busybox> setsid <shell> <stage>/bin/asoft_return.sh --guard <token>` in the background, stdin, stdout and stderr on `/dev/null` (without a busybox: the same without `setsid`); it is the staged file, not `$0`. The arming is verified before step 1: `control/return.guard` read back holds the token, and within 2 s (20 looks, 0.1 s apart) `control/guard.pid` names a live process whose command line has `asoft_return.sh` and `--guard`; otherwise failsafe F-27. Every later write of `return.step` or `return.watch` that fails is failsafe F-26 (a guard that cannot see the steps cannot time them). `finished` (run only on the two success paths R-7.18 and R-7.30): remove `return.guard`, `return.step`, `return.watch`, `guard.pid`; `rm -rf returning.lock`; write `asoft_session` and `asoft_return` to `/sys/power/wake_unlock`.

### Step 1: end the session (limit 90 s)

R-7.11 Helpers, in this order:
1. Truncate `control/keys/session` (each reader ends on its next event or round); end the key readers: for each pid in `control/keys/pids` whose command line contains `asoft_session.sh --keys`: `kill -9 -- -<pid>` (the group) and `kill -9 <pid>`. A reader whose process group is the return's own (field 5 of `/proc/<own pid>/stat`: a return that was started without `setsid`) is ended by its pid only, never by its group.
2. Create `control/usb-watch.off`; end the USB watcher (`--usb-watch`, from `usb-watch.pid`).
3. The watcher: end it (`--watch`, from `watcher.pid`) unless its pid is the return's own pid or its parent.
4. End the inner shell (`--inner`, from `inner.pid`): it may still be setting up the namespace.
Ending a helper: `kill -9` for each pid of the file whose command line contains the words; no wait.

R-7.12 Read `XP` (`control/xnuhost.pid`), `XNS` (`control/mntns`), `INIT_NS` (`readlink /proc/1/ns/mnt`). `INIT_NS` unreadable: failsafe F-2. `XNS` equal to `INIT_NS` becomes empty (never kill by init's own namespace; a session that got no namespace recorded has none). `CG` is the session cgroup path, emptied when it is not a directory.

R-7.13 The engine's end. If `XNS` and `XP` are set and `/proc/<XP>/ns/mnt` equals `XNS`: log what the engine holds (its descriptors to `/dev/dri/*`, `/dev/kgsl*`, `/dev/dma_heap/*`, `/dev/udmabuf*`, `/dev/input/*` counted per node, or that it holds none; for the log only: whatever the process holds, the kernel releases when it exits, in any way); `SIGTERM` to `XP` (it gets 20 s to finish its work and write `/data/data` out); wait up to 20 s by the clock, polling every 0.2 s, while the namespace link still equals `XNS`. Then `left` = the session sets (R-7.19); when not empty: print the pids and run up to 5 passes of {write `1` to `<CG>/cgroup.kill` when `CG` is set and the file exists; `kill -9` each pid of `left`; `sleep 1`; recompute `left`}.

R-7.14 End the display helper and the boot screen. Display helper: for each pid of `control/display.pid` whose command line contains `OneiOSDisplay` or `oneios-display`: `SIGTERM`, wait up to 5 rounds of 0.2 s for `/proc/<pid>` to go, then `kill -9`; afterwards print the last 2 lines of `control/display.log` joined by `|`, cut at 300. Nothing else waits for it (a dead client's layers are surfaceflinger's to drop; the composer restart takes the panel back). Boot screen: create `control/bootscreen.stop`; `kill -9` each pid of `control/bootscreen.pid` whose command line contains `RootedBootScreen`. Always succeeds.

R-7.14a The return's screen. Started first thing in step 1, right after the step line, so the panel shows "Returning to Android" from the moment the way back begins. Not started, with one printed line `no screen during the return: <why>` and success in every case, when: `ASOFT_BOOTSCREEN=0`; Android's framework is not down (`fw_down`: then nothing may cover Android); `BOOTCLASSPATH` is not set (an `app_process` program starts nothing without Android's runtime variables, R-4.8); there is no busybox; or `bin/boot.path` fails a check of R-6.24 (missing or not root's, not a plain path, `..`, not this app's apk, the apk not a regular non-link file, no `app_process`). Otherwise: remove `control/backscreen.stop`; run in the background, stdin `/dev/null`, output appended to `control/backscreen.log`: `CLASSPATH=<apk> <busybox> setsid <app_process> /system/bin com.asoft.ios.RootedBootScreen <apk> <stage> 300 back`; write the job's pid to `control/backscreen.pid`; print that it started. Its layer is the boot screen's (`Integer.MAX_VALUE`, over the display helper). It ends (when `control/backscreen.pid` exists: create `control/backscreen.stop`; `kill -9` each pid of that file whose command line contains `RootedBootScreen`; always succeeds) right before the display composer is restarted (R-7.23: surfaceflinger would drop its layer anyway; the boot animation follows), and in step 1 of the reboot procedure (R-7.39).

R-7.15 Wi-Fi: when `session/wifi.state` is a regular file that is not a link (the engine was killed before its own stop) and `<set>/runtime/bin/wifictl` is an executable root's file: run `timeout 10 <set>/runtime/bin/wifictl restore <stage>/session/wifi.state`. Logged only; never a failsafe. Without it nothing breaks (a clean stop of the engine does it itself).

R-7.16 Backlight: for each line `<path> <number>` of `control/base/backlight` with `<path>` matching `/sys/class/backlight/*/brightness` and a purely numeric value: write the number to the path; print `back to <n>` or that it could not be written (logged only). Never a failsafe. (The engine's brightness bridge cannot restore it when killed.)

R-7.17 Clocks, only when `control/clocks.set` exists: take `control/base/clocks` in reverse order (the `cpufreq_limit` lines, first in the file, come last); for each line whose node matches the allow list of R-6.14, contains no `..`, and whose Android value is digits with an optional leading `-`: read the current value, write Android's value, print `<node> <was> -> <old> (Android's)` or that it could not be written (logged only). One node is not put back: the port's `cpufreq_max_limit` (under `clocks.cpu_limit_dir`), when the line's third field (the value the session wrote, R-6.14) is an integer, gets that value again and the line `<node> <was> -> <lifted> (left free: Android had <old> and sets its own limit again)`: the value Android had at the switch is a limit of its own limiter for that moment's heat, and written back it stays on a cool phone (Galaxy S25 Ultra, 2026-12-01 and 2026-12-06); Android's limiter writes the node again when it needs a limit. Without an integer third field the node is put back like the others. Then remove `clocks.set`. When `clocks.set` exists but `control/base/clocks` is missing or empty, one line says that the limits could not be put back (logged only; `clocks.set` is removed all the same); a missing `base/backlight` gets one line in the same way where the backlight is put back. This is before zygote and on every path that stopped Android, a killed engine's too: nothing of Android writes these nodes again.

R-7.18 If `control/stopped` does not exist and the framework is not down (the session ended before it stopped zygote): create `stop-loop.off` and `feeder.off`; end the stop loop and the feeder (`kill -9` by pid file and words); `rmdir` the session cgroup when `CG` is set; write `inplace <epoch> Android was never stopped` to `return.outcome`; run `finished`; print that the session ended before the framework was stopped and nothing needs restoring; write `returned` to `control/state`; exit 0. No gate, display, audio, USB or boot counter work runs in this case.

### Step 2: Proof 1, no trace of the session remains (limit 45 s)

R-7.19 The session sets. `in_session`: with `XNS` set, the pids of one `ls -l /proc/[0-9]*/ns/mnt` whose link target equals `XNS`. `in_cgroup`: pids in `<CG>/cgroup.procs` that still have `/proc/<pid>` (a task that made a namespace of its own stays in the cgroup). `stage_holders`: pids outside init's namespace whose `mountinfo` shows the stage or the set: a `grep -l -F` for `/adb/asoft-ios` and `/local/tmp/oneios` over all `/proc/[0-9]*/mountinfo`, then per file a field test (field 5 equals or is under `/data/adb/asoft-ios` or `/data/local/tmp/oneios`, or field 4 equals or is under `/adb/asoft-ios` or `/local/tmp/oneios`); a pid counts when its `ns/mnt` differs from `INIT_NS`. `leftovers` is the union of the three, sorted unique, without pid 1 and the return's own pid; empty means nothing is left.

R-7.20 Proof 1, in order:
1. `left` = `leftovers`. When not empty: print each pid with its `comm`, state (third field of `/proc/<pid>/stat`, `?` if unreadable) and `wchan`, and that it waits up to 30 s; then for up to 30 s by the clock repeat {cgroup kill, `kill -9` each, `sleep 1`, recompute}; print the seconds when cleared. (A process in uninterruptible sleep after SIGKILL, such as the exit of a large GPU mapping with the host short of memory, can take seconds: a single look once restarted the phone needlessly, 2026-11-12 23:15.)
2. Still not empty: F-3.
3. `rmdir <CG>` when `CG` is set; a failure is logged only.
4. Any of `control/base/boot_id`, `selinux`, `props`, `pids`, `mounts` missing or empty: F-4 (the checks below would pass without them); `boot_id` differs from this boot's id: F-5.
5. The stage must be in no process's mount table: `grep -H -F` over all `/proc/[0-9]*/mountinfo` for the four patterns of R-7.19 (field tests as there); the first 3 hits non-empty: F-6. Nothing is ever unmounted by the return: the session's mounts are private to the engine's namespace and go with its last task; a namespace that kept the stage mounted would show Android's `/data` in its place.
6. Mounts added on Android's partitions: field 5 of `/proc/1/mountinfo`, sorted, `comm -13` against `base/mounts`; keep those matching `^/(data|system|vendor|product|system_ext|odm|apex)(/|$)`; non-empty (first 3): F-7.
7. Daemons (`base/pids`): the current pids from `pidof` (spaces to commas) of `vold`, `keystore2`, `servicemanager` must equal the baseline; any difference, including not running: F-8. `surfaceflinger` is exempt: a different pid is logged only (the return restarts it).
8. Services `vold keystore2 servicemanager hwservicemanager logd lmkd installd`: skipped when `init.svc.<name>` in `base/props` was not `running`; else the current value must be `running`: F-9.
9. `getenforce` equals `base/selinux`: else F-10.
10. Persist properties: print the names (never values; at most 20) of `persist.*` whose current value differs from `base/props` or that are absent there. Nothing is written back; never a failure.
11. Print one line: not one session process, no mount of the stage, vold, keystore2 and servicemanager with their pids of the switch, the SELinux mode, the changed persist properties or none.

### Step 3: Proof 2, display and services (limit 120 s)

R-7.21 The stop loop ends late on purpose (its last `ctl.stop` can land after a start, and it also stops the boot animation): create `stop-loop.off`. Up to 15 rounds of 0.2 s: alive is any pid of `stop-loop.pid` whose command line contains `asoft_session.sh --stop-loop`; leave when none is alive; from round 10 also `kill -9` it by pid file each round. Still alive at the end: F-11. Then `init.svc.zygote` is `running` or a `system_server` exists: F-12.

R-7.22 Boot counters, with resetprop only (`-n`: in memory, no property triggers): for `crashrecovery.rescue_boot_start`, `crashrecovery.boot_mitigation_count`, `crashrecovery.boot_mitigation_start`, `crashrecovery.attempting_reboot`, `crashrecovery.attempting_factory_reset`: if `base/props` had the property, `resetprop -n <name> <baseline value>`, else `resetprop --delete <name>`; then `resetprop -n sys.rescue_boot_count 0` and `resetprop -n crashrecovery.rescue_boot_count 0`. No resetprop: print that Android's boot counters are left unchanged (never a failsafe). Reason: Android takes several system_server starts within 10 minutes for a boot loop; a session with its return looked like one and once rolled back a Play system update. No `persist.*` property is written.

R-7.23 Display composer. First the return's screen ends (R-7.14a). Service name: the first of `vendor.qti.hardware.display.composer`, `vendor.hwcomposer-3` whose `init.svc.<name>` is not empty; else the first `init.svc.<x>` in the `getprop` dump that is `running` and whose name matches `hwcomposer`, `display.composer` or `graphics.composer`; none: F-13. Remember `C_OLD` = `init.svc_debug_pid.<composer>` and `SF_OLD` = `pidof surfaceflinger`. `setprop ctl.restart <composer>`; when `C_OLD` is empty `sleep 1`. Up to 20 rounds of 0.5 s until `init.svc.<composer>` is `running` and (`C_OLD` empty or the debug pid differs from `C_OLD`): not reached: F-14. Interface: when any file under `/vendor/etc/vintf/` (recursive) contains `android.hardware.graphics.composer3`, `wait_service android.hardware.graphics.composer3.IComposer/default 10`, else F-15; otherwise up to 20 rounds of 0.5 s until `timeout 3 lshal list -i` shows `android.hardware.graphics.composer@<version>::IComposer/default`, else F-15. `wait_service <service> <seconds>`: at least one `timeout 3 service check <service>`; success when the output contains `: found`; failure when the clock says `<seconds>` have passed (by the clock, not by counting rounds, since each unanswered service check costs 3 s); `sleep 0.5` between.

R-7.24 surfaceflinger (a client of the old composer; it ends with it and init starts it again): up to 10 rounds of 0.5 s for a pid that is not empty and differs from `SF_OLD`; none running: `setprop ctl.start surfaceflinger`; still the old pid after those 5 s: `setprop ctl.restart surfaceflinger`. Then up to 30 rounds of 0.5 s for a new pid, else F-16; then `wait_service SurfaceFlinger 10`, else F-16. Then `setprop service.bootanim.exit 0` and `setprop ctl.start bootanim` (the boot animation covers Android's start). Print the composer, the pids (old and new) and that the boot animation started. None of the display state from before is trusted: the composer may have had another DRM master, a guest fault may have reset surfaceflinger's GPU context, and the display helper's layers may be left.

R-7.25 Audio and zygote's `onrestart` list (a start after a stop skips them; AudioService waits forever for the policy service): `setprop ctl.stop audioserver` and at once `setprop ctl.start audioserver`; `wait_service media.audio_policy 20`, else F-17; `setprop ctl.restart cameraserver`; `setprop ctl.start media`, `setprop ctl.start mediaextractor`, `setprop ctl.start mediametrics` (one each); `setprop ctl.restart wificond`; `setprop ctl.restart perfmond` and `setprop ctl.restart media.tuner` each only when its `init.svc.<name>` in `base/props` was `running`. Print that they were restarted.

R-7.25a The phone's zygote restart triggers. When zygote restarts, init runs the actions of every `on property:init.svc.zygote=restarting` of the phone's init files; the session's stop and the return's start never set that state, so none of them run. On the Galaxy S25 Ultra one restarts Samsung's HyPer HAL (`vendor.samsung.hardware.hyper-default`), which keeps the clock requests of every sdhms with no timeout: the requests of sdhms processes ended by earlier sessions (`CPUMaxFreq 2841600` among them) held `cpufreq_max_limit` after returns, and `setprop ctl.restart vendor.samsung.hardware.hyper-default` freed it (2026-12-09). Right after R-7.25, before zygote starts: the `*.rc` files directly in `/system/etc/init`, `/system/etc/init/hw`, `/system_ext/etc/init`, `/product/etc/init`, `/odm/etc/init`, `/vendor/etc/init` and `/vendor/etc/init/hw` that contain the text `init.svc.zygote=restarting` (`grep -l -F`) are read (CR at line ends dropped, runs of blanks made one, `#` lines skipped). A block runs from a line `on property:init.svc.zygote=restarting` to the next `on`, `service` or `import` line; an `on` line with more conditions (`&& …`) is left out whole. Each command, in file order, at most 16 done: `restart <name>` and `start <name>` become `setprop ctl.restart|ctl.start <name>` when `init.svc.<name>` in `base/props` was `running`; `stop <name>` becomes `setprop ctl.stop <name>`; `write <path> <word>` writes the word (no newline) when the path is under `/dev/` or `/sys/`, has only `A-Z a-z 0-9 . _ / -` and no `..`, is a regular file that is not a link, and the word is 1 to 32 of `A-Z a-z 0-9 . _ -`. Left out, each with a line that says why: a name of the wrong shape (R-15) or more than one, `zygote*`, the services the return handles itself or leaves alone (`surfaceflinger bootanim audioserver cameraserver media mediaextractor mediametrics wificond media.tuner netd vold servicemanager hwservicemanager vndservicemanager ueventd logd lmkd adbd`, the port's `back.restart_services`, `back.zygote_extra` and `back.composer`, and the composer R-7.23 found), the same verb and name done already, any other command (`exec`, `chmod`, …). A line names each action done; the last line counts done, left out and the files. No such file: one line, nothing done. Never a reason to stop.

R-7.26 `leftovers` again: not empty: F-18. Then `wait_service <name> 5` for each of `vold`, `SurfaceFlinger`, `media.audio_policy`, `media.audio_flinger`, `installd`: a miss is F-19. Print the Proof 2 summary line with the SELinux mode.

### Step 4: Android in place (limit 45 s)

R-7.27 USB (R-7.27.1 never a failsafe): read `base/usb`; missing: log it and leave USB as it is. Print the gadget line before. With `repair` not exactly `1`: print that repairs are off and what Android's values were; stop. With repairs on: if the recorded `config` is not empty and differs from `sys.usb.config`: `setprop sys.usb.config <recorded>` and wait up to 15 rounds of 0.2 s until `sys.usb.state` equals it; if the recorded `adbd` is `running` and `init.svc.adbd` is not: `setprop ctl.start adbd`; if the recorded `controller` is not empty and the recorded `udc` equals it: when the UDC file is empty or `none`, write the controller into it. Print the gadget line after. Done before zygote so UsbDeviceManager finds the gadget as Android left it.

R-7.28 Order, then: `timeout 10 vdc volume abort_fuse` (done by hand because zygote's `onrestart` would do it: the old framework's FUSE connections are aborted; the result is ignored); when a `zygote_next` process exists and `base/props` had `init.svc.zygote_next` `running`: `setprop ctl.restart zygote_next`; `setprop ctl.restart netd` (the new system_server needs a fresh DnsResolver; on phones where netd's own `onrestart` starts zygote this is the start). Wait up to 20 rounds of 0.5 s for `init.svc.zygote` `running`; if not: `setprop ctl.start zygote`. When `base/props` had `init.svc.zygote_secondary` `running` and it is not now: `setprop ctl.start zygote_secondary`. Wait up to 20 rounds of 0.5 s for zygote `running`, else F-20. Print that zygote started. Then the sweep (R-7.28a).

R-7.28a The sweep, after "zygote started" and before Proof 3 (`sweep_services`; step 4's limit applies). Candidates: every service whose `init.svc.<name>` in `base/props` was `running` and is `stopped` now (not `restarting`, not absent), with a name of the shape of R-15.8 (a letter, then `A-Z a-z 0-9 . _ -`, 4 to 80 characters). Each candidate is started with `setprop ctl.start <name>` through the acting layer, one line each, unless one of these holds (one line says which): the return handles it or leaves it alone (`zygote*`, `keystore2`, `installd`, `bootanim`, the services of R-7.25a's list `surfaceflinger bootanim audioserver cameraserver media mediaextractor mediametrics wificond media.tuner netd vold servicemanager hwservicemanager vndservicemanager ueventd logd lmkd adbd`, the port's `back.restart_services`, `back.zygote_extra` and `back.composer`, the composer R-7.23 found, any name containing `hwcomposer`, `display.composer` or `graphics.composer`); R-7.25a already did an action on it (any verb); it is `oneshot`; its definition cannot be found; or twelve were started already (the rest are only said). Oneshot is decided from the phone's init files, the folders and the reading of R-7.25a: every `service <name>` line of the `*.rc` files directly in those folders (CR dropped, blanks made one, `#` lines skipped) opens a definition that runs to the next `on`, `service` or `import` line; a definition with an option line whose first word is `oneshot` makes the service oneshot, in any of its definitions. A name that has no `service` line in any readable file is "definition not found" and is not started. The session starts no init service of its own except `adbd` (R-6.13). After the starts the return waits 1 s and says for each whether it is `running` or "did not come up"; a start that does not take, or a failed `setprop`, is said and never stops the return or starts the failsafe. A last line counts started and left as they are. The port's `back.restart_services` keep R-7.25's meaning (restarted even when running).

### Step 5: Proof 3, system_server (limit 290 s)

R-7.29 Android is back when all hold: exactly one `system_server` pid appears within 60 s (a result of two pids is a child forked and not yet exec'd: ask again); else F-21. Create `control/feeder.off` (system_server feeds the software watchdog again). Then, every 2 s (`sleep 2` first; `t` = seconds since the loop began, by the clock): `/proc/<pid>/comm` is still `system_server` (else F-22: print how long it lived and the pid now); `init.svc.zygote` is `running` (else F-23); and while not yet "up": `timeout 5 am get-started-user-state 0`: output containing `RUNNING_UNLOCKED` marks up (`up = t`; print the seconds); else output containing `nknown` or `rror` (the `am` service is not answering) with a process `com.sec.android.app.launcher` found by `pidof` marks up too. Leave the loop when up is set and `t >= up + 20` (the same pid 20 s after the unlock). When up was never set and `t >= 180`: F-24. At the end `kill -9` the feeder by its pid file and words.

R-7.30 Finish, in exactly this order: (1) write `inplace <epoch> <boot id>` to `return.outcome`; (2) `finished` (R-7.10); (3) print that Android was restored in place with the SELinux mode; (4) write `returned` to `control/state`; (5) tell the app (R-7.42).

R-7.31 Process-wide rule for every kill in the return: by pid file and words (R-1.6.8), `kill -9` unless said; a missing process is not an error.

R-7.32 Time. Waits "by the clock" use `date +%s`; waits counted in rounds count rounds. The two are chosen as stated; a test with virtual time (R-9) sees both.

R-7.33 The return never unmounts, never edits `base/`, never writes `persist.*`, never touches the set.

R-7.34 Idempotence: a second return while the first runs exits 0 (R-7.7); a return after `returned` with Android up exits 0 (R-7.6).

R-7.35 The guard (`--guard <token>`; empty token: exit 3). Same hygiene as R-7.3. It does not take a lock and writes no state. Its first act is to write its own pid to `control/guard.pid`. It runs while `control/return.guard` holds its token. Every 2 s (a nominal 2 s per round; real time is a little longer): if the file is not the token, exit 0 silently (finished, or another return took over with a new token). Read `control/return.watch`; equal to the previous read: `in` + 2; else remember it and `in` = 0; `lim` is its first word (non-numeric: 0). When `lim` > 0 and `in >= lim`: check the token once more (gone: exit 0); print that the step `<title>` took longer than `<lim>` s; write `failsafe <epoch> '<title>' took longer than <lim>s` to `return.outcome`; run the reboot procedure with word `asoft-return-guard`. After 660 nominal seconds with the token still there: print that the return took longer than 660 s (last step: the content of `return.step`); write `failsafe <epoch> the return took longer than 660s (last step: <step>)`; reboot with `asoft-return-guard`. Documented budgets: the waits sum to about 8 minutes at their maxima (20 s engine, 5 s display, 20 s audio, 60 s system_server, 180 s unlock, 20 s after it); the guard bounds the steps that have no limit themselves. Step limits 90 + 45 + 120 + 45 + 290 = 590 s, under 660.

R-7.36 Exit codes: 0 on every success path and no-op; 1 only from the reboot procedure's last line; 2 not root; 3 test-mode misuse or an empty guard token.

R-7.37 Every condition that restarts the phone instead ("failsafe": print `FAILSAFE: <message>` and that it restarts instead, write `failsafe <epoch> <message>` to `return.outcome`, run the reboot procedure with word `asoft-return-failsafe`; never returns, writes no state, does not run `finished`). The message must convey the stated fact:

| Id | Condition |
|---|---|
| F-1 | state unreadable, `who` is `watcher` or `keys-direct`, and the framework is down |
| F-2 | init's mount namespace not readable |
| F-3 | after 30 s of Proof 1, processes remain in the session's mount namespace or cgroup (pids listed) |
| F-4 | no or incomplete baseline (`base/boot_id`, `selinux`, `props`, `pids` or `mounts` missing or empty) |
| F-5 | the baseline is another boot's |
| F-6 | the stage or set still appears in a mount table (name the table and mount point; up to 3) |
| F-7 | mounts were added on Android's partitions (up to 3) |
| F-8 | vold, keystore2 or servicemanager is not running, or has other pids than at the switch (name which, now, before) |
| F-9 | a service that ran at the switch is not running (name it and its state) |
| F-10 | SELinux mode differs (now, before) |
| F-11 | the stop loop of the session has not ended |
| F-12 | zygote or system_server came up before the return let them |
| F-13 | no display composer service found |
| F-14 | the display composer is not back (old pid, state) |
| F-15 | the display composer's interface did not come back (AIDL or HIDL) |
| F-16 | surfaceflinger is not back (pids) or did not register |
| F-17 | audioserver did not register (`media.audio_policy`) |
| F-18 | session processes are back (pids) |
| F-19 | one of `vold`, `SurfaceFlinger`, `media.audio_policy`, `media.audio_flinger`, `installd` is not registered (name it) |
| F-20 | zygote did not start (state) |
| F-21 | system_server did not start in 60 s |
| F-22 | system_server died or changed (pid, seconds) |
| F-23 | zygote stopped running during Proof 3 |
| F-24 | user 0 not unlocked within 180 s |
| F-25 | nothing to check with: no `awk` that runs (neither a command nor a busybox's), or `grep -l -F` or `ls -l` on `/proc` does not work |
| F-26 | the control folder cannot be written (the return's lock, its pid file, its mark in the stop lock, or the guard's `return.step` / `return.watch`) |
| F-27 | the guard could not be armed (its token is not in `return.guard`, or it gave no sign of life within 2 s) |
| G-1 | guard: a step overstayed its limit |
| G-2 | guard: the whole return overstayed 660 s |
| W-1 | watcher: the return exited non-zero (reason word `asoft-watcher-failsafe`) |
| B-1 | argument `reboot` (no failsafe text; R-7.5) |

R-7.38 Not a failsafe (logged, and the return goes on): a missing resetprop; any USB problem; a backlight, clock or Wi-Fi restore that failed; a cgroup `rmdir` that failed; persist differences; a changed surfaceflinger pid; any display helper or boot screen problem.

R-7.39 The reboot procedure (one implementation in the return, an identical one, without step 1, in the watcher's hard reboot with word `asoft-watcher-failsafe`). Reason words: R-1.8. In order:
1. End the boot screen (R-7.14's second half) and the return's screen (R-7.14a). (Not in the watcher's copy.)
2. `sync`, bounded: run it in the background and poll `/proc/<pid>` every 0.2 s, at most 25 rounds (5 s); do not kill it.
3. `setprop sys.powerctl reboot,<word>`.
4. `sleep 20` (init is expected to restart the phone within this).
5. Bounded `sync` again.
6. When `/system/bin/reboot` is executable: run it with the bare word `<word>` as its only argument, stdin, stdout, stderr on `/dev/null`, in the background (R-1.6.6).
7. `sleep 5`. 8. When a busybox is known: `<busybox> reboot -f` (it may only print that there is no such applet). 9. `sleep 5`.
10. Write `1` to `/proc/sys/kernel/sysrq`; `s` to `/proc/sysrq-trigger`; `sleep 2`; `b` to `/proc/sysrq-trigger`.
11. `exit 1`.
The procedure writes no state and removes no lock, mark or wakelock. A guard that fires after a failsafe may rewrite `return.outcome`; both reboot.

R-7.40 `return.outcome`: one line, overwritten, never deleted by the scripts, in the stage root. Forms: `inplace <epoch> <boot id>`; `inplace <epoch> Android was never stopped`; `failsafe <epoch> <free text>`; `reboot <epoch> asked`. The first word is exactly one of these three followed by a space (the app accepts nothing else). The watcher's hard reboot writes the `failsafe` form. The epoch is seconds. It keeps the previous return's line until a new one is written (the app reads it only together with the session state).

R-7.40a `return.cause`: one line in the stage root, written once for a session by the return (R-7.8a), removed by the next session's step 1 (R-6.3.3), never by the return. Form: `<cause> <epoch> <booted|notbooted>[ <detail>]`. `<cause>` is one of `keys` (both volume keys held), `guest` (the guest asked to go back; or the engine ended after the guest's own halt, detail `shutdown` or `restart`, R-7.8a), `asked` (another return request), `app` (the root script's `return` verb), `engine` (the engine ended; detail `oom` when the kernel log says it was killed for memory, R-7.8a), `noready` (no `ready` within the limit; detail: the limit in seconds), `nostart` (the guest not started within 120 s), `failed` (the switch failed, or the session ended in another state; detail says which), `manual` (by hand). The detail is printable ASCII, at most 120 characters, without spaces at its end. The app reads it through `status` (R-4.4 item 9) and from the broadcast of R-7.42, and only together with `return.outcome`.
R-7.40b `return.run`: one line in the stage root, written right after `return.cause` (R-7.8a) and so once for a session, removed by the next session's step 1 (R-6.3.3), never by the return. Form: `<start> <ready> <end>`, epoch seconds. `<start>` is the modification time of `session/xnuhost.pid` (the engine's start); `<ready>` is the modification time of `session/ready` when the cause says `booted` (iOS's first own picture), else `0`; `<end>` is the time the return began. Both files count only as regular files that are no link; a time that cannot be read means no line is written. The app reads it through `status` (R-4.4 item 10) and from the broadcast of R-7.42 (the extra `run`, empty when there is no line) to keep iOS 27's run for the works report; the session records no RAM, thermal or MemAvailable figure, so the report leaves those unknown.

R-7.42 Telling the app, as the last act of a return that ends in place (R-7.30, and the early path of R-7.18 after its state write): when `bin/app.path` is usable (R-14.4), run in the background through the layer, with stdin, stdout and stderr on `/dev/null`: `timeout 20 am broadcast --user 0 -n <package>/com.asoft.ios.RootedReturnReceiver -a com.asoft.ios.ROOTED_RETURN --es outcome <first line of return.outcome> --es cause <first line of return.cause>` (an empty text for a file that cannot be read). The return does not wait for it and does not read its result; without a usable `app.path` nothing is sent. A return that restarts the phone tells nothing: the app sees the restart itself.

R-7.43 Removed 2026-12-09, with its mode `--cpu-free` and the session's kill of it. It wrote `-1` to the port's `cpufreq_max_limit` behind the HAL that owns the node, could undo a live cap that is not thermal, and would hide whether R-7.25a alone frees the CPU. What it was: One UI's limiter writes the port's `cpufreq_max_limit` again within a minute of a return and keeps that value on a cool phone (Galaxy S25 Ultra: 2.84 GHz at thermal status 0 after the returns of 2026-12-01, 12-06 and 12-07, gone for good once `-1` was written by hand). After R-7.42, a return in place whose port file names `clocks.cpu_limit_dir` (and whose `cpufreq_max_limit` exists) kills a watch of an earlier return by `control/cpufree.pid` (a pid whose command line contains `--cpu-free`), writes a token `<own pid>.<epoch>` to `control/cpufree.token`, and starts `<busybox> setsid <shell> <stage>/bin/asoft_return.sh --cpu-free <token> <dir>` in the background (stdin, stdout and stderr on `/dev/null`; without a busybox, without setsid), with one line. Never a reason to stop. The watch (empty token: exit 3) does the hygiene of R-7.3 (root cgroup, oom_score_adj -1000: it is never in the session's cgroup); its first act is its own pid to `control/cpufree.pid`. A `<dir>` that is not `/sys/devices/system/cpu/<name>`: one line, end. Then it looks after 1, 3, 5, 7 and 10 min (waits of 60, 120, 120, 120 and 180 s; on the S25 Ultra on 2026-12-08 the status was 2 at 1 min, 1 at 3 min and 0 from about 6.5 min on): it ends at once when `control/cpufree.token` is not its token or `control/state` is not `returned`; when the node reads an integer other than `-1`, it reads Android's thermal status (`timeout 10 dumpsys thermalservice`, the line `Thermal Status: <n>`): at 0 it writes `-1` and says `<node> <was> -> -1 <m> min after the return (thermal status 0)`; otherwise (1 and up, or unreadable) it writes nothing and says the limit is left to Android: it never fights a warm phone. After the last look one line counts the writes. At its end it removes its pid file and its token, each only while it is still its own.

R-7.41 Order of the last writes of a successful return: `return.outcome`, then `finished` (guard mark, step and watch files, lock directory, wakelocks), then the log line, and `control/state` = `returned` last, so whoever waits for that state finds everything done.

## 8. Log lines and files the host side and the app read

R-8.1 The scripts themselves read no engine log line except to quote the last lines of `session/xnuhost.log` (the watcher's reason: 3 lines joined by `|`, cut at 300; the session's start failure: 6 lines joined by `|`). They keep no copy of the app's stage parser.

R-8.2 What the engine writes into `session/xnuhost.log`, which the app (stage parser, boot screen, session logs) reads. The framing: `[seconds.millis] xnuhost I|E|D text`, `[seconds.millis] guest text`, and `xnuhost !! text 0x<16 hex> 0x<16 hex>` with no time. Stages, in this order, the furthest seen being how far the boot got:
`xnuhost I xnuhost: session ABI` (also the start of a new boot after an in-place restart); `xnuhost I cpu0: entering the kernel at`; console `Darwin Kernel Version`; console `BSD root: `; console `OneiOS Data: first start` or `OneiOS Data: unpacking the seed` (a new Data volume takes minutes); console `load_init_program: attempting to load`; console `com.apple.xpc.launchd|`; the first console line with `backboardd[`; the first with `SpringBoard[` or `crashed: SpringBoard.`; `xnuhost I guest ready: first frame`.
Panic: console `panic(cpu N caller 0x...): TEXT`. Processes that died: console `sheng-exit: NAME[PID] status 0xS reason ns N code 0xC`, `Process[PID] crashed: NAME.`, `[NAME: killed] exiting with signal N`. The end: `xnuhost I stopping: WHY (reason R, code C)`, `xnuhost I exit N`, `xnuhost I the guest asked for a restart: starting again`, `xnuhost E the guest restarted N times without getting ready`, `xnuhost !! fault inside a host call: signal, address`, `xnuhost !! fault on a host thread: signal, address`, `xnuhost !! kernel fault with no exception upcall`. A line carries an optional time stamp `[ <digits>.<three digits>] ` first.

R-8.3 What the display helper's log (`control/display.log`) says that the boot screen reads: `oneios-display: first frame posted`, `oneios-display: first frame shown from its own buffer`, `oneios-display: layer up`, `oneios-display: display projection set to the active mode`.

R-8.4 What the app reads from our stage, by path (these names and meanings are fixed): `session/xnuhost.log`, `session/ready` (existence), `session/return.request`, `control/state`, `control/display.log`, `control/bootscreen.stop`, the logs of R-4.11, `return.outcome` and `return.cause` (through `status`, and from the broadcast of R-7.42), and the answers of R-4.4, R-4.11, R-4.12. The boot screen treats the state words `returning`, `returned`, `failed` as "back" and leaves 20 s after it sees one.

R-8.5 The scripts' own log lines all start with the prefix of R-1.8; the app does not parse them. The `=== [n/5] ... ===` banners and `FAILSAFE:` / `GUARD:` lines are stable enough to search for by hand.

## 9. Test mode

R-9.1 `ASOFT_TEST_ROOT=<folder>` turns a folder (`$T`) into a fake phone. It is refused as uid 0 (R-4.3.1; the return's exception is R-7.3). `ASOFT_TEST_SH` is the shell the scripts use to run their own children (default `/bin/sh`); on the phone it is `/system/bin/sh`. Test mode is for tests; no other behaviour depends on it.

R-9.2 Paths. Every absolute path under `/data`, `/proc`, `/sys`, `/dev`, `/system`, `/vendor`, `/config` is read and written as `$T<path>`. Exceptions: `/dev/null`; the paths that appear as values the guest or a command would see (the engine's arguments and environment, mount arguments, `/data/...` after the cover): they are traced as written, with no prefix; text compared with `mountinfo` content is data. Paths recorded in files (`base/backlight`, `base/clocks`) carry no prefix. Command names are found through `PATH` with `$T/bin` first, so a fake command in `$T/bin` stands in for a phone's. The owner in R-2.1 is the invoking uid; `chown` to root is skipped.

R-9.3 Layout of the fake phone. `$T` has the real layout of the paths named in this specification. Plus a private folder `$T/.asoft/` with: `trace` (R-9.5), `clock_ms`, `next_pid`, `prop/<name>` (one file per property: its value), `pids/<name>` (pids for `pidof`), `enforce`, `statfs` (`<free blocks> <block size>`: replaces `stat -f` on `/data`), `chardevs` (paths that count as character devices), `view/` (R-9.4), `other_owner` (paths, as the phone names them, that `is_apps` treats as owned by another uid), `app_uid` (a uid that stands in for the fake `<app>`'s owner and turns the uid-range check of R-14.2 on in test mode), `run_fail` (command names that `a_run` traces and then fails, for example `chown`), `store_context` (what the test suite's fake `stat` prints for `%C`), hooks and switches listed below.

R-9.4 The acting layer. One block in each script, between the lines `# LAYER-BEGIN` and `# LAYER-END`, identical in all three scripts (no script sources another file; the app stages each script alone). Every command that changes the phone goes through it, and nothing else may (a test lints for it): `setprop`, `resetprop`, writes to `/sys`, `/proc`, `/dev` nodes and cgroups, `kill`, `mount`, `nsenter`/`unshare`/`setsid` launches, the engine's `exec`, `reboot` and the other commands that act (`vdc`, `wifictl`, `renice`, `sync`), and every wait. Files under our stage (`control/`, `session/`, `logs/`, the logs, `bin/`, `return.outcome`) are written really, not through the layer. On a phone the layer does the thing. In test mode it appends one trace line (R-9.5) instead, and has these small effects so that the scripts' own reads see them:

| Action | Trace kind | Effect in test mode |
|---|---|---|
| `setprop <name> <value>` | `PROP` | stored in `$T/.asoft/prop/<name>` unless the name starts with `ctl.` or is `sys.powerctl` |
| make or remove a folder under `/sys` (the session cgroup) | `RUN mkdir <path>` / `RUN rmdir <path>` | the folder is really made or removed under `$T` |
| `resetprop <args>` | `RESETPROP` | none |
| write to a node | `WRITE` | `/sys/power/wake_lock`: the value is appended as a line; `/sys/power/wake_unlock`: the matching line is removed from `wake_lock`; both skipped when `$T/.asoft/no_wakelock_effect` exists (a phone that refuses the lock); others none |
| signal (the target is a pid above 1 or a group `-<pgid>` above 1, written as 1 to 7 digits with no leading zero: `0`, `1`, `-0`, `-1`, a longer number and a number with a leading zero are refused, returning 1, with no trace) | `SIGNAL` | `KILL` removes `$T/proc/<pid>` (the group form `-<pgid>` removes that pid's), unless `$T/.asoft/immortal/<pid>` exists; `TERM` removes it only when `$T/.asoft/mortal_on_term/<pid>` exists |
| mount command | `MOUNT` | none, except: a `--move` is traced and then fails (non-zero) when `$T/.asoft/move_fail` exists; each `--bind <source> <stage>/view/<name>` links `$T/.asoft/view/<name>` to the source at once (R-6.31 step 7a reads the view before the cover; `view_path <name>` gives the path); the cover (a `--move` or `--rbind` that succeeds, with `/data` as its last argument): complete `$T/.asoft/view/` with `runtime`, `image`, `data`, `session` as links to the set's folders and our `session/` where a bind did not make them, plus one empty entry for each name in `$T/.asoft/view_leak`; the inner shell's post-cover checks (R-6.31.10) look at `$T/.asoft/view` |
| detached launch | `SPAWN` | allocate a pid from `next_pid` (start 20000); create `$T/proc/<pid>/cmdline` (the command line, words separated by spaces) and `$T/proc/<pid>/ns/mnt` (a link to `mnt:[4026531841]`); do what the helper would do first: write its pid file of R-2.5 (key readers and the poll append to `keys/pids`); for `inner` write `control/inner.pid`, `session/xnuhost.pid` and link its namespace to `mnt:[4026539999]`; nothing of this when `$T/.asoft/spawn_fail/<name>` exists (the helper "died"), and for `inner` when `$T/.asoft/inner_fail` exists |
| write probe of R-6.31.10 | `RUN ro-probe <path>` | answers "cannot write" unless a line of `$T/.asoft/view_rw` equals the path's last segment (`runtime` or `image`); on a phone it tries `true > <path>/.asoft-probe` and removes a file it managed to make |
| engine start | `EXEC` | none; the inner shell ends with exit 0 |
| other acting command (`chown -R -h`, `chcon -R -h` of the Data store among them) | `RUN` | none, except that a command named in `$T/.asoft/run_fail` fails after it was traced |
| hash of a file for the stage's lists (R-14.5, R-14.6) | `RUN sha256sum <path>` | the real hash is computed after the trace line and its hook |
| wait | `SLEEP` | R-9.6 |

R-9.5 Trace. File `$T/.asoft/trace`, append only; one line per acted action: `<seq> <ms> <KIND> <detail>`. `<seq>` is 1 plus the number of lines the file had when the line was written; `<ms>` is the virtual clock in milliseconds; kinds and details are exactly:
- `PROP <name> <value>`; `RESETPROP <args as passed>`; `WRITE <path> <value>` (path without `$T`, value on one line; the writer's own pid is written `SELF`; newlines in values as `\n`); `SIGNAL <signal name without SIG> <pid|-pgid|SELF>`;
- `MOUNT <argv as passed>`; `SPAWN <name> <pid> <argv...>` with `<name>` one of `watcher keys poll stop-loop feeder usb-watch inner bootscreen display guard return busybox-copy`; `EXEC <argv...> ENV <NAME=value ...>` (names sorted, `env -i` form); `RUN <argv...>`; `SLEEP <seconds as passed>`; There is no kind of its own for the reboot procedure: its steps are the `PROP`, `SLEEP`, `RUN` and `WRITE` lines of R-7.39.
Tests assert on kinds, order and details, never on `<ms>` except as differences.

R-9.6 Time. `clock_ms` holds the virtual time in milliseconds (initial `1700000000000` when absent; arithmetic on it only in `awk`). `now` (epoch seconds) is `clock_ms/1000`. The layer's wait function `nap <seconds>`: appends `SLEEP`, adds the seconds to `clock_ms`, then runs the hook `$T/.asoft/on_nap` (an executable run by `ASOFT_TEST_SH` with the new `ms` as its argument) when it exists. No script calls `sleep` or `date +%s` outside the layer. So a 600 s return takes no real time, and a test advances or shortens time by seeding `clock_ms`, or by letting a hook create the file a wait is waiting for. `$T/.asoft/on_act` (hook) runs after every trace line with the line as its argument: a test uses it to snapshot files at that moment (order between a real file write and a traced action). `$T/.asoft/max_ms`: when the clock passes it the script prints `TEST TIME LIMIT` and exits 99 (a test of a loop that must end). Log time stamps (`date`) are real time; tests must not assert on their digits, only on the shape.

R-9.7 Fake commands in `$T/bin`, the commands the scripts may call and the shapes they are called with (the test library supplies them): `getprop [name]` (a name: the value; none: the `[name]: [value]` dump); `pidof <names>`; `getenforce`; `settings get global <key>`; `getevent -lq <dev>` / `getevent -pl [<dev>...]` (fixtures); `service check <name>`; `lshal list -i`; `am get-started-user-state 0`; `ps`; `id` (to simulate uid 0); `timeout` passes through. Processes are `$T/proc/<pid>/{cmdline,comm,stat,mountinfo,fd/,ns/mnt,oom_score_adj}`. `$T/proc/self/ns/mnt` and `$T/proc/1/ns/mnt` are links; `readlink` of them gives `mnt:[n]`. A path counts as a character device when it is listed in `$T/.asoft/chardevs`.

R-9.8 What must be runnable in test mode (the whole of it, against the fake phone, in one process tree under dash and bash): the launcher against a fake layout; every root verb; the preflight; the whole `--session` timeline (the spawn emulation of R-9.4 gives the pid files; helper behaviour is not started); each helper mode (`--watch`, `--keys`, `--keys-poll`, `--stop-loop`, `--feed`, `--usb-watch`, `--inner`) in the foreground, driven by fixtures, hooks and virtual time; the whole return in every caller and every path; the guard; the reboot procedure. Running the return as a child (from the watcher, a session failure) goes through the layer: `RUN return <who>`, and then the real return script runs, unless `$T/.asoft/return_stub` exists, an executable that is run with `<who>` instead (its exit code is the return's). The root script does not re-enter init's namespace in test mode: differing namespace links are the refusal of R-4.3.2.

R-9.9 The suite. POSIX `sh` only, no bash features. The runner takes the shell to test as its argument and uses it for itself, for the scripts (`ASOFT_TEST_SH`) and for the hooks. On Linux the whole suite must pass under dash and bash, and under `mksh` and `busybox sh` when they are installed (mksh is the phone's shell: this is the only way a PC protects its dialect). Under Git's `sh` on Windows there are no real symbolic links and no POSIX mode bits: the runner probes both (a link whose `readlink` gives back `mnt:[1]`; a `chmod g+w` that `stat` shows) and, when either is missing, runs only the tests marked portable and prints how many it left out. One fake phone per test, built in a fresh temporary folder by a library function; every test needs no root and no network and no real time (total run well under 2 minutes). It may be driven once from JUnit. The layer block's text is compared across the three scripts by a test.

## 10. Required tests

Each: given (the fake phone) / when / then. "Trace" means `$T/.asoft/trace`. All run under dash and bash. "Good phone" is a fake phone on which the preflight passes.

### Format and hygiene
T-01 Given each of the three scripts / when read as bytes / then it starts with the line `#!/system/bin/sh`, has no CR, ends with LF.
T-02 Given each script / when `sh -n` under dash and bash / then syntax is clean.
T-03 Given the three scripts / when the text between `# LAYER-BEGIN` and `# LAYER-END` is compared / then it is identical; and outside the block no line calls `setprop`, `resetprop`, `kill`, `mount`, `sleep`, `reboot`, `nsenter`, `unshare`, `setsid`, `renice` (a lint over code lines, comments excepted).
T-03t Given the scripts and the launcher / then no code line gives `tr` a range that starts at an octal escape (R-1.6.22); and given a `return.outcome` line with a tab, a two-byte character, a control byte, a CR and a DEL / then the `outcome` row keeps the tab and the two bytes and has `?` for each of the other three.
T-03r Given the scripts and the launcher / then no regex in them has a repetition count above 255 (R-1.6.23); the lint sees `{1,400}` and takes `{1,255}`, `${10}` and `${x}`.
T-04 Given each script / when grepped / then no special builtin (`:` `.` `eval` `exec` `set` `shift` `unset` `trap`) has a redirection except `trap '' HUP PIPE`-style lines and `exec` forms listed in R-6.31 / R-6.17; no `echo -n`, `echo -e`, `[[`, `local`, arrays; no `tr ... < /proc/`.
T-05 Given the scripts / when they are read / then none has a `DEVICES-BEGIN` block or a `devices_list`, and none names a phone.
T-06 Given a sparse image file of 3 GiB and a `statfs` of 3000000 blocks of 4096 / when the preflight runs / then size and free-space comparisons are right (no 32-bit wrap).

### Launcher (against a fake layout)
T-07 Given no stage / when `status` is launched / then output is exactly `@@RESULT stage none`, `@@OK status`, exit 0 and nothing is created.
T-08 Given a root's stage, `bin`, script with the app's hash / when any verb is launched / then the script runs with those arguments and the launcher's stdin.
T-09 Given a script with another hash / when `start` is launched / then `@@REFUSED`, exit 2, nothing changed; when `setup` is launched with the right script on stdin / then it is installed (mode 0700) and runs.
T-10 Given a stdin that hashes wrong / when `setup` is launched / then the refusal "came in damaged or short", no `.new` left, the old script untouched.
T-11 Given `bin` writable by others / when `setup` is launched / then `bin` is renamed `bin.old-<epoch>-<pid>` and a new one made.
T-12 Given no stage and a parent that is not root's / then `setup` refuses and makes nothing, and `status` answers `stage none`. Given the stage's parent is group-writable, or owned by another uid (a stand-in `stat`), or a link; or the stage is a regular file; or `bin` is a link or a regular file (moved aside, never written into: its content is unchanged afterwards); or a mount point shares only a name prefix with the stage (`<stage>2`: not a refusal) / then as R-3.5 says for each. Given the stage is a link, or a mount point appears in either mountinfo under the stage, or mountinfo is unreadable / when `setup` is launched / then refused, nothing written.
T-13 Given an argument with a space, `;`, `..`-free but not matching R-3.1 / when the launcher text is built / then building fails.

### Root script: format and usage
T-14 Given a good phone / when every verb is run with valid arguments / then every stdout line is one of the kinds of R-4.2, exactly one closing line, last, no CR, exit codes 0/2/3/4 only.
T-15 Given unknown verb, missing, extra, or ill-shaped arguments for each verb (including `start` with `returnMax` 29 and 601, `put` with 0 bytes, 1048577 bytes, uppercase hex, `logfile` bytes 0 and 1048577) / when run / then `@@REFUSED usage:` and exit 3.
T-16 Given `ASOFT_TEST_ROOT` with a stand-in `id` printing 0 / when any script runs / then it refuses (root script: `@@REFUSED`, exit 3; the return on a fake phone without `/system/build.prop`: exit 3). (The other half of R-7.3, a return that ignores the variable on a real phone, looks at the real `/system/build.prop` and is not tested on a PC.)
T-17 Given not root and no test variable (stand-in `id` printing 1000) / when a verb runs / then `@@REFUSED` not root, exit 2.

### status, setup, put
T-18 Given a good phone / when `status` runs / then the rows of R-4.4 appear in that order with the right words, and `status` changed no file.
T-19 Given `runtime.json` of 70000 bytes / then `json runtime.json toolarge 70000`; of 2500 bytes with LF, tab, non-ASCII / then chunks of at most 1000 bytes whose concatenation equals the file with those bytes replaced; group-writable / then `untrusted`; absent / then `none`.
T-20 Given `return.outcome` first lines `inplace 1 x`, `failsafe 2 y`, `reboot 3 asked`, `garbage`, and a 400-byte line / then `outcome` rows accept the first three, `none` for `garbage`, cut at 200.
T-20c Given `return.cause` first lines with each of the nine cause words / then the `cause` row passes each; `garbage`, a cause word without a space after it, an empty file, a missing file and a link give `cause none`; a 400-byte line is cut at 200.
T-21 Given control states: `running` with this boot's id; `returning`; `starting` with another boot's id; `failed`; `returned`; none; and pid+ns record with a matching namespace link / then `session open|none <state|never|unknown>` as R-2.7.
T-22 Given `setup` on a stage without `logs` and `view` / then they exist, 0700, idempotent on a second run; given `view` is a link / then refused.
T-23 Given `put asoft_session.sh` with correct bytes and hash / then installed 0700, `@@RESULT put ...`; wrong hash, short stdin, a CR byte, no shebang, no final LF, an open session, or `bin` not root's / then refused and no file or `.new` left.
T-24 Given `put boot.path` with a good path / then installed 0600; with `..`, a bad character, a path not matching `/data/app/*/com.asoft.ios*/base.apk`, two lines, or 513 bytes / then refused.

### preflight and start
T-25 Given a good phone / when `preflight` runs / then the rows of R-5.18 and `@@OK preflight`, and a snapshot of the whole fake root before and after is equal.
T-26 Given each single fault of R-5.2 to R-5.17 (unsupported model; right prefix wrong device; wrong SoC; ABI 2; xnuhost not listed, not executable, not ELF, ELF but machine not arm64; runtime file changed, unlisted file, link inside, group-writable file, `runtime.json` unlisted; malformed list line; image file's id changed, small image file hash wrong, big file (67108864 bytes) not rehashed but 67108863 rehashed, `ASOFT_VERIFY_IMAGE=1` rehashes the big one; unlisted image file; no busybox; busybox missing one applet; no resetprop; boot not completed; zygote not running; no system_server; no surfaceflinger; a mount under the stage; state `running` of this boot; a live recorded namespace; a live pid in the session cgroup; no `getevent`; no volume key; battery 29% discharging; battery 29% `Charging`; battery 30%; temp 420; temp 419; temp -50; free space 2147483647 and 2147483648 bytes; wake_lock not writable; `ASOFT_APP=1` without the tick; render `half`) / when `preflight` runs / then each refuses with a message that conveys that fault (and the ones that pass, pass), exit 2.
T-27 Given two faults at once / when `preflight` runs / then the earlier check in R-5 order is the one reported (at least five pairs, across group A and B).
T-28 Given `start` with each shape error / then exit 3 and no `start.log`; `ack` 0 / then refused before the scripts are looked at; a missing return script / then refused; a preflight fault / then its refusal is the answer and no `start.log` header, no trace line.
T-29 Given a good phone / when `start 100 1 bin/xnuhost 1 full 600` runs / then `start.log` has the header, the trace has exactly one `SPAWN` of the shape of R-4.8 with `env -i`, `PATH`, `ASOFT_APP=1`, `ASOFT_ACK=1` and nothing else in its environment, `control/state` exists, the answer is `@@RESULT started`, `@@OK start`.
T-30 Given `spawn_fail` for the session (no state appears) / when `start` runs / then `@@FAILED`, exit 4, after 25 rounds of 0.2 s of virtual waiting; the same when a `control/state` holding `returned` was left by an earlier session (it is removed before the start and does not count).
T-31 Given `start.log` of 600000 bytes / when `start` runs / then it is cut to its last 131072 bytes (whole lines) before the header.
T-32 Given a good phone with an open session / when `return` runs / then one `SPAWN` of the shape of R-4.10, `@@OK return started`; with no session / then `@@OK return nothing`, no trace line; with the return script not root's / then refused.

### logs and logfile
T-33 Given a log whose last line alone is 20000 bytes / then one cut row comes back, not none; given a log with NUL, CR and other control bytes / then none of them is in a row. Given logs of every id including 7 `xnuhost-*` / when `logs` runs / then the order and ids of R-4.11, 60 lines at most and 16384 bytes at most each, control characters removed, a log that is a link or has two links is left out.
T-34 Given a log whose first line is 20000 bytes and a window of 100 bytes / then one cut row, and paging backwards reaches offset 0 without repeating. Given `control/boot` or `control/state` is a FIFO / then `status`, `logs`, `put` and `return` still answer at once. Given `start.log` is a link / then `setup` and `start` refuse and the link's target is untouched. Given a log of 3000 lines / when `logfile` is called backwards (`end` = previous `start`) until `start` is 0 / then the concatenated rows equal the file with no line lost or repeated; `end` 0 means the end; `end` past the size is the size; a file without a final LF keeps its last line; a window starting inside a line drops the partial first line.
T-35 Given 5000 lines in 1 MiB / then 4000 rows come back and `start` matches the first of them; a bad id or a missing file refuses.

### Session: timeline and invariants
T-36 Given a good phone / when `--session` runs / then it exits 0 and the trace contains, in this order: `WRITE /sys/fs/cgroup/cgroup.procs SELF`, the spawns `watcher`, `keys` (one per device), `poll`, `WRITE /sys/power/wake_lock asoft_session`, `SPAWN bootscreen`, `PROP ctl.stop zygote`, the `SIGNAL KILL` of system_server, `WRITE` of the clock nodes, `SPAWN stop-loop`, `SPAWN usb-watch` (only with adb on), the software-watchdog `WRITE ... V`, `SPAWN feeder`, `SPAWN inner`, `SPAWN display`.
T-36s Given a good phone / when `--session bin/xnuhost 1 fast,hz60,fps,cell 600` runs / then the inner is spawned with `--inner bin/xnuhost fast,hz60,fps,cell` (the start's word whole). Given the word `fast,fps,hz60` (out of order) / then exit 3, the usage line on stderr, and no `SPAWN` at all.
T-37 Given the same / when `control/stopped` is snapshotted by `on_act` at the first `PROP ctl.stop zygote` / then it exists; and at every earlier trace line it does not; `control/state` is `starting` until the `SPAWN inner` and `running` at the `SPAWN display`. Given `control/stopped` cannot be written (a hook makes it a directory right before the stop lock) / then exit 4, state `failed`, `RUN return switch-not-armed`, no `PROP ctl.stop`, and `control/stop.lock` is not left behind. Given `control/clocks.set` cannot be written / then no clock node is written and the session goes on.
T-38 Given a good phone / then `base/` holds `boot_id selinux props pids mounts backlight clocks usb` (and `launcher` only when a home app was found, T-128) and not `wifi_on`, with the formats of R-6.9 to R-6.11 (`pids` lines with `-` for no process; `clocks` order: limit nodes, policy min then max per policy, GPU, KGSL; the recorded max is `cpuinfo_max`; the `usb` keys in order; `repair` 1 only with `usb-repair` or `ASOFT_USB_REPAIR=1`).
T-39 Given an old `session/xnuhost.log` and 7 old logs / when `--session` runs / then the old log is moved to `logs/xnuhost-<epoch>.log`, exactly 5 newest remain, `control/` and `session/` were rebuilt (an old `ready`, `return.request`, `stop.lock` are gone) and an old `return.cause` is gone. Given `session` is a link / then it refuses before anything is moved.
T-40 Given `spawn_fail/watcher`, or a missing key pid, or a refused wakelock (`no_wakelock_effect`) / when `--session` runs / then exit 4, state `failed`, `RUN return switch-not-armed`, and the trace has no `PROP ctl.stop`.
T-41 Given a request file created by a hook right before the stop lock / then exit 4, no `ctl.stop`, no `stopped`, the lock is not left behind (`control/stop.lock` absent). (A request that arrives after the lock was taken and before `stopped` takes the same path, the look at the request after the lock; there is no traced action between the two to hang a hook on, so it has no case of its own.) Given `stop.lock/return` exists (a return holds it) / then the lock directory stays and the session exits 4 without waiting 15 s of virtual time more than the 75 rounds when it cannot take the lock.
T-42 Given a return asked after `stopped` was written / then the session still ends with exit 4 at the next check, `stopped` exists, and the return can restore in place (test with the return stub).
T-43 Given `spawn_fail/inner` (no engine pid) / then after 150 rounds (or 10 rounds when `inner.pid` is dead) the state is `failed`, `RUN return switch-failed`, exit 4, and the message carries the end of the engine's log.
T-44 Given the engine's namespace link equals init's / then the same failure.
T-45 Given the state changed to `returning` by a hook during step 4 / then the session does not write `running`; given `returning.lock` exists when the engine has been recorded / then `returning` is written, not `running`. (The lock appearing between the write of `running` and the check after it cannot be staged on a PC: section 11.)
T-46 Given no `oneios-display` in the runtime / then the session still finishes with a message that the guest's screen is not shown. Given it is present / then `SPAWN display` has the command shape of R-6.28 and `control/display.pid` holds a pid.
T-47 Given each boot screen condition (`ASOFT_BOOTSCREEN=0`, no `boot.path`, a group-writable one, a path with `..`, a path not of this app, a missing apk, a link as apk, no `app_process`) / then no `SPAWN bootscreen`, the session goes on; given all good / then the `SPAWN bootscreen` line has `CLASSPATH`, the 1800, the stage path, and `bootscreen.stop` was removed first.
T-48 Given `adb=0` in the baseline / then no `SPAWN usb-watch`.
T-49 Given `softdog_nodes` fixtures / then the nodes recorded are the sorted unique `/dev/watchdog*`/`/dev/softdog*` targets of system_server's fds, and the `V` writes go to the listed character devices only.

### Session: the guest's start (inner)
T-50 Given a good phone / when `--inner bin/xnuhost full` runs in the foreground / then the trace shows in order: `MOUNT ... --make-rprivate /`, the tmpfs mount, four `--bind` mounts, the two `remount,bind,ro` mounts, the cover as the last `MOUNT`; every `remount,bind,ro` line names the same path twice (assert `remount,bind,ro (\S+) \1`); and the inner's log has the line `busybox <stage>/bin/busybox` before its first `MOUNT` (that every mount goes through the layer, which uses that busybox, is T-03's lint). Given `move_fail` / then `MOUNT --move ...` is directly followed by `MOUNT --rbind ...` to `/data`, the inner goes on to the `EXEC`, and the log says which one was used. In both cases `RUN ro-probe /data/runtime` and `RUN ro-probe /data/image` come after the cover and before the `EXEC`.
T-51 Given the same / then `EXEC` is `/data/runtime/bin/xnuhost --session-abi 1 --mode takeover --runtime /data/runtime --image /data/image --data /data/data --session /data/session --set ram-host-floor=4960M` and its `ENV` is exactly `ONEIOS_DATA ONEIOS_IMAGE ONEIOS_MODE ONEIOS_RUNTIME ONEIOS_SESSION ONEIOS_SESSION_ABI PATH TMPDIR` with the values of R-6.31 even when the caller's environment has `ONEIOS_RETURN_MAX`, `ASOFT_APP`, `ASOFT_ACK`, `HOME`, `LD_PRELOAD`.
T-126 Given data/ipa of the app's with this build's installer part (SHA-256 pinned in `IPA_ADDON_SHA`), app lines (good, with `/../`, not hex, not `app/`, longer than 646 bytes) and an inbox / then the session folder has `ipa/kernel.kc` -> `/data/image/kernel.kc`, an add-on of the set's entries followed byte for byte by the part's three with count and total set, and a list of the set's lines, the installer's and the good app line only; `EXEC` has `--set kernel=/data/session/ipa/kernel.kc`, the set's disks in the engine's order and `--set disk=/data/data/ipa/inbox.img` last (with a seed: the store with it and the seed itself before the inbox); without an inbox only the kernel; a part that is not this build's, a part that is a link, or a set without an add-on leave out every `ipa` word and the guest starts all the same.
T-52 Given render `fast` and a `--help` text with `--render full|fast` / then `--set render=fast` is appended; without that text / then not, and the log says full size; `full` never adds it. Given `fast,hz60,fps` / then `--set render=fast --set hz=60 --set display-fps=1`, in that order; given `full,fps` / then `--set display-fps=1` only. Given `fast,hz60,fps,cell` / then `--set baseband=auto` after those three; given `full,cell` / then it alone; given a word without `,cell` / then no `baseband` in the command. Given a word out of order or with a part twice (`fast,fps,hz60`, `fast,cell,fps`, `full,cell,cell`, `fast,hz60,hz60`, `cell`, `full,`) / then no `EXEC`.
T-53 Given the trace / then `WRITE /sys/fs/cgroup/asoft_session/cgroup.procs SELF` comes before the write of `session/xnuhost.pid` (snapshot by `on_act`), and `oom_score_adj 500` after both.
T-54 Given each fault: namespace link equal to init's; no `bin/busybox`; a leaked entry in the view (`view_leak`: `system`, `adb`, `control`); a view with a missing entry; a `/data/runtime` or `/data/image` that can be written after the cover (`view_rw`); a non-executable engine; state `returning` at step 8; state changed by a hook between step 8 and step 16 / then exit 70, a final `asoft inner: exit status 70, last step <step>` line, and no `EXEC`.
T-55 Given the cgroup root has no `cgroup.controllers` / then the inner prints the note and goes on.
T-55a Given a hook on the first `MOUNT ... --bind` line that (each in turn) changes a byte of a runtime file, adds an unlisted file to the runtime, makes a runtime folder group-writable, replaces the engine file, changes an image file's size / when `--inner` runs / then exit 70 with a message that the set changed, and no `EXEC`. Given no change / then the `EXEC` happens and the log names the re-check. Given the view's `image` entry re-pointed at a changed copy while the set stays intact / then exit 70 (the image too is read through the view). Given a hook on the first `remount,bind,ro` line that changes a runtime file / then exit 70 (the re-check comes after the read-only remounts). Given `view/data` is not root's / then exit 70.

### Watcher
T-56 Given state `starting` and a request file / then `go` with the request text; given no request and 120 virtual seconds / then `go` at pass 120 (not before: at 119 no return); given state `failed`, empty, or `weird` after phase 1 / then `go` naming the state; given `returning` or `returned` / then exit 0 with no return run.
T-57 Given `running` and: a request; the engine pid's namespace link changed (also the pid reused by another process with another namespace); `xnuhost.pid` empty; `ready` absent at `returnMax`; `ready` present at 10 times `returnMax`; `returnMax` 0, empty, `abc` / then the reasons and limits of R-6.15.3 (`abc` and empty count as 600; 0 never expires).
T-57e Given each way out of the watcher (a request in phase 1 and in phase 2, the guest not started, a state that is `weird` or empty after phase 1, the engine's end, no `ready` at `returnMax` 40) / then `control/watch.why` is `request`, `nostart`, `failed state weird`, `failed state none`, `engine`, `noready 40`; given a state `returning` / then the watcher writes no such file.
T-58 Given `running` for 25 passes / then `WRITE /sys/power/wake_lock asoft_session` appears at passes 0, 10, 20.
T-59 Given the return stub exits 0 / then the watcher exits 0; exits 1 / then the trace shows the reboot procedure with word `asoft-watcher-failsafe` and `return.outcome` starts `failsafe `.
T-60 Given a display helper pid whose cmdline contains `oneios-display` and another pid recorded whose cmdline does not / then only the first is signalled before the return runs.

### Key readers
T-61 Given a `getevent` stream with both keys down for 3 s / then `session/return.request` is created with the text of R-6.17; given a hold of 2.75 s / then not; given the other keys, or one key only / then not.
T-62 Given a release of 0.25 s inside the hold (one miss) / then the request is still made; given 0.5 s (two misses) / then not.
T-63 Given a held key repeating `REPEAT` lines / then they are not releases; given the values `00000001`/`00000000` / then accepted as down/up.
T-64 Given the token changed or the file empty when an event arrives / then the reader ends (group kill traced when it is a group leader); given an event of another code / then still checked.
T-65 Given the state `running` 5 virtual seconds after the request / then `SPAWN return <pid> ... asoft_return.sh keys-direct` is traced (the detached start of R-6.17) and the reader goes on: a second hold after it traces a second `SPAWN return`; given `returning` / then not; given `session/return.request` is a dangling link when the hold completes / then nothing is written through it (its target does not appear) and the return is still started; given it is a link to an existing non-regular file (`/dev/null`), or a FIFO / then nothing is written, nothing blocks, and the return is still started.
T-66 Given the poll with `KEY_VOLUMEUP*` and `KEY_VOLUMEDOWN*` on two different devices for 7 samples / then the request with the polled text; with one missed sample between / then still; with two consecutive misses / then the counter resets; when the stream shows no events at all (a grabbed device) but `-pl` shows both keys / then the poll still asks. After a request the poll goes on: a later run of 7 samples asks again (a second `SPAWN return`).

### Helpers
T-67 Given zygote `running` / when `--stop-loop` runs for 12 passes / then `PROP ctl.stop zygote` on every pass where it is running; `zygote_secondary` and `bootanim` only on passes 0, 5, 10; `SLEEP 0.5` after each; ends at `stop-loop.off`.
T-68 Given `softdog_nodes` and `chardevs` fixtures / when `--feed` runs / then `V` is written to the character devices of both lists every 2 s, `feeder.log` gets a line on the first round and only when the result text changes.
T-69 Given USB fixtures / when `--usb-watch` runs / then: repairs off logs only and writes nothing; repairs on: branch (a) adbd, (b) config, (c) unbound UDC, (d) cable with `not attached` (max 2 tries per plug-in, none before 15 s, none within 21 s of the last repair); ends on `usb-watch.off` and on `returning`.

### Return
T-70 Given a good session, all callers (`app`, `watcher`, `keys-direct`, `manual`, `switch-failed`) / when the return runs / then exit 0, `return.outcome` is `inplace <epoch> <boot id>`, `control/state` is `returned`, the trace order is: `SIGNAL TERM <XP>`, the kills, `bootscreen.stop`, backlight `WRITE`s, the clock `WRITE`s in reverse of `base/clocks`, `RESETPROP`s of the boot counters, `PROP ctl.restart <composer>`, surfaceflinger, `ctl.stop audioserver` then `ctl.start audioserver`, the other restarts, `RUN timeout 10 vdc volume abort_fuse`, `PROP ctl.restart netd`, `PROP ctl.start zygote`; and `finished`'s `wake_unlock` writes come before the `returned` state (snapshot). `return.cause` is `<cause> <epoch> booted` with the cause of R-7.8a for each caller (`app`, `failed`, `keys`, `manual`, `failed switch-failed`), and the trace has the broadcast of R-7.42 with both lines.
T-71 Given the stop loop still running at Proof 2 / when run / then F-11; and the stop loop is ended (`stop-loop.off`) before any start (trace order).
T-72 Given `state returned` with Android up / then exit 0, no trace, no restart; `returned` with `stopped` and no framework / then it returns again; empty state with `watcher` and a down framework / then F-1; empty with `app` / then exit 0.
T-70c Given a good session and, in turn: `who` `watcher` with each code of R-6.15.4 in `control/watch.why`, with no such file, and with a request file whose text starts `keys:`, `the guest asked`, or is another text or empty; `who` `manual` with a request; no `session/ready`, and `ready` as a link; an existing `return.cause` / then `return.cause` is as R-7.8a says for each (the detail cleaned and cut at 120), `notbooted` without a regular `ready`, and an existing file is left as it was. Given no usable `bin/app.path` / then no broadcast is in the trace and the return still ends in place.
T-173 Given a session whose `control/watch.why` says `engine` and whose `session/xnuhost.log` ends with launchd's `Will be calling reboot(2) with flags: 0x8` and then `IOServicePH::systemHalt` (also with the kernel panic after it, and with the launchd line printed twice) / when the return runs / then `return.cause` is `guest <epoch> booted shutdown`; with flags `0x0` it is `guest <epoch> booted restart`; with an earlier `reboot(2)`/`systemHalt` pair and a later `reboot(2)` line alone, with `systemHalt` alone, with a panic and neither, with no log, with the log as a link, or with the pair 100 KiB before the end, it stays `engine <epoch> booted`; with `watch.why` `nostart` the log is not read and the cause is `nostart`.
T-174 Given a session whose `control/watch.why` says `engine`, whose `control/xnuhost.pid` says 20009, and whose `dmesg` has `Out of memory: Killed process 20009 (xnuhost) total-vm:...` (the pid also as the last word of the line, and among thousands of other lines) / when the return runs / then `return.cause` is `engine <epoch> booted oom`; with the kill of pid 2000 or 200099 only, with another process killed, with no such line, with no `control/xnuhost.pid` or a non-number in it, with a `dmesg` that fails or hangs, the cause is `engine <epoch> booted` (the hang is cut at 2 s); a log that shows the guest's own halt wins over the kill line (`guest <epoch> booted shutdown`); `watch.why` `nostart` does not read `dmesg`.
T-73 Given no `stopped` mark and the framework up / then the early path: outcome `inplace <epoch> Android was never stopped`, state `returned`, no proof runs (no `PROP ctl.restart`). `return.cause` is `failed <epoch> booted switch-not-armed` in the fixture (its `ready` is there), and the broadcast of R-7.42 is in the trace.
T-74 Given `returning.lock` held by a live return pid (cmdline contains `asoft_return.sh`) / then exit 0 with the other-return message; by a dead pid / then taken over; with an empty pid file / then `SLEEP 2` and the same test.
T-75 Given `stop.lock` held by the session / then the return waits 75 rounds of 0.2 s and takes it over; with `stop.lock/return` present / then it does not wait; the return writes its own pid there and never removes it.
T-76 Given an engine that ignores SIGTERM (`immortal` ... then killed by the group kill) and one pid that survives 3 kill rounds and dies at second 7 of Proof 1 / then the return still succeeds; one that survives 30 s / then F-3.
T-77 For each row F-1 to F-27 of R-7.37 (every condition of a row that names several): given a fake phone that fails exactly that check / when the return runs / then the output has `FAILSAFE:` with a message conveying that fact, `return.outcome` starts with `failsafe `, the trace ends with the full procedure of R-7.39 (steps 1 to 10 in order with word `asoft-return-failsafe`), exit 1, `control/state` is still `returning`, `returning.lock` and `return.guard` still exist, no `wake_unlock` write.
T-78 Given the reboot procedure / then the trace is exactly: `PROP sys.powerctl reboot,<word>`, `SLEEP 20`, `RUN sync` before and after, `RUN /system/bin/reboot <word>` (background marker), `SLEEP 5`, `RUN <busybox> reboot -f`, `SLEEP 5`, `WRITE /proc/sys/kernel/sysrq 1`, `WRITE /proc/sysrq-trigger s`, `SLEEP 2`, `WRITE /proc/sysrq-trigger b`; without `/system/bin/reboot` the `RUN` is absent; without a busybox the `-f` line is absent; the bounded sync polls at most 25 rounds.
T-79 Given `asoft_return.sh reboot` / then outcome `reboot <epoch> asked`, word `asoft-return`, no lock, no state.
T-80 Given a step that hangs (a hook makes the step's wait never end: `return.watch` stays equal) / when the guard runs in the foreground with the token in place / then after the step's limit (rounded to 2 s) it writes the `failsafe ... took longer than <lim>s` outcome and runs the procedure with `asoft-return-guard`; limits 90, 45, 120, 45, 290; given the token replaced or removed / then it exits 0 silently within one round; given no step limit and 660 s / then the overall outcome text.
T-81 Given Proof 1 fixtures: SELinux differs; vold pid changed; keystore2 missing; surfaceflinger pid changed (only a log line, then a new sf pid is waited for); `hwservicemanager` down but not running at the switch (skipped) / then the results as R-7.20.
T-82 Given persist property differences / then names (never values) are printed, at most 20, no failure.
T-83 Given composer name fixtures (qti present; only hwcomposer-3; neither with a scan hit; none) / then the right service is restarted or F-13; given `C_OLD` empty / then `SLEEP 1`; given the AIDL vintf file / then `service check` is used, else `lshal`.
T-84 Given no resetprop / then the log line, no failsafe; given a baseline with and without each `crashrecovery.*` name / then `RESETPROP -n <name> <value>` or `--delete`, and the two zero writes.
T-85 Given `am` answering `RUNNING_UNLOCKED` at t = 8 / then success at t >= 28 with the same pid; `am` unknown plus a launcher process / then up; the system_server pid changing at t = 20 / then F-22; never up / then F-24 at t >= 180; two pids for 3 s at the start / then no failure.
T-86 Given `session/wifi.state` and an executable `wifictl` in the runtime / then `RUN timeout 10 ... wifictl restore ...` before the composer restart; a failing one / then no failsafe.
T-87 Given `clocks.set` absent / then no clock writes; a `base/clocks` node outside the allow list or with `..` / then skipped; `clocks.set` removed after. Given `clocks.set` present and `base/clocks` missing / then one line says the limits could not be put back, and `clocks.set` is removed.
T-88 Given the return's stdout is `return.log` / then each line appears once in it; otherwise once in stdout and once in the log.

### Cross-cutting
T-89 Given the whole suite under dash, bash and (when installed) mksh and `busybox sh` / then it passes in each.

### Launcher delivery and dev script
T-90 Given `asoft_launcher.sh.in` / when read / then LF only, no `#!` line, every `@...@` token is one of the eight of R-3.7 and each of the eight appears at least once.
T-91 Given a fake phone with an apk file at `/data/app/~~x==/com.asoft.ios.dev-y==/base.apk` and a fake `app_process` that prints three lines (one with a CR and a control character) / when the dev script runs `bootscreen <apk> 30` / then the fake got `CLASSPATH` and the arguments of R-13.4, each of its lines is one cleaned `| ` row, the closing line is `@@OK bootscreen`, exit 0.
T-92 Given each of: seconds 9, 61, `abc`; an apk path with `..`, with a space, of another package, a link, a missing file; an open session (state `running` of this boot); no `app_process`; uid 0 with the test variable; an unknown verb; no verb / when the dev script runs / then usage errors exit 3, the others `@@REFUSED` exit 2, and the fake `app_process` was not run.

## 11. What the phone proved, and what a PC test can protect

"Yes" = a PC test protects the requirement. "Trace" = a PC test protects the order and the commands, not the effect. "Phone" = only a phone shows it. "Unproven" = not yet shown on the phone even with the old scripts.

| Behaviour proven on the phone with the old scripts | Requirement | PC test |
|---|---|---|
| The way back is armed and verified before Android is touched; a fault ends with `failed` and nothing stopped | R-6.4 | Trace (order, outcome); the real helpers' liveness: phone |
| Stop lock and `stopped` mark close the return-during-switch race (2026-11-12 11:04) | R-6.6, R-6.20, R-7.9 | Trace + snapshots for the order; the real race: phone |
| `remount,bind,ro` needs both paths (512-byte `/proc/mounts` line, S25 Ultra) | R-1.6.3, R-6.31.6 | Trace only (the failure itself: phone) |
| Busybox copied into the stage before `/data` is covered | R-1.6.4, R-6.3.4 | Trace only; that the copy runs after the cover: phone |
| The `:`-with-redirection pitfall ends the script (mksh) | R-1.6.2 | Lint (yes); the behaviour: phone, or mksh on the PC |
| toybox `tr` never ends on a dying process's cmdline | R-1.6.5 | Lint for the pattern; the hang: phone |
| 32-bit arithmetic wraps on sizes of several GB | R-1.6.1 | Lint + sparse-file test prove awk is used; the wrap itself: phone only (a PC shell counts in 64 bits) |
| Android's `reboot` blocks once `sys.powerctl` is set; KernelSU busybox has no reboot | R-7.39 | Trace (background, order); the blocking: phone |
| Software watchdog: record system_server's fds, `V`, feed every 2 s | R-6.6.2, R-6.6.10, R-6.23 | Yes for logic and cadence; the panic it prevents: phone |
| Clock limits (cpufreq_limit, scaling, GPU) lifted and put back in reverse; saved max = cpuinfo max | R-6.10, R-6.14, R-7.17 | Yes for files, order, allow list; the effect: phone |
| The stop loop's cadence (0.5 s / 2.5 s) keeps zygote down | R-6.22 | Trace for cadence; the effect: phone |
| Chatter tolerance 0.5 s, REPEAT is not a release | R-6.17 | Yes (fixtures); the real rocker: phone |
| Poll of `getevent -pl` survives a device grab | R-6.18 | Yes for logic; the grab: phone |
| Watcher: reasons, limits, wakelock refresh, state words | R-6.15 | Yes |
| Engine command line, environment, oom 500, own cgroup, namespace-only unshare | R-6.31 | Trace; kernel effects: phone |
| The view of `/data` from four folders (D11) | R-6.31 | Trace for order and commands; real mount semantics (`--move` vs rbind, tmpfs, ro): Unproven, phone only (first proven at K1) |
| Return kills by namespace and cgroup; 20 s TERM; Proof 1 re-kill for 30 s (D-state process) | R-7.13, R-7.20 | Yes for logic (fake `immortal`); real D state: phone |
| Nothing unmounted; no mount table shows the stage; added mounts on Android's partitions | R-7.20 | Yes (fake mountinfo); real tables: phone |
| surfaceflinger exempt, other daemons identical | R-7.20 | Yes |
| Boot counters put back in memory (a Play update once rolled back) | R-7.22 | Trace; the rollback: phone |
| Display composer and surfaceflinger restart, audio and zygote's `onrestart` list by hand, the phone's zygote restart triggers | R-7.23 to R-7.25a | Trace and wait logic; service behaviour: phone |
| Android recognised as back: one system_server pid, unlock or launcher, 20 s more | R-7.29 | Yes for logic (fake `am`, `pidof`); real timing: phone |
| Guard with per-step limits and an overall limit | R-7.35 | Yes (virtual time); a real hang: phone |
| Reboot procedure with its fallbacks | R-7.39 | Trace; whether each fallback works: phone |
| USB watcher branches, repairs off by default | R-6.27, R-7.27 | Yes for logic; hardware: phone (repairs were never run on the phone) |
| Boot screen start conditions; display helper start | R-6.24, R-6.28 | Trace; drawing and layers: phone |
| Late-start window of the engine (state read through descriptor 3) | R-6.31.8, R-6.31.16 | Yes for the logic; a real race: Unproven |
| `running` only from `starting`; lock check and repair | R-6.7.7 | Yes for a lock that is there before; a lock that appears right after `running` was written: phone |
| Session open rule, status rows, logs and logfile | R-2.7, R-4.4, R-4.11, R-4.12 | Yes |
| Answer format and exit codes | R-4.2, R-4.13 | Yes |
| LF-only files; `#!/system/bin/sh` | R-1.5 | Yes |
| Preflight numbers (battery, temperature, 2 GiB, 64 MiB, ELF bytes) | R-5 | Yes |
| A return never refuses on a phone, even with the test variable set | R-7.3 | Phone only (the rule looks at the real `/system/build.prop`) |
| mksh dialect of every construct | R-1.5, R-1.6 | Partly: yes with mksh installed on the PC; otherwise phone |

## 12. Open points

### 12.1 Decisions made where the inventories left something unclear

O-1 `status` has no `ready` row. Readiness needs the engine path and ABI, which only `preflight` and `start` receive (D5). The app's status reader must drop the old `ready`, `runtime` and `image` rows and parse the JSON pass-through (R-4.4) instead.
O-2 The watcher's phase-1 limit is 120 s, not 60 s (D13): the waits inside steps 2 to 4 add up to 60 s by themselves. A stuck session before the stop is caught earlier by the session's own bounded waits (`failed` ends phase 1 at once).
O-3 Step limits of the return are 90, 45, 120, 45, 290 s and the overall guard 660 s (old: 90, 45, 75, 45, 290 and 600). Reason: step 3's own waits add up to about 98 s at their maxima and would let the guard restart a phone that was merely slow; the new sum, 590 s, stays under the new overall limit.
O-4 The log id `switch` becomes `start` (the file is `start.log`), and `watchdog_feeder.log` becomes `control/feeder.log` with id `feeder`. The app's id check and titles must follow. Rows and answer kinds are unchanged.
O-5 `base/wifi_on` is dropped: the old return never read it. interface.md asks for a Wi-Fi restore in the return only through `wifictl restore` (R-7.15), which is included, optional and never a failsafe.
O-6 `control/state` is rewritten in place and readers re-read an empty file once after 0.1 s (R-1.6.14). Needed by the descriptor guard (R-6.31.8, R-6.31.16), which replaces the old read of `/data/control/state` that the new `/data` view makes unreachable. Residue: a return that finishes between the outer's check (R-6.7.6) and the inner's last read could still leave a guest behind; the window is a few instructions; the next preflight (R-5.12) and the next return's Proof 1 would catch leftovers.
O-7 The view of `/data` (D11): a 1 MiB tmpfs on `view/`, four binds, two read-only remounts, then the view put over `/data`. Whether a mount move or a recursive bind works best on the S24/S25 is not known: both are allowed, the cover must be the last mount. This sequence has never run on a phone (first proof at K1). The tmpfs size, `mode=0755` and the `nosuid,nodev` options are choices.
O-8 `/proc/self/ns/mnt` of the session and of the return are compared with PID 1's; the busybox copy `bin/busybox` stays in our stage between sessions (about 1 MB), replaced at each start.
O-9 `put` refuses while a session is open (scripts are never replaced under a running session). The root script cannot check the scripts' hashes at `start` (no hash arguments exist): it checks ownership only; the app compares the hashes `status` reports (R-4.4 item 2) before it calls `start`.
O-10 JSON pass-through (R-4.4 item 6): bytes above 127 become `?`, LF, CR and tab become spaces, chunks of 1000 bytes. The app uses only ASCII fields (`xnuhost`, `session_abi`, `image_formats`, `format`, `version`, `build`, `device`); a non-ASCII value there would arrive altered.
O-11 Assumptions about the set that interface.md section 3 does not spell out: `runtime.sha256` and `image.sha256` list `runtime.json` and `manifest.json` themselves; `image.ids` lines are `<dev>:<inode>:<size>:<mtime> <name>`. If the staging side writes otherwise, R-2.6 changes.
O-12 Image format against `image_formats` of the runtime is not checked in shell (it needs JSON): the app checks it before it calls `start`.
O-13 The USB repair marker `usb-repair` and `ASOFT_USB_REPAIR=1` are kept (repairs were never run on a phone); the app has no way to set them. `ASOFT_VERIFY_IMAGE=1` and `ASOFT_BOOTSCREEN=0` are for manual runs and the dev script only: `start` clears the environment.
O-14 The boot screen's limit is the constant 1800 s (old: an environment value never validated).
O-15 `ASOFT_TEST_ROOT` is ignored by the return on a real phone (it never refuses there), detected by `/system/build.prop`; the other scripts refuse as root.
O-16 The display helper's command line (`--session <stage>/session --takeover --wait 60`) and `session/display.sock` are not in interface.md sections 3 to 6 and 8; they come from the old behaviour on the phone. The `--session` value is our session folder's real path.
O-17 The set's `session/` folder is not used at all (D11); the set needs only `runtime/`, `image/` and the lists, and `data/` (made when missing).
O-18 The old "another project's stage mounted" check is gone: only our stage and the set are checked.
O-19 Layer emulation details of R-9.4 (wakelock effect, `view/`, fake pids, namespace numbers `4026531841` and `4026539999`, the hook names) are our choices so that one fake phone can run the whole timeline; a test author may add switches if the behaviour here stays.
O-20 `close_for_return` texts and the other user-facing wording are the implementer's; only the facts listed must be conveyed. The log line prefix is one format for all our logs (the old return used time only).
O-21 The shell that runs a helper is `/system/bin/sh`, written into every launch command; in test mode `ASOFT_TEST_SH`.
O-22 `cgroup.kill` is assumed to exist (cgroup v2); without it the namespace scan alone ends the session, as before.
O-23 The key devices are found from `getevent -pl` text (the device path before a volume-key line). A device with only one volume key is still listed.
O-24 A `start` while another start is still running: the preflight's "no session left" check refuses once `control/state` exists; two starts in the same instant are not specially guarded.

### 12.2 Where the inputs contradict each other or interface.md

C-1 DESIGN-DECISIONS D2 says our session folder is mounted over the set's empty `session/`. D11 (PROGRESS) replaces it with a private tmpfs view. This specification follows D11; the set's `session/` is unused.
C-2 interface.md section 4 says the whole stage is bound over `/data`. D11 shows the guest only `runtime`, `image`, `data`, `session`. That agrees with the engine's command line, which names only those four.
C-3 interface.md section 3 puts `switch.log`, `control/display.log`, `control/watchdog_feeder.log`, `logs/` in the engine's stage; ours are in our stage under other names (O-4).
C-4 interface.md section 6.3 lists surfaceflinger among the daemons that must be "as they were". The return that was proven on the phone restarts the display composer and surfaceflinger on purpose and exempts surfaceflinger's pid. This specification follows the phone (R-7.20 item 7, R-7.23, R-7.24).
C-5 interface.md section 6.2 gives `wifictl restore /data/local/tmp/oneios/session/wifi.state`. Our session folder is `/data/adb/asoft-ios/session` (R-7.15).
C-6 interface.md section 8 lists nine boot stages; the app's parser and the old behaviour add the kernel line `OneiOS Data: first start` / `unpacking the seed` between root mount and launchd (R-8.2).
C-7 interface.md section 5 names `ONEIOS_RETURN_MAX` as the dead-man timer of the switch; here it is the watcher's argument `<returnMax>` and is not in the engine's environment (D13).
C-8 The old inventories and PROGRESS D12 are consistent with each other on the facts used here; the one difference is that the old return never read `base/wifi_on` although the switch wrote it (O-5).
C-9 The app's current `RootedStatus` and `RootedLogs` parse rows (`runtime`, `image`, `ready`, log id `switch`) that this specification replaces (O-1, O-4).

## 13. The dev script

R-13.1 `asoft_dev.sh` belongs to development builds of the app. It is never staged on the phone: the app sends `set -- '<verb>' '<arg>' ...` as a first line followed by the script's text as the command of one `su -c`. So the script takes its verb and arguments from `$@`, has `#!/system/bin/sh` as its first line like the others (LF only), reads nothing from standard input and writes nothing to the stage. It has no layer block: it changes nothing on the phone that outlives it.

R-13.2 Answers and exit codes are those of R-4.2 and R-4.13. With `ASOFT_TEST_ROOT` set and uid 0 it refuses as in R-4.3.1 (exit 3); without it and not uid 0: `@@REFUSED` not root, exit 2. In test mode paths are prefixed with `$T` and commands are found with `$T/bin` first in `PATH` (R-9.2).

R-13.3 One verb: `bootscreen <apk> <seconds>`. Shapes (usage errors, exit 3, `@@REFUSED usage: bootscreen <apk> <seconds>`): `<apk>` is a plain path (`[A-Za-z0-9._/=~+-]`, no `..`, at most 300 characters) that matches `/data/app/*/com.asoft.ios*/base.apk`; `<seconds>` is a decimal 10 to 60. An unknown or missing verb is a usage error too.

R-13.4 Refusals (exit 2), in this order: the apk is not a regular file or is a link; a session is open by rule (a) or (b) of R-2.7 (the boot screen draws over whatever is on the panel: never during a session); `/system/bin/app_process` is not executable. Then it runs
`CLASSPATH=<apk> /system/bin/app_process /system/bin com.asoft.ios.RootedBootScreen <apk> <stage> <seconds> alone`
with standard input from `/dev/null` and standard error joined to standard output, under `timeout <seconds + 15>` when a `timeout` command exists. In test mode `<apk>` is written `$T<apk>` and `<stage>` is `$T/data/adb/asoft-ios`; on a phone `<stage>` is the stage path. Every line the program prints becomes one row `| <line>` (CR and other control characters except tab removed, cut at 400 bytes, at most 4000 rows). The program's exit status is not an error. Closing `@@OK bootscreen`.

## 14. One setup: the app's own image set and Data store (B)

Decided by the user on 2026-11-24 (option B of the side notes' `rooted-one-setup-options.md`): the rooted mode uses the
image set and the Data store the app's own setup made for iOS 27 without root, and a runtime that root copies from the
app into its own stage. Nothing under `/data/local/tmp/oneios` is read, checked or used any more. Where this section and
an earlier rule differ, this section holds; the rules it does not name stay as they are.

R-14.1 Places.
- `<app>`: the app's data folder, `/data/data/<package>`, named by the stage file `bin/app.path` (R-14.4).
- The runtime: `<stage>/runtime` (root's, R-2.1), with its list `<stage>/runtime.sha256` (root's). Put by `runtime`
  (R-14.5).
- The image set: `<app>/files/hosted27/image` (the app's, R-14.2). Its lists `<stage>/image.sha256` and
  `<stage>/image.ids` (root's, the forms of R-2.6) are made by `image-list` (R-14.6).
- The Data store: `<app>/files/hosted27/run/data` (the app's). The same folder the rootless mode uses; the engine holds a
  `flock` on `<data>/xnuhost.lock` for as long as it runs (its own rule), so two engines never open the store at once.
- R-2.6's paths `<set>/runtime`, `<set>/image`, `<set>/data`, `<set>/runtime.sha256`, `<set>/image.sha256`,
  `<set>/image.ids` become the ones above, everywhere (preflight R-5.5 to R-5.8, the binds of R-6.31.5, the re-check of
  R-6.31.7a, `status` R-4.4.5 and 6).

R-14.2 "The app's". The app's uid and gid are the owner and group of `<app>` (`stat -c '%u %g'`). `<app>` must be a real
directory, not a link, whose uid is 10000 to 19999 (Android's range for apps of user 0) and whose permission bits are
exactly 0700 (no group and no other permission at all: nothing of another uid can then reach anything below it; on the
phone `files/` is 0771 and `files/hosted27` 0777, which is why the rule sits on `<app>` and not below it). Its parent
`/data/data` must be a real directory owned by uid 0 or 1000 with no other-write bit. Below `<app>` a path is the app's
when it is not a link and its owner is the app's uid (group and mode bits are not checked there). A failed `stat` is
"not the app's". It applies to: every folder from `<app>` down to the image folder and the data folder, every folder
below the image folder, every file the image lists name, and the data folder itself (not its content: the engine and
the guest write there). In test mode the app's uid is whatever owns the fake `<app>` and the range check is skipped;
tests make "another owner" through the layer (fixtures under `$T/.asoft/`, R-9.3: `other_owner`, `app_uid`).

R-14.3 What stays root's: the stage and everything in it, `<stage>/runtime` and every folder and file below it, the three
lists, `bin/app.path`. R-2.1 unchanged for them.

R-14.4 `put app.path <bytes> <sha256>` (R-4.6 with one more name). Content: one line (an LF at its end allowed) matching
exactly `/data/data/com.asoft.ios` or `/data/data/com.asoft.ios.dev`, 1 to 64 bytes. Mode 0600. `status` adds
`@@RESULT script app.path <sha256|none>` after `boot.path`.

R-14.5 `runtime none` (new verb; the word is the identity switch, R-14.9). Refuses when a session is open (R-2.7), when
`bin/app.path` is missing or not root's, or (usage, exit 3) when the word is not `none`. The source is the app's folder
`<app>/files/rooted/runtime` with its list `<app>/files/rooted/runtime.sha256` (lines as R-2.6; the app's, R-14.2, as
is every folder below the source and every listed file). Refuse (exit 2, nothing changed in the stage) when: the list is
missing, empty or has a malformed line (first three line numbers); `runtime.json` is not among the names; a name is
`xnuhost.conf` or ends in `/xnuhost.conf`; a non-directory entry of the source is not listed (first three) or a listed one
is missing, a link or not a regular file; more than 256 names or more than 268435456 bytes in all. Then:
1. Remove a leftover `<stage>/runtime.new` and `<stage>/runtime.sha256.new`. Make `<stage>/runtime.new` (0700).
2. Copy each listed file to `runtime.new/<name>` (parent folders 0700), owner 0:0, mode 0700 when its source has the
   user-execute bit, else 0600. Hash each copy: a SHA-256 that differs from the list's: remove `runtime.new`, `@@FAILED`.
3. Write the list to `runtime.sha256.new` (0600), then: remove `runtime.old`; rename `runtime` to `runtime.old` when it
   exists; rename `runtime.new` to `runtime` and `runtime.sha256.new` to `runtime.sha256`; remove `runtime.old`.
4. Rows: `@@RESULT runtime <n files> <bytes> <sha256 of runtime.sha256>`; `@@OK runtime`.
`status` adds `@@RESULT runtime-list <sha256 of runtime.sha256|none>` after the `runtime present|none` row, so the app can
see whether the stage holds the runtime it carries.

R-14.6 `image-list` (new verb). Refuses when a session is open, when `bin/app.path` is missing, when the image folder is
missing or not the app's, when a folder below it is not the app's, when an entry below it is a link or neither a regular
file nor a folder (name it), when a name breaks R-2.6's name rule, or when `manifest.json` is missing. Then, for every
regular file below the image folder in `LC_ALL=C` order of its name: `@@STEP <name>` and its SHA-256 and id
(`stat -c '%d:%i:%s:%Y'`), written to `<stage>/image.sha256.new` and `<stage>/image.ids.new` (0600), renamed over the old
lists at the end; a file that changed during the run (its id before and after its hash differ): remove both `.new`,
`@@FAILED`. Rows: `@@RESULT image-list <n files> <bytes>`; `@@OK image-list`. It hashes the whole set (17.9 GB: minutes);
the app gives it 30 minutes. `status` adds `@@RESULT image-lists present|none` after `image present|none`.

R-14.7 The Data store before a session. In the preflight (with R-5.5): the data folder must exist, be a real directory and
the app's (refuse: the Data store folder is missing or not the app's; the app makes it before Start). The session records,
before its first mount (in step 4, before the inner is spawned), `control/store.owner`: one line `<uid> <gid> <context>`,
the data folder's owner, group and SELinux context (`stat -c '%u %g %C'`; where `%C` is not supported, the first field of
`ls -Zd`; a context that is empty or holds characters other than letters, digits and `_ : , .` is a failed recording);
a failed recording ends the session before the guest starts (state `failed`, the return as for a failed start).
`control/store.given` is removed at the same time.

R-14.8 The give-back. The engine writes as root, and files it makes carry root's owner and a context without the app's
categories; the app could no longer open its own store. So, after Proof 1 has passed (no session process and no mount
left, R-7 step 2) and before Proof 2 (step 3): when `control/store.owner` exists and the data folder is a real directory,
not a link: `chown -R -h <uid>:<gid> <data>` and `chcon -R -h <context> <data>` (through the layer; toybox's or the
busybox's), then write `control/store.given`. A failure is logged and is not fatal (Android comes back either way): the
stage then owes the give-back. Print `the Data store was given back to the app (<n> entries)` or why not. Limit 60 s.
`store-fix` (new verb): when no session is open and `control/store.owner` exists without `control/store.given`, does the
same and answers `@@RESULT store given`; nothing owed: `@@RESULT store none`; `@@OK store-fix`. It is what the app runs
after a failsafe restart (the return did not run then) or a give-back that failed. `status` adds
`@@RESULT store owed|given|none` after the session row (owed: `store.owner` without `store.given` and no session open).

R-14.9 Identity. The runtime this mode stages never holds an `xnuhost.conf` (R-14.5 refuses one): the engine then
presents the same identity in both modes, the one the image set's own configuration files give (`image/xnuhost.conf`,
`image/overlay/userland/xnuhost.conf`, read by the engine in either mode). The verb's word is the switch: `none` is its
only value today; another identity is the user's decision and needs a new value and its rules here.

R-14.10 The return's searches. Proof 1 (and R-5.12's "a mount under the stage") also count a mount whose mount point
(field 5) is under `/data/data/<package>/files/hosted27` or `/data/user/0/<package>/files/hosted27`, or whose root
inside its filesystem (field 4) is under `/data/<package>/files/hosted27` (`/data/user/0` is a bind of the `/data`
filesystem's `/data` folder, so `/data/data/<package>/...` is `/data/<package>/...` in field 4; read on the S25).
`/data/local/tmp/oneios` stays in the searches. The package is the last part of the path in `bin/app.path`; with no
usable `app.path` only the stage and the old set are searched. With R-14.13 the searches cover both systems' folders,
`files/hosted27` and `files/hostedmac`, whichever system `bin/guest.set` names now (a session of the other one may be the
one that never returned).

R-14.13 The system (macOS beside iOS 27). The app runs a second system in the hosted mode, macOS, whose set and store are
`<app>/files/hostedmac/image` and `<app>/files/hostedmac/run/data` (the same layout as iOS 27's under `files/hosted27`;
the set carries its own kernel collection, device tree and `xnuhost.conf`, so the engine's command line is the same).
Which one a session takes is the stage file `bin/guest.set`:
- `put guest.set <bytes> <sha256>` (R-4.6 with one more name, 1 to 16 bytes, mode 0600): exactly one line, `hosted27` or
  `hostedmac` and its LF; anything else is a refusal that leaves the old file. Refused also when the word differs from
  the stage's (no file: `hosted27`) while the Data store is owed (R-14.8: `control/store.owner` without
  `control/store.given`): a store is given back to the system whose session left it, before another is chosen.
- `app_load` (the layer) reads it after `app.path`: no file is `hosted27` (a stage from before this rule); a file that is
  a link, not root's, unreadable or holds another word makes `app_load` fail as a bad `app.path` does (no app folder at
  all). `<set>` is the word; IMG and DATA are `<app>/files/<set>/image` and `<app>/files/<set>/run/data`.
- The image lists of R-14.6 are per system: `<stage>/image.sha256` and `<stage>/image.ids` for `hosted27` (as before),
  `<stage>/image-<set>.sha256` and `<stage>/image-<set>.ids` for another. `image-list`, the preflight (R-5.8) and
  `status` use the chosen system's pair, so switching systems does not list a set again.
- `status` adds `@@RESULT script guest.set <sha256|none>` after `port.conf`, and `@@RESULT set <word|none>` (none: no
  usable app folder) before the `runtime` rows; the `image` and `image-lists` rows are the chosen system's.
- The app puts `guest.set` with the scripts (the start and Set up of a system put its word), except for `store-fix`,
  which keeps the stage's.

R-14.12 Details the scripts decide (where the sections above leave them open).
- Verbs: `runtime <word>`, `image-list` and `store-fix` find the tools and the stage's parent like every verb (R-4.3.4);
  a wrong number of arguments is a usage error with the shapes `runtime none`, `image-list`, `store-fix`.
- `put app.path` allows 1 to 64 bytes; a longer length is a usage error, as for `boot.path`.
- `runtime none`: the app's list is made normal when it is written (`<hash>  <name>`, two spaces, in the source list's
  order); the list file itself must also be the app's; a folder below the source that is not the app's is a refusal.
- `image-list`: names are taken from `find` and sorted with `LC_ALL=C`; a name that holds a newline or a space is a
  refusal by the name rule. The hash of every file goes through the layer's `a_sha256` (test mode: a `RUN sha256sum
  <path>` trace line, so a hook can change the file after it was looked at); the same for the copies of `runtime none`.
- `store-fix` answers `@@RESULT store none` (not a refusal) when nothing is owed, when a session is open, and when the
  store is already given; the number of entries is one `@@STEP`.
- The give-back of the return writes the step `give the Data store back` with the limit `60` into `return.step` and
  `return.watch` (the guard's limit), prints no banner, and does nothing but one line when `control/store.owner` is
  missing. `control/store.given` holds the epoch.
- `status` rows: `runtime`, `runtime-list`, `image`, `image-lists`, the two `json` rows, `session`, `store`, `outcome`;
  `store given` means `store.owner` and `store.given` both exist.
- The session refuses (exit 2, before `control/` exists) when `bin/app.path` is not usable; the inner shell dies then.
  The session never makes the Data store folder.
- `control/store.owner` is read with `stat -c '%u %g %C'`; when the third field is empty or has other characters than
  R-14.7 allows, the first field of `ls -Zd` is tried before the recording fails.

R-14.11 Tests (added to section 10).
- T-B1 `put app.path` accepts both packages and refuses any other path, a second line, 65 bytes.
- T-B2 `runtime none` on a good source: the stage's runtime equals the source, owner/mode as R-14.5, list in place, rows;
  the old runtime is gone. Each refusal of R-14.5 (list missing/empty/malformed, no runtime.json, an `xnuhost.conf` at the
  top and below, an unlisted file, a listed file missing, a link, a file of another owner, a folder of another owner, a
  session open, word not `none`) leaves the stage's runtime as it was. A copy whose hash differs (the
  layer can corrupt one) is `@@FAILED` and leaves the old runtime.
- T-B3 `image-list` on a good set: both lists in R-2.6's forms, sorted, rows; refusals (a link, a FIFO, a bad name, no
  manifest, a folder of another owner, a session open); a file whose id changes during the run is `@@FAILED` and leaves the
  old lists.
- T-B4 preflight: passes against the new places; refuses an image file of another owner, a missing data folder, a data
  folder that is a link, `<app>` of uid 9999 (range) or of mode 0755, and an image file whose id differs from `image.ids`.
- T-B5 session: the binds of R-6.31.5 name the new sources; `control/store.owner` is written before the inner spawns; a
  failed context read ends the session as `failed` before the guest.
- T-B6 return: after Proof 1 the trace has `chown -R -h <uid>:<gid> <data>` then `chcon -R -h <context> <data>`, then
  `store.given`; a failing chown is logged and the return goes on; Proof 1 refuses on a mount under the app's image folder
  (by mount point and by root-in-filesystem).
- T-B7 `store-fix` (owed, given, none, session open) and the `status` rows of R-14.4 to R-14.8.
- T-B8 `put guest.set` (R-14.13): accepts `hostedmac` and `hosted27`, refuses another word, no LF, two lines, an empty
  line, 17 bytes (usage); the `status` rows `script guest.set` and `set`, and the chosen system's `image` rows.
- T-B9 `put guest.set` refused while the store is owed and the word changes (allowed for the same word and once given);
  a `guest.set` that is a link or holds an unknown word leaves no app folder (`set none`, `image-list` refuses).
- T-B10 with `hostedmac`: `image-list` writes `image-hostedmac.*` and leaves iOS 27's lists; the preflight checks macOS's
  set against them (a changed file refuses); the inner binds name `files/hostedmac`.
- T-B11 the preflight's mount search (R-14.10) counts a mount of either system's folder.
- T-S1 The return's screen (R-7.14a): started once at step 1 with the word `back`, before the session's processes are ended; asked to leave and killed before the composer restart; the session's boot screen is ended as before.
- T-S2 Not started, one line each, the return still in place: no runtime variables, `ASOFT_BOOTSCREEN=0`, no `boot.path`, another apk, `..`, no apk, no `app_process`.
- T-S3 A failsafe restart ends it in step 1 of the reboot procedure.
- T-S4 A framework that is running (the session never stopped it): not started.
- T-32 also: Android's runtime variables with plain values reach the return (R-4.10).

R-14.13 `remove` (new verb, no argument). Deletes the stage folder (the fixed path, nothing from the input) and nothing else: the
app's image set and Data store are not in it. No stage: `@@RESULT stage none`. Refuses (exit 2, nothing changed, one line) when
a session may be alive: `control/state` says starting, running or returning for this boot (R-2.7), a pid listed in
`control/*.pid`, `control/keys/pids` or `session/xnuhost.pid` is alive (a list written in another boot is not looked at; the return leaves the pid files, so a pid counts only while its command line holds one of `asoft_session.sh`, `asoft_return.sh`, `RootedBootScreen`, `oneios-display`, `OneiOSDisplay`, `xnuhost`), or
any process table shows the stage as a mount point or as the root of a mount. A Data store still owed to the app is given
back first (as `store-fix`; when that fails the stage stays: `@@FAILED`). Answers `@@RESULT stage removed <bytes>` (`unknown`
when `du` gave none) and `@@OK remove`. The app runs it from the rooted screen's menu and then keeps the start mode without root.

## 15. The port file: the phone's own names (D2)

Decided with work package D2 of the device-ports plan, 2026-11-25. The scripts no longer name a node, a service or a
package that belongs to one make of phone: they read it from one flat file, `port.conf`, which the app writes for the
phone it runs on. No script keeps a list of phones (R-1.7 was removed 2026-12-09). Where this section and an
earlier rule differ, this section holds; the rules it does not name stay as they are. The file's other keys (the
panel, thermal, battery, brightness, sensor, touch, haptics, GPU device, Bluetooth, Wi-Fi and modem tables) belong to
the engine; the scripts check that those lines are well formed, copy them on, and never act on them.

R-15.1 The file and its reader. One line per key, `key=value`, nothing else: no comment, no blank line, no quote, no
space around the `=`, LF line ends, an LF after the last line. Limits: 8192 bytes, 120 lines, a line of 650 characters,
a value of 600. A key is `<table>.<name>`, both parts `[a-z][a-z0-9_]*`, and is there once. A value is empty or made of
`A-Z a-z 0-9 _ . / : @ + , -` and holds neither `..` nor `//`. A list is its items split by `,`; an empty item is
dropped. A key that is not there means the same as an empty one. The scripts read the file with the layer's reader
(R-9.4's block, so the same text in every script that has one) and nothing else reads it: it is never sourced and never
evaluated; the shell sees its text only as data in a variable. The reader has these entries:
- `port_load <file>`: status 0 loaded, 1 the file is not a readable regular file (a link is not one), 2 the text breaks
  a rule above. On 2 `PORT_ERR` says `line <n>: <why>` for a rule of a line, or what is wrong with the file as a whole
  (empty, over 8192 bytes, no LF at the end). After any refusal nothing of an earlier or of this text is kept. A NUL
  byte, a CR byte and every character outside the value set count as a character that is not allowed.
- `port_has <key>` (the key is there, an empty value counts), `port_get <key>` (its value, nothing when it is not
  there), `port_list <key>` (the items, one per line), `port_dump` (the text as it was, with its last LF).
- `port_node_ok <value> <dir> <depth>`: the value is `<dir>/` and exactly `<depth>` names of `A-Z a-z 0-9 _ . -`, none
  of them `.` or `..`, no `//`, no `/` at the end. This is the shape check of R-15.4.

The reader takes at most 8194 bytes of the file, so a file of any size is refused without being read whole.

R-15.2 `put port.conf <bytes> <sha256>` (R-4.6 with one more name). Bytes is a decimal 1 to 8192. The same size and
SHA-256 checks as the scripts', then the whole text goes through the reader: a refusal removes `bin/port.conf.new`, leaves
the file that was there, and says `port.conf is refused: <PORT_ERR>`, so the app can show the line number. Mode 0600,
owner root. `status` adds `@@RESULT script port.conf <sha256|none>` after the `app.path` row (the file's checksum when
it is a regular file that is root's, else `none`), so the app can tell what to put. Like the scripts, the file is never
replaced under an open session.

R-15.3 The preflight and the start of a session read `bin/port.conf` (R-5, after the stage's scripts are checked and
before R-5.5's places). Each of these is a refusal, in this order, naming the fact:
1. no such file: the stage has no port.conf; set the mode up again.
2. not a regular file of root's (a link, a folder, a file others may write): bin/port.conf is not a regular file of
   root's; set the mode up again.
3. the reader says no: bin/port.conf is not usable (`<PORT_ERR>`); set the mode up again.
4. `port.format` is there and is not `1`: port.conf has format `<n>` and these scripts read format 1; update the app.
   (A file without the key is read as format 1.)
5. `port.device` or `port.soc` is empty or is not there, or is not equal to `ro.product.device` or `ro.soc.model` of
   this phone: port.conf is for another phone (it names device `<d>` with SoC `<s>`; this phone is device `<d>` with SoC
   `<s>`).

The preflight adds no row for the file. `--session` makes the same checks itself before it makes any folder (a refusal is
the log line `refused: <text>`, exit 2, nothing changed), with the properties as they are then. An unknown key is no
reason to refuse.

R-15.4 What the session takes from the file, once, after those checks and before the repeat of group B (R-6.1 item 2)
(`port_prepare`). Each key is looked at for the shape of its role before any node it names is read or written; a value
of another shape is never used, and one line names the key and the value. An empty key, an absent key and a bad value
all switch off what the key names, with one line each:

| Key | Role | Shape | Used by |
|---|---|---|---|
| `clocks.cpu_limit_dir` | write-restore | `/sys/devices/system/cpu/<name>`; the files `cpufreq_max_limit`, `cpufreq_min_limit` in it | R-6.10 item 1, R-6.14, R-7.17 |
| `clocks.gpu_cap` | write-restore | `/sys/kernel/<name>/<name>` | R-6.10 item 3, R-6.14, R-7.17 |
| `clocks.gpu_cap_table` | read | `/sys/kernel/<name>/<name>` | R-6.10 item 3 (the top word) |
| `gpu.sysfs` | read, and `max_gpuclk` written back | `/sys/class/<name>/<name>`; the files `max_gpuclk`, `gpu_available_frequencies`, `thermal_pwrlevel` in it | R-6.10 item 4, R-6.14, R-7.17 |
| `watchdog.devices` | write-feed | a list of `/dev/<name>`, the name 3 to 16 of `a-z 0-9 _`, starting with a letter | R-6.6.2, R-6.6.10, R-6.23 |

The return reads the four keys of R-15.8 and the three clock keys of this table (not `clocks.gpu_cap_table`).

R-15.5 The copies and the engine. After R-6.3.5 (`control/` and `session/` are made, the state is written) and before the
baseline (R-6.3.6), the file that was checked is written whole to `control/port.conf` and to `session/port.conf` (mode 0600, root's), from the
text the reader holds, not read again from the stage. When either cannot be written the session ends (exit 4) with a line
saying so and nothing of Android has changed. One line says that the file is copied, its `port.id` and its number of
lines; one more names the keys the scripts do not know (they are ignored). The engine is told where the file is by one
more name in the environment list of R-6.31.14 (and of T-51): `ASOFT_PORT=/data/session/port.conf`. Before the engine is
started, inside the cover, the inner shell reads `session/port.conf` through the reader once more; a file that is
missing, a link, or refused by the reader ends the inner shell with status 70 and the line `session/port.conf is not usable
(<why>); the engine is not started`. (An engine that does not know the variable ignores it.)

R-15.6 Clock nodes. R-6.10's baseline lines for the CPU limit files, the GPU cap node and the GPU's `max_gpuclk` are made
from `clocks.cpu_limit_dir`, `clocks.gpu_cap` with `clocks.gpu_cap_table`, and `gpu.sysfs`; the generic policy lines
(item 2) are not. A key that is off leaves its lines out. The cap's line needs both `clocks.gpu_cap` and
`clocks.gpu_cap_table` (no table, no top frequency, no line). The line printed after the baseline names `thermal_pwrlevel`
of `gpu.sysfs` when there is one; R-6.14's last two sentences read `limit_stat` of `clocks.cpu_limit_dir` and
`thermal_pwrlevel` and `max_gpuclk` of `gpu.sysfs`, under the folders' own names. The allow list of R-6.14 (the session's)
and of R-7.17 (the return's) is the same: the nodes `/sys/devices/system/cpu/cpufreq/policy<digits>/scaling_m??_freq`
(a number after `policy`, no further folder), `<clocks.cpu_limit_dir>/cpufreq_max_limit` and `.../cpufreq_min_limit`,
`<clocks.gpu_cap>`, `<gpu.sysfs>/max_gpuclk`, with a port key that is off or of the wrong shape allowing nothing, and
no node with `..` in it. A line of `base/clocks` that names anything else is skipped, whichever file it comes from.

R-15.7 Watchdogs. `watchdog.devices` replaces the two fixed names of R-6.6.2, R-6.6.10 and R-6.23. R-6.6.2 records a
descriptor target of system_server when it starts with one of the devices (`<device>*`). R-6.6.10 and the feeder write
`V` to each device of the list (in the file's order), then to each recorded node. The feeder's second list (the kernel's
active software watchdogs, R-6.23) is kept, and runs only when the key names at least one device. With no device named
(empty, absent, or every item of the wrong shape; the port the app makes up names none): R-6.6.2 searches with the two
usual names, `/dev/watchdog` and `/dev/softdog`, and records only targets of the shape `/dev/<name>`; what was recorded
gets `V` and the feeder (list 1 only), and one line says so. When system_server held neither: nothing is recorded,
nothing is written, no feeder is started, and one line says so. The feeder reads the session's copy (`control/port.conf`), else the stage's file; when neither is
usable it feeds only the nodes recorded in `softdog_nodes` and says so on its output.

R-15.8 The return reads `control/port.conf`, else `bin/port.conf` (R-7: before step 1, after the lock and the guard are
armed; the first file that is a regular file of root's and passes the reader is used, and each one that is not is
named in one log line). It never stops, fails or restarts the phone because of the file: when none is usable, every key
below is as empty, one line says so (the composer is searched by the shape of its name, no extra service is
restarted, the launcher and a second zygote only as the baseline recorded them (R-15.8a), only the generic policy clocks
are put back), and the return goes on. Items must have the shape of their kind (a service name: a letter, then `A-Z a-z 0-9 . _ -`, 4 to 80
characters; a package name: 2 to 7 parts split by `.`, each `[a-z][a-z0-9_]*`); an item of another shape is left out with
one line. One line says which file was read and what was taken from it.
- `back.composer` (at most 6 service names): R-7.23's first step tries them in order; the first whose `init.svc.<name>` is
  not empty is the composer; the search by the shape of the name is the same as before.
- `back.restart_services` (at most 6): R-7.25's loop restarts each that was `running` in `base/props`, then
  `media.tuner` (which is Android's own and stays in the script).
- `back.zygote_extra` (one service name): R-7.28's second zygote; restarted when a process of that name exists and
  `base/props` had its `init.svc.<name>` `running`. Not there, empty or not running at the switch: R-15.8a.
- `back.launcher` (one package name): R-7.29's launcher process counts as up, when the activity service does not answer,
  only for this package. Not there or empty: R-15.8a.
- `clocks.cpu_limit_dir`, `clocks.gpu_cap`, `gpu.sysfs`: R-15.6.

R-15.8a What the baseline gives where the port gives nothing (`return_detect`, at the end of the reader, with a port file or without one): `back.launcher` empty, absent or without a usable file: the package of `base/launcher` (R-6.14a) when it still has the plain shape (else one line says it is left out), else no launcher check. `back.zygote_extra` empty, absent or without a usable file: the first service, in `base/props` order, whose `init.svc.<name>` was `running`, whose name starts with `zygote`, is not `zygote` or `zygote_secondary` and has the shape of a service name; later ones are named and left out; none: no second zygote. The port's values win where they are given, except a `back.zygote_extra` whose `init.svc.<name>` was not `running` in `base/props` (a port written on another Android version or ROM): one line says so and it counts as not given, so the baseline is searched. One line each says which value is used and where it came from (`the port's back.launcher`, `the home app recorded at the switch (base/launcher)`, `the port's back.zygote_extra`, `a zygote service that ran at the switch (base/props)`) or that there is none. These values are used from then on exactly as the port's would be (R-7.25a leaves them alone, R-7.28 restarts the zygote, R-7.29 counts the launcher).

R-15.9 Names. No script names a node, service, package or interface that belongs to one make of phone, except: the names of files inside the folders the port file gives (`cpufreq_max_limit`, `cpufreq_min_limit`,
`limit_stat`, `max_gpuclk`, `gpu_available_frequencies`, `thermal_pwrlevel`); the generic kernel and Android names the
searches rest on (`/sys/devices/system/cpu/cpufreq/policy*`, `media.tuner`, the words `hwcomposer`, `display.composer`
and `graphics.composer`, the control file `softdog_nodes`); and the log filter of R-7.13, which only decides what the
log shows. T-05's search covers the three scripts.

R-15.10 Log lines the file causes (the words are the implementer's, the facts are not): in the session, one line per
key that is off (naming the key and whether it is empty or not there), one per value of the wrong shape, the line of
R-15.5, and the line that no watchdog is fed; in the return, the line of R-15.8 and one per unusable file; in the
feeder (its output, not a log it keeps) the line of R-15.7. The preflight prints only its answer lines.

R-15.11 Tests (added to section 10; the fake phones' stage file `bin/port.conf` is the S25's golden file for the S25 and
the same text with its three id lines for the S24; a made-up make "acme" has nodes of other names and its own file).
- T-100 The reader on good text: every key of the golden file reads back; empty values, keys that are prefixes of other keys,
  an empty list item; the limits are inclusive (120 lines, a value of 600, a line of 650, a file of 8192 bytes); the text is
  kept whole (`port_dump`); a later load replaces an earlier one.
- T-101 The reader's refusals, each with the line number and the reason: no `=`, a blank line, a comment, a space on
  either side of the `=`, an upper-case or other character in a key, a key that is not `<table>.<name>` (no dot, two
  dots, a digit first), every character outside the value set (a table), a CR, a NUL, `..` and `//`, a duplicate key (the
  second line is named), 121 lines, a line of 651, a value of 601, a file of 8193 bytes, a file with no last LF, an empty
  file; status 1 for a missing file, a folder and a link; nothing is kept after a refusal; nothing in the file is run.
- T-102 `put port.conf`: a good file lands with mode 0600 and the status row; a wrong hash, a short input, a longer input,
  a bad third line (the answer names line 3), a duplicate, a CR, no last LF, a NUL and 121 lines are refused and leave
  the old file and no `.new`; 8192 bytes is accepted, 8193 or 0 is a usage error; an open session, a `bin/` that is not
  root's and a leftover `.new` behave as for the scripts; another name is a usage error.
- T-103 `status`: the fifth script row, in the order of R-15.2, and `none` for a missing, a group-writable and a linked file.
- T-104 The preflight: each refusal of R-15.3 (missing, link, dangling link, group-writable, folder, empty, bad value with
  its line, duplicate with its line, CR, no `=`, another device, another SoC, empty or missing device or SoC, the S24 with the
  S25's file and the other way round, format 2) is one line and no rows; a missing format, an unknown key and missing
  clock, GPU, watchdog and `back.*` keys pass with the same answer as the plain file; the refusal comes before the runtime's;
  the root script's `preflight` verb passes it on.
- T-105 `--session` refuses the same, before anything of Android or the stage is touched.
- T-106 `--session` copies the file to `control/` and `session/` (equal, 0600, an older copy replaced); the line says
  `port.id` and the number of lines; unknown keys are named.
- T-107 `--inner`: the engine gets `ASOFT_PORT`; a missing, bad, linked or empty `session/port.conf` ends it with status 70
  and no engine.
- T-108 A phone of another make: base/clocks, the writes, the logged `limit_stat`, `max_gpuclk` and `thermal_pwrlevel`, the
  recorded and fed watchdog nodes all carry its names, and nothing is read or written under the S25's names, which are
  on the fake phone too.
- T-109 Each clock key empty, absent, set to another folder and of a wrong shape (a table of values) changes exactly what it
  names, with its log line; with all three off only the policy lines are left.
- T-110 `watchdog.devices` empty, absent, one device, the golden list, items of the wrong shape: what is recorded and fed,
  no feeder when nothing is named, the lines.
- T-111 The allow list: lines injected into `base/clocks` (other thermal nodes, `..`, a folder's other files, another make's
  nodes, the S25's names under a made-up port, a policy node with a further folder, a value that is not a number) are not
  written, in the S25's file, in the made-up make's and with the three keys off.
- T-112 The feeder: the session's copy wins over the stage's, a bad copy falls back to the stage's, an empty key feeds
  nothing (not even the kernel's list), recorded nodes are fed when the key is empty, no usable file at all feeds the
  recorded nodes and says why.
- T-113 The return reads `control/port.conf`, then `bin/port.conf`; the control copy wins; a bad control copy is named and
  the stage's file is read; the line says what was taken; the early path restores the clocks by the file too.
- T-114 The return never depends on the file: with no file, a bad file, a folder, a link, a group-writable file, an empty
  one, a huge one, one with CR or NUL, a too long value or no last LF in both places, it still ends in place, by the
  generic searches, with the one line; clocks of the port are not written, the policy clocks are; the failsafe table still
  holds without the file; a file that disappears while the return runs changes nothing.
- T-115 `back.composer`: a list in order, an item of the wrong shape, empty and absent (the search by shape), a name that
  beats the search, only the first six items.
- T-116 `back.restart_services` and `back.zygote_extra`: set, empty, absent, wrong shape, no process, not running at the
  switch; `media.tuner` still restarts.
- T-117 `back.launcher`: the package counts as up, another does not (the return restarts the phone at 180 s), empty and
  absent skip the check, wrong shapes are left out.
- T-118 The return's allow list: the port's nodes and the policy nodes are put back, in reverse order, nothing else is; each
  key off takes only its own nodes off; a wrong shape leaves its node alone; the S25's names are not written under the
  made-up make's file.
- T-119 `put port.conf` through the launcher (the app's way): a good file lands, a bad one is refused with its line number.
- T-120 to T-124 were the CPU limit watch's (R-7.43); removed with it on 2026-12-09.
- T-125 The inner's memory floor: no `ram-floor.dev` gives `4960M` and no line about it; a good file of a development
  build (`3584M`, and the ends `1536M`, `8192M`) is used and said; bare digits, out of range, a leading 0, a lower case m,
  other text, a trailing blank, an empty line, a link and a file others can write are not used and said; the release
  app never uses it.
- T-126 The phone's zygote restart triggers (R-7.25a), with the S25 Ultra's seven files: the five restarts, the tlc stop and
  the freezer write whose file is there are done after `media.tuner` and before `netd`, each said; the write whose file is
  missing is left out and said; a CR LF file and runs of blanks read the same; a service's `onrestart` and another
  trigger are not taken; the other partitions' folders and `hw/` count; a file in a deeper folder or outside them, and a
  trigger on another zygote state, do nothing and one line says none were found.
- T-128 to T-130 The session's `base/launcher` (R-6.14a): the role holder, the resolved HOME activity (CR LF ends), a bad
  role value that does not hide a good resolved one; the chooser `android`, a single part, eight parts, a leading digit,
  empty parts, blanks, `;` and `/` are not recorded and said, and the start goes on; seven parts are the most; no `cmd` on
  the phone; both commands run under `timeout 10` and a hang gives no file and no failure.
- T-131 to T-133 The return's launcher (R-15.8a): the port's `back.launcher` wins over the recorded one; the recorded one
  is used when the port's key is absent, empty or there is no port file, each said with its source; a recorded value of a
  bad shape is left out and said; none from either: no check (F-24 at 180 s).
- T-134 The second zygote from the baseline (R-15.8a) with the key absent, empty and with no port file: restarted once
  before `netd`; the port's name wins when it ran at the switch, else the baseline's is used (none there: none, said with the port's name); not running at the switch, `zygote_secondary`, other names and a bad shape give none;
  with two, the first is used and the other named.
- T-135 to T-138 The sweep (R-7.28a): a stopped non-oneshot service is started after zygote and before the return ends,
  with a line; a oneshot (also when another file defines it plain), one without a definition, one stopped at the switch,
  one still running and a name of the wrong shape are not started; CR LF files and the partitions' folders are read, a
  deeper folder is not; the return's own services, the port's, a composer by the shape of its name and what R-7.25a did are
  left alone and said; at most 12 are started (oneshots and missing definitions do not count), the rest are named; a start
  that does not take is said ("did not come up") and the return still ends in place; no stopped service gives one line.
- T-114 and T-116 also: with no port file, or the key empty or absent, the baseline's second zygote is restarted.
- T-127 Left out and said: a service not running at the switch, the return's own services (done once, by the return),
  `zygote*`, the port's composer and restart names, a bad or second name, other commands, a write outside `/dev` and
  `/sys`, with `..` or with a `${…}` word, a trigger with more conditions, the same restart in a second file; at most 16
  actions, the rest named.
- T-18 also: the fifth script row. T-23 also covers `put port.conf` through T-102. T-03 and T-04 cover the layer's new
  text like the rest of it.
