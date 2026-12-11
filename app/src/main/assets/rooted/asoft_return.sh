#!/system/bin/sh
# asoft_return.sh: the return script of ASoftware iOS's rooted mode (specification section 7).
#
# It ends the iOS guest, proves that no trace of the session remains and that Android's boot-time
# daemons are intact, restarts the display and audio stack, starts Android's zygote again, waits
# until system_server is up and the user is unlocked, and records how it ended. Any check that is
# not exactly right restarts the phone instead ("failsafe"): a restart is always a correct way
# back, because nothing of the session survives it and nothing of Android's was written.
#
#   asoft_return.sh [who]          the return itself; who only goes into the log
#   asoft_return.sh reboot         a straight restart of the phone
#   asoft_return.sh --guard <tok>  the return's own guard: restarts the phone when the return hangs
#
# Every exit is one of: finished in place, the reboot procedure (exit 1), or a named early exit.
umask 077
LC_ALL=C
export LC_ALL

# On a real phone the test variable means nothing and a return never refuses because of it (R-7.3).
# /system/build.prop exists only on a phone.
if [ -n "${ASOFT_TEST_ROOT:-}" ] && [ -e /system/build.prop ]; then
  unset ASOFT_TEST_ROOT
fi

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

# ---- places and arguments ----------------------------------------------------------------------

CTL=$STAGE/control
SESS=$STAGE/session
LOG=$STAGE/return.log
OUTCOME=$STAGE/return.outcome
CAUSE=$STAGE/return.cause
CGL=/sys/fs/cgroup/asoft_session
CG=$TR$CGL

MODE=return
WHO=manual
GTOKEN=
case ${1:-} in
  --guard) MODE=guard; GTOKEN=${2:-} ;;
  'reboot') MODE=reboot; WHO=reboot ;;
  '') ;;
  *) WHO=$1 ;;
esac
case $WHO in ''|*[!A-Za-z0-9._-]*) WHO=manual ;; esac
if [ ${#WHO} -gt 40 ]; then WHO=manual; fi

# ---- hygiene (R-7.3) ---------------------------------------------------------------------------

if [ $TEST = 1 ] && [ "$MYUID" = 0 ]; then
  printf '%s\n' "asoft_return.sh: ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)"
  exit 3
fi
if [ $TEST = 0 ] && [ "$MYUID" != 0 ]; then
  printf '%s\n' "asoft_return.sh: not root"
  exit 2
fi
# The return and its guard must finish even when whatever started them goes away.
trap '' HUP PIPE
if [ "$MODE" = guard ] && [ -z "$GTOKEN" ]; then
  printf '%s\n' "asoft_return.sh: --guard needs a token"
  exit 3
fi

# ---- output (R-7.4) ----------------------------------------------------------------------------

# A line goes to standard output and to return.log, unless standard output already is return.log
# (the watcher, the root script and the key readers redirect to it): then it is written once.
LOG_SAME=0
if [ -d "$STAGE" ] && [ ! -e "$LOG" ]; then
  { true >> "$LOG"; } 2>/dev/null
fi
if [ "$LOG" -ef /dev/stdout ]; then LOG_SAME=1; fi

# say <text>: one log line with the time prefix
say() {
  say_l="$(ts) $*"
  printf '%s\n' "$say_l"
  if [ "$LOG_SAME" = 0 ]; then
    { printf '%s\n' "$say_l" >> "$LOG"; } 2>/dev/null
  fi
  return 0
}

# mark <file>: make an empty mark file; put1 <file> <text>: rewrite a one-line file in place (R-1.6.14)
mark() { { true > "$1"; } 2>/dev/null; }
put1() { { printf '%s\n' "$2" > "$1"; } 2>/dev/null; }

# outcome <kind> <text>: the one line of return.outcome (R-7.40)
outcome() { put1 "$OUTCOME" "$1 $(now) $2"; }

# record_cause: R-7.8a. Why this return runs and whether iOS had drawn, as the one line of return.cause:
# "<cause> <epoch> <booted|notbooted>[ <detail>]". Written once for a session (the session's rebuild removes the
# file): a return that goes on in a dead one's place does not write it again. session/ is the guest's, so the
# request is read bounded and never through a link, and "ready" counts only as a regular file. Never a reason
# to stop.
record_cause() {
  if [ -e "$CAUSE" ] || [ -L "$CAUSE" ]; then return 0; fi
  rc_c=manual
  rc_d=
  case $WHO in
    app) rc_c=app ;;
    keys-direct) rc_c=keys ;;
    switch-not-armed|switch-failed) rc_c=failed; rc_d=$WHO ;;
    watcher)
      rc_c=failed
      rd1 "$CTL/watch.why"
      case $RD in
        request) rc_c=asked ;;
        engine) rc_c=engine ;;
        nostart) rc_c=nostart ;;
        'noready '*) rc_c=noready; rc_d=${RD#noready } ;;
        'failed '*) rc_d=${RD#failed } ;;
      esac
      ;;
  esac
  # a request that says where it came from decides, whoever runs the return
  if [ -f "$SESS/return.request" ] && [ ! -L "$SESS/return.request" ]; then
    rc_r=$(timeout 2 head -c 200 "$SESS/return.request" 2>/dev/null | tr -c ' -~' ' ')
    case $rc_r in
      'keys:'*) rc_c=keys; rc_d= ;;
      'the guest asked'*) rc_c=guest; rc_d= ;;
      *) case $rc_c in asked|manual) rc_c=asked; rc_d=$rc_r ;; esac ;;
    esac
  fi
  rc_b=notbooted
  if [ -f "$SESS/ready" ] && [ ! -L "$SESS/ready" ]; then rc_b=booted; fi
  rc_d=$(printf '%s' "$rc_d" | tr -c ' -~' ' ' | cut -c 1-120)
  rc_d=${rc_d%"${rc_d##*[! ]}"}
  put1 "$CAUSE" "$rc_c $(now) $rc_b${rc_d:+ $rc_d}"
  return 0
}

# tell_app: R-7.42. Android is up: one broadcast to the app's own receiver with the lines of return.outcome and
# return.cause, so that the app can say how the session ended. In the background, bounded, its result unread:
# never a reason to stop, and nothing waits for it. Without a usable bin/app.path nothing is sent.
tell_app() {
  app_load || return 0
  rd1 "$OUTCOME"
  ta_o=$RD
  rd1 "$CAUSE"
  ta_c=$RD
  a_run_bg timeout 20 am broadcast --user 0 -n "$PKG/com.asoft.ios.RootedReturnReceiver" -a com.asoft.ios.ROOTED_RETURN \
    --es outcome "$ta_o" --es cause "$ta_c"
  return 0
}

# ---- the reboot procedure (R-7.39) -------------------------------------------------------------

# end_bootscreen: ask the boot screen to leave and kill it; always succeeds (R-7.14)
end_bootscreen() {
  mark "$CTL/bootscreen.stop"
  kill_by_file "$CTL/bootscreen.pid" RootedBootScreen
  return 0
}

# start_backscreen: the return's screen (R-7.14a): the boot screen's program in its "back" form, over the panel from
# step 1 until the display composer is restarted. Only while Android's framework is down. Never a reason to stop: one
# line says why when it is not started.
start_backscreen() {
  sb_why=
  sb_ap=$TR/system/bin/app_process
  if [ "${ASOFT_BOOTSCREEN:-}" = 0 ]; then
    sb_why="it is switched off (ASOFT_BOOTSCREEN=0)"
  elif ! fw_down; then
    sb_why="Android's framework is running"
  elif [ -z "${BOOTCLASSPATH:-}" ]; then
    sb_why="Android's runtime variables (BOOTCLASSPATH and the rest) are not set"
  elif [ -z "$BB" ]; then
    sb_why="there is no busybox for setsid"
  elif [ ! -f "$STAGE/bin/boot.path" ] || ! is_roots "$STAGE/bin/boot.path"; then
    sb_why="bin/boot.path is missing or not root's"
  else
    rd1 "$STAGE/bin/boot.path"
    sb_apk=$(printf '%s' "$RD" | tr -d '\r')
    if ! printf '%s\n' "$sb_apk" | grep -Eq '^[A-Za-z0-9._/=~+-]+$'; then
      sb_why="bin/boot.path is not a plain path"
    else
      case $sb_apk in
        *..*) sb_why="bin/boot.path has .. in it" ;;
        /data/app/*/com.asoft.ios*/base.apk) ;;
        *) sb_why="bin/boot.path is not this app's apk" ;;
      esac
    fi
    if [ -z "$sb_why" ] && { [ -L "$TR$sb_apk" ] || [ ! -f "$TR$sb_apk" ]; }; then sb_why="the apk is not a regular file"; fi
    if [ -z "$sb_why" ] && [ ! -x "$sb_ap" ]; then sb_why="app_process was not found"; fi
  fi
  if [ -n "$sb_why" ]; then
    say "no screen during the return: $sb_why"
    return 0
  fi
  rm -f "$CTL/backscreen.stop"
  a_spawn bootscreen -v "CLASSPATH=$TR$sb_apk" -o "$CTL/backscreen.log" -- "$BB" setsid "$sb_ap" /system/bin com.asoft.ios.RootedBootScreen "$TR$sb_apk" "$STAGE" 300 back
  printf '%s\n' "$SPAWN_PID" > "$CTL/backscreen.pid"
  say "the return's screen started (pid hint $SPAWN_PID, log control/backscreen.log)"
  return 0
}

# end_backscreen: the return's screen leaves, when it was started; always succeeds (R-7.14a)
end_backscreen() {
  [ -f "$CTL/backscreen.pid" ] || return 0
  mark "$CTL/backscreen.stop"
  kill_by_file "$CTL/backscreen.pid" RootedBootScreen
  return 0
}

# restart_phone <word>: end the boot screen and the return's screen, then the shared steps of the procedure; never
# returns
restart_phone() {
  end_bootscreen
  end_backscreen
  a_reboot "$1"
}

# failsafe <message>: the phone restarts instead of returning in place (R-7.37)
failsafe() {
  fs_m=$*
  say "FAILSAFE: $fs_m"
  say "the phone is restarted instead of returning in place"
  outcome failsafe "$fs_m"
  restart_phone asoft-return-failsafe
}

# ---- the guard (R-7.35) ------------------------------------------------------------------------

# guard_fire <outcome text> <message>: the guard's restart; the word tells the app who did it
guard_fire() {
  say "GUARD: $2"
  outcome failsafe "$1"
  restart_phone asoft-return-guard
}

# run_guard: every 2 s look whether the return still holds our token; judge it by return.watch
run_guard() {
  g_total=0
  g_prev=
  g_in=0
  while :; do
    rd1 "$CTL/return.guard"
    if [ "$RD" != "$GTOKEN" ]; then exit 0; fi
    rd1 "$CTL/return.watch"
    g_cur=$RD
    if [ "$g_cur" = "$g_prev" ]; then
      g_in=$((g_in + 2))
    else
      g_prev=$g_cur
      g_in=0
    fi
    g_lim=${g_cur%% *}
    if ! is_uint "$g_lim"; then g_lim=0; fi
    if [ "$g_lim" -gt 0 ] && [ $g_in -ge "$g_lim" ]; then
      rd1 "$CTL/return.guard"
      if [ "$RD" != "$GTOKEN" ]; then exit 0; fi
      g_title=${g_cur#* }
      guard_fire "'$g_title' took longer than ${g_lim}s" "G-1: the step '$g_title' took longer than $g_lim s"
    fi
    if [ $g_total -ge 660 ]; then
      rd1 "$CTL/return.guard"
      if [ "$RD" != "$GTOKEN" ]; then exit 0; fi
      rd1 "$CTL/return.step"
      g_step=$RD
      guard_fire "the return took longer than 660s (last step: $g_step)" "G-2: the return took longer than 660 s (last step: $g_step)"
    fi
    nap 2
    g_total=$((g_total + 2))
  done
}

# ---- reads -------------------------------------------------------------------------------------

# fw_down: Android's framework is down (zygote not running and no system_server)
fw_down() {
  [ "$(getprop init.svc.zygote)" != running ] || return 1
  [ -z "$(pidof system_server)" ]
}

# baseline_prop <name>: the value of a property in the baseline dump; fails when it is not there
baseline_prop() {
  awk -v k="[$1]: [" '
    index($0, k) == 1 { v = substr($0, length(k) + 1); sub(/\]$/, "", v); print v; found = 1; exit }
    END { exit !found }' "$CTL/base/props" 2>/dev/null
}

# base_line <file> <name>: second word of the line "<name> <value>" of a file of the baseline
base_line() {
  awk -v k="$2" '$1 == k { print $2; exit }' "$CTL/base/$1" 2>/dev/null
}

# usb_base <key>: a value of base/usb
usb_base() {
  awk -F= -v k="$1" '$1 == k { print substr($0, length(k) + 2); exit }' "$CTL/base/usb" 2>/dev/null
}

# norm_pids: words on standard input as one sorted comma list, "-" when there are none
norm_pids() {
  awk '
    { gsub(/,/, " "); for (i = 1; i <= NF; i++) a[++n] = $i }
    END {
      if (n == 0) { print "-"; exit }
      for (i = 2; i <= n; i++) {
        v = a[i]; j = i - 1
        while (j >= 1 && a[j] + 0 > v + 0) { a[j + 1] = a[j]; j-- }
        a[j + 1] = v
      }
      s = a[1]
      for (i = 2; i <= n; i++) s = s "," a[i]
      print s
    }'
}

# wait_service <service> <seconds>: `service check` says found within the time (by the clock, R-7.23)
wait_service() {
  wf_t0=$(now)
  while :; do
    wf_o=$(timeout 3 service check "$1" 2>/dev/null)
    case $wf_o in *": found"*) return 0 ;; esac
    if [ $(( $(now) - wf_t0 )) -ge "$2" ]; then return 1; fi
    nap 0.5
  done
}

# ---- the session's processes (R-7.19) ----------------------------------------------------------

# mount_hits: "<mountinfo file> <mount point>" for every process table that shows the stage, the old set or the app's
# hosted27 folder (R-14.10): by mount point (/data/data/<package>/files/hosted27 or /data/user/0/<package>/...) or by
# root inside the filesystem (/data/<package>/files/hosted27: the /data filesystem names /data/data/<package> so)
mount_hits() {
  mh_pat=
  if [ -n "$PKG" ]; then mh_pat="-e /$PKG/files/hosted27"; fi
  # shellcheck disable=SC2086
  grep -l -F -e /adb/asoft-ios -e /local/tmp/oneios $mh_pat "$TR"/proc/[0-9]*/mountinfo 2>/dev/null | while read -r mh_f; do
    awk -v f="$mh_f" -v pk="$PKG" '
      function under(p, d) { return d != "" && (p == d || index(p, d "/") == 1) }
      BEGIN {
        a1 = ""; a2 = ""; a3 = ""
        if (pk != "") {
          a1 = "/data/data/" pk "/files/hosted27"
          a2 = "/data/user/0/" pk "/files/hosted27"
          a3 = "/data/" pk "/files/hosted27"
        }
      }
      under($5, "/data/adb/asoft-ios") || under($5, "/data/local/tmp/oneios") ||
      under($4, "/adb/asoft-ios") || under($4, "/local/tmp/oneios") ||
      under($5, a1) || under($5, a2) || under($4, a3) { print f " " $5 }' "$mh_f" 2>/dev/null
  done
}

# leftovers: the pids that still belong to the session, one per line (empty: nothing is left):
# the processes in the engine's mount namespace, the tasks of the session cgroup, and processes outside
# init's namespace that still show the stage or the set. Never pid 1 and never this script.
leftovers() {
  {
    if [ -n "$XNS" ]; then
      ls -l "$TR"/proc/[0-9]*/ns/mnt 2>/dev/null | awk -v ns="$XNS" '
        { for (i = 2; i < NF; i++) if ($i == "->" && $(i + 1) == ns) { n = split($(i - 1), a, "/"); print a[n - 2] } }'
    fi
    if [ -n "$CG" ] && [ -f "$CG/cgroup.procs" ]; then
      while read -r sl_p; do
        if [ -d "$TR/proc/$sl_p" ]; then printf '%s\n' "$sl_p"; fi
      done < "$CG/cgroup.procs"
    fi
    mount_hits | while read -r sl_f sl_m; do
      sl_p=${sl_f%/mountinfo}
      sl_p=${sl_p##*/}
      if [ "$(ns_of "$sl_p")" != "$INIT_NS" ]; then printf '%s\n' "$sl_p"; fi
    done
  } | awk -v me="$$" '$1 ~ /^[0-9][0-9]*$/ && $1 != 1 && $1 != me { print $1 }' | sort -n -u
}

# kill_left: one round of ending what is left (LEFT): the cgroup's kill switch, then SIGKILL for each pid
kill_left() {
  if [ -n "$CGL" ] && [ -e "$CG/cgroup.kill" ]; then a_write "$CGL/cgroup.kill" 1; fi
  for kl_p in $LEFT; do
    a_signal KILL "$kl_p"
  done
}

# describe_pid <pid>: a log line with its name, state and kernel wait channel
describe_pid() {
  dp_c=$(cat "$TR/proc/$1/comm" 2>/dev/null)
  dp_s=$(cat "$TR/proc/$1/stat" 2>/dev/null | sed 's/^.*) //' | cut -d' ' -f1)
  dp_w=$(cat "$TR/proc/$1/wchan" 2>/dev/null)
  say "  pid $1 comm '${dp_c:-?}' state ${dp_s:-?} wchan '${dp_w:-?}'"
}

# ---- the phone's port file (R-15) --------------------------------------------------------------
# The service names and the clock nodes that belong to one make of phone come from the port file. The return never
# depends on it: when no usable file is there, every use below is empty and the generic searches do the work.

CK_CPU=
CK_CAP=
CK_GPU=
RP_COMPOSER=
RP_RESTART=
RP_ZEXTRA=
RP_LAUNCHER=
RP_LSRC=
RP_ZSRC=

# port_service_ok <name>: the shape of an init service name: a letter, then A-Z a-z 0-9 . _ -, 4 to 80 characters
port_service_ok() {
  case $1 in
    [a-z]*) ;;
    *) return 1 ;;
  esac
  case $1 in *[!A-Za-z0-9._-]*) return 1 ;; esac
  [ ${#1} -ge 4 ] && [ ${#1} -le 80 ]
}

# port_package_ok <name>: the shape of an Android package name: 2 to 7 parts split by dots, each a-z 0-9 _ and
# starting with a letter
port_package_ok() {
  case $1 in ''|.*|*.|*..*) return 1 ;; esac
  pk_r=$1
  pk_c=0
  while [ -n "$pk_r" ]; do
    pk_s=${pk_r%%.*}
    case $pk_r in
      *.*) pk_r=${pk_r#*.} ;;
      *) pk_r= ;;
    esac
    case $pk_s in
      [a-z]*) ;;
      *) return 1 ;;
    esac
    case $pk_s in *[!a-z0-9_]*) return 1 ;; esac
    pk_c=$((pk_c + 1))
  done
  [ $pk_c -ge 2 ] && [ $pk_c -le 7 ]
}

# pick_node <key> <dir> <depth>: PICKED is the key's value when it is <dir>/ and <depth> names, else empty
pick_node() {
  PICKED=
  pn_v=$(port_get "$1")
  if [ -n "$pn_v" ]; then
    if port_node_ok "$pn_v" "$2" "$3"; then PICKED=$pn_v; else say "port.conf: $1 '$pn_v' has the wrong shape for a node; it is left alone"; fi
  fi
  return 0
}

# pick_names <key> <service|package> <max items>: PICKED is the blank separated items of the key that have the shape
# of that kind of name (at most the number the table allows); items of another shape are named in the log and left out
pick_names() {
  PICKED=
  pm_n=0
  for pm_i in $(port_list "$1"); do
    if { [ "$2" = service ] && port_service_ok "$pm_i"; } || { [ "$2" = package ] && port_package_ok "$pm_i"; }; then
      pm_n=$((pm_n + 1))
      if [ $pm_n -le "$3" ]; then PICKED="$PICKED $pm_i"; fi
    else
      say "port.conf: $1 item '$pm_i' has the wrong shape for a name; it is left out"
    fi
  done
  PICKED=${PICKED# }
  return 0
}

# base_pkg_ok <name>: the package the session recorded as the home app (R-6.14a): letters, digits, _ and dots, 2 to
# 7 parts each starting with a letter, not `android`
base_pkg_ok() {
  case $1 in ''|.*|*.|*..*|android) return 1 ;; esac
  case $1 in *[!A-Za-z0-9_.]*) return 1 ;; esac
  bp_r=$1
  bp_c=0
  while [ -n "$bp_r" ]; do
    bp_s=${bp_r%%.*}
    case $bp_r in
      *.*) bp_r=${bp_r#*.} ;;
      *) bp_r= ;;
    esac
    case $bp_s in
      [A-Za-z]*) ;;
      *) return 1 ;;
    esac
    bp_c=$((bp_c + 1))
  done
  [ $bp_c -ge 2 ] && [ $bp_c -le 7 ]
}

# base_running: the names of the services whose init.svc.<name> in base/props was running, one per line
base_running() {
  awk '
    index($0, "[init.svc.") == 1 && $0 ~ /\]: \[running\]$/ {
      n = $0
      sub(/^\[init\.svc\./, "", n)
      sub(/\]: \[.*$/, "", n)
      print n
    }' "$CTL/base/props" 2>/dev/null
}

# return_detect: R-15.8a. What the port file does not name, from the baseline: RP_LAUNCHER (the home app the session
# recorded in base/launcher) and RP_ZEXTRA (one init service whose name starts with zygote, other than zygote and
# zygote_secondary, that was running at the switch). For the launcher the recorded home app wins when it is a plain
# package name, and the port's back.launcher is the fallback; for the zygote the port's value wins, except a
# back.zygote_extra that was not running at the switch: that one counts as not named. Needs only the baseline, so it runs with a port file and
# without. Never a reason to stop.
return_detect() {
  RP_LSRC=
  RP_ZSRC=
  # the home app recorded at the switch comes first (a phone with another home app than the maker's, a third-party one,
  # would otherwise be checked for a package that never runs); the port's back.launcher is the fallback
  rd_lport=$RP_LAUNCHER
  rd_lbad=
  RP_LAUNCHER=
  if rd1 "$CTL/base/launcher" && [ -n "$RD" ]; then
    if base_pkg_ok "$RD"; then
      RP_LAUNCHER=$RD
      RP_LSRC="the home app recorded at the switch (base/launcher)"
      say "launcher check: $RP_LAUNCHER (from $RP_LSRC)"
      if [ -n "$rd_lport" ] && [ "$rd_lport" != "$RD" ]; then
        say "launcher check: the port's back.launcher '$rd_lport' is not used, the recorded home app is another one"
      fi
    else
      rd_lbad=1
      if [ -n "$rd_lport" ]; then
        say "launcher check: the home app recorded at the switch is not a plain package name; it is left out, the port's back.launcher is used"
      else
        say "launcher check: the home app recorded at the switch is not a plain package name; it is left out, no launcher check"
      fi
    fi
  fi
  if [ -z "$RP_LAUNCHER" ] && [ -n "$rd_lport" ]; then
    RP_LAUNCHER=$rd_lport
    RP_LSRC="the port's back.launcher"
    say "launcher check: $RP_LAUNCHER (from $RP_LSRC)"
  elif [ -z "$RP_LAUNCHER" ] && [ -z "$rd_lbad" ]; then
    say "launcher check: the port names no launcher and none was recorded at the switch; no launcher check"
  fi
  rd_named=
  if [ -n "$RP_ZEXTRA" ] && [ "$(baseline_prop "init.svc.$RP_ZEXTRA")" != running ]; then
    # the port names a service this phone did not run at the switch (another Android version or ROM than the port's):
    # R-7.28 would skip it, and the phone's own second zygote would never be looked for
    say "second zygote: the port's back.zygote_extra '$RP_ZEXTRA' was not running at the switch; the baseline is searched instead"
    rd_named=$RP_ZEXTRA
    RP_ZEXTRA=
  fi
  if [ -n "$RP_ZEXTRA" ]; then
    RP_ZSRC="the port's back.zygote_extra"
    say "second zygote: $RP_ZEXTRA (from $RP_ZSRC)"
  else
    rd_n=0
    while read -r rd_s; do
      [ -n "$rd_s" ] || continue
      case $rd_s in
        zygote|zygote_secondary) continue ;;
        zygote*) ;;
        *) continue ;;
      esac
      if ! port_service_ok "$rd_s"; then
        say "second zygote: the service '$rd_s' has the wrong shape for a name; it is left out"
        continue
      fi
      rd_n=$((rd_n + 1))
      if [ $rd_n -eq 1 ]; then
        RP_ZEXTRA=$rd_s
        RP_ZSRC="a zygote service that ran at the switch (base/props)"
      else
        say "second zygote: '$rd_s' ran at the switch too; only the first one is used"
      fi
    done <<RD_EOF
$(base_running)
RD_EOF
    if [ -n "$RP_ZEXTRA" ]; then
      say "second zygote: $RP_ZEXTRA (from $RP_ZSRC)"
    elif [ -n "$rd_named" ]; then
      say "second zygote: the port's '$rd_named' did not run at the switch and no other one did; no second zygote"
    else
      say "second zygote: the port names none and none ran at the switch; no second zygote"
    fi
  fi
  return 0
}

# return_port: R-15.6. Reads control/port.conf (the session's copy), else bin/port.conf, and sets CK_CPU CK_CAP CK_GPU
# (the clock nodes to put back) and RP_COMPOSER RP_RESTART RP_ZEXTRA RP_LAUNCHER. It does not stop the return for any
# reason: a file that is missing or that the reader refuses leaves all of them empty, and one line says so. Then
# return_detect fills RP_ZEXTRA from the baseline where the port gave none, and takes RP_LAUNCHER from the baseline first, the port's
# value only as the fallback (with or without a file).
return_port() {
  rp_ok=
  for rp_f in "$CTL/port.conf" "$STAGE/bin/port.conf"; do
    [ -e "$rp_f" ] || [ -L "$rp_f" ] || continue
    if [ -f "$rp_f" ] && [ ! -L "$rp_f" ] && is_roots "$rp_f"; then
      if port_load "$rp_f"; then rp_ok=$rp_f; break; fi
      say "port.conf: ${rp_f#$STAGE/} is not usable ($PORT_ERR)"
    else
      say "port.conf: ${rp_f#$STAGE/} is not a regular file of root's"
    fi
  done
  if [ -z "$rp_ok" ]; then
    say "no usable port.conf: the return uses its generic searches (the composer by the shape of its name, no port service names, the launcher and a second zygote only as the switch recorded them, only the cpufreq policy clocks put back)"
    return_detect
    return 0
  fi
  pick_node clocks.cpu_limit_dir /sys/devices/system/cpu 1
  CK_CPU=$PICKED
  pick_node clocks.gpu_cap /sys/kernel 2
  CK_CAP=$PICKED
  pick_node gpu.sysfs /sys/class 2
  CK_GPU=$PICKED
  pick_names back.composer service 6
  RP_COMPOSER=$PICKED
  pick_names back.restart_services service 6
  RP_RESTART=$PICKED
  pick_names back.zygote_extra service 1
  RP_ZEXTRA=$PICKED
  pick_names back.launcher package 1
  RP_LAUNCHER=$PICKED
  say "port.conf $(port_get port.id) read from ${rp_ok#$STAGE/}: composer names '${RP_COMPOSER:--}', restart '${RP_RESTART:--}', second zygote '${RP_ZEXTRA:--}', launcher '${RP_LAUNCHER:--}', clock nodes '${CK_CPU:--}' '${CK_CAP:--}' '${CK_GPU:--}'"
  return_detect
  return 0
}

# ---- step 1: end the session -------------------------------------------------------------------

# step <n> <title> <limit>: the banner; the guard reads the step file and the watch file (R-7.4)
step() {
  say "=== [$1/5] $2 ==="
  # a guard that cannot see the steps cannot time them
  put1 "$CTL/return.step" "$2" || failsafe "F-26: the step file cannot be written in the control folder"
  put1 "$CTL/return.watch" "$3 $2" || failsafe "F-26: the watch file cannot be written in the control folder"
}

# finished: what both success paths do before the last state write (R-7.10)
finished() {
  rm -f "$CTL/return.guard" "$CTL/return.step" "$CTL/return.watch" "$CTL/guard.pid"
  rm -rf "$CTL/returning.lock"
  a_write /sys/power/wake_unlock asoft_session
  a_write /sys/power/wake_unlock asoft_return
}

# stop_display: the display helper leaves politely, then by force; nothing waits for its layers (R-7.14)
stop_display() {
  if [ -f "$CTL/display.pid" ]; then
    while read -r ed_p ed_x; do
      is_uint "$ed_p" || continue
      pid_alive "$ed_p" || continue
      if ! proc_has "$ed_p" OneiOSDisplay && ! proc_has "$ed_p" oneios-display; then continue; fi
      a_signal TERM "$ed_p"
      ed_r=0
      while [ $ed_r -lt 5 ] && pid_alive "$ed_p"; do
        nap 0.2
        ed_r=$((ed_r + 1))
      done
      if pid_alive "$ed_p"; then a_signal KILL "$ed_p"; fi
    done < "$CTL/display.pid"
  fi
  ed_l=$(tail -n 2 "$CTL/display.log" 2>/dev/null | awk 'NR > 1 { printf "|" } { printf "%s", $0 }' | cut -c1-300)
  if [ -n "$ed_l" ]; then say "display helper log: $ed_l"; fi
  return 0
}

# log_held <pid>: what the engine holds, for the log only (the kernel takes it all back anyway)
log_held() {
  lh_t=$(ls -l "$TR/proc/$1/fd/" 2>/dev/null | awk '{ for (i = 1; i < NF; i++) if ($i == "->") print $(i + 1) }' | awk '
    /^\/dev\/(dri\/|kgsl|dma_heap\/|udmabuf|input\/)/ { c[$0]++ }
    END { for (k in c) printf "%s x%d ", k, c[k] }')
  if [ -n "$lh_t" ]; then
    say "the engine $1 holds: $lh_t"
  else
    say "the engine $1 holds no display, GPU, DMA or input descriptors"
  fi
}

# end_engine: SIGTERM, up to 20 s to flush, then whatever of the session is left is killed (R-7.13)
end_engine() {
  if [ -n "$XNS" ] && [ -n "$XP" ] && [ "$(ns_of "$XP")" = "$XNS" ]; then
    log_held "$XP"
    say "ending the engine $XP (SIGTERM, up to 20 s)"
    a_signal TERM "$XP"
    ee_t0=$(now)
    while [ "$(ns_of "$XP")" = "$XNS" ] && [ $(( $(now) - ee_t0 )) -lt 20 ]; do
      nap 0.2
    done
    if [ "$(ns_of "$XP")" = "$XNS" ]; then say "the engine did not end within 20 s"; else say "the engine ended"; fi
  else
    say "the engine is not running (pid '${XP:-none}')"
  fi
  LEFT=$(leftovers)
  if [ -n "$LEFT" ]; then
    say "killing the session's remaining processes: $(printf '%s' "$LEFT" | tr '\n' ' ')"
    ee_r=0
    while [ -n "$LEFT" ] && [ $ee_r -lt 5 ]; do
      kill_left
      nap 1
      LEFT=$(leftovers)
      ee_r=$((ee_r + 1))
    done
  fi
  return 0
}

# restore_wifi: the engine's own stop does it; after a kill the helper of the runtime does (R-7.15)
restore_wifi() {
  if [ -f "$SESS/wifi.state" ] && [ ! -L "$SESS/wifi.state" ] && [ -x "$STAGE/runtime/bin/wifictl" ] && is_roots "$STAGE/runtime/bin/wifictl"; then
    if a_run timeout 10 "$STAGE_L/runtime/bin/wifictl" restore "$STAGE_L/session/wifi.state"; then
      say "Wi-Fi restored from the engine's record"
    else
      say "Wi-Fi restore did not succeed (not fatal)"
    fi
  fi
  return 0
}

# restore_backlight: the panel's brightness as the baseline had it (R-7.16)
restore_backlight() {
  if [ ! -f "$CTL/base/backlight" ]; then
    say "base/backlight is missing: the panel's brightness could not be put back"
    return 0
  fi
  while read -r rb_p rb_v; do
    case $rb_p in
      *..*) continue ;;
      /sys/class/backlight/*/brightness) ;;
      *) continue ;;
    esac
    is_uint "$rb_v" || continue
    if a_write "$rb_p" "$rb_v"; then
      say "backlight $rb_p back to $rb_v"
    else
      say "writing backlight $rb_p failed (not fatal)"
    fi
  done < "$CTL/base/backlight"
  return 0
}

# clock_node_ok <node>: a node of the allow list of R-6.14 (the generic cpufreq policy nodes and the nodes the port
# file names; nothing with ..)
clock_node_ok() {
  case $1 in *..*) return 1 ;; esac
  # the nodes the port file names (shape-checked by return_port; an empty variable allows nothing)
  if [ -n "$CK_CPU" ]; then
    case $1 in
      "$CK_CPU/cpufreq_max_limit"|"$CK_CPU/cpufreq_min_limit") return 0 ;;
    esac
  fi
  if [ -n "$CK_CAP" ] && [ "$1" = "$CK_CAP" ]; then return 0; fi
  if [ -n "$CK_GPU" ] && [ "$1" = "$CK_GPU/max_gpuclk" ]; then return 0; fi
  case $1 in
    /sys/devices/system/cpu/cpufreq/policy*/scaling_m??_freq)
      cn_r=${1#/sys/devices/system/cpu/cpufreq/policy}
      cn_p=${cn_r%%/*}
      cn_f=${cn_r#*/}
      is_uint "$cn_p" || return 1
      case $cn_f in */*) return 1 ;; esac
      return 0
      ;;
  esac
  return 1
}

# restore_clocks: put Android's limits back, in reverse of the file (the port's CPU limit lines come last) (R-7.17)
restore_clocks() {
  [ -e "$CTL/clocks.set" ] || return 0
  if [ ! -s "$CTL/base/clocks" ]; then
    say "base/clocks is missing or empty: the limits that were lifted could not be put back"
  else
    awk '{ L[NR] = $0 } END { for (i = NR; i >= 1; i--) print L[i] }' "$CTL/base/clocks" | while read -r rc_n rc_o rc_s; do
      clock_node_ok "$rc_n" || continue
      is_int "$rc_o" || continue
      rd1 "$TR$rc_n"
      rc_w=$RD
      rc_v=$rc_o
      rc_t="(Android's)"
      # The port's CPU limit is not put back: the value Android had at the switch is a limit its own limiter set
      # for the heat of that moment, and written back it stays although nothing asks for it any more (seen on the
      # Galaxy S25 Ultra: 1.96 and 2.84 GHz held on a cool phone, gone for good once lifted). The session's own
      # value (no limit) stays, and Android's limiter sets its limit again when it needs one (R-7.17).
      if [ -n "$CK_CPU" ] && [ "$rc_n" = "$CK_CPU/cpufreq_max_limit" ] && is_int "$rc_s"; then
        rc_v=$rc_s
        rc_t="(left free: Android had $rc_o and sets its own limit again)"
      fi
      if a_write "$rc_n" "$rc_v"; then
        say "$rc_n ${rc_w:-?} -> $rc_v $rc_t"
      else
        say "$rc_n could not be written (left at ${rc_w:-?})"
      fi
    done
  fi
  rm -f "$CTL/clocks.set"
  return 0
}

# pgrp_of <file>: the process group (field 5 of a stat line) of a /proc/<pid>/stat file, empty when unreadable
pgrp_of() {
  rd1 "$1" || return 0
  pg_rest=${RD##*) }
  # shellcheck disable=SC2086
  set -- $pg_rest
  printf '%s' "${3:-}"
}

# kill_readers: end the key readers listed in keys/pids: the group first, then the pid. A reader whose process group
# is the return's own (the return was started without setsid) is ended by its pid only: its group is ours.
kill_readers() {
  [ -f "$CTL/keys/pids" ] || return 0
  kr_own=$(pgrp_of "$TR/proc/self/stat")
  while read -r kr_p kr_x; do
    is_uint "$kr_p" || continue
    pid_alive "$kr_p" || continue
    proc_has "$kr_p" "asoft_session.sh --keys" || continue
    kr_g=$(pgrp_of "$TR/proc/$kr_p/stat")
    if [ -z "$kr_own" ] || [ "$kr_g" != "$kr_own" ]; then a_signal KILL "-$kr_p"; fi
    a_signal KILL "$kr_p"
  done < "$CTL/keys/pids"
  return 0
}

# step1: end the session (R-7.11 to R-7.18)
step1() {
  step 1 "end the session" 90
  start_backscreen
  # the key readers: the token goes first so each ends at its next event or round
  mark "$CTL/keys/session"
  kill_readers
  mark "$CTL/usb-watch.off"
  kill_by_file "$CTL/usb-watch.pid" "asoft_session.sh --usb-watch"
  rd1 "$CTL/watcher.pid"
  if [ "$RD" != "$$" ] && [ "$RD" != "$PPID" ]; then
    kill_by_file "$CTL/watcher.pid" "asoft_session.sh --watch"
  fi
  kill_by_file "$CTL/inner.pid" "asoft_session.sh --inner"
  say "the session's helpers are ended"

  rd1 "$CTL/xnuhost.pid"
  XP=$RD
  is_uint "$XP" || XP=
  rd1 "$CTL/mntns"
  XNS=$RD
  INIT_NS=$(ns_of 1)
  if [ -z "$INIT_NS" ]; then failsafe "F-2: init's mount namespace cannot be read"; fi
  if [ "$XNS" = "$INIT_NS" ]; then XNS=; fi
  if [ ! -d "$CG" ]; then CG=; CGL=; fi

  end_engine
  stop_display
  end_bootscreen
  restore_wifi
  restore_backlight
  restore_clocks

  # the session ended before it stopped anything: nothing needs restoring (R-7.18)
  if [ ! -e "$CTL/stopped" ] && ! fw_down; then
    mark "$CTL/stop-loop.off"
    mark "$CTL/feeder.off"
    kill_by_file "$CTL/stop-loop.pid" "asoft_session.sh --stop-loop"
    kill_by_file "$CTL/feeder.pid" "asoft_session.sh --feed"
    if [ -n "$CGL" ]; then a_rmdir "$CGL"; fi
    outcome inplace "Android was never stopped"
    finished
    say "the session ended before the framework was stopped; nothing needs restoring"
    put1 "$CTL/state" returned
    tell_app
    exit 0
  fi
}

# ---- step 2: Proof 1 ------------------------------------------------------------------------------

# persist_diff: names (at most 20, never values) of persist.* properties that differ from the baseline
persist_diff() {
  getprop 2>/dev/null | awk -v bf="$CTL/base/props" '
    BEGIN {
      while ((getline l < bf) > 0) {
        i = index(l, "]: [")
        if (i > 2 && substr(l, 1, 9) == "[persist.") B[substr(l, 2, i - 2)] = substr(l, i + 4)
      }
    }
    {
      i = index($0, "]: [")
      if (i > 2 && substr($0, 1, 9) == "[persist.") {
        k = substr($0, 2, i - 2)
        if (!(k in B) || B[k] != substr($0, i + 4)) print k
      }
    }' | sort -u | head -n 20
}

# proof_1: no trace of the session remains (R-7.20)
proof_1() {
  step 2 "Proof 1: no trace of the session remains" 45
  # a task list that cannot be read would read as "no task left"
  if [ -n "$CG" ] && [ ! -r "$CG/cgroup.procs" ]; then
    failsafe "F-3: the session cgroup's task list cannot be read, so nothing can be shown to be gone"
  fi
  LEFT=$(leftovers)
  if [ -n "$LEFT" ]; then
    say "processes of the session are still there:"
    for ga_p in $LEFT; do describe_pid "$ga_p"; done
    say "waiting up to 30 s for them to go"
    ga_t0=$(now)
    while [ -n "$LEFT" ] && [ $(( $(now) - ga_t0 )) -lt 30 ]; do
      kill_left
      nap 1
      LEFT=$(leftovers)
    done
    if [ -z "$LEFT" ]; then say "cleared after $(( $(now) - ga_t0 )) s"; fi
  fi
  if [ -n "$LEFT" ]; then
    failsafe "F-3: processes of the session are still in its namespace or cgroup after 30 s: $(printf '%s' "$LEFT" | tr '\n' ' ')"
  fi
  if [ -n "$CGL" ]; then
    if ! a_rmdir "$CGL"; then say "the session cgroup could not be removed (not fatal)"; fi
  fi

  # The checks below are only worth something when what they compare is there: a baseline file that is
  # missing or empty, or a mount table that cannot be read, is a check that cannot be made, so it fails.
  for ga_f in boot_id selinux props pids mounts; do
    if [ ! -f "$CTL/base/$ga_f" ] || ! grep -q . "$CTL/base/$ga_f"; then
      failsafe "F-4: no baseline: base/$ga_f is missing or empty"
    fi
  done
  for ga_n in vold keystore2 servicemanager; do
    if ! grep -q "^$ga_n " "$CTL/base/pids"; then failsafe "F-4: no baseline: base/pids has no line for $ga_n"; fi
  done
  rd1 "$CTL/base/boot_id"
  if [ "$RD" != "$BOOTID" ]; then
    failsafe "F-5: the baseline belongs to another boot (baseline '$RD', now '$BOOTID')"
  fi

  # Nothing is ever unmounted here: the session's mounts are private to the engine's namespace and go
  # with its last task. A namespace that kept the stage mounted would show Android's /data in its place.
  if ! ga_mi=$(cat "$TR/proc/1/mountinfo" 2>/dev/null) || [ -z "$ga_mi" ]; then
    failsafe "F-6: init's mount table cannot be read, so the stage cannot be shown to be unmounted"
  fi
  ga_h=$(mount_hits | head -n 3 | sed 's|^.*/proc/\([0-9]*\)/mountinfo |pid \1 mount point |' | tr '\n' ';')
  if [ -n "$ga_h" ]; then
    failsafe "F-6: the stage or the set is still in a mount table: $ga_h"
  fi

  ga_cur=$(printf '%s\n' "$ga_mi" | awk '{ print $5 }' | sort -u)
  if ! ga_new=$(printf '%s\n' "$ga_cur" | comm -13 "$CTL/base/mounts" - 2>/dev/null); then
    failsafe "F-7: the mount table cannot be compared with the baseline"
  fi
  ga_m=$(printf '%s\n' "$ga_new" | grep -E '^/(data|system|vendor|product|system_ext|odm|apex)(/|$)' | head -n 3 | tr '\n' ' ')
  if [ -n "$ga_m" ]; then failsafe "F-7: mounts were added on Android's partitions: $ga_m"; fi

  for ga_n in vold keystore2 servicemanager; do
    ga_b=$(base_line pids "$ga_n" | norm_pids)
    ga_c=$(pidof "$ga_n" | norm_pids)
    if [ "$ga_b" != "$ga_c" ]; then
      failsafe "F-8: $ga_n is not as it was at the switch (now $ga_c, before $ga_b)"
    fi
  done
  ga_b=$(base_line pids surfaceflinger | norm_pids)
  ga_c=$(pidof surfaceflinger | norm_pids)
  if [ "$ga_b" != "$ga_c" ]; then say "surfaceflinger has another pid (now $ga_c, before $ga_b); it is restarted below"; fi

  for ga_n in vold keystore2 servicemanager hwservicemanager logd lmkd installd; do
    if [ "$(baseline_prop "init.svc.$ga_n")" != running ]; then continue; fi
    ga_c=$(getprop "init.svc.$ga_n")
    if [ "$ga_c" != running ]; then
      failsafe "F-9: the service $ga_n ran at the switch and is now '${ga_c:-not defined}'"
    fi
  done

  rd1 "$CTL/base/selinux"
  ga_b=$RD
  ga_c=$(getenforce)
  if [ "$ga_c" != "$ga_b" ]; then
    failsafe "F-10: the SELinux mode is $ga_c, it was $ga_b at the switch"
  fi

  ga_d=$(persist_diff | tr '\n' ' ')
  say "Proof 1 passed: not one session process, no mount of the stage; vold, keystore2 and servicemanager keep their pids of the switch; SELinux $ga_c; persist properties changed since the switch (names only): ${ga_d:-none}"
}

# give_back_store: R-14.8. After Proof 1 the Data store goes back to the app: the engine wrote as root, with root's
# owner and a context without the app's categories. control/store.owner is "<uid> <gid> <context>". A failure is logged
# and never fatal (the stage then owes the give-back: the root script's store-fix). Limit 60 s (the guard's).
give_back_store() {
  gb_o=$CTL/store.owner
  if [ ! -f "$gb_o" ] || [ -L "$gb_o" ]; then
    say "no record of the Data store's owner; nothing to give back"
    return 0
  fi
  put1 "$CTL/return.step" "give the Data store back" || failsafe "F-26: the step file cannot be written in the control folder"
  put1 "$CTL/return.watch" "60 give the Data store back" || failsafe "F-26: the watch file cannot be written in the control folder"
  rd1 "$gb_o"
  gb_u=${RD%% *}
  gb_r=${RD#* }
  gb_g=${gb_r%% *}
  gb_c=${gb_r#* }
  if ! is_uint "$gb_u" || ! is_uint "$gb_g" || [ "$gb_c" = "$gb_r" ]; then
    say "the Data store's owner record is not readable; the store stays owed to the app (store-fix gives it back)"
    return 0
  fi
  case $gb_c in ''|*[!A-Za-z0-9_:,.]*)
    say "the Data store's context record is not usable; the store stays owed to the app (store-fix gives it back)"
    return 0 ;;
  esac
  if [ -z "$APP_L" ] || [ ! -d "$DATA" ] || [ -L "$DATA" ]; then
    say "the Data store folder cannot be found (bin/app.path or the folder is missing); the store stays owed to the app"
    return 0
  fi
  # the .ipa installer's lines of this session (the app's Ipa27 takes them): made here, root's, then moved into the app's
  # data/ipa under a name of this return, so that nothing of the app's is read or written through
  if [ -d "$DATA/ipa" ] && [ ! -L "$DATA/ipa" ] && [ -f "$SESS/xnuhost.log" ]; then
    gb_e=$CTL/ipa.events
    grep -a -F 'asoft-ipa: @ ' "$SESS/xnuhost.log" 2> /dev/null | tail -n 4000 > "$gb_e" 2> /dev/null
    if [ -s "$gb_e" ]; then
      if a_run mv -f "$gb_e" "$DATA_L/ipa/rooted.events.$(now)"; then
        say "the .ipa installer's lines of this session went to data/ipa"
      else
        say "the .ipa installer's lines could not be moved to data/ipa (not fatal)"
      fi
    fi
    rm -f "$gb_e"
  fi
  gb_ok=1
  a_run chown -R -h "$gb_u:$gb_g" "$DATA_L" || { gb_ok=0; say "chown of the Data store failed (not fatal)"; }
  a_run chcon -R -h "$gb_c" "$DATA_L" || { gb_ok=0; say "chcon of the Data store failed (not fatal)"; }
  if [ $gb_ok = 1 ] && put1 "$CTL/store.given" "$(now)"; then
    gb_n=$(find "$DATA" 2>/dev/null | awk 'END { print NR }')
    say "the Data store was given back to the app ($gb_n entries)"
  else
    say "the Data store was not given back; it stays owed to the app (store-fix gives it back)"
  fi
  return 0
}

# ---- step 3: Proof 2 ------------------------------------------------------------------------------

# stoploop_alive: some pid of stop-loop.pid still runs the stop loop
stoploop_alive() {
  [ -f "$CTL/stop-loop.pid" ] || return 1
  while read -r sa_p sa_x; do
    is_uint "$sa_p" || continue
    if pid_alive "$sa_p" && proc_has "$sa_p" "asoft_session.sh --stop-loop"; then return 0; fi
  done < "$CTL/stop-loop.pid"
  return 1
}

# find_composer: COMPOSER = the display composer's service name (R-7.23): the port file's back.composer names first,
# then the search by the shape of the name
find_composer() {
  COMPOSER=
  for fc_n in $RP_COMPOSER; do
    if [ -n "$(getprop "init.svc.$fc_n")" ]; then COMPOSER=$fc_n; return 0; fi
  done
  COMPOSER=$(getprop 2>/dev/null | awk '
    index($0, "[init.svc.") == 1 && $0 ~ /\]: \[running\]$/ {
      n = $0
      sub(/^\[init\.svc\./, "", n)
      sub(/\]: \[.*$/, "", n)
      if (n ~ /hwcomposer|display\.composer|graphics\.composer/) { print n; exit }
    }')
  [ -n "$COMPOSER" ]
}

# boot_counters: Android counts every system_server start in a 10-minute window as a boot loop, so the
# counters are put back in memory only (R-7.22)
boot_counters() {
  if [ -z "$RESETPROP" ]; then
    say "no resetprop found: Android's boot counters are left unchanged"
    return 0
  fi
  while read -r bc_n; do
    if bc_v=$(baseline_prop "$bc_n"); then
      a_resetprop -n "$bc_n" "$bc_v"
    else
      a_resetprop --delete "$bc_n"
    fi
  done <<'EOF'
crashrecovery.rescue_boot_start
crashrecovery.boot_mitigation_count
crashrecovery.boot_mitigation_start
crashrecovery.attempting_reboot
crashrecovery.attempting_factory_reset
EOF
  a_resetprop -n sys.rescue_boot_count 0
  a_resetprop -n crashrecovery.rescue_boot_count 0
  say "Android's boot counters are put back in memory"
  return 0
}

# restart_composer: the display composer comes back, then its interface (R-7.23)
restart_composer() {
  if ! find_composer; then failsafe "F-13: no display composer service was found"; fi
  rcm_old=$(getprop "init.svc_debug_pid.$COMPOSER")
  SF_OLD=$(pidof surfaceflinger)
  say "restarting the display composer $COMPOSER (pid '${rcm_old:-none}')"
  a_setprop ctl.restart "$COMPOSER"
  if [ -z "$rcm_old" ]; then nap 1; fi
  rcm_r=0
  rcm_ok=0
  while :; do
    if [ "$(getprop "init.svc.$COMPOSER")" = running ]; then
      rcm_new=$(getprop "init.svc_debug_pid.$COMPOSER")
      if [ -z "$rcm_old" ] || [ "$rcm_new" != "$rcm_old" ]; then rcm_ok=1; break; fi
    fi
    if [ $rcm_r -ge 20 ]; then break; fi
    nap 0.5
    rcm_r=$((rcm_r + 1))
  done
  if [ $rcm_ok = 0 ]; then
    failsafe "F-14: display composer $COMPOSER is not back (old pid '${rcm_old:-none}', state '$(getprop "init.svc.$COMPOSER")')"
  fi
  rcm_if=0
  if grep -rqsF -e android.hardware.graphics.composer3 "$TR/vendor/etc/vintf/" 2>/dev/null; then
    if wait_service android.hardware.graphics.composer3.IComposer/default 10; then rcm_if=1; fi
  else
    rcm_r=0
    while [ $rcm_r -lt 20 ]; do
      if timeout 3 lshal list -i 2>/dev/null | grep -Eq 'android\.hardware\.graphics\.composer@[0-9.]+::IComposer/default'; then
        rcm_if=1
        break
      fi
      nap 0.5
      rcm_r=$((rcm_r + 1))
    done
  fi
  if [ $rcm_if = 0 ]; then failsafe "F-15: the display composer's interface did not come back"; fi
  say "the display composer $COMPOSER is back"
}

# restart_surfaceflinger: a client of the old composer; it ends with it and init starts it again (R-7.24)
restart_surfaceflinger() {
  rsf_r=0
  while [ $rsf_r -lt 10 ]; do
    rsf_p=$(pidof surfaceflinger)
    if [ -n "$rsf_p" ] && [ "$rsf_p" != "$SF_OLD" ]; then break; fi
    nap 0.5
    rsf_r=$((rsf_r + 1))
  done
  rsf_p=$(pidof surfaceflinger)
  if [ -z "$rsf_p" ]; then
    a_setprop ctl.start surfaceflinger
  elif [ "$rsf_p" = "$SF_OLD" ]; then
    a_setprop ctl.restart surfaceflinger
  fi
  rsf_r=0
  SF_NEW=
  while [ $rsf_r -lt 30 ]; do
    SF_NEW=$(pidof surfaceflinger)
    if [ -n "$SF_NEW" ] && [ "$SF_NEW" != "$SF_OLD" ]; then break; fi
    SF_NEW=
    nap 0.5
    rsf_r=$((rsf_r + 1))
  done
  if [ -z "$SF_NEW" ]; then
    failsafe "F-16: surfaceflinger is not back (pid before '${SF_OLD:-none}', now '$(pidof surfaceflinger)')"
  fi
  if ! wait_service SurfaceFlinger 10; then
    failsafe "F-16: surfaceflinger (pid $SF_NEW) did not register as SurfaceFlinger"
  fi
  a_setprop service.bootanim.exit 0
  a_setprop ctl.start bootanim
  say "surfaceflinger restarted (pid ${SF_OLD:-none} -> $SF_NEW) with composer $COMPOSER; the boot animation started"
}

# restart_audio: audio and the services zygote's onrestart list would have restarted (R-7.25)
restart_audio() {
  a_setprop ctl.stop audioserver
  a_setprop ctl.start audioserver
  if ! wait_service media.audio_policy 20; then
    failsafe "F-17: audioserver did not register media.audio_policy"
  fi
  a_setprop ctl.restart cameraserver
  a_setprop ctl.start media
  a_setprop ctl.start mediaextractor
  a_setprop ctl.start mediametrics
  a_setprop ctl.restart wificond
  for ra_n in $RP_RESTART media.tuner; do
    if [ "$(baseline_prop "init.svc.$ra_n")" = running ]; then a_setprop ctl.restart "$ra_n"; fi
  done
  say "audioserver, cameraserver, media, wificond and the other services were restarted"
}

# ---- the phone's zygote restart triggers (R-7.25a) --------------------------------------------------------------
# When zygote restarts, init runs the actions of every `on property:init.svc.zygote=restarting` of the phone's init
# files. The session stops zygote and the return starts it: init.svc.zygote is never "restarting", so none of them
# ran. On the S25 Ultra one restarts Samsung's HyPer HAL (vendor.samsung.hardware.hyper-default), which keeps the
# clock requests of every sdhms with no timeout: requests of the sdhms processes the sessions had ended
# (CPUMaxFreq 2841600 among them) held cpufreq_max_limit after returns, and a restart of the HAL freed it
# (2026-12-09). The return does those actions as init would, before zygote starts.

# the folders whose *.rc files init reads at boot (first stage and the partitions' own)
ZT_DIRS='/system/etc/init /system/etc/init/hw /system_ext/etc/init /product/etc/init /odm/etc/init /vendor/etc/init /vendor/etc/init/hw'
# services the return starts or restarts itself, or that must not be touched while Android comes back
ZT_OWN='surfaceflinger bootanim audioserver cameraserver media mediaextractor mediametrics wificond media.tuner netd vold servicemanager hwservicemanager vndservicemanager ueventd logd lmkd adbd'
# the most actions done
ZT_MAX=16
ZT_DONE=
ZT_WHY=

# zt_act <command>: one action of a trigger. restart or start of a service whose init.svc.<name> in base/props was
# running, stop of a service, write of one plain word to an existing file under /dev or /sys. Returns 0 when it was
# done; 1 with ZT_WHY when it is left out.
zt_act() {
  ZT_WHY=
  set -f
  # shellcheck disable=SC2086
  set -- $1
  set +f
  case $1 in
    restart|start|stop)
      if [ $# -ne 2 ] || ! port_service_ok "$2"; then
        ZT_WHY="not one service name"
        return 1
      fi
      case $2 in
        zygote*)
          ZT_WHY="the return starts zygote itself"
          return 1
          ;;
      esac
      case " $ZT_OWN $RP_RESTART $RP_ZEXTRA $RP_COMPOSER $COMPOSER " in
        *" $2 "*)
          ZT_WHY="the return restarts it itself or leaves it alone"
          return 1
          ;;
      esac
      case " $ZT_DONE " in
        *" $1:$2 "*)
          ZT_WHY="done already"
          return 1
          ;;
      esac
      if [ "$1" != stop ] && [ "$(baseline_prop "init.svc.$2")" != running ]; then
        ZT_WHY="it was not running at the switch"
        return 1
      fi
      a_setprop "ctl.$1" "$2"
      ZT_DONE="$ZT_DONE $1:$2"
      return 0
      ;;
    write)
      if [ $# -ne 3 ]; then
        ZT_WHY="not a file and one word"
        return 1
      fi
      case $2 in
        /dev/*|/sys/*) ;;
        *)
          ZT_WHY="only files under /dev and /sys are written"
          return 1
          ;;
      esac
      case $2 in
        *..*|*[!A-Za-z0-9._/-]*)
          ZT_WHY="not a plain path"
          return 1
          ;;
      esac
      case $3 in
        ''|*[!A-Za-z0-9._-]*)
          ZT_WHY="not one plain word"
          return 1
          ;;
      esac
      if [ ${#3} -gt 32 ]; then
        ZT_WHY="not one plain word"
        return 1
      fi
      if [ -L "$TR$2" ] || [ ! -f "$TR$2" ]; then
        ZT_WHY="the file is not there"
        return 1
      fi
      if ! a_write "$2" "$3"; then
        ZT_WHY="the write failed"
        return 1
      fi
      return 0
      ;;
  esac
  ZT_WHY="only restart, start, stop and write are done"
  return 1
}

# zygote_triggers: R-7.25a. Reads the triggers of the phone's init files and does their actions (zt_act), at most
# ZT_MAX; a line names each action done or left out, and a trigger with more conditions is left out whole.
zygote_triggers() {
  ZT_DONE=
  zt_files=
  for zt_d in $ZT_DIRS; do
    for zt_f in "$TR$zt_d"/*.rc; do
      if [ -f "$zt_f" ]; then zt_files="$zt_files $zt_f"; fi
    done
  done
  zt_hit=
  if [ -n "$zt_files" ]; then
    # shellcheck disable=SC2086
    zt_hit=$(grep -l -F 'init.svc.zygote=restarting' $zt_files 2>/dev/null)
  fi
  if [ -z "$zt_hit" ]; then
    say "zygote restart triggers: none in the phone's init files"
    return 0
  fi
  # one line an action: "do" or "cond" (a trigger with more conditions), the file, the command; blanks made single
  # (init file names have no blanks)
  # shellcheck disable=SC2086
  zt_list=$(awk '
    FNR == 1 { on = 0 }
    { sub(/\r$/, ""); gsub(/[ \t]+/, " "); sub(/^ /, ""); sub(/ $/, "") }
    $0 == "" || /^#/ { next }
    $1 == "on" || $1 == "service" || $1 == "import" {
      on = 0
      if ($1 == "on" && index($0, "property:init.svc.zygote=restarting") > 0) {
        t = substr($0, 4)
        if (t == "property:init.svc.zygote=restarting") on = 1; else print "cond " FILENAME " " t
      }
      next
    }
    on { print "do " FILENAME " " $0 }' $zt_hit 2>/dev/null)
  zt_n=0
  zt_left=0
  while read -r zt_kind zt_file zt_cmd; do
    [ -n "$zt_kind" ] || continue
    zt_file=${zt_file#"$TR"}
    if [ "$zt_kind" = cond ]; then
      say "zygote restart trigger left out ($zt_file): 'on $zt_cmd' has more conditions"
      zt_left=$((zt_left + 1))
      continue
    fi
    if [ $zt_n -ge $ZT_MAX ]; then
      say "zygote restart trigger left out ($zt_file): '$zt_cmd': $ZT_MAX actions were done already"
      zt_left=$((zt_left + 1))
      continue
    fi
    if zt_act "$zt_cmd"; then
      say "zygote restart trigger ($zt_file): $zt_cmd"
      zt_n=$((zt_n + 1))
    else
      say "zygote restart trigger left out ($zt_file): '$zt_cmd': $ZT_WHY"
      zt_left=$((zt_left + 1))
    fi
  done <<ZT_EOF
$zt_list
ZT_EOF
  say "zygote restart triggers: $zt_n done, $zt_left left out, from $(printf '%s\n' "$zt_hit" | grep -c .) init files"
  return 0
}

# proof_2: display and services (R-7.21 to R-7.26)
proof_2() {
  step 3 "Proof 2: display and services" 120
  # The stop loop ends late on purpose: its last ctl.stop could land after a start.
  mark "$CTL/stop-loop.off"
  gb_r=1
  while [ $gb_r -le 15 ] && stoploop_alive; do
    if [ $gb_r -ge 10 ]; then kill_by_file "$CTL/stop-loop.pid" "asoft_session.sh --stop-loop"; fi
    nap 0.2
    gb_r=$((gb_r + 1))
  done
  if stoploop_alive; then failsafe "F-11: the stop loop of the session has not ended"; fi
  if [ "$(getprop init.svc.zygote)" = running ] || [ -n "$(pidof system_server)" ]; then
    failsafe "F-12: zygote or system_server came up before the return let them"
  fi
  boot_counters
  # the return's screen goes before the display stack is restarted: surfaceflinger would drop its layer anyway
  end_backscreen
  restart_composer
  restart_surfaceflinger
  restart_audio
  zygote_triggers
  LEFT=$(leftovers)
  if [ -n "$LEFT" ]; then
    failsafe "F-18: session processes are back: $(printf '%s' "$LEFT" | tr '\n' ' ')"
  fi
  for gb_n in vold SurfaceFlinger media.audio_policy media.audio_flinger installd; do
    if ! wait_service "$gb_n" 5; then failsafe "F-19: the service $gb_n is not registered"; fi
  done
  say "Proof 2 passed: display composer, surfaceflinger, audio and the core services are registered, SELinux $(getenforce)"
}

# ---- step 4: Android in place --------------------------------------------------------------------

# usb_state: the gadget line of R-6.12 for the log
usb_state() {
  un_c=$(getprop sys.usb.controller)
  case $un_c in ''|.|..|*[!A-Za-z0-9._:-]*) un_c= ;; esac
  un_s='?'
  if [ -n "$un_c" ]; then
    if rd1 "$TR/sys/class/udc/$un_c/state"; then un_s=${RD:-?}; fi
  fi
  rd1 "$TR/config/usb_gadget/g1/UDC"
  un_u=$RD
  rd1 "$TR/sys/class/power_supply/usb/online"
  un_o=${RD:-?}
  say "usb: sys.usb.state=$(getprop sys.usb.state) sys.usb.config=$(getprop sys.usb.config) udc=${un_c:-?}/$un_s bound='$un_u' adbd=$(getprop init.svc.adbd) ffs.ready=$(getprop sys.usb.ffs.ready) cable=$un_o"
}

# restore_usb: only with repairs switched on (R-7.27); never a failsafe
restore_usb() {
  if [ ! -f "$CTL/base/usb" ]; then
    say "usb: there is no USB baseline; USB is left as it is"
    return 0
  fi
  usb_state
  ru_cfg=$(usb_base config)
  ru_adbd=$(usb_base adbd)
  ru_ctl=$(usb_base controller)
  ru_udc=$(usb_base udc)
  if [ "$(usb_base repair)" != 1 ]; then
    say "usb: repairs are off; Android's values were config '$ru_cfg', adbd '$ru_adbd', controller '$ru_ctl', UDC '$ru_udc'"
    return 0
  fi
  if [ -n "$ru_cfg" ] && [ "$ru_cfg" != "$(getprop sys.usb.config)" ]; then
    a_setprop sys.usb.config "$ru_cfg"
    ru_r=0
    while [ $ru_r -lt 15 ] && [ "$(getprop sys.usb.state)" != "$ru_cfg" ]; do
      nap 0.2
      ru_r=$((ru_r + 1))
    done
  fi
  if [ "$ru_adbd" = running ] && [ "$(getprop init.svc.adbd)" != running ]; then
    a_setprop ctl.start adbd
  fi
  if [ -n "$ru_ctl" ] && [ "$ru_udc" = "$ru_ctl" ]; then
    rd1 "$TR/config/usb_gadget/g1/UDC"
    if [ -z "$RD" ] || [ "$RD" = none ]; then a_write /config/usb_gadget/g1/UDC "$ru_ctl"; fi
  fi
  usb_state
  return 0
}

# step4: Android in place (R-7.27, R-7.28)
step4() {
  step 4 "Android in place" 45
  restore_usb
  # zygote's onrestart by hand: the FUSE connections the old framework left are aborted; the result is ignored
  a_run timeout 10 vdc volume abort_fuse
  if [ -n "$RP_ZEXTRA" ] && [ -n "$(pidof "$RP_ZEXTRA")" ] && [ "$(baseline_prop "init.svc.$RP_ZEXTRA")" = running ]; then
    a_setprop ctl.restart "$RP_ZEXTRA"
  fi
  a_setprop ctl.restart netd
  s4_r=0
  while [ $s4_r -lt 20 ] && [ "$(getprop init.svc.zygote)" != running ]; do
    nap 0.5
    s4_r=$((s4_r + 1))
  done
  if [ "$(getprop init.svc.zygote)" != running ]; then a_setprop ctl.start zygote; fi
  if [ "$(baseline_prop init.svc.zygote_secondary)" = running ] && [ "$(getprop init.svc.zygote_secondary)" != running ]; then
    a_setprop ctl.start zygote_secondary
  fi
  s4_r=0
  while [ $s4_r -lt 20 ] && [ "$(getprop init.svc.zygote)" != running ]; do
    nap 0.5
    s4_r=$((s4_r + 1))
  done
  if [ "$(getprop init.svc.zygote)" != running ]; then
    failsafe "F-20: zygote did not start (state '$(getprop init.svc.zygote)')"
  fi
  say "zygote started"
  sweep_services
}

# ---- the sweep: services that ran at the switch and are stopped now (R-7.28a) ---------------------------------------

# the most services the sweep starts
SW_MAX=12
SW_DEFS=

# sweep_defs: SW_DEFS = one line "<service> oneshot|plain" for every `service` of the phone's init files (the same
# folders zygote_triggers reads); a service with a `oneshot` option in any of its definitions is oneshot. Empty when
# no file could be read.
sweep_defs() {
  SW_DEFS=
  sd_files=
  for sd_d in $ZT_DIRS; do
    for sd_f in "$TR$sd_d"/*.rc; do
      if [ -f "$sd_f" ]; then sd_files="$sd_files $sd_f"; fi
    done
  done
  [ -n "$sd_files" ] || return 0
  # shellcheck disable=SC2086
  SW_DEFS=$(awk '
    { sub(/\r$/, ""); gsub(/[ \t]+/, " "); sub(/^ /, ""); sub(/ $/, "") }
    $0 == "" || /^#/ { next }
    $1 == "on" || $1 == "import" { cur = ""; next }
    $1 == "service" { cur = $2; if (cur != "") seen[cur] = 1; next }
    cur != "" && $1 == "oneshot" { one[cur] = 1 }
    END { for (n in seen) print n, (n in one ? "oneshot" : "plain") }' $sd_files 2>/dev/null)
}

# sweep_left_alone <name>: succeeds, with SW_WHY, when the return handles the service itself or must not touch it
sweep_left_alone() {
  SW_WHY=
  case $1 in
    zygote*) SW_WHY="the return starts the zygotes itself" ;;
    *hwcomposer*|*display.composer*|*graphics.composer*) SW_WHY="a display composer: the return restarts it itself" ;;
  esac
  [ -n "$SW_WHY" ] && return 0
  case " zygote zygote_secondary keystore2 installd bootanim $ZT_OWN $RP_RESTART $RP_ZEXTRA $RP_COMPOSER $COMPOSER " in
    *" $1 "*) SW_WHY="the return restarts it itself or leaves it alone"; return 0 ;;
  esac
  case " $ZT_DONE " in
    *:"$1 "*) SW_WHY="a restart trigger of zygote already did its action"; return 0 ;;
  esac
  return 1
}

# sweep_services: R-7.28a. Every init service that `base/props` had `running` and that is `stopped` now is started
# again (setprop ctl.start), unless the return handles it, it is a `oneshot` service of the phone's init files, its
# definition cannot be found, or its name has the wrong shape; at most SW_MAX are started, the rest are only said. A
# line names each. Never a reason to stop or to restart the phone.
sweep_services() {
  sw_list=
  while read -r sw_n; do
    [ -n "$sw_n" ] || continue
    port_service_ok "$sw_n" || continue
    [ "$(getprop "init.svc.$sw_n")" = stopped ] || continue
    sw_list="$sw_list $sw_n"
  done <<SW_EOF
$(base_running)
SW_EOF
  if [ -z "$sw_list" ]; then
    say "service sweep: every service that ran at the switch runs again"
    return 0
  fi
  sweep_defs
  sw_n=0
  sw_skip=0
  sw_started=
  for sw_s in $sw_list; do
    if sweep_left_alone "$sw_s"; then
      say "service sweep: $sw_s was running before, is stopped, not started: $SW_WHY"
      sw_skip=$((sw_skip + 1))
      continue
    fi
    case "
$SW_DEFS
" in
      *"
$sw_s oneshot
"*)
        say "service sweep: $sw_s was running before, is stopped, not started: it is a oneshot service (it ended by itself)"
        sw_skip=$((sw_skip + 1))
        continue
        ;;
      *"
$sw_s plain
"*) ;;
      *)
        say "service sweep: $sw_s was running before, is stopped, not started: definition not found"
        sw_skip=$((sw_skip + 1))
        continue
        ;;
    esac
    if [ $sw_n -ge $SW_MAX ]; then
      say "service sweep: $sw_s was running before, is stopped, not started: the sweep starts at most $SW_MAX services"
      sw_skip=$((sw_skip + 1))
      continue
    fi
    if a_setprop ctl.start "$sw_s"; then
      say "service sweep: $sw_s was running before, is stopped: started"
    else
      say "service sweep: $sw_s was running before, is stopped: the start failed; the return goes on"
    fi
    sw_n=$((sw_n + 1))
    sw_started="$sw_started $sw_s"
  done
  if [ -n "$sw_started" ]; then
    nap 1
    for sw_s in $sw_started; do
      sw_st=$(getprop "init.svc.$sw_s")
      if [ "$sw_st" = running ]; then
        say "service sweep: $sw_s is running"
      else
        say "service sweep: $sw_s did not come up (state '${sw_st:-none}'); the return goes on"
      fi
    done
  fi
  say "service sweep: $sw_n started, $sw_skip left as they are"
  return 0
}

# ---- step 5: Proof 3 ------------------------------------------------------------------------------

# proof_3: system_server is up and the user is unlocked (R-7.29)
proof_3() {
  step 5 "Proof 3: system_server" 290
  gc_t0=$(now)
  SS=
  while :; do
    set -- $(pidof system_server)
    if [ $# -eq 1 ]; then SS=$1; break; fi
    if [ $(( $(now) - gc_t0 )) -ge 60 ]; then break; fi
    nap 0.5
  done
  if [ -z "$SS" ]; then failsafe "F-21: system_server did not start within 60 s"; fi
  mark "$CTL/feeder.off"
  say "system_server is up (pid $SS); waiting for user 0 to unlock"
  gc_s=$(now)
  gc_up=
  while :; do
    nap 2
    gc_t=$(( $(now) - gc_s ))
    gc_c=$(cat "$TR/proc/$SS/comm" 2>/dev/null)
    if [ "$gc_c" != system_server ]; then
      failsafe "F-22: system_server (pid $SS) ended or changed after $gc_t s (system_server pids now: '$(pidof system_server)')"
    fi
    if [ "$(getprop init.svc.zygote)" != running ]; then
      failsafe "F-23: zygote stopped running while waiting for system_server (after $gc_t s)"
    fi
    if [ -z "$gc_up" ]; then
      gc_o=$(timeout 5 am get-started-user-state 0 2>&1)
      case $gc_o in
        *RUNNING_UNLOCKED*)
          gc_up=$gc_t
          say "user 0 is unlocked after $gc_t s"
          ;;
        *nknown*|*rror*)
          if [ -n "$RP_LAUNCHER" ] && [ -n "$(pidof "$RP_LAUNCHER")" ]; then
            gc_up=$gc_t
            say "the launcher runs although the activity service does not answer; counted as up after $gc_t s"
          fi
          ;;
      esac
    fi
    if [ -n "$gc_up" ]; then
      if [ $gc_t -ge $((gc_up + 20)) ]; then break; fi
    elif [ $gc_t -ge 180 ]; then
      failsafe "F-24: user 0 was not unlocked within 180 s"
    fi
  done
  kill_by_file "$CTL/feeder.pid" "asoft_session.sh --feed"
  say "system_server $SS has stayed up for 20 s after the unlock"
}

# ---- the locks and the guard of the return (R-7.7 to R-7.10) ---------------------------------------

# tools_work: the two tools the proofs' searches rest on do what they must (R-7.3): grep -l -F names the file it found
# something in, and ls -l prints a namespace link as a link
tools_work() {
  tw_f=$TR/proc/self/mountinfo
  [ "$(grep -l -F / "$tw_f" 2>/dev/null)" = "$tw_f" ] || return 1
  ls -l "$TR/proc/self/ns/mnt" 2>/dev/null | grep -q -e ' -> '
}

# take_lock: only one return runs; a return whose holder is gone is taken over
take_lock() {
  if mkdir "$CTL/returning.lock" 2>/dev/null; then return 0; fi
  if [ ! -d "$CTL" ]; then
    say "no session folder exists, so there is no session to end"
    exit 0
  fi
  # not "it exists" but "it cannot be made": the control folder cannot be written
  if [ ! -d "$CTL/returning.lock" ]; then failsafe "F-26: the return's lock cannot be made in the control folder"; fi
  rd1 "$CTL/returning.lock/pid"
  if [ -z "$RD" ]; then
    nap 2
    rd1 "$CTL/returning.lock/pid"
  fi
  if [ -n "$RD" ] && [ "$RD" != "$$" ] && pid_alive "$RD" && proc_has "$RD" asoft_return.sh; then
    say "a return is already running as pid $RD; this one stops here"
    exit 0
  fi
  say "the return that took the lock has died; this one goes on in its place"
  return 0
}

# take_stop_lock: the session either sees our stop mark or stops nothing (R-7.9); never released here
take_stop_lock() {
  tsl_r=0
  tsl_got=0
  while [ $tsl_r -lt 75 ]; do
    if mkdir "$CTL/stop.lock" 2>/dev/null; then tsl_got=1; break; fi
    if [ -e "$CTL/stop.lock/return" ]; then tsl_got=1; break; fi
    # a mkdir that fails with no lock folder to show for it: the control folder cannot be written
    # (the second try is for a session that released the lock just now)
    if [ ! -d "$CTL/stop.lock" ]; then
      if mkdir "$CTL/stop.lock" 2>/dev/null; then tsl_got=1; break; fi
      if [ ! -d "$CTL/stop.lock" ]; then failsafe "F-26: the stop lock cannot be made in the control folder"; fi
    fi
    nap 0.2
    tsl_r=$((tsl_r + 1))
  done
  if [ $tsl_got = 0 ]; then say "the session's stop lock is still held after 15 s; taking it over"; fi
  if ! put1 "$CTL/stop.lock/return" "$$"; then failsafe "F-26: the return's mark in the stop lock cannot be written"; fi
}

# arm_guard: the wakelock of the return and the second process that restarts the phone if this one hangs
arm_guard() {
  a_write /sys/power/wake_lock asoft_return
  ag_tok="$$.$(now)"
  put1 "$CTL/return.guard" "$ag_tok"
  if [ -n "$BB" ]; then
    a_spawn guard -- "$BB" setsid "$SH" "$STAGE/bin/asoft_return.sh" --guard "$ag_tok"
  else
    a_spawn guard -- "$SH" "$STAGE/bin/asoft_return.sh" --guard "$ag_tok"
  fi
  # the arming is verified before step 1: the token is in the file, and within 2 s (20 looks, 0.1 s apart) the
  # guard's pid file names a live process that is a guard (R-7.10)
  rd1 "$CTL/return.guard"
  [ "$RD" = "$ag_tok" ] || failsafe "F-27: the guard could not be armed (its token is not in return.guard)"
  ag_n=1
  while :; do
    rd1 "$CTL/guard.pid"
    if is_uint "$RD" && pid_alive "$RD" && proc_has "$RD" asoft_return.sh && proc_has "$RD" --guard; then break; fi
    if [ $ag_n -ge 20 ]; then failsafe "F-27: the guard could not be armed (no sign of life within 2 s)"; fi
    nap 0.1
    ag_n=$((ag_n + 1))
  done
}

# ---- main ------------------------------------------------------------------------------------------

# the guard's first act is its own pid file (R-7.35)
if [ "$MODE" = guard ]; then put1 "$CTL/guard.pid" "$$"; fi
find_tools
app_load || true
a_write /sys/fs/cgroup/cgroup.procs "$$"
a_write "/proc/$$/oom_score_adj" -1000

if [ "$MODE" = guard ]; then
  run_guard
  exit 0
fi

XP=
XNS=
INIT_NS=
LEFT=

if [ "$MODE" = reboot ]; then
  say "a restart of the phone was asked"
  outcome reboot asked
  restart_phone asoft-return
fi

rd1 "$TR/proc/sys/kernel/random/boot_id"
BOOTID=$RD
read_state "$CTL/state"
ST=$STATE
say "=== return to Android, asked by $WHO; state '$ST'; boot $BOOTID ==="

# What the state decides on. A control folder of another boot (or half made) cannot hold a session that is
# alive, and nothing recorded in it may be used as a target: it counts as an empty state (R-7.6).
DECIDE=$ST
rd1 "$CTL/boot"
if [ -z "$BOOTID" ] || [ "$RD" != "$BOOTID" ]; then
  if [ -n "$ST" ]; then say "the control folder is not of this boot (its boot '${RD:-none}'); nothing in it is used"; fi
  DECIDE=
fi

case $DECIDE in
  returned)
    if [ -e "$CTL/stopped" ] && fw_down; then
      say "the state says returned but the framework is down since the stop; returning again"
    else
      say "there is no open session (state returned); nothing to do"
      exit 0
    fi
    ;;
  '')
    if fw_down && { [ "$WHO" = watcher ] || [ "$WHO" = keys-direct ]; }; then
      failsafe "F-1: the session's state is unreadable and the framework is down; the session is lost"
    fi
    say "there is no open session (no readable state of this boot); nothing to do"
    exit 0
    ;;
esac

# From here on the return judges everything with awk; without one nothing can be checked.
if ! have_awk; then failsafe "F-25: there is no awk to check with (no awk that runs, as a command or in a busybox)"; fi
if ! tools_work; then failsafe "F-25: grep -l -F or ls -l does not work on /proc, so the proofs cannot search the processes"; fi

take_lock
if ! put1 "$CTL/returning.lock/pid" "$$"; then failsafe "F-26: the return's pid cannot be written into its lock"; fi
if ! put1 "$CTL/state" returning; then failsafe "F-26: the state cannot be written in the control folder"; fi
record_cause
take_stop_lock
arm_guard
return_port

step1
proof_1
give_back_store
proof_2
step4
proof_3

outcome inplace "$BOOTID"
finished
say "Android was restored in place (SELinux $(getenforce))"
put1 "$CTL/state" returned
tell_app
exit 0
