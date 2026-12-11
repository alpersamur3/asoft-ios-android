#!/system/bin/sh
# asoft_session.sh: the session script of ASoftware iOS's rooted mode (specification sections 5 and 6).
# One file, several modes. The root script and the session itself start them; nothing else does.
#   --preflight <xnuhost> <abi> <render>        read-only: may a session start on this phone now?
#   --session <xnuhost> <abi> <render> <returnMax>
#                                              the switch: baseline, arm the way back, stop Android's framework,
#                                              start the guest
#   --inner <xnuhost> <render>                 the guest's start inside its private mount namespace
#   --watch --keys --keys-poll --stop-loop --feed --usb-watch     the long-lived helpers of a session
# The way back is the return script (asoft_return.sh). The order of this script is its point: nothing of Android
# is touched before the way back is armed and checked.
umask 077
LC_ALL=C
export LC_ALL

# LAYER-BEGIN
#
# Acting layer (R-9.4 to R-9.6). This text is identical in every script that has
# a LAYER-BEGIN / LAYER-END pair; tools/apply-layer.sh copies it in from layer.inc.
#
# Rule: everything that changes the phone goes through the a_* functions below,
# and every wait goes through nap. On a phone each function does the real thing.
# With ASOFT_TEST_ROOT set (a fake phone, test mode) each one appends a line to
# $TD/trace instead and has the small effects of R-9.4, so that the script's own
# reads see them. Names starting with an underscore belong to this block.
#
# Variables this block sets for the script:
#   TEST       1 in test mode, else 0
#   TR         test root prefix (empty on a phone); every absolute path under
#              /data /proc /sys /dev /system /vendor /config is used as $TR<path>
#   TD         $TR/.asoft, the fake phone's private folder (test mode only)
#   SH         the shell for the script's own children (/system/bin/sh on a phone)
#   STAGE      $TR/data/adb/asoft-ios      STAGE_L  the same without $TR
#   MYUID      the invoking uid                  OWNER_UID  the uid a root's file has
#   BB         the busybox used for mount, setsid, nsenter (set by find_tools or
#              by the script after it copied the busybox); BUSYBOX, RESETPROP:
#              what find_tools found (empty when none)
#   SPAWN_PID  the pid hint of the last a_spawn
# awk: toybox has none (R-1.5). find_tools gives every script an awk: the system's own
# when one is on PATH, else a shell function that runs the busybox's. have_awk tells
# whether there is one at all (a script that must judge things with awk refuses when not).
# Other variables used by callers of this block: V_RUNTIME, V_IMAGE, V_DATA (the real paths the cover
# emulation of a_mount links to where no bind made the entry; app_load sets them, R-14.1).
# app_load (R-14.1) sets APP_L APP PKG APP_UID APP_GID IMG_L IMG DATA_L DATA from bin/app.path.
# port_load (R-15.1) keeps the text of a port.conf (and sets PORT_ERR when it refuses one); port_has, port_get,
# port_list, port_dump and port_node_ok work on that text.

if [ -n "${ASOFT_TEST_ROOT:-}" ]; then
  TEST=1
  TR=${ASOFT_TEST_ROOT%/}
  TD=$TR/.asoft
  SH=${ASOFT_TEST_SH:-/bin/sh}
  PATH=$TR/bin:$PATH
  # busybox ash runs its own applets before it looks at PATH: send the commands that tests fake through $TR/bin
  id() { if [ -x "$TR/bin/id" ]; then "$TR/bin/id" "$@"; else command id "$@"; fi; }
  stat() { if [ -x "$TR/bin/stat" ]; then "$TR/bin/stat" "$@"; else command stat "$@"; fi; }
  pidof() { if [ -x "$TR/bin/pidof" ]; then "$TR/bin/pidof" "$@"; else command pidof "$@"; fi; }
  ps() { if [ -x "$TR/bin/ps" ]; then "$TR/bin/ps" "$@"; else command ps "$@"; fi; }
else
  TEST=0
  TR=
  TD=
  SH=/system/bin/sh
fi
STAGE_L=/data/adb/asoft-ios
STAGE=$TR$STAGE_L
MYUID=$(id -u 2>/dev/null)
MYUID=${MYUID:--1}
if [ $TEST = 1 ]; then OWNER_UID=$MYUID; else OWNER_UID=0; fi
BB=
BUSYBOX=
RESETPROP=
SPAWN_PID=
_AWK_OK=0

# _awk <awk arguments>: the block's own awk calls (the clock, the trace, the number helpers).
# In test mode this is always the real awk command, so that a test which takes awk away
# from the script (the file $TD/no_awk) still has a working virtual clock and trace.
_awk() {
  if [ $TEST = 1 ]; then command awk "$@"; else awk "$@"; fi
}

# have_awk: succeeds when find_tools found an awk (a command or the busybox function)
have_awk() {
  [ "$_AWK_OK" = 1 ]
}

# ---- time ---------------------------------------------------------------

# _ms: the virtual clock in milliseconds (test mode)
_ms() {
  _m1=
  [ -f "$TD/clock_ms" ] && _m1=$(cat "$TD/clock_ms")
  printf '%s' "${_m1:-1700000000000}"
}

# now: epoch seconds (test mode: from the virtual clock)
now() {
  if [ $TEST = 1 ]; then
    _awk -v m="$(_ms)" 'BEGIN { printf "%d\n", m / 1000 }'
  else
    date +%s
  fi
}

# ts: log time stamp "YYYY-MM-DD HH:MM:SS" (real time, also in test mode; add your own space after it)
ts() {
  date '+%Y-%m-%d %H:%M:%S'
}

# nap <seconds>: wait (fractions allowed); test mode: trace, advance the virtual clock, run hooks
nap() {
  if [ $TEST = 0 ]; then
    sleep "$1"
    return 0
  fi
  _tr SLEEP "$1"
  _n1=$(_awk -v c="$(_ms)" -v s="$1" 'BEGIN { printf "%.0f", c + s * 1000 }')
  printf '%s\n' "$_n1" > "$TD/clock_ms"
  if [ -f "$TD/max_ms" ]; then
    _n2=$(cat "$TD/max_ms")
    if _awk -v a="$_n1" -v b="$_n2" 'BEGIN { exit !(a + 0 > b + 0) }'; then
      printf 'TEST TIME LIMIT\n'
      printf 'TEST TIME LIMIT\n' >&2
      exit 99
    fi
  fi
  if [ -f "$TD/on_nap" ]; then "$SH" "$TD/on_nap" "$_n1"; fi
  return 0
}

# ---- trace (test mode) ----------------------------------------------------

# _esc <text>: the text on one line, newlines written as \n
_esc() {
  printf '%s\n' "$1" | _awk 'BEGIN { ORS = "" } { if (NR > 1) printf "\\n"; print }'
}

# _tr <kind> <detail>: append "<seq> <ms> <kind> <detail>" to the trace, then run the on_act hook
_tr() {
  _t1=$(_awk 'END { print NR + 1 }' "$TD/trace" 2>/dev/null)
  _t2=$(_ms)
  _t3="$_t1 $_t2 $1 $2"
  printf '%s\n' "$_t3" >> "$TD/trace"
  if [ -f "$TD/on_act" ]; then "$SH" "$TD/on_act" "$_t3"; fi
  return 0
}

# ---- acting commands -------------------------------------------------------

# a_setprop <name> <value>: setprop
a_setprop() {
  if [ $TEST = 1 ]; then
    _tr PROP "$1 $2"
    case $1 in
      ctl.*|sys.powerctl) ;;
      *) mkdir -p "$TD/prop"; printf '%s\n' "$2" > "$TD/prop/$1" ;;
    esac
    return 0
  fi
  setprop "$1" "$2" >/dev/null 2>&1
}

# a_resetprop <args...>: run resetprop (RESETPROP, found by find_tools) with the args
a_resetprop() {
  if [ $TEST = 1 ]; then
    _tr RESETPROP "$*"
    return 0
  fi
  [ -n "$RESETPROP" ] || return 1
  "$RESETPROP" "$@" >/dev/null 2>&1
}

# a_write <path> <value>: write value (no newline) to a node; path WITHOUT test prefix; may fail (returns 1)
# Test mode: /sys/power/wake_lock gets the value as a line, wake_unlock removes that line (both skipped
# when $TD/no_wakelock_effect exists); a path listed in $TD/write_fail fails; with $TD/write_through
# an existing fake node really receives the value.
a_write() {
  if [ $TEST = 1 ]; then
    _w1=$1
    case $_w1 in /proc/$$/*) _w1=/proc/self/${_w1#/proc/$$/} ;; esac
    _w2=$2
    if [ "$2" = "$$" ]; then _w2=SELF; fi
    case $_w2 in *'
'*) _w2=$(_esc "$_w2") ;; esac
    _tr WRITE "$_w1 $_w2"
    if [ -f "$TD/write_fail" ] && grep -qxF -- "$1" "$TD/write_fail"; then return 1; fi
    case $1 in
      /sys/power/wake_lock)
        [ -e "$TD/no_wakelock_effect" ] && return 0
        { printf '%s\n' "$2" >> "$TR$1"; } 2>/dev/null
        return $?
        ;;
      /sys/power/wake_unlock)
        [ -e "$TD/no_wakelock_effect" ] && return 0
        _w3=$TR/sys/power/wake_lock
        [ -f "$_w3" ] || return 0
        _awk -v v="$2" '$0 != v' "$_w3" > "$_w3.new" && cat "$_w3.new" > "$_w3"
        rm -f "$_w3.new"
        return 0
        ;;
    esac
    if [ -e "$TD/write_through" ] && [ -e "$TR$1" ]; then
      { printf '%s' "$2" > "$TR$1"; } 2>/dev/null
      return $?
    fi
    return 0
  fi
  { printf '%s' "$2" > "$1"; } 2>/dev/null
}

# a_signal <KILL|TERM|...> <pid | -pgid>: signal by name without SIG; the target is 1 to 7 digits with no leading
# zero (after an optional - that means group) and above 1: 0, 1, -0, -1, a longer number and a number with a leading
# zero (a C pid_t could wrap them to 0, 1 or -1) are refused (status 1, nothing traced or sent).
# Test mode: KILL removes $TR/proc/<id> unless $TD/immortal/<id> exists; TERM only when $TD/mortal_on_term/<id> exists.
a_signal() {
  _s3=${2#-}
  case $_s3 in ''|0*|1|*[!0-9]*) return 1 ;; esac
  [ ${#_s3} -le 7 ] || return 1
  if [ $TEST = 1 ]; then
    _s1=$2
    if [ "$2" = "$$" ]; then _s1=SELF; fi
    _tr SIGNAL "$1 $_s1"
    _s2=${2#-}
    if [ "$_s2" = "$$" ]; then return 0; fi
    case $1 in
      KILL) [ -e "$TD/immortal/$_s2" ] || rm -rf "$TR/proc/$_s2" ;;
      TERM) if [ -e "$TD/mortal_on_term/$_s2" ]; then rm -rf "$TR/proc/$_s2"; fi ;;
    esac
    return 0
  fi
  kill "-$1" "$2" 2>/dev/null
}

# a_mount <mount arguments...>: mount through the busybox in BB (else the system's mount)
# Test mode: --move fails when $TD/move_fail exists; each "--bind <source> <stage>/view/<name>" links
# $TD/view/<name> to the source at once (the view is readable from the first bind on, R-6.31 step 7a);
# a --move or --rbind to /data that succeeds completes $TD/view: it adds only the entries a bind did not make
# (links runtime, image, data, session to the places of R-14.1 and our session/, plus empty entries named in $TD/view_leak) and
# never replaces one a bind made, so a session that binds a wrong source stays wrong after the cover.
a_mount() {
  if [ $TEST = 1 ]; then
    _tr MOUNT "$*"
    if [ "$1" = --bind ] && [ $# -eq 3 ]; then
      case $3 in
        "$STAGE_L"/view/?*)
          _m6=${3#"$STAGE_L"/view/}
          case $_m6 in
            */*) ;;
            *) mkdir -p "$TD/view"; rm -f "$TD/view/$_m6"; ln -s "$TR$2" "$TD/view/$_m6" ;;
          esac
          ;;
      esac
    fi
    _m2=; _m3=
    for _m1 in "$@"; do
      case $_m1 in --move|--rbind) _m2=$_m1 ;; esac
      _m3=$_m1
    done
    if [ "$_m2" = --move ] && [ -e "$TD/move_fail" ]; then return 1; fi
    if [ -n "$_m2" ] && [ "$_m3" = /data ]; then
      mkdir -p "$TD/view"
      for _m5 in runtime image data; do
        case $_m5 in
          runtime) _m4=${V_RUNTIME:-$STAGE/runtime} ;;
          image) _m4=${V_IMAGE:-$STAGE/image} ;;
          *) _m4=${V_DATA:-$STAGE/data} ;;
        esac
        if [ ! -e "$TD/view/$_m5" ] && [ ! -L "$TD/view/$_m5" ]; then ln -s "$_m4" "$TD/view/$_m5"; fi
      done
      if [ ! -e "$TD/view/session" ] && [ ! -L "$TD/view/session" ]; then ln -s "$STAGE/session" "$TD/view/session"; fi
      if [ -f "$TD/view_leak" ]; then
        while read -r _m5; do
          if [ -n "$_m5" ] && [ ! -e "$TD/view/$_m5" ] && [ ! -L "$TD/view/$_m5" ]; then true > "$TD/view/$_m5"; fi
        done < "$TD/view_leak"
      fi
    fi
    return 0
  fi
  if [ -n "$BB" ]; then "$BB" mount "$@"; else mount "$@"; fi
}

# cover_path <path>: where a path under /data is looked at after the cover (test mode: inside $TD/view)
cover_path() {
  if [ $TEST = 1 ]; then
    case $1 in
      /data) printf '%s' "$TD/view" ;;
      /data/*) printf '%s' "$TD/view/${1#/data/}" ;;
      *) printf '%s' "$1" ;;
    esac
  else
    printf '%s' "$1"
  fi
}

# view_path <name>: where the view's folder <name> is read from before the cover: <stage>/view/<name> on a
# phone, $TD/view/<name> in test mode (where the binds only exist as links, see a_mount)
view_path() {
  if [ $TEST = 1 ]; then
    printf '%s' "$TD/view/$1"
  else
    printf '%s' "$STAGE/view/$1"
  fi
}

# a_ro_probe <path>: succeeds when a file cannot be created in the folder (the read-only bind holds)
# Test mode: "cannot write" unless a line of $TD/view_rw equals the last segment of the path.
a_ro_probe() {
  if [ $TEST = 1 ]; then
    _tr RUN "ro-probe $1"
    if [ -f "$TD/view_rw" ] && grep -qxF -- "${1##*/}" "$TD/view_rw"; then return 1; fi
    return 0
  fi
  if true > "$1/.asoft-probe" 2>/dev/null; then
    rm -f "$1/.asoft-probe"
    return 1
  fi
  return 0
}

# a_spawn <name> [-I] [-v NAME=VAL]... [-i infile] [-o outfile] [-e errfile] -- cmd args...
#   start a detached job; stdin /dev/null unless -i; stdout and stderr appended to -o (default /dev/null),
#   stderr to -e when given; -I runs it through "env -i" with the -v assignments as its whole
#   environment, -v alone adds them (assignments: no spaces, no glob characters). The files are real paths.
#   name is one of watcher keys poll stop-loop feeder usb-watch inner bootscreen display guard return session.
#   Sets SPAWN_PID (a hint: with setsid it may be a wrapper's pid, R-1.6.7).
#   Test mode: allocates a pid, traces SPAWN, and (unless $TD/spawn_fail/<name>, or $TD/inner_fail for
#   inner) creates $TR/proc/<pid>/{cmdline,comm,ns/mnt} and writes the helper's pid file of R-2.5 (the guard's too).
a_spawn() {
  _p1=$1
  shift
  _p2=/dev/null; _p3=/dev/null; _p4=; _p5=; _p6=0
  while [ $# -gt 0 ]; do
    case $1 in
      -I) _p6=1; shift ;;
      -v) _p5="$_p5 $2"; shift 2 ;;
      -i) _p2=$2; shift 2 ;;
      -o) _p3=$2; shift 2 ;;
      -e) _p4=$2; shift 2 ;;
      --) shift; break ;;
      *) return 2 ;;
    esac
  done
  [ $# -gt 0 ] || return 2
  _p7=$*
  if [ $_p6 = 1 ]; then
    _p7="env -i$_p5 $_p7"
  elif [ -n "$_p5" ]; then
    _p7="${_p5# } $_p7"
  fi
  if [ $TEST = 1 ]; then
    _p8=$(cat "$TD/next_pid" 2>/dev/null)
    _p8=${_p8:-20000}
    printf '%s\n' "$((_p8 + 1))" > "$TD/next_pid"
    SPAWN_PID=$_p8
    _tr SPAWN "$_p1 $_p8 $_p7"
    [ -e "$TD/spawn_fail/$_p1" ] && return 0
    if [ "$_p1" = inner ] && [ -e "$TD/inner_fail" ]; then return 0; fi
    mkdir -p "$TR/proc/$_p8/ns"
    printf '%s' "$_p7" > "$TR/proc/$_p8/cmdline"
    printf '%s\n' sh > "$TR/proc/$_p8/comm"
    ln -s 'mnt:[4026531841]' "$TR/proc/$_p8/ns/mnt"
    case $_p1 in
      watcher) printf '%s\n' "$_p8" > "$STAGE/control/watcher.pid" ;;
      keys|poll) printf '%s\n' "$_p8" >> "$STAGE/control/keys/pids" ;;
      stop-loop) printf '%s\n' "$_p8" > "$STAGE/control/stop-loop.pid" ;;
      feeder) printf '%s\n' "$_p8" > "$STAGE/control/feeder.pid" ;;
      guard) printf '%s\n' "$_p8" > "$STAGE/control/guard.pid" ;;
      usb-watch) printf '%s\n' "$_p8" > "$STAGE/control/usb-watch.pid" ;;
      inner)
        printf '%s\n' "$_p8" > "$STAGE/control/inner.pid"
        printf '%s\n' "$_p8" > "$STAGE/session/xnuhost.pid"
        rm -f "$TR/proc/$_p8/ns/mnt"
        ln -s 'mnt:[4026539999]' "$TR/proc/$_p8/ns/mnt"
        ;;
      session)
        mkdir -p "$STAGE/control"
        cat "$TR/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot" 2>/dev/null
        printf '%s\n' starting > "$STAGE/control/state"
        ;;
    esac
    return 0
  fi
  if [ $_p6 = 1 ]; then
    set -f
    set -- env -i $_p5 "$@"
    set +f
  elif [ -n "$_p5" ]; then
    set -f
    set -- env $_p5 "$@"
    set +f
  fi
  if [ -n "$_p4" ]; then
    "$@" < "$_p2" >> "$_p3" 2>> "$_p4" &
  else
    "$@" < "$_p2" >> "$_p3" 2>&1 &
  fi
  SPAWN_PID=$!
  return 0
}

# a_copy_busybox <from> <to>: copy the root manager's busybox into our stage (real copy, mode 0700);
# test mode also traces "SPAWN busybox-copy <pid> <from> <to>" and fails when $TD/spawn_fail/busybox-copy exists
a_copy_busybox() {
  if [ $TEST = 1 ]; then
    _c1=$(cat "$TD/next_pid" 2>/dev/null)
    _c1=${_c1:-20000}
    printf '%s\n' "$((_c1 + 1))" > "$TD/next_pid"
    _tr SPAWN "busybox-copy $_c1 $1 $2"
    [ -e "$TD/spawn_fail/busybox-copy" ] && return 1
  fi
  cp "$1" "$2" 2>/dev/null && chmod 0700 "$2" 2>/dev/null
}

# a_exec [NAME=VAL]... -- cmd args...: replace this shell by cmd with exactly that environment (exec env -i)
# Test mode: traces "EXEC <cmd args> ENV <NAME=VAL sorted by name>" and ends the script with exit 0.
a_exec() {
  _e1=
  while [ $# -gt 0 ] && [ "$1" != "--" ]; do
    _e1="$_e1 $1"
    shift
  done
  [ $# -gt 0 ] && shift
  if [ $TEST = 1 ]; then
    _e2=$(for _e3 in $_e1; do printf '%s\n' "$_e3"; done | LC_ALL=C sort | tr '\n' ' ')
    _tr EXEC "$* ENV ${_e2% }"
    exit 0
  fi
  set -f
  exec env -i $_e1 "$@"
}

# a_run <cmd args...>: run any other acting command (vdc, wifictl, renice, chown, chcon, ...); output stays the
# caller's. Test mode: a command whose name (first word) is a line of $TD/run_fail is traced and then fails.
a_run() {
  if [ $TEST = 1 ]; then
    _tr RUN "$*"
    if [ -f "$TD/run_fail" ] && grep -qxF -- "$1" "$TD/run_fail"; then return 1; fi
    return 0
  fi
  "$@"
}

# a_sha256 <file>: "<sha-256> <file>" as sha256sum prints it (the stage's lists are made with it). Test mode traces
# "RUN sha256sum <path>" first, so a hook of on_act can change the file after it was looked at (R-14.5, R-14.6).
a_sha256() {
  if [ $TEST = 1 ]; then
    _tr RUN "sha256sum ${1#$TR}"
  fi
  sha256sum "$1" 2>/dev/null
}

# a_run_bg <cmd args...>: the same, in the background with stdin, stdout and stderr on /dev/null (R-1.6.6)
a_run_bg() {
  if [ $TEST = 1 ]; then
    _tr RUN "$*"
    return 0
  fi
  "$@" < /dev/null > /dev/null 2>&1 &
  return 0
}

# a_mkdir <path> / a_rmdir <path>: make or remove one folder under /sys (the session cgroup); give back the
# command's status. Test mode: traces "RUN mkdir <path>" / "RUN rmdir <path>" and really makes / removes the
# folder under the test root.
a_mkdir() {
  if [ $TEST = 1 ]; then
    _tr RUN "mkdir $1"
    mkdir "$TR$1" 2> /dev/null
    return $?
  fi
  mkdir "$1" 2> /dev/null
}
a_rmdir() {
  if [ $TEST = 1 ]; then
    _tr RUN "rmdir $1"
    # a cgroup folder holds its control files and can still be removed: a fake one is removed whole
    [ -d "$TR$1" ] || return 1
    rm -rf "$TR$1"
    return 0
  fi
  rmdir "$1" 2> /dev/null
}

# a_sync: sync in the background, poll for it every 0.2 s for at most 25 rounds, never kill it
# Test mode: traces RUN sync; it "finishes at once" unless $TD/sync_hang exists (then 25 naps).
a_sync() {
  if [ $TEST = 1 ]; then
    _tr RUN sync
    if [ -e "$TD/sync_hang" ]; then
      _y2=0
      while [ $_y2 -lt 25 ]; do nap 0.2; _y2=$((_y2 + 1)); done
    fi
    return 0
  fi
  sync < /dev/null > /dev/null 2>&1 &
  _y1=$!
  _y2=0
  while [ $_y2 -lt 25 ] && [ -d "/proc/$_y1" ]; do
    nap 0.2
    _y2=$((_y2 + 1))
  done
  return 0
}

# a_return <who>: run <stage>/bin/asoft_return.sh <who> as a child and give back its exit status
# Test mode: traces "RUN return <who>"; an executable $TD/return_stub (run with the shell) replaces the return.
a_return() {
  if [ $TEST = 1 ]; then
    _tr RUN "return $1"
    if [ -e "$TD/return_stub" ]; then
      "$SH" "$TD/return_stub" "$1"
      return $?
    fi
  fi
  "$SH" "$STAGE/bin/asoft_return.sh" "$1"
}

# a_reboot <word>: steps 2 to 11 of the reboot procedure (R-7.39); the caller does step 1; never returns
a_reboot() {
  a_sync
  a_setprop sys.powerctl "reboot,$1"
  nap 20
  a_sync
  if [ -x "$TR/system/bin/reboot" ]; then a_run_bg /system/bin/reboot "$1"; fi
  nap 5
  if [ -n "${BB:-$BUSYBOX}" ]; then a_run "${BB:-$BUSYBOX}" reboot -f > /dev/null 2>&1; fi
  nap 5
  a_write /proc/sys/kernel/sysrq 1
  a_write /proc/sysrq-trigger s
  nap 2
  a_write /proc/sysrq-trigger b
  exit 1
}

# ---- reads that every script needs (no effect on the phone) -----------------

# find_tools: set BUSYBOX, RESETPROP (first executable of each list, R-1.5) and BB (= BUSYBOX)
find_tools() {
  BUSYBOX=
  RESETPROP=
  for _f1 in /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$TR$_f1" ] && [ ! -d "$TR$_f1" ]; then BUSYBOX=$TR$_f1; break; fi
  done
  for _f1 in /data/adb/ksu/bin/resetprop /data/adb/ap/bin/resetprop /debug_ramdisk/resetprop /sbin/resetprop; do
    if [ -x "$TR$_f1" ] && [ ! -d "$TR$_f1" ]; then RESETPROP=$TR$_f1; break; fi
  done
  BB=$BUSYBOX
  _find_awk
  return 0
}

# _find_awk: sets _AWK_OK. An awk counts only when it runs: it must print 42 for 6 * 7 (R-1.5). When PATH has no
# awk command that does, and a busybox was found, awk becomes a function that runs the busybox's, again only when
# that one runs. In test mode the file $TD/no_awk makes PATH count as having none.
_find_awk() {
  unset -f awk
  _AWK_OK=0
  if [ $TEST = 0 ] || [ ! -e "$TD/no_awk" ]; then
    _a2=$PATH:
    while [ -n "$_a2" ]; do
      _a3=${_a2%%:*}
      _a2=${_a2#*:}
      if [ -n "$_a3" ] && [ -x "$_a3/awk" ] && [ ! -d "$_a3/awk" ]; then _AWK_OK=1; break; fi
    done
    if [ $_AWK_OK = 1 ] && [ "$(awk 'BEGIN { print 6 * 7 }' 2>/dev/null)" != 42 ]; then _AWK_OK=0; fi
  fi
  if [ $_AWK_OK = 0 ] && [ -n "$BUSYBOX" ]; then
    awk() { "${BB:-$BUSYBOX}" awk "$@"; }
    if [ "$(awk 'BEGIN { print 6 * 7 }' 2>/dev/null)" = 42 ]; then _AWK_OK=1; else unset -f awk; fi
  fi
  return 0
}

# is_roots <path>: R-2.1: not a link, owned by OWNER_UID, no group-write and no other-write bit
is_roots() {
  [ -L "$1" ] && return 1
  _r1=$(stat -c '%u %A' "$1" 2>/dev/null) || return 1
  [ "${_r1%% *}" = "$OWNER_UID" ] || return 1
  _r2=${_r1#* }
  case $_r2 in ?????w*|????????w*) return 1 ;; esac
  return 0
}

# is_apps <path>: R-14.2: not a link and owned by APP_UID (below the app's folder nothing else is checked: the folder
# itself is mode 0700, see app_base_ok). A failed stat is "not the app's". Test mode: a path (as on the phone) that is
# a line of $TD/other_owner (also when the path only leads there through links) has another owner.
is_apps() {
  [ -L "$1" ] && return 1
  [ -n "$APP_UID" ] || return 1
  _q1=$(stat -c '%u' "$1" 2>/dev/null) || return 1
  if [ $TEST = 1 ] && [ -f "$TD/other_owner" ]; then
    _q6=$(readlink -f "$1" 2>/dev/null)
    if grep -qxF -- "${1#$TR}" "$TD/other_owner" || { [ -n "$_q6" ] && grep -qxF -- "${_q6#$TR}" "$TD/other_owner"; }; then _q1=-2; fi
  fi
  [ "$_q1" = "$APP_UID" ]
}

# apps_chain <dir>: every folder from the app's folder down to <dir> (a path under $APP) is a real folder and the app's
apps_chain() {
  _ac1=$APP
  [ -d "$_ac1" ] && [ ! -L "$_ac1" ] && is_apps "$_ac1" || return 1
  [ "$1" != "$APP" ] || return 0
  _ac2=${1#"$APP"/}
  [ "$_ac2" != "$1" ] || return 1
  while [ -n "$_ac2" ]; do
    _ac3=${_ac2%%/*}
    if [ "$_ac3" = "$_ac2" ]; then _ac2=; else _ac2=${_ac2#*/}; fi
    _ac1=$_ac1/$_ac3
    [ -d "$_ac1" ] && [ ! -L "$_ac1" ] && is_apps "$_ac1" || return 1
  done
  return 0
}

# app_load: R-14.1, R-14.4. Reads bin/app.path (a regular file, root's, one of the two package folders) and sets
# APP_L (the folder as the phone names it), APP (with the test prefix), PKG, the places IMG_L IMG DATA_L DATA of the
# image set and the Data store, V_RUNTIME V_IMAGE V_DATA (for the cover emulation) and APP_UID APP_GID (the owner and
# group of the folder; empty when it cannot be read). Fails when there is no usable app.path. Test mode: the file
# $TD/app_uid holds a uid that stands in for the folder's.
app_load() {
  APP_L=
  APP=
  PKG=
  APP_UID=
  APP_GID=
  _al1=$STAGE/bin/app.path
  [ -f "$_al1" ] && [ ! -L "$_al1" ] && is_roots "$_al1" || return 1
  rd1 "$_al1" || return 1
  case $RD in
    /data/data/com.asoft.ios|/data/data/com.asoft.ios.dev) ;;
    *) return 1 ;;
  esac
  APP_L=$RD
  APP=$TR$APP_L
  PKG=${APP_L##*/}
  IMG_L=$APP_L/files/hosted27/image
  DATA_L=$APP_L/files/hosted27/run/data
  IMG=$TR$IMG_L
  DATA=$TR$DATA_L
  V_RUNTIME=$STAGE/runtime
  V_IMAGE=$IMG
  V_DATA=$DATA
  _al2=$(stat -c '%u %g' "$APP" 2>/dev/null) || _al2=
  if [ -n "$_al2" ]; then
    APP_UID=${_al2% *}
    APP_GID=${_al2#* }
  fi
  if [ $TEST = 1 ] && [ -f "$TD/app_uid" ]; then
    rd1 "$TD/app_uid"
    APP_UID=$RD
  fi
  return 0
}

# app_base_ok: R-14.2: /data/data is a real folder owned by uid 0 or 1000 (test mode: or the invoking user) without
# the other-write bit, the app's folder has no group or other permission at all (mode 0700), and the app's uid is in Android's range 10000 to 19999 (test mode: only with $TD/app_uid)
app_base_ok() {
  _ab1=${APP%/*}
  [ -d "$_ab1" ] && [ ! -L "$_ab1" ] || return 1
  _ab2=$(stat -c '%u %A' "$_ab1" 2>/dev/null) || return 1
  case ${_ab2%% *} in 0|1000) ;; *) [ $TEST = 1 ] && [ "${_ab2%% *}" = "$MYUID" ] || return 1 ;; esac
  case ${_ab2#* } in ????????w*) return 1 ;; esac
  [ -d "$APP" ] && [ ! -L "$APP" ] || return 1
  is_apps "$APP" || return 1
  _ab3=$(stat -c '%A' "$APP" 2>/dev/null) || return 1
  case $_ab3 in d???------) ;; *) return 1 ;; esac
  if [ $TEST = 0 ] || [ -f "$TD/app_uid" ]; then
    is_uint "$APP_UID" || return 1
    [ "$APP_UID" -ge 10000 ] && [ "$APP_UID" -le 19999 ] || return 1
  fi
  return 0
}

# is_uint <text>: only digits (at least one); is_int also allows a leading minus
is_uint() {
  case $1 in ''|*[!0-9]*) return 1 ;; esac
  return 0
}
is_int() {
  is_uint "${1#-}"
}

# num_ge <a> <b> / num_gt / num_lt: compare numbers of any size with awk (never shell arithmetic, R-1.6.1)
num_ge() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 >= b + 0) }'; }
num_gt() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 > b + 0) }'; }
num_lt() { _awk -v a="$1" -v b="$2" 'BEGIN { exit !(a + 0 < b + 0) }'; }

# calc <a> <op> <b>: print a+b, a-b, a*b or a/b (op: + - x /) as an integer, computed by awk
calc() {
  _awk -v a="$1" -v o="$2" -v b="$3" 'BEGIN {
    if (o == "+") r = a + b; else if (o == "-") r = a - b; else if (o == "x") r = a * b; else r = a / b
    printf "%.0f\n", r }'
}

# rd1 <file>: first line (no LF) into RD; fails when the file is not a regular file that is no link (a FIFO
# would block the reader, a link could lead elsewhere) or is unreadable. A descriptor under /proc/self/fd/
# is a link by nature and is the one thing read through a link (R-6.31.16): its target must be regular.
rd1() {
  RD=
  case $1 in
    /proc/self/fd/*) ;;
    *) [ ! -L "$1" ] || return 1 ;;
  esac
  [ -f "$1" ] && [ -r "$1" ] || return 1
  { IFS= read -r RD; } 2>/dev/null < "$1"
  return 0
}

# read_state <file>: first line into STATE; when it is empty read once more after 0.1 s (R-1.6.14).
# Fails (and STATE is empty) when the file is missing or still empty.
read_state() {
  STATE=
  [ -f "$1" ] && [ ! -L "$1" ] || return 1
  rd1 "$1"
  STATE=$RD
  if [ -z "$STATE" ]; then
    nap 0.1
    rd1 "$1"
    STATE=$RD
  fi
  [ -n "$STATE" ]
}

# pid_alive <pid>: /proc/<pid> exists
pid_alive() {
  [ -d "$TR/proc/$1" ]
}

# ns_of <pid>: the text of /proc/<pid>/ns/mnt ("mnt:[n]"), empty when unreadable
ns_of() {
  readlink "$TR/proc/$1/ns/mnt" 2>/dev/null
}

# cmdline_of <pid>: the command line with NUL turned into spaces (cat into tr, R-1.6.5)
cmdline_of() {
  cat "$TR/proc/$1/cmdline" 2>/dev/null | tr '\0' ' '
}

# proc_has <pid> <text>: the process's command line contains the text (R-1.6.8)
proc_has() {
  _h1=$(cmdline_of "$1")
  case $_h1 in *"$2"*) return 0 ;; esac
  return 1
}

# kill_by_file <pidfile> <text> [group]: SIGKILL every pid listed in the file (one per line) whose
# command line contains the text; with "group" the process group (-pid) first; a missing file or
# process is no error (R-7.31)
kill_by_file() {
  [ -f "$1" ] || return 0
  while read -r _k1 _k2; do
    is_uint "$_k1" || continue
    pid_alive "$_k1" || continue
    proc_has "$_k1" "$2" || continue
    if [ "${3:-}" = group ]; then a_signal KILL "-$_k1"; fi
    a_signal KILL "$_k1"
  done < "$1"
  return 0
}

# ---- the port file (port.conf) ------------------------------------------------------------------------
# Lines "key=value" and nothing else; the phone's own names (nodes, services, packages) come from this file and
# from nowhere else. It is read here, never sourced or evaluated. port_load keeps the text of a good file in
# _PORT_TXT; port_has, port_get and port_list read it. Status of port_load: 0 loaded; 1 not a regular file;
# 2 the text breaks a rule, and PORT_ERR then says "line N: why" (or what is wrong with the file as a whole).
# After a failure nothing is kept. The rules: at most 8192 bytes and 120 lines; every line ends with a line feed;
# a key is <table>.<name> of a-z 0-9 _ (both start with a letter) and is there once; a value is empty or at most
# 600 characters of A-Z a-z 0-9 _ . / : @ + , - without .. or //; a whole line is at most 650 characters.
_PORT_TXT=
_PORT_NL='
'
PORT_ERR=
port_load() {
  _PORT_TXT=
  PORT_ERR=
  if [ ! -f "$1" ] || [ -L "$1" ] || [ ! -r "$1" ]; then
    PORT_ERR="not a readable regular file"
    return 1
  fi
  # a NUL byte becomes a ? (no key or value may hold one); the x keeps the last line feeds
  _pk_t=$(head -c 8194 < "$1" 2> /dev/null | tr '\0' '?'; printf x)
  _pk_t=${_pk_t%x}
  if [ ${#_pk_t} -gt 8192 ]; then
    PORT_ERR="the file is longer than 8192 bytes"
    return 2
  fi
  if [ -z "$_pk_t" ]; then
    PORT_ERR="the file is empty"
    return 2
  fi
  case $_pk_t in
    *"$_PORT_NL") ;;
    *) PORT_ERR="the last line does not end with a line feed"; return 2 ;;
  esac
  _pk_n=0
  _pk_seen=$_PORT_NL
  _pk_rest=$_pk_t
  while [ -n "$_pk_rest" ]; do
    _pk_n=$((_pk_n + 1))
    _pk_l=${_pk_rest%%"$_PORT_NL"*}
    _pk_rest=${_pk_rest#*"$_PORT_NL"}
    if [ $_pk_n -gt 120 ]; then PORT_ERR="line $_pk_n: more than 120 lines"; return 2; fi
    if [ -z "$_pk_l" ]; then PORT_ERR="line $_pk_n: an empty line"; return 2; fi
    if [ ${#_pk_l} -gt 650 ]; then PORT_ERR="line $_pk_n: longer than 650 characters"; return 2; fi
    case $_pk_l in
      *=*) ;;
      *) PORT_ERR="line $_pk_n: not key=value"; return 2 ;;
    esac
    _pk_k=${_pk_l%%=*}
    _pk_v=${_pk_l#*=}
    case $_pk_k in
      ''|*[!a-z0-9_.]*) PORT_ERR="line $_pk_n: a character in the key that is not a-z, 0-9, _ or ."; return 2 ;;
      *.*.*|*.) PORT_ERR="line $_pk_n: the key is not <table>.<name>"; return 2 ;;
      [a-z]*.[a-z]*) ;;
      *) PORT_ERR="line $_pk_n: the key is not <table>.<name>"; return 2 ;;
    esac
    if [ ${#_pk_v} -gt 600 ]; then PORT_ERR="line $_pk_n: the value is longer than 600 characters"; return 2; fi
    case $_pk_v in
      *[!A-Za-z0-9_./:@+,-]*) PORT_ERR="line $_pk_n: a character in the value that is not A-Z a-z 0-9 _ . / : @ + , -"; return 2 ;;
      *..*|*//*) PORT_ERR="line $_pk_n: .. or // in the value"; return 2 ;;
    esac
    case $_pk_seen in
      *"$_PORT_NL$_pk_k$_PORT_NL"*) PORT_ERR="line $_pk_n: the key $_pk_k is there twice"; return 2 ;;
    esac
    _pk_seen=$_pk_seen$_pk_k$_PORT_NL
  done
  _PORT_TXT=${_pk_t%"$_PORT_NL"}
  return 0
}

# port_has <key>: the key is in the loaded file (an empty value counts); port_get <key>: its value, nothing when the
# key is not there. A key that is not there means the same as an empty one to the scripts: that feature is skipped.
port_has() {
  case $_PORT_NL$_PORT_TXT$_PORT_NL in
    *"$_PORT_NL$1="*) return 0 ;;
  esac
  return 1
}
port_get() {
  port_has "$1" || return 0
  _pk_g=$_PORT_NL$_PORT_TXT$_PORT_NL
  _pk_g=${_pk_g#*"$_PORT_NL$1="}
  printf '%s' "${_pk_g%%"$_PORT_NL"*}"
}

# port_list <key>: the items of a list value, one per line (an empty item is left out)
port_list() {
  _pk_i=$(port_get "$1")
  while [ -n "$_pk_i" ]; do
    if [ -n "${_pk_i%%,*}" ]; then printf '%s\n' "${_pk_i%%,*}"; fi
    case $_pk_i in
      *,*) _pk_i=${_pk_i#*,} ;;
      *) _pk_i= ;;
    esac
  done
}

# port_dump: the loaded text as the file had it (what is copied to the places that read it later)
port_dump() {
  printf '%s\n' "$_PORT_TXT"
}

# port_node_ok <value> <dir> <depth>: the value is <dir>/ followed by exactly <depth> names (a role's shape: a node
# of a written kind is looked at before its first write). A name is A-Z a-z 0-9 _ . - and not . or ..; no // and no
# last /.
port_node_ok() {
  case $1 in
    *//*|*/) return 1 ;;
  esac
  case $1 in
    "$2"/?*) ;;
    *) return 1 ;;
  esac
  _pk_r=${1#"$2"/}
  _pk_c=0
  while [ -n "$_pk_r" ]; do
    _pk_s=${_pk_r%%/*}
    case $_pk_r in
      */*) _pk_r=${_pk_r#*/} ;;
      *) _pk_r= ;;
    esac
    case $_pk_s in
      ''|.|..|*..*|*[!A-Za-z0-9_.-]*) return 1 ;;
    esac
    _pk_c=$((_pk_c + 1))
  done
  [ "$_pk_c" = "$3" ]
}
# LAYER-END

# ---- constants and small helpers ----------------------------------------------------------------

# The runtime is <stage>/runtime, the image set and the Data store are the app's own folders (R-14.1: app_load sets
# IMG_L IMG DATA_L DATA). The old set's place only stays in the searches for a mount (R-14.10).
OLDSET_L=/data/local/tmp/oneios
# OWNFN: the owner test of verify_listed and first_foreign_dir: is_roots (the runtime) or is_apps (the image set)
OWNFN=is_roots
CONTROL=$STAGE/control
SESS=$STAGE/session
SCRIPT=$STAGE/bin/asoft_session.sh
# the memory the engine's ram=auto leaves Android (R-6.31 step 15); a size the engine reads (M = MiB; a bare number
# would be bytes)
RAM_HOST_FLOOR=4960M
NL='
'
HAVE_LOCK=0
KEYDEVS=
# what port_prepare takes from the port file (R-15.4); empty = that feature is off
CK_CPU=
CK_CAP=
CK_CAPTAB=
CK_GPU=
WD_ITEMS=
PF_ROWS=
PF_MODE=pre

# write_mark <file>: write the epoch into a mark of control/ and read it back; fails when it cannot be written
write_mark() {
  wm_v=$(now)
  { printf '%s\n' "$wm_v" > "$1"; } 2> /dev/null
  rd1 "$1"
  [ "$RD" = "$wm_v" ]
}

# say <text>: one log line with the time stamp of R-1.8
say() {
  printf '%s %s\n' "$(ts)" "$*"
}

# banner <n> <title>: the banner of step n of 5
banner() {
  printf '=== [%s/5] %s %s ===\n' "$1" "$(ts)" "$2"
}

# setup_tools: find the root manager's busybox and resetprop (the layer's find_tools also gives the script an awk),
# and prefer the stage's copy of the busybox when it is there. Called first by every mode.
setup_tools() {
  find_tools
  if [ -x "$STAGE/bin/busybox" ] && [ ! -d "$STAGE/bin/busybox" ]; then BB=$STAGE/bin/busybox; fi
  return 0
}

# valid_xnuhost <text>: a file name relative to runtime/ (segments as in R-2.6, at most 200 characters)
valid_xnuhost() {
  case $1 in *..*|/*|*/|*//*) return 1 ;; esac
  [ ${#1} -le 200 ] || return 1
  printf '%s\n' "$1" | grep -Eq '^[A-Za-z0-9_][A-Za-z0-9._+-]*(/[A-Za-z0-9_][A-Za-z0-9._+-]*)*$'
}

# valid_render <word>: the start's word (R-4.7): full or fast (the render size), then ,hz60 (iOS told the panel runs
# at 60 Hz), ,fps (the engine's frame counter) and ,cell (iOS gets the modem) when wanted, in that order. The parts
# are taken off from the end, so each is there once at most and only in its place.
valid_render() {
  _vr=$1
  case $_vr in *,cell) _vr=${_vr%,cell} ;; esac
  case $_vr in *,fps) _vr=${_vr%,fps} ;; esac
  case $_vr in *,hz60) _vr=${_vr%,hz60} ;; esac
  case $_vr in
    full|fast) return 0 ;;
  esac
  return 1
}

# is_chardev <path>: a character device (path without test prefix). Test mode: listed in $TD/chardevs.
is_chardev() {
  if [ $TEST = 1 ]; then
    [ -f "$TD/chardevs" ] && grep -qxF -- "$1" "$TD/chardevs"
  else
    [ -c "$1" ]
  fi
}

# real_dir_roots <path>: a real directory (not a link) that is root's
real_dir_roots() {
  [ -d "$1" ] && [ ! -L "$1" ] && is_roots "$1"
}

# regular_roots <path>: a regular file, not a link, that is root's
regular_roots() {
  [ -f "$1" ] && [ ! -L "$1" ] && is_roots "$1"
}

# count_lines <file>: the number of lines (0 for a missing file)
count_lines() {
  if [ -f "$1" ]; then awk 'END { print NR }' "$1"; else printf '0\n'; fi
}

# first_line_of <file>: the first line, empty when the file is missing
first_line_of() {
  rd1 "$1"
  printf '%s' "$RD"
}

# session/ is writable by the guest, so no script follows a link in it (R-2.4).

# request_exists: session/return.request is there in any form (a link counts: the name is taken)
request_exists() {
  [ -e "$SESS/return.request" ] || [ -L "$SESS/return.request" ]
}

# make_request <text>: create session/return.request when no entry of that name exists in any form (the request is
# then there already, the first reason wins). The test comes first because an exclusive create (set -C) still writes
# through a link to a device or a FIFO; the exclusive create is for the race after the test.
make_request() {
  request_exists && return 0
  ( set -C; printf '%s\n' "$1" > "$SESS/return.request" ) 2> /dev/null
  return 0
}

# Every read of a file in session/ runs under timeout 2 and takes a bounded number of bytes: a file exchanged for a
# FIFO between the test and the open must not block a helper, and shows at most that many bytes. A read that times
# out is an empty file (R-2.4).

# request_head: the first 200 bytes of session/return.request, cleaned (R-6.5); empty unless it is a regular file
# that is not a link
request_head() {
  if [ -f "$SESS/return.request" ] && [ ! -L "$SESS/return.request" ]; then
    timeout 2 head -c 200 "$SESS/return.request" 2>/dev/null | tr -c ' -~' ' '
  fi
}

# tail_joined <file> <n> <cut>: the last n lines of a log in session/ joined with |, cleaned and cut; empty unless
# the file is a regular file that is not a link. The last 8192 bytes are enough for any number of lines asked here.
tail_joined() {
  if [ -f "$1" ] && [ ! -L "$1" ]; then
    timeout 2 tail -c 8192 "$1" 2>/dev/null | tail -n "$2" | tr '\n' '|' | tr -c ' -~' '?' | cut -c "1-$3"
  fi
}

# rd_sess <file>: the first line of a file in session/ (at most 64 bytes of it) into RD; fails, with RD empty, when
# the file is not a regular file that is no link
rd_sess() {
  RD=
  [ -f "$1" ] && [ ! -L "$1" ] || return 1
  RD=$(timeout 2 head -c 64 "$1" 2>/dev/null | head -n 1)
  return 0
}

# set_state <word>: rewrite control/state in place (R-1.6.14)
set_state() {
  printf '%s\n' "$1" > "$CONTROL/state"
}

# usage_exit <text>: the usage line of a mode, exit 3
usage_exit() {
  printf 'usage: asoft_session.sh %s\n' "$1" >&2
  exit 3
}

# ---- the preflight (section 5) ---------------------------------------------------------------------

# pf_refuse <text>: the preflight's refusal (an answer line), or, inside a session, one log line; exit 2.
# In the inner shell (PF_MODE inner: the re-check of R-6.31 step 7a) it is that shell's own failure: exit 70.
pf_refuse() {
  case $PF_MODE in
    pre) printf '@@REFUSED %.480s\n' "$1" ;;
    inner)
      printf 'asoft inner: the files changed between the preflight and the mounts: %s\n' "$1"
      exit 70
      ;;
    *) say "refused: $1" ;;
  esac
  exit 2
}

# pf_row <text>: one fact row of the answer (kept until the end: a refusal prints no rows)
pf_row() {
  PF_ROWS="$PF_ROWS@@RESULT preflight $1$NL"
}

# list_parse <file>: the lines of a sha256 list. "G <hash> <name>" for each good line; at the end one
# "B <text>" line naming the first three bad lines (malformed, bad name, duplicate name) when there were any.
list_parse() {
  awk '
    function segok(s) { return s ~ /^[A-Za-z0-9_][A-Za-z0-9._+-]*$/ }
    {
      line = $0
      name = ""
      ok = 0
      if (length(line) > 65) {
        h = substr(line, 1, 64)
        r = substr(line, 65)
        if (h ~ /^[0-9a-f]+$/) {
          if (substr(r, 1, 2) == "  " || substr(r, 1, 2) == " *") name = substr(r, 3)
          else if (substr(r, 1, 1) == " ") name = substr(r, 2)
          if (name != "" && length(name) <= 200 && index(name, "..") == 0) {
            m = split(name, S, "/")
            ok = 1
            for (i = 1; i <= m; i++) if (!segok(S[i])) ok = 0
          }
        }
      }
      why = "malformed line"
      if (ok && (name in seen)) { ok = 0; why = "name listed twice" }
      if (ok) { seen[name] = 1; print "G " h " " name }
      else { if (nb < 3) bad = bad (nb ? "; " : "") "line " NR " (" why "): " substr(line, 1, 60); nb++ }
    }
    END { if (nb) print "B " bad }' "$1"
}

# list_has_name <good lines> <name>
list_has_name() {
  printf '%s\n' "$1" | awk -v n="$2" '$1 == "G" && $3 == n { f = 1 } END { exit !f }'
}

# unlisted_in <dir> <good lines>: up to three non-directory entries of the folder that the list does not name
unlisted_in() {
  { printf '%s\n' "$2" | sed -n 's/^G [0-9a-f]* //p'; printf '%s\n' '@@'; find "$1" ! -type d 2>/dev/null; } | awk -v pre="$1/" '
    $0 == "@@" { listed = 1; next }
    !listed { L[$0] = 1; next }
    {
      n = $0
      if (index(n, pre) == 1) n = substr(n, length(pre) + 1)
      if (!(n in L)) { if (c < 3) out = out (c ? ", " : "") n; c++ }
    }
    END { if (c) print out }'
}

# first_foreign_dir <dir>: the first folder at or below dir that is not root's (OWNFN: the app's)
first_foreign_dir() {
  find "$1" -type d 2>/dev/null | while read -r ffd_d; do
    if ! $OWNFN "$ffd_d"; then printf '%s\n' "$ffd_d"; break; fi
  done
}

# verify_listed <dir> <good lines> <ids file or -> <rehash all 1|0>: the first problem as "P <text>", else "K <k>"
# (k = files whose SHA-256 was recomputed). Call only inside $( ): it ends its subshell with exit.
# With an ids file the current stat of each file must equal the recorded id, and files of 64 MiB or more are
# rehashed only when the last argument is 1 (R-5.8), none at all when it is n (the re-check of R-6.31 step 7a);
# without an ids file every file is hashed (R-5.7).
verify_listed() {
  vl_dir=$1
  vl_ids=$3
  vl_all=$4
  vl_who="root's"
  if [ "$OWNFN" = is_apps ]; then vl_who="the app's"; fi
  printf '%s\n' "$2" | {
    vl_k=0
    while read -r vl_g vl_hash vl_name; do
      [ "$vl_g" = G ] || continue
      vl_f=$vl_dir/$vl_name
      if [ -L "$vl_f" ] || [ ! -f "$vl_f" ]; then printf 'P %s is missing or is not a regular file\n' "$vl_name"; exit 0; fi
      if ! $OWNFN "$vl_f"; then printf "P %s is not %s\n" "$vl_name" "$vl_who"; exit 0; fi
      vl_sum=1
      if [ "$vl_ids" != - ]; then
        vl_cur=$(stat -c '%d:%i:%s:%Y' "$vl_f" 2>/dev/null)
        vl_rec=$(awk -v n="$vl_name" '{ id = $1; $1 = ""; sub(/^ /, ""); if ($0 == n) { print id; exit } }' "$vl_ids")
        if [ -z "$vl_rec" ] || [ "$vl_rec" != "$vl_cur" ]; then
          printf 'P %s changed since the image was installed\n' "$vl_name"
          exit 0
        fi
        vl_size=$(printf '%s' "$vl_cur" | cut -d: -f3)
        if [ "$vl_all" = n ]; then
          vl_sum=0
        elif [ "$vl_all" != 1 ] && ! num_lt "$vl_size" 67108864; then
          vl_sum=0
        fi
      fi
      if [ $vl_sum = 1 ]; then
        vl_out=$(sha256sum "$vl_f" 2>/dev/null)
        if [ "${vl_out%% *}" != "$vl_hash" ]; then printf 'P %s differs from its checksum\n' "$vl_name"; exit 0; fi
        vl_k=$((vl_k + 1))
      fi
    done
    printf 'K %s\n' "$vl_k"
  }
}

# hex_at <file> <skip> <count>: bytes of a file as lower-case hex words separated by single spaces
hex_at() {
  hx_t=$(od -An -v -tx1 -j "$2" -N "$3" "$1" 2>/dev/null | tr '\n' ' ')
  hx_r=
  for hx_w in $hx_t; do hx_r="$hx_r $hx_w"; done
  printf '%s' "${hx_r# }"
}

# mount_hits <mountinfo file>: up to three mount points that show our stage, the old set or the app's hosted27 folder
# (R-5.12 item 1, R-14.10: by mount point, and by root inside the filesystem as /data/<package>/...: the /data
# filesystem names /data/data/<package> so)
mount_hits() {
  awk -v st="$STAGE_L" -v se="$OLDSET_L" -v ra=/adb/asoft-ios -v rb=/local/tmp/oneios -v ap="${APP_L:+$APP_L/files/hosted27}" -v pk="$PKG" '
    function under(p, d) { return d != "" && (p == d || index(p, d "/") == 1) }
    BEGIN {
      au = ""; r1 = ""
      if (pk != "") {
        au = "/data/user/0/" pk "/files/hosted27"
        r1 = "/data/" pk "/files/hosted27"
      }
    }
    n < 3 && (under($5, st) || index($5, se "/") == 1 || under($4, ra) || under($4, rb) || under($5, ap) || under($5, au) \
      || under($4, r1)) { print $5; n++ }' "$1"
}

# pf_args: the arguments of --preflight and --session: xnuhost and abi in shape (usage error otherwise)
pf_args() {
  valid_xnuhost "$1" || return 1
  printf '%s\n' "$2" | grep -Eq '^[0-9]{1,4}$' || return 1
  return 0
}

# ---- the phone's port file (R-15) -----------------------------------------------------------------------
# Every name of a node, a service or a package that belongs to one make of phone comes from bin/port.conf (the layer's
# port_load reads it). An empty key and a key that is not there both mean: this phone has no such thing, and the
# feature is skipped with one log line. Nothing here names a phone.

# port_known <key>: a key of the table of formats 1 and 2 (an unknown key is ignored and named once in the log)
port_known() {
  case $1 in
    port.format|port.id|port.device|port.soc) ;;
    panel.width|panel.height|panel.hz|panel.scale) ;;
    thermal.zone_cpu|thermal.zone_gpu|thermal.zone_ddr|thermal.zone_xo|thermal.zone_skin|thermal.case_board|thermal.case_charger) ;;
    thermal.skin|thermal.skin_hyst|thermal.skin_on_power|thermal.soc|thermal.soc_hyst|thermal.battery) ;;
    thermal.battery_hyst|thermal.skin_step_from|thermal.step_util|thermal.heat|thermal.heat_hyst) ;;
    battery.cycle_node|battery.charge_limit|brightness.halve_at|sensors.als_name|sensors.als_scale) ;;
    touch.wake_dir|touch.wake_prefix|touch.ic_name|touch.wake_node|haptics.device_name) ;;
    gpu.dev|gpu.sysfs|clocks.cpu_limit_dir|clocks.gpu_cap|clocks.gpu_cap_table|watchdog.devices) ;;
    back.composer|back.restart_services|back.zygote_extra|back.launcher) ;;
    bluetooth.address_file|bluetooth.hal|bluetooth.hidl_max|bluetooth.hal_instance) ;;
    wifi.interface|wifi.supplicant|wifi.supplicant_instance) ;;
    modem.bind_nas|modem.bind_voice|modem.bind_wms|modem.bind_pbm|modem.bind_wds) ;;
    *) return 1 ;;
  esac
  return 0
}

# port_unknown: the keys of the loaded file that port_known does not know, blank separated
port_unknown() {
  port_dump | while IFS= read -r pu_l; do
    pu_k=${pu_l%%=*}
    port_known "$pu_k" || printf '%s ' "$pu_k"
  done
}

# port_dev_ok <value>: a device of the role "write-feed": /dev/ and a name of 3 to 16 characters of a-z 0-9 _ that
# starts with a letter
port_dev_ok() {
  port_node_ok "$1" /dev 1 || return 1
  pd_n=${1#/dev/}
  case $pd_n in
    [a-z]*) ;;
    *) return 1 ;;
  esac
  case $pd_n in *[!a-z0-9_]*) return 1 ;; esac
  [ ${#pd_n} -ge 3 ] && [ ${#pd_n} -le 16 ]
}

# pick_node <key> <dir> <depth>: PICKED is the key's value when it is <dir>/ and <depth> names, else empty, and a
# line says why (an empty or absent key: the feature is off; a value of another shape: that node is never touched)
pick_node() {
  PICKED=
  pn_v=$(port_get "$1")
  if [ -z "$pn_v" ]; then
    if port_has "$1"; then pn_w=empty; else pn_w="not in the file"; fi
    say "port.conf: $1 is $pn_w; what it names is skipped"
  elif port_node_ok "$pn_v" "$2" "$3"; then
    PICKED=$pn_v
  else
    say "port.conf: $1 '$pn_v' is not a node of the shape $2/<name>...; it is never touched"
  fi
  return 0
}

# pf_port: R-15.3. bin/port.conf is there, is root's, passes the reader and is the file of this phone. A refusal says
# which of these it is. Run by the preflight and again by the session (at its start nothing is changed yet).
pf_port() {
  pt_f=$STAGE/bin/port.conf
  if [ ! -e "$pt_f" ] && [ ! -L "$pt_f" ]; then
    pf_refuse "the stage has no port.conf: set the mode up again"
  fi
  regular_roots "$pt_f" || pf_refuse "bin/port.conf is not a regular file of root's; set the mode up again"
  port_load "$pt_f" || pf_refuse "bin/port.conf is not usable ($PORT_ERR); set the mode up again"
  if port_has port.format && [ "$(port_get port.format)" != 1 ] && [ "$(port_get port.format)" != 2 ]; then
    pf_refuse "port.conf has format $(port_get port.format) and these scripts read formats 1 and 2; update the app"
  fi
  pt_dev=$(getprop ro.product.device)
  pt_soc=$(getprop ro.soc.model)
  pt_pd=$(port_get port.device)
  pt_ps=$(port_get port.soc)
  if [ -z "$pt_pd" ] || [ -z "$pt_ps" ] || [ "$pt_pd" != "$pt_dev" ] || [ "$pt_ps" != "$pt_soc" ]; then
    pf_refuse "port.conf is for another phone (it names device '$pt_pd' with SoC '$pt_ps'; this phone is device '${pt_dev:-unknown}' with SoC '${pt_soc:-unknown}')"
  fi
}

# port_prepare: the session's and the helpers' look at the loaded file (R-15.4). Sets CK_CPU (folder of the CPU limit
# files), CK_CAP (the GPU cap node), CK_CAPTAB (its table of frequencies), CK_GPU (the GPU's folder under /sys/class)
# and WD_ITEMS (the watchdog devices, blank separated); each is empty when its key is empty, absent or of a wrong
# shape. The paths are as the phone names them (no test prefix).
port_prepare() {
  pick_node clocks.cpu_limit_dir /sys/devices/system/cpu 1
  CK_CPU=$PICKED
  pick_node clocks.gpu_cap /sys/kernel 2
  CK_CAP=$PICKED
  CK_CAPTAB=
  if [ -n "$CK_CAP" ]; then
    pick_node clocks.gpu_cap_table /sys/kernel 2
    CK_CAPTAB=$PICKED
  fi
  pick_node gpu.sysfs /sys/class 2
  CK_GPU=$PICKED
  port_prepare_wd
  return 0
}

# port_prepare_wd: WD_ITEMS alone (the feeder needs no more)
port_prepare_wd() {
  WD_ITEMS=
  for pp_i in $(port_list watchdog.devices); do
    if port_dev_ok "$pp_i"; then
      WD_ITEMS="$WD_ITEMS $pp_i"
    else
      say "port.conf: watchdog.devices item '$pp_i' is not /dev/<name>; it is never written"
    fi
  done
  WD_ITEMS=${WD_ITEMS# }
  if [ -z "$WD_ITEMS" ]; then say "port.conf: no watchdog device is named; only what system_server holds of /dev/watchdog and /dev/softdog is fed"; fi
  return 0
}

# pf_phone: the phone's own facts for the answer's row. Whether the phone is the one the stage's port.conf is for is
# pf_port's check (device and SoC); no list of phones is kept here (R-1.7).
pf_phone() {
  pf_model=$(getprop ro.product.model)
  pf_dev=$(getprop ro.product.device)
  pf_soc=$(getprop ro.soc.model)
  pf_row "model $pf_model device $pf_dev soc $pf_soc"
}

pf_stage() {
  for pf_n in asoft_session.sh asoft_return.sh; do
    if ! regular_roots "$STAGE/bin/$pf_n" || [ ! -x "$STAGE/bin/$pf_n" ]; then
      pf_refuse "bin/$pf_n is missing, not root's or not executable; put the scripts again"
    fi
  done
  real_dir_roots "$STAGE" || pf_refuse "the stage is not a real folder owned by root; set the mode up again"
  real_dir_roots "$STAGE/bin" || pf_refuse "the stage's bin/ is not a real folder owned by root; set the mode up again"
}

# pf_set_dirs: R-5.5 with the places of R-14.1 and the Data store of R-14.7
pf_set_dirs() {
  [ -f "$STAGE/bin/app.path" ] || pf_refuse "bin/app.path is missing; put it again (the stage does not know the app's folder)"
  [ -n "$APP" ] || pf_refuse "bin/app.path is not root's or does not name the app's data folder; put it again"
  app_base_ok || pf_refuse "the app's data folder $APP_L is not as Android makes it (a real folder of the app's own uid 10000 to 19999, under /data/data, which only root or the system owns; nobody else may write there)"
  [ -d "$STAGE/runtime" ] || pf_refuse "no runtime installed; the engine comes with it"
  real_dir_roots "$STAGE/runtime" || pf_refuse "the stage's runtime/ is not a real folder owned by root"
  [ -d "$IMG" ] || pf_refuse "no iOS image set installed"
  apps_chain "$IMG" || pf_refuse "the image set's folder, or one above it, is not a real folder of the app's"
  if [ ! -d "$DATA" ] || [ -L "$DATA" ] || ! apps_chain "$DATA"; then
    pf_refuse "the Data store folder is missing or not the app's; the app makes it before Start"
  fi
}

# pf_engine <runtime folder>: the engine file XNUHOST of that folder (R-5.6); the list is read from the stage
pf_engine() {
  pf_eng=$1/$XNUHOST
  [ -f "$STAGE/runtime.sha256" ] || pf_refuse "runtime.sha256 is missing; the runtime is not installed properly"
  pf_good=$(list_parse "$STAGE/runtime.sha256")
  list_has_name "$pf_good" "$XNUHOST" || pf_refuse "the engine $XNUHOST is not named in runtime.sha256"
  if [ -L "$pf_eng" ] || [ ! -f "$pf_eng" ]; then pf_refuse "the engine $XNUHOST is not a regular file"; fi
  is_roots "$pf_eng" || pf_refuse "the engine $XNUHOST is not root's"
  [ -x "$pf_eng" ] || pf_refuse "the engine $XNUHOST is not executable"
  if [ "$(hex_at "$pf_eng" 0 5)" != "7f 45 4c 46 02" ] || [ "$(hex_at "$pf_eng" 18 2)" != "b7 00" ]; then
    pf_refuse "the engine $XNUHOST is not an arm64 program (not a 64-bit AArch64 ELF file)"
  fi
}

# pf_list_file <file> <what> <json name>: the checks that every sha256 list has; the good lines go to PF_GOOD
pf_list_file() {
  regular_roots "$1" || pf_refuse "$2 is missing or not root's"
  [ -s "$1" ] || pf_refuse "$2 is empty"
  PF_GOOD=$(list_parse "$1")
  pf_bad=$(printf '%s\n' "$PF_GOOD" | sed -n 's/^B //p')
  [ -z "$pf_bad" ] || pf_refuse "$2 has bad lines: $pf_bad"
  list_has_name "$PF_GOOD" "$3" || pf_refuse "$2 does not list $3"
}

# pf_runtime <runtime folder>: R-5.7 for that folder; the list is read from the stage
pf_runtime() {
  pf_list_file "$STAGE/runtime.sha256" runtime.sha256 runtime.json
  pf_v=$(verify_listed "$1" "$PF_GOOD" - 0)
  case $pf_v in
    K*) ;;
    P*) pf_refuse "runtime: ${pf_v#P }" ;;
    *) pf_refuse "runtime: the check gave no answer" ;;
  esac
  pf_x=$(unlisted_in "$1" "$PF_GOOD")
  [ -z "$pf_x" ] || pf_refuse "runtime has files that runtime.sha256 does not list: $pf_x"
  pf_x=$(first_foreign_dir "$1")
  [ -z "$pf_x" ] || pf_refuse "runtime has a folder that is not root's: ${pf_x#$TR}"
  pf_row "runtime $(printf '%s\n' "$PF_GOOD" | grep -c '^G ') hashed"
}

# pf_image <image folder> <hash|nohash>: R-5.8 for that folder (its files and folders must be the app's); the lists are
# read from the stage. With nohash no SHA-256 is recomputed (the re-check of R-6.31 step 7a); the ownership and
# image.ids checks stay.
pf_image() {
  pf_list_file "$STAGE/image.sha256" image.sha256 manifest.json
  pf_idf=$STAGE/image.ids
  regular_roots "$pf_idf" || pf_refuse "image.ids is missing or not root's"
  pf_x=$(awk '$1 !~ /^[0-9]+:[0-9]+:[0-9]+:[0-9]+$/ || NF < 2 { if (n < 3) out = out (n ? "; " : "") "line " NR; n++ } END { if (n) print out }' "$pf_idf")
  [ -z "$pf_x" ] || pf_refuse "image.ids has bad lines: $pf_x"
  pf_all=0
  if [ "$2" = nohash ]; then pf_all=n; elif [ "${ASOFT_VERIFY_IMAGE:-}" = 1 ]; then pf_all=1; fi
  OWNFN=is_apps
  pf_v=$(verify_listed "$1" "$PF_GOOD" "$pf_idf" "$pf_all")
  case $pf_v in
    K*) ;;
    P*) pf_refuse "image: ${pf_v#P }" ;;
    *) pf_refuse "image: the check gave no answer" ;;
  esac
  pf_x=$(unlisted_in "$1" "$PF_GOOD")
  [ -z "$pf_x" ] || pf_refuse "image has files that image.sha256 does not list: $pf_x"
  pf_x=$(first_foreign_dir "$1")
  OWNFN=is_roots
  [ -z "$pf_x" ] || pf_refuse "image has a folder that is not the app's: ${pf_x#$TR}"
  pf_row "image $(printf '%s\n' "$PF_GOOD" | grep -c '^G ') checked ${pf_v#K } rehashed"
}

pf_tools() {
  find_tools
  [ -n "$BUSYBOX" ] || pf_refuse "no busybox in any root manager's folder"
  pf_have=$("$BUSYBOX" --list 2>/dev/null)
  pf_miss=
  for pf_n in sh mount unshare nsenter setsid awk grep sed; do
    printf '%s\n' "$pf_have" | grep -qx "$pf_n" || pf_miss="$pf_miss $pf_n"
  done
  [ -z "$pf_miss" ] || pf_refuse "the busybox lacks the applets:$pf_miss"
  [ -n "$RESETPROP" ] || pf_refuse "no resetprop in any root manager's folder (without it the return cannot restore Android's boot counters)"
  pf_row "busybox ${BUSYBOX#$TR}"
}

pf_init_ns() {
  pf_a=$(readlink "$TR/proc/self/ns/mnt" 2>/dev/null)
  pf_b=$(readlink "$TR/proc/1/ns/mnt" 2>/dev/null)
  if [ -z "$pf_a" ] || [ "$pf_a" != "$pf_b" ]; then pf_refuse "this shell is not in init's mount namespace"; fi
}

# group A: the phone and its files (R-5.2 to R-5.10)
pf_group_a() {
  [ "$ABI" = 1 ] || pf_refuse "session ABI $ABI in the runtime, 1 in this app; update the older of the two"
  if [ $TEST = 0 ] && [ "$MYUID" != 0 ]; then pf_refuse "not root"; fi
  command -v sha256sum > /dev/null 2>&1 || pf_refuse "sha256sum is missing"
  # nothing below may be judged without an awk that runs (R-1.5): the layer proved it, or there is none
  have_awk || pf_refuse "there is no awk that runs on this phone (the system has none and the root manager's busybox has none that works)"
  pf_phone
  pf_stage
  pf_port
  pf_set_dirs
  pf_engine "$STAGE/runtime"
  pf_runtime "$STAGE/runtime"
  pf_image "$IMG" hash
  pf_tools
  pf_init_ns
  pf_row "selinux $(getenforce 2> /dev/null)"
}

pf_android_whole() {
  if [ "$(getprop sys.boot_completed)" != 1 ] || [ "$(getprop init.svc.zygote)" != running ] \
    || [ -z "$(pidof system_server 2> /dev/null)" ] || [ "$(getprop init.svc.surfaceflinger)" != running ]; then
    pf_refuse "Android's framework is down (a session is open or a return is still running); a restart of the phone is needed first"
  fi
}

pf_no_session_left() {
  pf_m=$(mount_hits "$TR/proc/self/mountinfo")
  if [ -n "$pf_m" ]; then
    pf_refuse "a session is open or never returned (mounted: $(printf '%s' "$pf_m" | tr '\n' ' ')); a restart of the phone is needed first"
  fi
  rd1 "$CONTROL/boot"
  if [ -n "$RD" ] && [ "$RD" = "$(cat "$TR/proc/sys/kernel/random/boot_id" 2> /dev/null)" ]; then
    if read_state "$CONTROL/state"; then
      case $STATE in
        starting|running|returning) pf_refuse "a session is open (state $STATE); a restart of the phone is needed first" ;;
      esac
    fi
  fi
  if [ -f "$CONTROL/xnuhost.pid" ] && [ -f "$CONTROL/mntns" ]; then
    rd1 "$CONTROL/xnuhost.pid"
    pf_p=$RD
    rd1 "$CONTROL/mntns"
    if is_uint "$pf_p" && [ -n "$RD" ] && [ "$(ns_of "$pf_p")" = "$RD" ]; then
      pf_refuse "a session's engine (pid $pf_p) still runs in its mount namespace; a restart of the phone is needed first"
    fi
  fi
  if [ -f "$TR/sys/fs/cgroup/asoft_session/cgroup.procs" ]; then
    for pf_p in $(head -n 3 "$TR/sys/fs/cgroup/asoft_session/cgroup.procs" 2> /dev/null); do
      if pid_alive "$pf_p"; then pf_refuse "a session's process (pid $pf_p) is still in the session cgroup; a restart of the phone is needed first"; fi
    done
  fi
}

# pf_ways_back: getevent, ps, the volume keys, the battery (R-5.13). Sets KEYDEVS (one device per line).
pf_ways_back() {
  command -v getevent > /dev/null 2>&1 || pf_refuse "getevent is missing (the volume keys could not be read)"
  command -v ps > /dev/null 2>&1 || pf_refuse "ps is missing"
  # a hung getevent counts as a device list without the keys (R-1.6.21)
  pf_ge=$(timeout 5 getevent -pl 2> /dev/null) || pf_ge=
  case $pf_ge in *KEY_VOLUMEUP*) ;; *) pf_refuse "no input device has the volume up key" ;; esac
  case $pf_ge in *KEY_VOLUMEDOWN*) ;; *) pf_refuse "no input device has the volume down key" ;; esac
  KEYDEVS=$(printf '%s\n' "$pf_ge" | awk '/^add device/ { dev = $NF } /KEY_VOLUMEUP|KEY_VOLUMEDOWN/ { if (dev != "") print dev }' | LC_ALL=C sort -u)
  [ -n "$KEYDEVS" ] || pf_refuse "no volume key device found"
  pf_cap=$(first_line_of "$TR/sys/class/power_supply/battery/capacity")
  pf_tmp=$(first_line_of "$TR/sys/class/power_supply/battery/temp")
  if ! is_uint "$pf_cap" || ! is_int "$pf_tmp"; then pf_refuse "the battery is not readable (capacity or temperature)"; fi
  pf_stat=$(first_line_of "$TR/sys/class/power_supply/battery/status")
  if num_lt "$pf_cap" 30 && [ "$pf_stat" != Charging ] && [ "$pf_stat" != Full ]; then
    pf_refuse "battery too low ($pf_cap percent) and not charging"
  fi
  if num_ge "$pf_tmp" 420; then
    pf_refuse "battery too warm ($(awk -v t="$pf_tmp" 'BEGIN { printf "%.1f", t / 10 }') degrees C)"
  fi
  pf_row_battery="battery $pf_cap $pf_tmp"
}

pf_free_space() {
  pf_fs=$(stat -f -c '%a %S' "$TR/data" 2> /dev/null)
  pf_bytes=$(awk -v s="$pf_fs" 'BEGIN { split(s, a, " "); printf "%.0f", a[1] * a[2] }')
  if ! num_ge "$pf_bytes" 2147483648; then
    pf_refuse "/data has $(awk -v b="$pf_bytes" 'BEGIN { printf "%d", b / 1048576 }') MiB free, below the 2048 MiB a session needs"
  fi
  pf_row_free="free $(awk -v b="$pf_bytes" 'BEGIN { printf "%d", b / 1048576 }')"
}

# group B: the state of the phone now (R-5.11 to R-5.17). The session repeats it at its start.
pf_group_b() {
  pf_android_whole
  pf_no_session_left
  pf_ways_back
  pf_free_space
  [ -w "$TR/sys/power/wake_lock" ] || pf_refuse "/sys/power/wake_lock is not writable (without it the phone could fall asleep while Android's framework is stopped)"
  if [ "${ASOFT_APP:-}" = 1 ] && [ "${ASOFT_ACK:-}" != 1 ]; then
    pf_refuse "the experimental step was not confirmed"
  fi
  valid_render "$RENDER" || pf_refuse "the render size must be full or fast, then ,hz60, ,fps and ,cell when wanted, not $RENDER"
}

mode_preflight() {
  if [ $# -ne 3 ] || ! pf_args "$1" "$2"; then
    printf '@@REFUSED usage: --preflight <xnuhost> <abi> <render>\n'
    exit 3
  fi
  XNUHOST=$1
  ABI=$2
  RENDER=$3
  PF_MODE=pre
  setup_tools
  app_load || true
  pf_group_a
  pf_group_b
  pf_row "$pf_row_battery"
  pf_row "$pf_row_free"
  pf_row "render $RENDER"
  pf_row "keys $(printf '%s' "$KEYDEVS" | tr '
' ',' | sed 's/,$//')"
  printf '%s' "$PF_ROWS"
  printf '@@OK preflight
'
  exit 0
}

# ---- the session: step 1 and the baseline ------------------------------------------------------------

# save_port: the file that passed the checks goes to control/ (the return reads it there) and to session/ (the engine
# reads it as /data/session/port.conf); both are root's, mode 0600
save_port() {
  { port_dump > "$CONTROL/port.conf"; } 2> /dev/null || return 1
  { port_dump > "$SESS/port.conf"; } 2> /dev/null || return 1
  say "port.conf $(port_get port.id) is copied to control/ and session/ ($(port_dump | awk 'END { print NR }') keys)"
  pu_x=$(port_unknown)
  if [ -n "$pu_x" ]; then say "port.conf: keys these scripts do not know are ignored: ${pu_x% }"; fi
  return 0
}

# mkdir700 <path>: make a folder (and parents) for root alone
mkdir700() {
  mkdir -p "$1" 2> /dev/null || return 1
  chmod 0700 "$1" 2> /dev/null || return 1
  if [ $TEST = 0 ]; then chown 0:0 "$1" 2> /dev/null || return 1; fi
  return 0
}

# top_word <file>: the largest all-digit word of a file (nothing when there is none)
top_word() {
  tr -s ' \n\t' '\n\n\n' < "$1" 2> /dev/null | awk '$0 ~ /^[0-9]+$/ { if (!f || $0 + 0 > m + 0) { m = $0; f = 1 } } END { if (f) printf "%s\n", m }'
}

# base_clocks: base/clocks (R-6.10)
base_clocks() {
  bc_f=$CONTROL/base/clocks
  true > "$bc_f"
  if [ -n "$CK_CPU" ]; then
    for bc_n in cpufreq_max_limit cpufreq_min_limit; do
      rd1 "$TR$CK_CPU/$bc_n"
      if is_int "$RD"; then printf '%s/%s %s -1\n' "$CK_CPU" "$bc_n" "$RD" >> "$bc_f"; fi
    done
  fi
  for bc_d in "$TR"/sys/devices/system/cpu/cpufreq/policy*; do
    [ -d "$bc_d" ] || continue
    rd1 "$bc_d/cpuinfo_min_freq"; bc_cmin=$RD
    rd1 "$bc_d/cpuinfo_max_freq"; bc_cmax=$RD
    rd1 "$bc_d/scaling_min_freq"; bc_smin=$RD
    rd1 "$bc_d/scaling_max_freq"; bc_smax=$RD
    if is_int "$bc_cmin" && is_int "$bc_cmax" && is_int "$bc_smin" && is_int "$bc_smax"; then
      printf '%s/scaling_min_freq %s %s\n' "${bc_d#$TR}" "$bc_smin" "$bc_cmin" >> "$bc_f"
      printf '%s/scaling_max_freq %s %s\n' "${bc_d#$TR}" "$bc_cmax" "$bc_cmax" >> "$bc_f"
    fi
  done
  if [ -n "$CK_CAP" ] && [ -n "$CK_CAPTAB" ]; then
    rd1 "$TR$CK_CAP"
    if is_int "$RD" && [ -f "$TR$CK_CAPTAB" ]; then
      bc_top=$(top_word "$TR$CK_CAPTAB")
      if [ -n "$bc_top" ]; then printf '%s %s %s\n' "$CK_CAP" "$RD" "$bc_top" >> "$bc_f"; fi
    fi
  fi
  bc_pwr=
  if [ -n "$CK_GPU" ]; then
    rd1 "$TR$CK_GPU/max_gpuclk"
    if is_int "$RD" && [ -f "$TR$CK_GPU/gpu_available_frequencies" ]; then
      bc_top=$(top_word "$TR$CK_GPU/gpu_available_frequencies")
      if [ -n "$bc_top" ]; then printf '%s/max_gpuclk %s %s\n' "$CK_GPU" "$RD" "$bc_top" >> "$bc_f"; fi
    fi
    bc_pwr=$(first_line_of "$TR$CK_GPU/thermal_pwrlevel")
  fi
  bc_vals=$(awk '{ printf "%s%s %s", (n++ ? ", " : ""), $1, $2 }' "$bc_f")
  say "baseline clocks: ${bc_vals:-none found}${bc_pwr:+; thermal_pwrlevel $bc_pwr}"
}

# base_usb: base/usb (R-6.11)
base_usb() {
  bu_f=$CONTROL/base/usb
  bu_cfg=$(getprop sys.usb.config)
  bu_per=$(getprop persist.sys.usb.config)
  bu_adb=0
  case ",$bu_cfg," in *,adb,*) bu_adb=1 ;; esac
  case ",$bu_per," in *,adb,*) bu_adb=1 ;; esac
  # settings needs the framework and can hang: a timeout is an empty answer (R-1.6.21)
  if [ $bu_adb = 0 ] && [ "$(timeout 10 settings get global adb_enabled 2> /dev/null)" = 1 ]; then bu_adb=1; fi
  bu_ctl=$(getprop sys.usb.controller)
  case $bu_ctl in
    ''|.|..|*/*|*[!A-Za-z0-9._:-]*) bu_ctl= ;;
  esac
  bu_udc=$(head -c 64 "$TR/config/usb_gadget/g1/UDC" 2> /dev/null | tr -d '\n')
  if [ "$bu_udc" = none ]; then bu_udc=; fi
  bu_rep=0
  if [ -e "$STAGE/usb-repair" ] || [ "${ASOFT_USB_REPAIR:-}" = 1 ]; then bu_rep=1; fi
  {
    printf 'adb=%s\n' "$bu_adb"
    printf 'config=%s\n' "$bu_cfg"
    printf 'state=%s\n' "$(getprop sys.usb.state)"
    printf 'persist=%s\n' "$bu_per"
    printf 'controller=%s\n' "$bu_ctl"
    printf 'udc=%s\n' "$bu_udc"
    printf 'adbd=%s\n' "$(getprop init.svc.adbd)"
    printf 'configfs=%s\n' "$(getprop sys.usb.configfs)"
    printf 'repair=%s\n' "$bu_rep"
  } > "$bu_f"
  say "baseline usb: adb=$bu_adb config='$bu_cfg' controller='$bu_ctl' repair=$bu_rep"
}

# home_pkg_ok <name>: a plain package name for the home app: letters, digits, _ and dots, 2 to 7 parts each starting
# with a letter, and not `android` (the chooser)
home_pkg_ok() {
  case $1 in ''|.*|*.|*..*|android) return 1 ;; esac
  case $1 in *[!A-Za-z0-9_.]*) return 1 ;; esac
  hp_r=$1
  hp_c=0
  while [ -n "$hp_r" ]; do
    hp_s=${hp_r%%.*}
    case $hp_r in
      *.*) hp_r=${hp_r#*.} ;;
      *) hp_r= ;;
    esac
    case $hp_s in
      [A-Za-z]*) ;;
      *) return 1 ;;
    esac
    hp_c=$((hp_c + 1))
  done
  [ $hp_c -ge 2 ] && [ $hp_c -le 7 ]
}

# base_home: base/launcher (R-6.14a): the package of the home app, for the return's "Android is up" check. Both
# commands need the framework and can hang: a timeout is an empty answer. Never a reason to stop the start.
base_home() {
  bh_f=$CONTROL/base/launcher
  rm -f "$bh_f" 2> /dev/null
  bh_v=
  bh_src=
  bh_a=$(timeout 10 cmd role get-role-holders --user 0 android.app.role.HOME 2> /dev/null \
    | awk 'NR == 1 { sub(/\r$/, ""); sub(/^[ \t]+/, ""); sub(/[ \t]+$/, ""); print }')
  if home_pkg_ok "$bh_a"; then
    bh_v=$bh_a
    bh_src="the HOME role holder"
  else
    bh_b=$(timeout 10 cmd package resolve-activity --brief --user 0 -a android.intent.action.MAIN -c android.intent.category.HOME 2> /dev/null \
      | awk '{ sub(/\r$/, "") } NF { l = $0 } END { sub(/^[ \t]+/, "", l); sub(/[ \t]+$/, "", l); i = index(l, "/"); if (i > 0) l = substr(l, 1, i - 1); print l }')
    if home_pkg_ok "$bh_b"; then
      bh_v=$bh_b
      bh_src="the HOME activity the package manager resolves"
    fi
  fi
  if [ -n "$bh_v" ] && { printf '%s\n' "$bh_v" > "$bh_f"; } 2> /dev/null; then
    say "baseline home app: $bh_v (from $bh_src)"
  else
    rm -f "$bh_f" 2> /dev/null
    say "baseline home app: none found (no plain package name from the HOME role or the HOME activity); nothing recorded"
  fi
  return 0
}

# write_baseline: everything of R-6.9 while Android is whole
write_baseline() {
  wb_b=$CONTROL/base
  printf '%s\n' "$BOOT_ID" > "$wb_b/boot_id"
  getenforce > "$wb_b/selinux" 2> /dev/null
  getprop > "$wb_b/props" 2> /dev/null
  for wb_n in vold keystore2 surfaceflinger servicemanager; do
    wb_p=$(pidof "$wb_n" 2> /dev/null | tr ' ' ',')
    printf '%s %s\n' "$wb_n" "${wb_p:--}"
  done > "$wb_b/pids"
  awk '{ print $5 }' "$TR/proc/1/mountinfo" 2> /dev/null | LC_ALL=C sort -u > "$wb_b/mounts"
  true > "$wb_b/backlight"
  for wb_n in "$TR"/sys/class/backlight/*/brightness; do
    [ -f "$wb_n" ] || continue
    rd1 "$wb_n"
    printf '%s %s\n' "${wb_n#$TR}" "$RD" >> "$wb_b/backlight"
  done
  base_clocks
  base_usb
  base_home
  say "baseline boot id: $BOOT_ID"
  say "baseline SELinux: $(cat "$wb_b/selinux")"
  say "baseline daemon pids: $(tr '
' ';' < "$wb_b/pids")"
}

step_one() {
  banner 1 "session folder and baseline"
  for s1_n in session control logs; do
    if [ -L "$STAGE/$s1_n" ]; then
      say "refused: $s1_n is a link; nothing was touched"
      exit 2
    fi
  done
  mkdir700 "$STAGE/logs" || { say "could not make logs/"; exit 4; }
  if [ -s "$SESS/xnuhost.log" ]; then
    s1_err=$(mv -f "$SESS/xnuhost.log" "$STAGE/logs/xnuhost-$(now).log" 2>&1) \
      || say "could not keep the old session log (${s1_err:-no message}); it is lost with the rebuild"
  fi
  ls -t "$STAGE/logs" 2> /dev/null | grep '^xnuhost-.*\.log$' | tail -n +6 | while read -r s1_f; do
    rm -f "$STAGE/logs/$s1_f"
  done
  # why the last session came back is that session's (R-7.40a): a new session starts without it
  rm -f "$STAGE/return.cause"
  rm -rf "$SESS" "$CONTROL"
  # the Data store is the app's own folder (R-14.1): never made or changed here
  s1_list="$CONTROL/base $CONTROL/keys $SESS/tmp"
  for s1_n in $s1_list; do
    mkdir700 "$s1_n" || { say "could not make ${s1_n#$TR}"; exit 4; }
  done
  # the root manager's busybox lives under /data/adb, which the guest's cover hides: keep a copy (R-1.6.4)
  rm -f "$STAGE/bin/busybox"
  if [ -z "$BUSYBOX" ] || ! a_copy_busybox "$BUSYBOX" "$STAGE/bin/busybox"; then
    say "could not copy the busybox into the stage; nothing of Android has changed"
    exit 4
  fi
  BB=$STAGE/bin/busybox
  true > "$SESS/xnuhost.log"
  printf '%s\n' "$BOOT_ID" > "$CONTROL/boot"
  set_state starting
  if ! save_port; then
    say "could not write port.conf into control/ and session/; nothing of Android has changed"
    exit 4
  fi
  write_baseline
}

# ---- the session: step 2, arming the way back --------------------------------------------------------

# return_requested: a return was asked (R-6.5): session/return.request exists or the state is not "starting"
return_requested() {
  request_exists && return 0
  read_state "$CONTROL/state" || return 0
  [ "$STATE" = starting ] || return 0
  return 1
}

release_lock() {
  if [ $HAVE_LOCK = 1 ]; then
    HAVE_LOCK=0
    if [ ! -e "$CONTROL/stop.lock/return" ]; then rmdir "$CONTROL/stop.lock" 2> /dev/null; fi
  fi
  return 0
}

# close_for_return <what>: the return request came before <what>: this session stops here (the return brings Android back)
close_for_return() {
  say "the return request came before $1 (request: $(request_head)); this session stops here and the return brings Android back"
  release_lock
  exit 4
}

# check_return <context>: end the session when a return was asked
check_return() {
  if return_requested; then close_for_return "$1"; fi
  return 0
}

# spawn_helper <name> <outfile> <mode args...>: start one of this script's helper modes, detached
spawn_helper() {
  sh_name=$1
  sh_out=$2
  shift 2
  a_spawn "$sh_name" -o "$sh_out" -- "$BB" setsid "$SH" "$SCRIPT" "$@"
}

step_two() {
  banner 2 "arming the way back"
  spawn_helper watcher "$STAGE/return.log" --watch "$RETURN_MAX"
  KEYTOKEN=$$.$(now)
  printf '%s\n' "$KEYTOKEN" > "$CONTROL/keys/session"
  printf '%s\n' UP > "$CONTROL/keys/up"
  printf '%s\n' UP > "$CONTROL/keys/down"
  for s2_d in $KEYDEVS; do
    spawn_helper keys /dev/null --keys "$s2_d" "$KEYTOKEN"
  done
  # shellcheck disable=SC2086
  spawn_helper poll /dev/null --keys-poll "$KEYTOKEN" $KEYDEVS
  EXPECT=$(($(printf '%s\n' "$KEYDEVS" | grep -c .) + 1))
  a_write /sys/power/wake_lock asoft_session
  s2_n=0
  while [ $s2_n -lt 25 ]; do
    rd1 "$CONTROL/watcher.pid"
    if [ -n "$RD" ] && [ "$(count_lines "$CONTROL/keys/pids")" = "$EXPECT" ]; then break; fi
    nap 0.2
    s2_n=$((s2_n + 1))
  done
  s2_faults=
  rd1 "$CONTROL/watcher.pid"
  if ! is_uint "$RD" || ! pid_alive "$RD"; then s2_faults="$s2_faults the watcher is gone;"; fi
  s2_cnt=$(count_lines "$CONTROL/keys/pids")
  if [ "$s2_cnt" != "$EXPECT" ]; then s2_faults="$s2_faults $s2_cnt key readers are listed, $EXPECT expected;"; fi
  if [ -f "$CONTROL/keys/pids" ]; then
    while read -r s2_p; do
      if ! is_uint "$s2_p" || ! pid_alive "$s2_p"; then s2_faults="$s2_faults key reader $s2_p is gone;"; fi
    done < "$CONTROL/keys/pids"
  fi
  if ! tr ' ' '\n' < "$TR/sys/power/wake_lock" 2> /dev/null | grep -qxF asoft_session; then
    s2_faults="$s2_faults the asoft_session wakelock is missing;"
  fi
  if [ -n "$s2_faults" ]; then
    say "arming the way back failed:$s2_faults Android was NOT stopped"
    set_state failed
    a_return switch-not-armed
    exit 4
  fi
  say "way back armed: both volume keys pressed together for 3 s; key devices: $(printf '%s' "$KEYDEVS" | tr '\n' ' '); watcher $(cat "$CONTROL/watcher.pid"), key readers $(tr '\n' ' ' < "$CONTROL/keys/pids")"
  say "last resort: keep power and volume down pressed; the phone restarts after about 7 s"
  check_return "Android's framework is stopped"
}

# ---- the session: step 3, stopping the framework -------------------------------------------------------

# start_bootscreen: R-6.24. Always returns success; says why when it does not start.
start_bootscreen() {
  bs_why=
  bs_ap=$TR/system/bin/app_process
  if [ "${ASOFT_BOOTSCREEN:-}" = 0 ]; then
    bs_why="it is switched off (ASOFT_BOOTSCREEN=0)"
  elif ! regular_roots "$STAGE/bin/boot.path"; then
    bs_why="bin/boot.path is missing or not root's"
  else
    bs_apk=$(first_line_of "$STAGE/bin/boot.path" | tr -d '\r')
    if ! printf '%s\n' "$bs_apk" | grep -Eq '^[A-Za-z0-9._/=~+-]+$'; then
      bs_why="bin/boot.path is not a plain path"
    else
      case $bs_apk in
        *..*) bs_why="bin/boot.path has .. in it" ;;
        /data/app/*/com.asoft.ios*/base.apk) ;;
        *) bs_why="bin/boot.path is not this app's apk" ;;
      esac
    fi
    if [ -z "$bs_why" ] && { [ -L "$TR$bs_apk" ] || [ ! -f "$TR$bs_apk" ]; }; then bs_why="the apk is not a regular file"; fi
    if [ -z "$bs_why" ] && [ ! -x "$bs_ap" ]; then bs_why="app_process was not found"; fi
  fi
  if [ -n "$bs_why" ]; then
    say "boot screen not started: $bs_why; the display stays dark until iOS draws"
    return 0
  fi
  rm -f "$CONTROL/bootscreen.stop"
  a_spawn bootscreen -v "CLASSPATH=$TR$bs_apk" -o "$CONTROL/bootscreen.log" -- "$BB" setsid "$bs_ap" /system/bin com.asoft.ios.RootedBootScreen "$TR$bs_apk" "$STAGE" 1800
  printf '%s\n' "$SPAWN_PID" > "$CONTROL/bootscreen.pid"
  say "boot screen started (pid hint $SPAWN_PID, log control/bootscreen.log)"
  return 0
}

# record_softdog_nodes: R-6.6.2, before system_server's descriptors vanish. A port file that names no watchdog device
# (the port the app makes up for a phone without one) leaves the search to the two usual names: what system_server
# holds of them is recorded and fed, so that the phone's software watchdog does not run out under the guest (R-15.7).
record_softdog_nodes() {
  rs_all=
  rs_names=$WD_ITEMS
  if [ -z "$rs_names" ]; then rs_names="/dev/watchdog /dev/softdog"; fi
  for rs_pid in $(pidof system_server 2> /dev/null); do
    for rs_fd in "$TR/proc/$rs_pid/fd"/*; do
      [ -L "$rs_fd" ] || continue
      rs_t=$(readlink "$rs_fd" 2> /dev/null)
      for rs_i in $rs_names; do
        case $rs_t in
          "$rs_i"*)
            if [ -n "$WD_ITEMS" ] || port_dev_ok "$rs_t"; then rs_all="$rs_all$rs_t$NL"; fi
            break ;;
        esac
      done
    done
  done
  printf '%s' "$rs_all" | LC_ALL=C sort -u > "$CONTROL/softdog_nodes"
}

take_stop_lock() {
  tl_n=0
  while ! mkdir "$CONTROL/stop.lock" 2> /dev/null; do
    if [ $tl_n -ge 75 ]; then return 1; fi
    nap 0.2
    tl_n=$((tl_n + 1))
  done
  HAVE_LOCK=1
  return 0
}

# clock_node_ok <node>: R-6.14's allow list, no ..
clock_node_ok() {
  case $1 in *..*) return 1 ;; esac
  case $1 in
    /sys/devices/system/cpu/cpufreq/policy*/scaling_m??_freq)
      cn_r=${1#/sys/devices/system/cpu/cpufreq/policy}
      cn_p=${cn_r%%/*}
      is_uint "$cn_p" || return 1
      case ${cn_r#*/} in */*) return 1 ;; esac
      return 0
      ;;
  esac
  # the nodes the port file names (shape-checked by port_prepare; an empty variable allows nothing)
  if [ -n "$CK_CPU" ]; then
    case $1 in
      "$CK_CPU/cpufreq_max_limit"|"$CK_CPU/cpufreq_min_limit") return 0 ;;
    esac
  fi
  if [ -n "$CK_CAP" ] && [ "$1" = "$CK_CAP" ]; then return 0; fi
  if [ -n "$CK_GPU" ] && [ "$1" = "$CK_GPU/max_gpuclk" ]; then return 0; fi
  return 1
}

lift_clocks() {
  # a limit is never lifted without the mark that puts it back (R-6.14)
  if ! write_mark "$CONTROL/clocks.set"; then
    say "the mark control/clocks.set could not be written; the clock limits are not lifted"
    return 0
  fi
  while read -r lc_node lc_old lc_new; do
    clock_node_ok "$lc_node" || continue
    is_int "$lc_old" && is_int "$lc_new" || continue
    if a_write "$lc_node" "$lc_new"; then
      rd1 "$TR$lc_node"
      say "clock $lc_node $lc_old -> $lc_new (reads $RD)"
    else
      rd1 "$TR$lc_node"
      say "clock $lc_node not written (left at $RD)"
    fi
  done < "$CONTROL/base/clocks"
  if [ -n "$CK_CPU" ] && [ -f "$TR$CK_CPU/limit_stat" ]; then
    say "${CK_CPU##*/} limit_stat: $(tr '\n' ' ' < "$TR$CK_CPU/limit_stat" | cut -c 1-300)"
  fi
  if [ -n "$CK_GPU" ]; then
    for lc_n in thermal_pwrlevel max_gpuclk; do
      if [ -f "$TR$CK_GPU/$lc_n" ]; then
        rd1 "$TR$CK_GPU/$lc_n"
        say "${CK_GPU##*/} $lc_n: $RD"
      fi
    done
  fi
}

# feed_watchdogs_once: write V once to each device of the port file's watchdog.devices and to each recorded node that
# is a character device
feed_watchdogs_once() {
  fw_list=$({ for fw_i in $WD_ITEMS; do printf '%s\n' "$fw_i"; done; cat "$CONTROL/softdog_nodes" 2> /dev/null; } | awk 'NF && !seen[$0]++')
  for fw_d in $fw_list; do
    if is_chardev "$fw_d"; then
      if a_write "$fw_d" V; then say "software watchdog $fw_d: V written"; else say "software watchdog $fw_d: write refused"; fi
    else
      say "software watchdog $fw_d: not a character device, skipped"
    fi
  done
}

step_three() {
  banner 3 "stopping Android's framework"
  start_bootscreen
  record_softdog_nodes
  if ! take_stop_lock; then close_for_return "taking the stop lock"; fi
  check_return "the stop"
  # the mark comes before the stop: a return either sees it or the session stops nothing (R-6.6.5, R-6.20)
  if ! write_mark "$CONTROL/stopped"; then
    say "the mark control/stopped could not be written; Android's framework was NOT stopped"
    release_lock
    set_state failed
    a_return switch-not-armed
    exit 4
  fi
  a_setprop ctl.stop zygote
  if [ -n "$(getprop init.svc.zygote_secondary)" ]; then a_setprop ctl.stop zygote_secondary; fi
  s3_n=0
  while [ -n "$(pidof system_server 2> /dev/null)" ] && [ $s3_n -lt 50 ]; do
    nap 0.2
    s3_n=$((s3_n + 1))
  done
  for s3_p in $(pidof system_server zygote64 zygote 2> /dev/null); do
    a_signal KILL "$s3_p"
  done
  release_lock
  lift_clocks
  spawn_helper stop-loop /dev/null --stop-loop
  if [ "$(sed -n 's/^adb=//p' "$CONTROL/base/usb")" = 1 ]; then
    spawn_helper usb-watch "$CONTROL/usb.log" --usb-watch
  else
    say "no USB watcher: USB debugging is off"
  fi
  if [ -n "$WD_ITEMS" ]; then
    feed_watchdogs_once
    spawn_helper feeder /dev/null --feed
  elif [ -s "$CONTROL/softdog_nodes" ]; then
    say "no watchdog device is named in the port file; system_server held $(tr '\n' ' ' < "$CONTROL/softdog_nodes"): fed"
    feed_watchdogs_once
    spawn_helper feeder /dev/null --feed
  else
    say "no watchdog device is named in the port file and system_server held none: none is fed and no feeder is started"
  fi
  say "zygote is $(getprop init.svc.zygote); system_server: $(pidof system_server 2> /dev/null || printf gone); surfaceflinger is kept"
  check_return "the guest was started"
}

# ---- the session: step 4, the guest -------------------------------------------------------------------

# display_named <pid>: the pid hint is the display helper. Until its exec a new job still shows the shell's own command
# line, so it is looked at up to 10 times, 0.1 s apart; a helper that died at once may have left the pid to an
# unrelated process (R-1.6.7, R-6.28).
display_named() {
  dn_n=1
  is_uint "$1" || return 1
  while :; do
    if proc_has "$1" oneios-display; then return 0; fi
    [ $dn_n -lt 10 ] || return 1
    nap 0.1
    dn_n=$((dn_n + 1))
  done
}

# panel_logical: "WxH" of the port's [panel] when both are 3 or 4 digits, else nothing. The display helper takes it as
# --logical: the size it falls back to when surfaceflinger's modes cannot be read (A#908: a Sony on Android 14 has neither
# DisplayControl nor SurfaceControl.getPhysicalDisplayIds, and the helper assumed 1440x3120)
panel_logical() {
  pl_w=$(port_get panel.width)
  pl_h=$(port_get panel.height)
  printf '%s\n' "$pl_w" | grep -Eq '^[1-9][0-9]{2,3}$' || return 0
  printf '%s\n' "$pl_h" | grep -Eq '^[1-9][0-9]{2,3}$' || return 0
  printf '%sx%s\n' "$pl_w" "$pl_h"
}

start_display_helper() {
  dh_h=$STAGE/runtime/bin/oneios-display
  if [ -f "$dh_h" ] && [ ! -L "$dh_h" ] && [ -x "$dh_h" ] && is_roots "$dh_h"; then
    dh_l=$(panel_logical)
    if [ -n "$dh_l" ]; then
      a_spawn display -o "$CONTROL/display.log" -- "$BB" setsid "$dh_h" --session "$STAGE/session" --takeover --wait 60 \
        --logical "$dh_l"
    else
      a_spawn display -o "$CONTROL/display.log" -- "$BB" setsid "$dh_h" --session "$STAGE/session" --takeover --wait 60
    fi
    printf '%s\n' "$SPAWN_PID" > "$CONTROL/display.pid"
    if display_named "$SPAWN_PID"; then
      a_write "/proc/$SPAWN_PID/oom_score_adj" 0
      a_write /sys/fs/cgroup/asoft_session/cgroup.procs "$SPAWN_PID"
      say "display helper started (pid $SPAWN_PID, log control/display.log)"
    else
      say "the display helper is not there (pid hint '$SPAWN_PID' has no oneios-display command line): the guest's screen is not shown"
    fi
  else
    say "the runtime holds no display helper; nothing of the guest will be on the display"
  fi
}

# record_store_owner: R-14.7. control/store.owner is "<uid> <gid> <context>" of the Data store folder; control/store.given
# goes at the same time. The context comes from stat's %C, else from the first field of ls -Zd. Fails when any part is
# unreadable or the context is empty or holds other characters than letters, digits and _ : , .
record_store_owner() {
  rso_u=
  rm -f "$CONTROL/store.given" "$CONTROL/store.owner"
  rso_o=$(stat -c '%u %g %C' "$DATA" 2>/dev/null) || rso_o=
  rso_u=${rso_o%% *}
  rso_r=${rso_o#* }
  rso_g=${rso_r%% *}
  rso_c=${rso_r#* }
  [ "$rso_c" != "$rso_r" ] || rso_c=
  case $rso_c in
    ''|*[!A-Za-z0-9_:,.]*)
      rso_c=$(ls -Zd "$DATA" 2>/dev/null | awk '{ print $1; exit }')
      ;;
  esac
  is_uint "$rso_u" && is_uint "$rso_g" || return 1
  case $rso_c in ''|*[!A-Za-z0-9_:,.]*) return 1 ;; esac
  { printf '%s %s %s\n' "$rso_u" "$rso_g" "$rso_c" > "$CONTROL/store.owner"; } 2>/dev/null || return 1
  say "the Data store's owner is recorded (uid $rso_u, gid $rso_g, context $rso_c); the return gives it back"
  return 0
}

step_four() {
  banner 4 "starting the guest"
  s4_t=$(now)
  if ! record_store_owner; then
    say "the Data store's owner and context could not be recorded; the guest is not started"
    set_state failed
    a_return switch-failed
    exit 4
  fi
  a_spawn inner -o "$SESS/xnuhost.log" -- "$BB" setsid "$BB" unshare -m "$SH" "$SCRIPT" --inner "$XNUHOST" "$RENDER"
  s4_n=0
  while [ $s4_n -lt 150 ]; do
    [ -s "$SESS/xnuhost.pid" ] && break
    if [ $s4_n -ge 10 ]; then
      rd1 "$CONTROL/inner.pid"
      if ! is_uint "$RD" || ! pid_alive "$RD"; then break; fi
    fi
    nap 0.2
    s4_n=$((s4_n + 1))
  done
  rd_sess "$SESS/xnuhost.pid"
  XP=$RD
  XNS=
  if is_uint "$XP"; then XNS=$(ns_of "$XP"); fi
  if [ -z "$XP" ] || [ -z "$XNS" ] || [ "$XNS" = "$(ns_of 1)" ]; then
    say "the engine did not start (after $(($(now) - s4_t)) s; pid '$XP', namespace '$XNS'): $(tail_joined "$SESS/xnuhost.log" 6 600)"
    set_state failed
    a_return switch-failed
    exit 4
  fi
  printf '%s\n' "$XP" > "$CONTROL/xnuhost.pid"
  printf '%s\n' "$XNS" > "$CONTROL/mntns"
  check_return "the engine was recorded"
  read_state "$CONTROL/state"
  if [ "$STATE" = starting ] && [ ! -e "$CONTROL/returning.lock" ]; then set_state running; fi
  if [ -e "$CONTROL/returning.lock" ]; then
    read_state "$CONTROL/state"
    case $STATE in starting|running) set_state returning ;; esac
  fi
  start_display_helper
}

step_five() {
  banner 5 "done"
  say "the guest was launched; the session ends here and everything it started stays"
  say "the session returns to Android by itself when: the engine ends; session/return.request appears; or session/ready does not appear within $RETURN_MAX s; or both volume keys are held for 3 s"
  printf '=== SESSION LAUNCHED ===\n'
}

mode_session() {
  if [ $# -ne 4 ] || ! pf_args "$1" "$2" || ! valid_render "$3" \
    || ! printf '%s\n' "$4" | grep -Eq '^[1-9][0-9]{1,2}$' || [ "$4" -lt 30 ] || [ "$4" -gt 600 ]; then
    usage_exit "--session <xnuhost> <abi> <render> <returnMax>"
  fi
  XNUHOST=$1
  ABI=$2
  RENDER=$3
  RETURN_MAX=$4
  trap '' HUP PIPE
  trap 'release_lock' EXIT
  PF_MODE=session
  setup_tools
  # out of the app's reach: Android kills an app's whole cgroup when the app dies (R-6.1)
  a_write /sys/fs/cgroup/cgroup.procs "$$"
  a_write "/proc/$$/oom_score_adj" -1000
  say "session script starting: engine $XNUHOST, ABI $ABI, render $RENDER, returnMax $RETURN_MAX"
  if ! app_load; then
    say "refused: bin/app.path is missing or not root's; nothing was changed"
    exit 2
  fi
  pf_port
  port_prepare
  pf_group_b
  BOOT_ID=$(cat "$TR/proc/sys/kernel/random/boot_id" 2> /dev/null)
  step_one
  step_two
  step_three
  step_four
  step_five
  exit 0
}

# ---- the inner shell (R-6.31) ---------------------------------------------------------------------------

STEP=start

# inner_exit: the EXIT trap; says where the inner shell stopped, and turns a failed exec into status 71
inner_exit() {
  ie_rc=$?
  printf 'asoft inner: exit status %s, last step %s\n' "$ie_rc" "$STEP"
  if [ "$STEP" = exec ] && [ "$ie_rc" != 0 ]; then
    printf 'asoft inner: the engine could not be executed\n'
    exit 71
  fi
}

# die <text>: a failure of the inner shell
die() {
  printf 'asoft inner: %s\n' "$1"
  exit 70
}

# fd3_state: the control state read through descriptor 3 (R-6.31.8, R-6.31.16). The file is rewritten in place, so
# an empty text may be a rewrite in progress: it is read once more after 0.1 s (R-1.6.14).
fd3_state() {
  rd1 /proc/self/fd/3
  if [ -z "$RD" ]; then
    nap 0.1
    rd1 /proc/self/fd/3
  fi
  printf '%s' "$RD"
}

# guest_wanted <state word>: the session has not given up on the guest. The outer writes running as soon as it has
# recorded the engine, which can be before the inner's last look, so both words are good (R-6.31.8, R-6.31.16).
guest_wanted() {
  case $1 in starting|running) return 0 ;; esac
  return 1
}

# recheck_set <xnuhost>: R-6.31 step 7a. The set lives in a folder the shell user can write, and the preflight looked
# at it some time ago. The binds pin the folders, so what is read through the view now is exactly what the engine will
# run. The preflight's own checks do the work (R-5.6, R-5.7, and R-5.8 without the image hashes); a difference ends
# the inner shell with status 70 (pf_refuse in PF_MODE inner). The trailing /. makes a link to the folder (the fake
# phone's view) read as the folder itself.
recheck_set() {
  XNUHOST=$1
  PF_MODE=inner
  rs_rt=$(view_path runtime)/.
  rs_im=$(view_path image)/.
  pf_engine "$rs_rt"
  pf_runtime "$rs_rt"
  pf_image "$rs_im" nohash
  # the trailing /. makes a link to the folder read as the folder (as above)
  rs_dt=$(view_path data)/.
  { [ -d "$rs_dt" ] && is_apps "$rs_dt"; } || pf_refuse "data/, seen through the view, is not a real folder of the app's"
  say "view re-check: runtime, image and Data store as the preflight found them (image hashes not recomputed)"
}

# ipa_prepare: the apps of .ipa files (the app's Ipa27). Nothing at all when the Data store's folder has no ipa/ of the
# app's. Else the session folder gets ipa/kernel.kc, a link to the set's kernel as the view shows it, with the two side
# files the engine reads beside a kernel: the set's add-on with the installer's three entries after its own (the part's
# bytes pinned by IPA_ADDON_SHA, the set's add-on checked by the preflight's hashes), and the set's list with the
# installer's line and the apps' lines (each one checked: 40 hex digits, app/BUNDLE/PATH, printable, no /../, at most 646
# bytes; the phone's regex takes no repetition count above 255, R-1.6.23). While an
# app waits (ipa/inbox.img, the app's), the inbox goes in as the last disk, after the set's disks in the engine's own
# order (a disk= replaces its whole list). IPA_SET gets the --set words; any doubt leaves all of them out, and iOS starts
# as it would without the apps. Every file the engine reads here is root's: the app's files are copied in first.
IPA_ADDON_SHA=da3436f1da044aae98c3e33fc2ad2f1106685270243a19c46b78dbd565e54fc3
IPA_CDHASH=9ae55520f1ca49e2365b8ca1f354b19b761a7440
ipa_le32() {
  printf "\\$(printf %03o $(($1 & 255)))\\$(printf %03o $((($1 >> 8) & 255)))\\$(printf %03o $((($1 >> 16) & 255)))\\$(printf %03o $((($1 >> 24) & 255)))"
}
ipa_u32() {
  od -An -tu4 -j "$2" -N4 "$1" 2> /dev/null | tr -d ' \n'
}
ipa_prepare() {
  IPA_SET=
  ip_d=$DATA/ipa
  { [ -d "$ip_d" ] && [ ! -L "$ip_d" ]; } || return 0
  is_apps "$ip_d" || { say "ipa: data/ipa is not the app's; the .ipa apps are left out"; return 0; }
  ip_o=$SESS/ipa
  rm -rf "$ip_o" 2> /dev/null
  mkdir -p "$ip_o" 2> /dev/null || { say "ipa: session/ipa cannot be made; the .ipa apps are left out"; return 0; }
  ip_a=$IMG/kernel.kc.gpuaddon
  ip_l=$IMG/kernel.kc.gpuaddon.cdhashes
  for ip_f in "$IMG/kernel.kc" "$ip_a" "$ip_l"; do
    { [ -f "$ip_f" ] && [ ! -L "$ip_f" ]; } || { say "ipa: the set has no ${ip_f##*/}; the .ipa apps are left out"; return 0; }
  done
  ip_p=$ip_d/installer.addon
  { [ -f "$ip_p" ] && [ ! -L "$ip_p" ] && is_apps "$ip_p"; } || { say "ipa: data/ipa has no installer add-on; the .ipa apps are left out"; return 0; }
  cp "$ip_p" "$ip_o/part" 2> /dev/null || { say "ipa: the installer add-on cannot be copied; the .ipa apps are left out"; return 0; }
  ip_h=$(sha256sum "$ip_o/part" 2> /dev/null)
  ip_h=${ip_h%% *}
  [ "$ip_h" = "$IPA_ADDON_SHA" ] || { say "ipa: data/ipa/installer.addon is not this build's ($ip_h); the .ipa apps are left out"; return 0; }
  # the two add-ons: magic, u32 count, u32 0, u64 total (the file's size)
  ip_n=$(ipa_u32 "$ip_a" 8)
  ip_t=$(ipa_u32 "$ip_a" 16)
  ip_th=$(ipa_u32 "$ip_a" 20)
  ip_s=$(stat -c %s "$ip_a" 2> /dev/null)
  ip_pn=$(ipa_u32 "$ip_o/part" 8)
  ip_ps=$(stat -c %s "$ip_o/part" 2> /dev/null)
  case "$ip_n.$ip_t.$ip_th.$ip_s.$ip_pn.$ip_ps" in
    *[!0-9.]*|.*|*..*|*.) say "ipa: the set's add-on cannot be read; the .ipa apps are left out"; return 0 ;;
  esac
  if [ "$(head -c 8 "$ip_a")" != NGPUADD2 ] || [ "$ip_th" != 0 ] || [ "$ip_t" != "$ip_s" ] || [ "$ip_n" -lt 1 ] || [ "$ip_n" -gt 4000 ] \
    || [ "$ip_pn" != 3 ] || [ "$ip_s" -gt 67108864 ]; then
    say "ipa: the set's add-on is not one the engine reads (count $ip_n, total $ip_t of $ip_s bytes); the .ipa apps are left out"
    return 0
  fi
  ip_nn=$((ip_n + ip_pn))
  ip_tt=$((ip_s + ip_ps - 24))
  { printf NGPUADD2; ipa_le32 "$ip_nn"; ipa_le32 0; ipa_le32 "$ip_tt"; ipa_le32 0
    tail -c +25 "$ip_a"; tail -c +25 "$ip_o/part"; } > "$ip_o/kernel.kc.gpuaddon" 2> /dev/null
  rm -f "$ip_o/part"
  [ "$(stat -c %s "$ip_o/kernel.kc.gpuaddon" 2> /dev/null)" = "$ip_tt" ] \
    || { say "ipa: the add-on with the installer came out wrong; the .ipa apps are left out"; rm -rf "$ip_o"; return 0; }
  # the list: the set's lines, the installer's, then the apps' (their own file is copied first, then checked line by line)
  ip_c=$ip_d/rooted.cdhashes
  true > "$ip_o/apps"
  if [ -f "$ip_c" ] && [ ! -L "$ip_c" ] && is_apps "$ip_c"; then
    head -n 20000 "$ip_c" 2> /dev/null > "$ip_o/apps"
  fi
  { grep -E '^[0-9a-f]{40} ' "$ip_l"
    printf '%s oneios/sapd/asoft-ipa\n' "$IPA_CDHASH"
    grep -E '^[0-9a-f]{40} app/[A-Za-z0-9.-]+/[ -~]+$' "$ip_o/apps" | grep -v -F '/../' | awk 'length($0) <= 646'
  } > "$ip_o/kernel.kc.gpuaddon.cdhashes" 2> /dev/null
  ip_k=$(grep -c ' app/' "$ip_o/kernel.kc.gpuaddon.cdhashes" 2> /dev/null)
  rm -f "$ip_o/apps"
  ln -s /data/image/kernel.kc "$ip_o/kernel.kc" 2> /dev/null || { say "ipa: the kernel link cannot be made; the .ipa apps are left out"; rm -rf "$ip_o"; return 0; }
  # the inbox: after the set's disks as the engine lists them when it is given none
  ip_w=
  ip_i=$ip_d/inbox.img
  if [ -f "$ip_i" ] && [ ! -L "$ip_i" ] && is_apps "$ip_i"; then
    if [ -f "$IMG/xnuhost.conf" ] && grep -qE '^[[:space:]]*(disk|data-store)' "$IMG/xnuhost.conf"; then
      say "ipa: the set lists its own disks; the inbox is left out"
    else
      for ip_x in os.img systemos.img app.img; do
        if [ -f "$IMG/$ip_x" ]; then ip_w="$ip_w --set disk=/data/image/$ip_x"; fi
      done
      if [ -f "$IMG/data.seed" ]; then
        ip_w="$ip_w --set data-store=/data/data/data.img,/data/image/data.seed --set disk=/data/image/data.seed"
      else
        ip_w="$ip_w --set data-store=/data/data/data.img"
      fi
      ip_w="$ip_w --set disk=/data/data/ipa/inbox.img"
    fi
  fi
  IPA_SET=" --set kernel=/data/session/ipa/kernel.kc$ip_w"
  say "ipa: the engine takes the kernel's add-on with the installer and ${ip_k:-0} app line(s)$( [ -n "$ip_w" ] && printf ', and the inbox as its last disk')"
}

# ram_floor: R-6.31 step 15. IN_FLOOR is the engine's ram-host-floor: RAM_HOST_FLOOR, or, in a development build only
# (the staged app is com.asoft.ios.dev), the first line of the stage's ram-floor.dev when that is a regular file of
# root's that says <digits>M from 1536M to 8192M (a way to try other floors without a new build). Anything else keeps
# the default, and a file that is there gets a line that says why it is not used.
ram_floor() {
  IN_FLOOR=$RAM_HOST_FLOOR
  rf_f=$STAGE/ram-floor.dev
  [ -e "$rf_f" ] || [ -L "$rf_f" ] || return 0
  if [ "$PKG" != com.asoft.ios.dev ]; then
    say "memory: $STAGE_L/ram-floor.dev is for development builds only; it is not used"
    return 0
  fi
  if [ -L "$rf_f" ] || [ ! -f "$rf_f" ] || ! is_roots "$rf_f"; then
    say "memory: $STAGE_L/ram-floor.dev is not a regular file of root's that only root can write; it is not used"
    return 0
  fi
  rd1 "$rf_f"
  rf_v=$RD
  rf_n=
  case $rf_v in
    [1-9]*M) rf_n=${rf_v%M} ;;
  esac
  case $rf_n in
    ''|*[!0-9]*) rf_n= ;;
  esac
  if [ -z "$rf_n" ] || [ ${#rf_n} -gt 4 ] || [ "$rf_n" -lt 1536 ] || [ "$rf_n" -gt 8192 ]; then
    say "memory: $STAGE_L/ram-floor.dev says '$(printf '%s' "$rf_v" | tr -c ' -~' '?' | cut -c 1-40)', not <digits>M from 1536M to 8192M; it is not used"
    return 0
  fi
  IN_FLOOR=${rf_n}M
  say "memory: a development floor of $IN_FLOOR from $STAGE_L/ram-floor.dev (the default is $RAM_HOST_FLOOR)"
  return 0
}

mode_inner() {
  if [ $# -ne 2 ] || ! valid_xnuhost "$1" || ! valid_render "$2"; then usage_exit "--inner <xnuhost> <render>"; fi
  in_xnu=$1
  in_render=$2
  trap 'inner_exit' EXIT
  setup_tools
  STEP=pid
  printf '%s\n' "$$" > "$CONTROL/inner.pid"
  say "inner shell pid $$, mount namespace $(readlink "$TR/proc/self/ns/mnt" 2> /dev/null)"
  STEP=checks
  [ -x "$STAGE/bin/busybox" ] && [ -f "$STAGE/bin/busybox" ] || die "bin/busybox is not an executable file"
  BB=$STAGE/bin/busybox
  app_load || die "bin/app.path is missing or not root's"
  # the stage is out of reach once the cover is on: a development build's memory floor is read now
  ram_floor
  # every mount below goes through this copy (the layer uses BB); say so before the first one (R-1.6.4)
  say "busybox $STAGE_L/bin/busybox"
  in_ns=$(readlink "$TR/proc/self/ns/mnt" 2> /dev/null)
  if [ -z "$in_ns" ] || [ "$in_ns" = "$(readlink "$TR/proc/1/ns/mnt" 2> /dev/null)" ]; then
    die "this shell is still in init's mount namespace; nothing may be mounted"
  fi
  STEP=private
  a_mount --make-rprivate / || die "making the mount tree private failed"
  STEP=tmpfs
  a_mount -t tmpfs -o mode=0755,size=1m,nosuid,nodev tmpfs "$STAGE_L/view" || die "could not mount the view's tmpfs"
  for in_n in runtime image data session; do
    mkdir -p "$STAGE/view/$in_n" 2> /dev/null || die "could not make view/$in_n"
  done
  STEP=binds
  a_mount --bind "$STAGE_L/runtime" "$STAGE_L/view/runtime" || die "could not bind the runtime"
  a_mount --bind "$IMG_L" "$STAGE_L/view/image" || die "could not bind the image"
  a_mount --bind "$DATA_L" "$STAGE_L/view/data" || die "could not bind the data folder"
  a_mount --bind "$STAGE_L/session" "$STAGE_L/view/session" || die "could not bind the session folder"
  STEP=readonly
  for in_n in runtime image; do
    a_mount -o remount,bind,ro "$STAGE_L/view/$in_n" "$STAGE_L/view/$in_n" || die "remounting $in_n read-only failed"
  done
  STEP=writable
  for in_n in data session; do
    if ! true > "$STAGE/view/$in_n/.asoft-probe" 2> /dev/null; then die "view/$in_n is not writable"; fi
    rm -f "$STAGE/view/$in_n/.asoft-probe"
  done
  STEP=recheck
  recheck_set "$in_xnu"
  STEP=ipa
  ipa_prepare
  STEP=state
  [ -f "$CONTROL/state" ] || die "control/state is missing"
  exec 3< "$CONTROL/state"
  in_s=$(fd3_state)
  guest_wanted "$in_s" || die "the session is no longer starting (state '$in_s'); the engine is not started"
  STEP=cover
  if a_mount --move "$STAGE_L/view" /data; then
    say "the view is over /data (mount --move)"
  elif a_mount --rbind "$STAGE_L/view" /data; then
    say "the view is over /data (mount --rbind; --move failed)"
  else
    die "could not put the view over /data"
  fi
  # from here on: no busybox, nothing of Android's /data; only builtins and /system/bin
  STEP=view
  in_v=$(cover_path /data)
  in_l=$(ls -A "$in_v" 2> /dev/null | LC_ALL=C sort | tr '\n' ' ')
  [ "$in_l" = "data image runtime session " ] || die "/data shows '$in_l' instead of data image runtime session"
  for in_p in /data/local/ /data/adb/ /data/system/ /data/misc/ /data/user/ /data/control/; do
    if [ -e "$(cover_path "$in_p")" ]; then die "$in_p is still reachable"; fi
  done
  [ -x "$(cover_path "/data/runtime/$in_xnu")" ] || die "/data/runtime/$in_xnu is not an executable file"
  a_ro_probe /data/runtime || die "/data/runtime can be written to"
  a_ro_probe /data/image || die "/data/image can be written to"
  cd "$in_v" || die "cannot enter /data"
  STEP=cgroup
  if [ -f "$TR/sys/fs/cgroup/cgroup.controllers" ]; then
    a_mkdir /sys/fs/cgroup/asoft_session
    if a_write /sys/fs/cgroup/asoft_session/cgroup.procs "$$"; then
      say "inner shell is in the session cgroup /sys/fs/cgroup/asoft_session"
    else
      say "could not join the session cgroup; the return will then end the session through its mount namespace"
    fi
  else
    say "no cgroup v2 controllers here: the return will end the session through its mount namespace"
  fi
  STEP=pidfile
  printf '%s\n' "$$" > "$(cover_path /data/session/xnuhost.pid)" || die "could not write session/xnuhost.pid"
  STEP=oom
  a_write "/proc/$$/oom_score_adj" 500
  STEP=port
  # the engine gets the phone's names from this file (R-15.5); it is looked at once more here, inside the cover
  port_load "$(cover_path /data/session/port.conf)" || die "session/port.conf is not usable ($PORT_ERR); the engine is not started"
  STEP=render
  # what the engine's ram=auto leaves Android (R-6.31 step 15). Its own floor, 1.5 GiB, gave the guest 9.25 GiB of
  # the S25 Ultra's 10.9: iOS fills what it is given, the guest's GPU memory outside it grew to 1.7 GB, Android was
  # left 0.4-0.65 GB, and the engine was gone 17 s after a call started (2026-12-08). 3.5 GiB was still tight: the
  # guest held 7393 of its 7424 MiB, about 1.7 GB of it in zram, and Android had 626-690 MiB available. 4960 MiB gives
  # the guest 6 GiB there (11112 - 4960 = 6152, down to 256 MiB steps): with App Store use Android had 970-1090 MiB
  # available, swap was about 0.6 GB instead of 2.6, and nothing was killed (2026-12-08). An "8 GB" phone (MemTotal
  # about 7300-7700 MiB) would give the guest 2.25-2.5 GiB; under 5984 MiB (a "6 GB" phone) the guest would be less
  # than 1 GiB and the engine does not start.
  in_set="--set ram-host-floor=$IN_FLOOR"
  say "memory: the engine takes --set ram-host-floor=$IN_FLOOR (Android keeps at least that much; iOS gets the rest, at most 90%)"
  # the start's word (R-6.31 step 15): the render size, then the frame rate, the frame counter and the modem, in
  # that order
  case $in_render in
    fast|fast,*)
      case $(timeout 10 "$(cover_path "/data/runtime/$in_xnu")" --help 2>&1 < /dev/null) in
        *'--render full|fast'*) in_set="$in_set --set render=fast"; say "render fast: the engine takes --set render=fast" ;;
        *) say "the runtime has no render setting; full size is used" ;;
      esac
      ;;
  esac
  case $in_render in
    *,hz60|*,hz60,*) in_set="$in_set --set hz=60"; say "frame rate 60: the engine takes --set hz=60 (iOS draws at most 60 frames a second)" ;;
  esac
  case $in_render in
    *,fps|*,fps,*) in_set="$in_set --set display-fps=1"; say "frame counter: the engine takes --set display-fps=1 (a line a second in its log)" ;;
  esac
  # the engine's own default is baseband=off: without this iOS has no mobile network at all (no signal bars)
  case $in_render in
    *,cell) in_set="$in_set --set baseband=auto"; say "mobile network: the engine takes --set baseband=auto (iOS gets the modem and the SIM)" ;;
  esac
  # the .ipa apps (ipa_prepare), last
  in_set="$in_set$IPA_SET"
  STEP=lastlook
  in_s=$(fd3_state)
  guest_wanted "$in_s" || die "the session gave up while the guest was being prepared (state '$in_s')"
  exec 3<&-
  say "starting /data/runtime/$in_xnu (pid $$)"
  STEP=exec
  # shellcheck disable=SC2086
  a_exec ONEIOS_SESSION_ABI=1 ONEIOS_MODE=takeover ONEIOS_RUNTIME=/data/runtime ONEIOS_IMAGE=/data/image \
    ONEIOS_DATA=/data/data ONEIOS_SESSION=/data/session ASOFT_PORT=/data/session/port.conf TMPDIR=/data/session/tmp \
    PATH=/system/bin:/system/xbin -- \
    "/data/runtime/$in_xnu" --session-abi 1 --mode takeover --runtime /data/runtime --image /data/image \
    --data /data/data --session /data/session $in_set
}

# HELPERS-BEGIN
# The long-lived helpers of a session (R-6.15 to R-6.27). Each one is a mode of this file that the session started
# detached with setsid; each writes its own pid file first (R-1.6.7) and ends by a mark file or by the state word.
# Cadences are requirements (R-1.6.10): every sleep and every getprop here is a process start on the phone.

# helper_pid <file>: the first act of a helper: its own pid into control/<file>
helper_pid() {
  printf '%s\n' "$$" > "$CONTROL/$1"
}

# step_aside: R-6.16. The way back must not be frozen, limited or killed with an app's group: root cgroup,
# no OOM kills, every core, a better priority. Every step may fail; none of them matters enough to stop.
step_aside() {
  a_write /sys/fs/cgroup/cgroup.procs "$$"
  a_write "/proc/$$/oom_score_adj" -1000
  for oo_d in /dev/cpuset /dev/cpuctl; do
    if [ -w "$TR$oo_d/cgroup.procs" ]; then a_write "$oo_d/cgroup.procs" "$$"; fi
  done
  a_run renice -n -10 -p "$$" > /dev/null 2>&1
  return 0
}

# end_display_helper: R-6.28's end. Signal only a pid whose command line names the display helper; never wait.
end_display_helper() {
  [ -f "$CONTROL/display.pid" ] || return 0
  while read -r ed_p; do
    is_uint "$ed_p" || continue
    pid_alive "$ed_p" || continue
    if proc_has "$ed_p" OneiOSDisplay || proc_has "$ed_p" oneios-display; then a_signal KILL "$ed_p"; fi
  done < "$CONTROL/display.pid"
  return 0
}

# ---- the watcher (R-6.15) ---------------------------------------------------------------------------------

# watcher_go <code> <why>: the watcher's one way out. The code (request, engine, nostart, "noready <seconds>",
# "failed <state>") is left in control/watch.why for the return's record of why it runs (R-7.8a). Run the return
# as a child; when it does not succeed the watcher restarts the phone itself (a restart is always a correct way
# back).
watcher_go() {
  say "watcher: $2; returning"
  { printf '%s\n' "$1" > "$CONTROL/watch.why"; } 2> /dev/null
  end_display_helper
  a_return watcher
  wg_rc=$?
  if [ $wg_rc = 0 ]; then exit 0; fi
  read_state "$CONTROL/state"
  wg_msg="the return ended with $wg_rc in state '$STATE'"
  say "FAILSAFE: watcher: $wg_msg; restarting the phone"
  printf 'failsafe %s %s\n' "$(now)" "$wg_msg" > "$STAGE/return.outcome"
  a_reboot asoft-watcher-failsafe
}

# watcher_limit <text>: the ready limit in seconds: digits (leading zeros dropped, at most 9 digits), else 600
watcher_limit() {
  wl_v=$1
  if ! is_uint "$wl_v"; then wl_v=600; fi
  while :; do
    case $wl_v in 0?*) wl_v=${wl_v#0} ;; *) break ;; esac
  done
  if [ ${#wl_v} -gt 9 ]; then wl_v=999999999; fi
  printf '%s' "$wl_v"
}

# watcher_phase_one: while the state is "starting": a request, or 120 s without the guest started, is a return
watcher_phase_one() {
  w1_n=0
  while :; do
    read_state "$CONTROL/state"
    [ "$STATE" = starting ] || break
    if request_exists; then
      watcher_go request "the return request came before the guest was started ($(request_head))"
    fi
    if [ $w1_n -ge 120 ]; then watcher_go nostart "the session did not start the guest within 120 s"; fi
    nap 1
    w1_n=$((w1_n + 1))
  done
  case $STATE in
    running) ;;
    returning|returned)
      say "watcher: state '$STATE' means a return has begun or finished; the watcher ends"
      exit 0
      ;;
    *) watcher_go "failed state ${STATE:-none}" "the session ended in state '$STATE'" ;;
  esac
}

# watcher_engine_alive: the engine is the pid of control/xnuhost.pid, still in the namespace control/mntns recorded
watcher_engine_alive() {
  rd1 "$CONTROL/xnuhost.pid"
  WE_PID=$RD
  rd1 "$CONTROL/mntns"
  is_uint "$WE_PID" && [ -n "$RD" ] && [ "$(ns_of "$WE_PID")" = "$RD" ]
}

# watcher_phase_two <limit>: the guest runs; one pass per second
watcher_phase_two() {
  w2_t=0
  w2_ready=0
  while :; do
    read_state "$CONTROL/state"
    case $STATE in
      returning|returned)
        say "watcher: state '$STATE' means a return has begun or finished; the watcher ends"
        exit 0
        ;;
    esac
    if request_exists; then watcher_go request "a return was asked ($(request_head))"; fi
    if ! watcher_engine_alive; then
      watcher_go engine "the engine ${WE_PID:-?} has exited; the end of its log: $(tail_joined "$SESS/xnuhost.log" 3 300)"
    fi
    if [ $w2_ready = 0 ]; then
      if [ -e "$SESS/ready" ]; then
        w2_ready=1
      elif [ "$1" -gt 0 ] && [ $w2_t -ge "$1" ]; then
        watcher_go "noready $1" "no ready sign from the guest after $1 s"
      fi
    fi
    if [ $((w2_t % 10)) = 0 ]; then
      a_write /sys/power/wake_lock asoft_session || say "watcher: the write that holds the wakelock was refused"
    fi
    nap 1
    w2_t=$((w2_t + 1))
  done
}

mode_watch() {
  helper_pid watcher.pid
  step_aside
  trap '' HUP PIPE
  mw_limit=$(watcher_limit "${1:-}")
  watcher_phase_one
  watcher_phase_two "$mw_limit"
}

# ---- the key readers (R-6.17, R-6.18) ----------------------------------------------------------------------

# keys_token_ok <token>: control/keys/session still holds the session's token
keys_token_ok() {
  rd1 "$CONTROL/keys/session"
  [ "$RD" = "$1" ]
}

# keys_both_down: both volume keys are noted as down
keys_both_down() {
  rd1 "$CONTROL/keys/up"
  [ "$RD" = DOWN ] || return 1
  rd1 "$CONTROL/keys/down"
  [ "$RD" = DOWN ]
}

# keys_start: the same start for a reader and the poll: list the own pid, remember whether the process leads its own
# group (field 1 and field 5 of its stat line), then get out of the way. The group is read now, in the main shell.
keys_start() {
  printf '%s\n' "$$" >> "$CONTROL/keys/pids"
  OWN_GROUP=0
  if rd1 "$TR/proc/self/stat"; then
    ks_pid=${RD%% *}
    ks_rest=${RD##*) }
    # shellcheck disable=SC2086
    set -- $ks_rest
    if [ -n "$ks_pid" ] && [ "${3:-}" = "$ks_pid" ]; then OWN_GROUP=1; fi
  fi
  step_aside
}

# keys_end: the token is gone: a group leader ends its whole group (getevent and timers with it), then exit 0
keys_end() {
  if [ "$OWN_GROUP" = 1 ]; then a_signal KILL "-$$"; fi
  exit 0
}

# request_return <why>: R-6.17. The first reason wins (an exclusive create). After 5 s without the watcher having acted,
# start the return from here in a session of its own (the return ends the readers by process group; the caller is
# one). Without a busybox: the system's setsid, else a plain background job. The caller goes on: the return ends it
# with the others, and if that return leaves early a later hold asks again.
request_return() {
  make_request "$1 at $(ts)"
  nap 5
  read_state "$CONTROL/state"
  case $STATE in
    starting|running)
      say "keys: no watcher acted within 5 s of the request; running the return from here" >> "$STAGE/return.log"
      if [ -n "${BB:-$BUSYBOX}" ]; then
        a_spawn return -o "$STAGE/return.log" -- "${BB:-$BUSYBOX}" setsid "$SH" "$STAGE/bin/asoft_return.sh" keys-direct
      elif command -v setsid > /dev/null 2>&1; then
        a_spawn return -o "$STAGE/return.log" -- setsid "$SH" "$STAGE/bin/asoft_return.sh" keys-direct
      else
        a_spawn return -o "$STAGE/return.log" -- "$SH" "$STAGE/bin/asoft_return.sh" keys-direct
      fi
      ;;
  esac
  return 0
}

# keys_hold_timer <token>: up to 12 samples, one every 0.25 s; the hold ends at 2 misses in a row (the rocker of
# the S24 Ultra chatters: a release shorter than 0.5 s is one miss). Runs in a subshell of the reader.
keys_hold_timer() {
  kh_n=0
  kh_miss=0
  while [ $kh_n -lt 12 ] && [ $kh_miss -lt 2 ]; do
    nap 0.25
    if keys_both_down; then kh_miss=0; else kh_miss=$((kh_miss + 1)); fi
    kh_n=$((kh_n + 1))
  done
  rm -f "$CONTROL/keys/hold.$$"
  [ $kh_miss -lt 2 ] || return 0
  keys_token_ok "$1" || return 0
  request_return "keys: both volume keys held for 3 s"
}

# keys_loop <token>: read getevent's lines from standard input. A line is "[<device>:] type code value ...".
keys_loop() {
  while read -r kl_a kl_b kl_c kl_d; do
    if ! keys_token_ok "$1"; then keys_end; fi
    case $kl_a in
      *:) kl_code=$kl_c; kl_val=${kl_d%% *} ;;
      *) kl_code=$kl_b; kl_val=$kl_c ;;
    esac
    case $kl_code in
      KEY_VOLUMEUP) kl_file=up ;;
      KEY_VOLUMEDOWN) kl_file=down ;;
      *) continue ;;
    esac
    # REPEAT and every other value is not a release
    case $kl_val in
      DOWN|00000001) kl_word=DOWN ;;
      UP|00000000) kl_word=UP ;;
      *) continue ;;
    esac
    printf '%s\n' "$kl_word" > "$CONTROL/keys/$kl_file"
    if [ $kl_word = DOWN ] && keys_both_down && [ ! -e "$CONTROL/keys/hold.$$" ]; then
      true > "$CONTROL/keys/hold.$$"
      (keys_hold_timer "$1") &
    fi
  done
  wait
}

mode_keys() {
  if [ $# -lt 2 ] || [ -z "$1" ] || [ -z "$2" ]; then usage_exit "--keys <device> <token>"; fi
  keys_start
  getevent -lq "$1" | keys_loop "$2"
  exit 0
}

# keys_poll_held <device>...: the devices' key state (getevent -pl is not starved by a grab) has both keys down
keys_poll_held() {
  kp_text=
  for kp_d in "$@"; do
    kp_text="$kp_text$(timeout 2 getevent -pl "$kp_d" 2> /dev/null)"
  done
  case $kp_text in
    *KEY_VOLUMEUP\**) ;;
    *) return 1 ;;
  esac
  case $kp_text in
    *KEY_VOLUMEDOWN\**) return 0 ;;
  esac
  return 1
}

mode_keys_poll() {
  if [ $# -lt 2 ] || [ -z "$1" ]; then usage_exit "--keys-poll <token> <device>..."; fi
  mp_tok=$1
  shift
  keys_start
  mp_n=0
  mp_miss=0
  while keys_token_ok "$mp_tok"; do
    if keys_poll_held "$@"; then
      mp_n=$((mp_n + 1))
      mp_miss=0
    elif [ $mp_n -gt 0 ]; then
      mp_miss=$((mp_miss + 1))
      if [ $mp_miss -ge 2 ]; then mp_n=0; mp_miss=0; fi
    fi
    if [ $mp_n -ge 7 ]; then
      mp_n=0
      mp_miss=0
      request_return "keys: both volume keys seen down for 3 s (poll)"
    fi
    nap 0.5
  done
  exit 0
}

# ---- the stop loop (R-6.22) ---------------------------------------------------------------------------------

# init restarts zygote from other services' onrestart lists, and a started zygote brings system_server back beside
# the guest. zygote needs longer than half a second to fork system_server, so it is looked at twice a second; the
# other two every fifth pass (a look every pass cost a tenth of a core and kicked the cluster's clock).
mode_stop_loop() {
  helper_pid stop-loop.pid
  ml_n=0
  while [ ! -e "$CONTROL/stop-loop.off" ]; do
    if [ "$(getprop init.svc.zygote)" = running ]; then a_setprop ctl.stop zygote; fi
    if [ $ml_n = 0 ]; then
      if [ "$(getprop init.svc.zygote_secondary)" = running ]; then a_setprop ctl.stop zygote_secondary; fi
      if [ "$(getprop init.svc.bootanim)" = running ]; then a_setprop ctl.stop bootanim; fi
    fi
    ml_n=$(((ml_n + 1) % 5))
    nap 0.5
  done
  exit 0
}

# ---- the software watchdog feeder (R-6.23) -----------------------------------------------------------------

# feed_one <device>: write V to a character device not seen yet this round; the result joins FEED_REC
feed_one() {
  case $FEED_SEEN in *" $1 "*) return 0 ;; esac
  FEED_SEEN="$FEED_SEEN$1 "
  is_chardev "$1" || return 0
  if a_write "$1" V; then
    FEED_REC="$FEED_REC $1:written"
  else
    FEED_REC="$FEED_REC $1:refused(write failed)"
  fi
}

# feed_round: list 1 is the devices of the port file's watchdog.devices and the nodes system_server held; list 2 is
# every software watchdog the kernel says is active (only when the port file names a device at all)
feed_round() {
  FEED_SEEN=" "
  FEED_REC=
  for fr_i in $WD_ITEMS; do
    feed_one "$fr_i"
  done
  if [ -f "$CONTROL/softdog_nodes" ]; then
    while read -r fr_n; do
      if [ -n "$fr_n" ]; then feed_one "$fr_n"; fi
    done < "$CONTROL/softdog_nodes"
  fi
  if [ -n "$WD_ITEMS" ]; then
    for fr_d in "$TR"/sys/class/watchdog/watchdog*; do
      [ -d "$fr_d" ] || continue
      rd1 "$fr_d/state"
      [ "$RD" = active ] || continue
      rd1 "$fr_d/identity"
      case $RD in
        *soft*|*Soft*) feed_one "/dev/${fr_d##*/}" ;;
      esac
    done
  fi
  FEED_REC=${FEED_REC# }
  return 0
}

# feed_port: the feeder reads the session's copy of the port file, else the stage's; false when neither is usable
feed_port() {
  for fp_f in "$CONTROL/port.conf" "$STAGE/bin/port.conf"; do
    if port_load "$fp_f"; then return 0; fi
  done
  return 1
}

# Why: on some phones system_server holds a software watchdog open (a timer of about 100 s); once system_server is
# stopped the timer would run out and the phone would panic. The device names are the port file's.
mode_feed() {
  helper_pid feeder.pid
  WD_ITEMS=
  if feed_port; then
    port_prepare_wd
  else
    say "the feeder found no usable port.conf; it feeds only the nodes system_server held"
  fi
  mf_prev=
  mf_first=1
  while [ ! -e "$CONTROL/feeder.off" ]; do
    feed_round
    if [ $mf_first = 1 ] || [ "$FEED_REC" != "$mf_prev" ]; then
      printf '%s %s\n' "$(ts)" "${FEED_REC:-no watchdog device}" >> "$CONTROL/feeder.log"
    fi
    mf_first=0
    mf_prev=$FEED_REC
    nap 2
  done
  exit 0
}

# ---- the USB watcher (R-6.27) ------------------------------------------------------------------------------

# usb_base <key>: a value of control/base/usb
usb_base() {
  awk -F= -v k="$1" '$1 == k { sub(/^[^=]*=/, ""); print; exit }' "$CONTROL/base/usb" 2> /dev/null
}

# usb_adb_on <comma list>
usb_adb_on() {
  case ",$1," in *,adb,*) return 0 ;; esac
  return 1
}

# usb_repair <what> <command...>: one repair. The repair mark is set either way; with repairs off it is only logged.
usb_repair() {
  ur_what=$1
  shift
  UW_LAST=$UW_N
  if [ "$UW_REPAIR" = 1 ]; then
    say "usb: repair: $ur_what"
    "$@"
  else
    say "usb: $ur_what; repairs are off (an empty file $STAGE_L/usb-repair switches them on), nothing written"
  fi
}

# usb_replug: the gadget sits unattached with the cable in: take the configuration away and give it back
usb_replug() {
  UW_TRIES=$((UW_TRIES + 1))
  a_setprop sys.usb.config none
  nap 1
  a_setprop sys.usb.config "$UW_CFG"
  nap 2
  rd1 "$TR/config/usb_gadget/g1/UDC"
  if [ -n "$UW_BOUND" ] && { [ -z "$RD" ] || [ "$RD" = none ]; }; then usb_write_udc; fi
}

# usb_write_udc: give the gadget its controller back; a refused write is logged (R-1.6.15)
usb_write_udc() {
  a_write /config/usb_gadget/g1/UDC "$UW_CTRL" || say "usb: the write of '$UW_CTRL' into the UDC file was refused"
}

# usb_gadget_line: R-6.12's line, from the values this pass read
usb_gadget_line() {
  printf 'sys.usb.state=%s sys.usb.config=%s udc=%s/%s bound='"'%s'"' adbd=%s ffs.ready=%s cable=%s' \
    "$UW_STATE" "$UW_CONFIG" "${UW_CTRL:-?}" "${UW_CTRL_STATE:-?}" "$UW_UDC" "$UW_ADBD" "$UW_FFS" "${UW_ONLINE:-?}"
}

# usb_repairs: R-6.27 item 4: at most one repair per 7 passes, the first branch that matches
usb_repairs() {
  [ $((UW_N - UW_LAST)) -ge 7 ] || return 0
  if [ "$UW_ADBD" != running ]; then
    usb_repair "adbd is not running" a_setprop ctl.start adbd
  elif ! usb_adb_on "$UW_CONFIG"; then
    usb_repair "adb is not in sys.usb.config ('$UW_CONFIG')" a_setprop sys.usb.config "$UW_CFG"
  elif [ -n "$UW_CTRL" ] && [ -n "$UW_BOUND" ] && { [ -z "$UW_UDC" ] || [ "$UW_UDC" = none ]; }; then
    usb_repair "the gadget lost its controller" usb_write_udc
  elif [ "$UW_ONLINE" = 1 ] && [ -n "$UW_CTRL" ] && [ $UW_TRIES -lt 2 ] && [ $((UW_N - UW_PLUG)) -ge 5 ]; then
    case $UW_CTRL_STATE in
      'not attached'|attached|powered) usb_repair "the cable is in but the gadget is '$UW_CTRL_STATE'" usb_replug ;;
    esac
  fi
  return 0
}

mode_usb_watch() {
  helper_pid usb-watch.pid
  if [ ! -f "$CONTROL/base/usb" ] || [ "$(usb_base adb)" != 1 ]; then
    say "usb: the baseline does not say adb is on; nothing to watch"
    exit 0
  fi
  UW_CFG=$(usb_base config)
  if ! usb_adb_on "$UW_CFG"; then
    UW_CFG=$(usb_base persist)
    if ! usb_adb_on "$UW_CFG"; then UW_CFG=adb; fi
  fi
  UW_CTRL=$(usb_base controller)
  UW_BOUND=$(usb_base udc)
  if [ "$UW_BOUND" = none ]; then UW_BOUND=; fi
  UW_REPAIR=0
  if [ "$(usb_base repair)" = 1 ]; then UW_REPAIR=1; fi
  mu_mode=off
  if [ $UW_REPAIR = 1 ]; then mu_mode=on; fi
  say "usb: watching every 3 s: configuration to keep '$UW_CFG', controller '${UW_CTRL:-unknown}', bound '$UW_BOUND', repairs $mu_mode"
  UW_N=0
  UW_LAST=-7
  UW_PLUG=0
  UW_TRIES=0
  mu_online=
  mu_line=
  while [ ! -e "$CONTROL/usb-watch.off" ]; do
    read_state "$CONTROL/state"
    case $STATE in
      returning|returned|failed)
        say "usb: the session state is '$STATE'; stopping"
        exit 0
        ;;
    esac
    UW_STATE=$(getprop sys.usb.state)
    UW_CONFIG=$(getprop sys.usb.config)
    UW_ADBD=$(getprop init.svc.adbd)
    UW_FFS=$(getprop sys.usb.ffs.ready)
    rd1 "$TR/config/usb_gadget/g1/UDC"
    UW_UDC=$RD
    rd1 "$TR/sys/class/power_supply/usb/online"
    UW_ONLINE=$RD
    UW_CTRL_STATE=
    if [ -n "$UW_CTRL" ]; then
      rd1 "$TR/sys/class/udc/$UW_CTRL/state"
      UW_CTRL_STATE=$RD
    fi
    mu_new=$(usb_gadget_line)
    if [ "$mu_new" != "$mu_line" ]; then
      say "usb: $mu_new"
      mu_line=$mu_new
    fi
    if [ "$UW_ONLINE" = 1 ] && [ "$mu_online" != 1 ]; then
      UW_PLUG=$UW_N
      UW_TRIES=0
    fi
    mu_online=$UW_ONLINE
    usb_repairs
    nap 3
    UW_N=$((UW_N + 1))
  done
  exit 0
}
# HELPERS-END

# ---- main -------------------------------------------------------------------------------------------

MODE=${1:-}
case $MODE in
  --preflight|--session|--inner|--watch|--keys|--keys-poll|--stop-loop|--feed|--usb-watch) ;;
  *) usage_exit "--preflight|--session|--inner|--watch|--keys|--keys-poll|--stop-loop|--feed|--usb-watch ..." ;;
esac
shift
if [ $TEST = 1 ] && [ "$MYUID" = 0 ]; then
  if [ "$MODE" = --preflight ]; then
    printf '@@REFUSED ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)\n'
  else
    printf 'ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)\n' >&2
  fi
  exit 3
fi
if [ $TEST = 0 ] && [ "$MODE" != --preflight ] && [ "$MYUID" != 0 ]; then
  printf 'not root\n' >&2
  exit 2
fi
case $MODE in
  --preflight) mode_preflight "$@" ;;
  --session) mode_session "$@" ;;
  --inner) mode_inner "$@" ;;
  --watch) setup_tools; mode_watch "$@" ;;
  --keys) setup_tools; mode_keys "$@" ;;
  --keys-poll) setup_tools; mode_keys_poll "$@" ;;
  --stop-loop) setup_tools; mode_stop_loop "$@" ;;
  --feed) setup_tools; mode_feed "$@" ;;
  --usb-watch) setup_tools; mode_usb_watch "$@" ;;
esac
exit 3
