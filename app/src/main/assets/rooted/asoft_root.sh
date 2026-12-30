#!/system/bin/sh
# asoft_root.sh: the root script of ASoftware iOS's rooted mode (specification section 4).
# It is run by the launcher, as root, with one verb and its arguments. It parses them, answers in the
# line format of R-4.2 and starts the session script or the return script; it holds no session logic.
# Verbs: setup status put preflight start return logs logfile runtime image-list store-fix remove.
#
# Answer lines on standard output, nothing else:
#   @@STEP text     @@RESULT row     | data row     and exactly one closing line:
#   @@OK what (exit 0)   @@REFUSED why (exit 2)   @@FAILED why (exit 4)   usage errors: exit 3.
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
# app_load (R-14.1) sets APP_L APP PKG APP_UID APP_GID IMG_L IMG DATA_L DATA from bin/app.path, and SET ILIST from bin/guest.set (R-14.13).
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
# $TD/app_uid holds a uid that stands in for the folder's. R-14.13: SET is the system whose set and store those are
# (bin/guest.set, hosted27 when there is none; a guest.set that is not root's or holds another word fails as a bad
# app.path does) and ILIST the stem of that set's image lists in the stage.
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
  # R-14.13: which of the app's systems: bin/guest.set (root's, one word) names its folder; none = iOS 27's (hosted27)
  SET=hosted27
  _al3=$STAGE/bin/guest.set
  if [ -e "$_al3" ] || [ -L "$_al3" ]; then
    _al4=
    if [ -f "$_al3" ] && [ ! -L "$_al3" ] && is_roots "$_al3" && rd1 "$_al3"; then _al4=$RD; fi
    case $_al4 in
      hosted27|hostedmac) SET=$_al4 ;;
      *) APP_L=; APP=; PKG=; return 1 ;;
    esac
  fi
  # the image lists of that set in the stage: image.sha256/image.ids for iOS 27 (as before R-14.13), image-<set>.* else
  if [ "$SET" = hosted27 ]; then ILIST=image; else ILIST=image-$SET; fi
  IMG_L=$APP_L/files/$SET/image
  DATA_L=$APP_L/files/$SET/run/data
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

# guest_name: what the messages call the guest that bin/guest.set names (R-14.13), after app_load: G_NAME is iOS or macOS,
# G_IMG its image set ("iOS image set"); when the stage does not say, neutral words ("the guest system", "image set").
guest_name() {
  case ${SET:-} in
    hosted27) G_NAME=iOS; G_IMG='iOS image set' ;;
    hostedmac) G_NAME=macOS; G_IMG='macOS image set' ;;
    *) G_NAME='the guest system'; G_IMG='image set' ;;
  esac
}

# R-14.1 says where runtime, image and Data store are; app_load (the layer) sets those paths.
VERBS='status|setup|put|preflight|start|return|logs|logfile|runtime|image-list|store-fix|remove'

# ---- answers ---------------------------------------------------------------------------------

result() { printf '@@RESULT %.500s\n' "$1"; }
finish_ok() { printf '@@OK %.500s\n' "$1"; exit 0; }
refuse() { printf '@@REFUSED %.500s\n' "$1"; exit 2; }
fail() { printf '@@FAILED %.500s\n' "$1"; exit 4; }
usage() { printf '@@REFUSED usage: %.480s\n' "$1"; exit 3; }

# ---- small helpers -----------------------------------------------------------------------------

# match <ere> <text>: the whole text (one line) matches the pattern
match() {
  case $2 in *'
'*) return 1 ;; esac
  printf '%s\n' "$2" | grep -Eq "$1"
}

# word <text>: the text with everything outside [A-Za-z0-9._+-] turned into _ ; "unknown" when empty
word() {
  if [ -z "$1" ]; then printf 'unknown'; return 0; fi
  printf '%s' "$1" | tr -c 'A-Za-z0-9._+-' '_'
}

# valid_xnuhost <text>: file name relative to runtime/ (segments as in R-2.6, at most 200 characters)
valid_xnuhost() {
  match '^[A-Za-z0-9_][A-Za-z0-9._+-]*(/[A-Za-z0-9_][A-Za-z0-9._+-]*)*$' "$1" || return 1
  case $1 in *..*) return 1 ;; esac
  [ ${#1} -le 200 ]
}

# own_root <path> <mode>: mode 0700/0600 and (on a phone) owner root
own_root() {
  chmod "$2" "$1" 2>/dev/null || return 1
  if [ $TEST = 0 ]; then chown 0:0 "$1" 2>/dev/null || return 1; fi
  return 0
}

# plain_file <path>: a regular file that is not a link (a FIFO or a link reads as absent: nothing can block or lead
# elsewhere); plain_dir <path>: a real directory that is not a link
plain_file() {
  [ -f "$1" ] && [ ! -L "$1" ]
}
plain_dir() {
  [ -d "$1" ] && [ ! -L "$1" ]
}

# real_dir_roots <path>: a real directory (not a link) that is root's
real_dir_roots() {
  plain_dir "$1" && is_roots "$1"
}

# file_sha <path>: SHA-256 of a regular file that is root's, else "none"
file_sha() {
  if [ -f "$1" ] && is_roots "$1"; then
    _fs=$(sha256sum "$1" 2>/dev/null)
    _fs=${_fs%% *}
    if match '^[0-9a-f]{64}$' "$_fs"; then printf '%s' "$_fs"; return 0; fi
  fi
  printf 'none'
}

# Reads of a log run under timeout 2 and take a bounded number of bytes: a log of session/ is the guest's, and a file
# exchanged for a FIFO between the test and the open must not block a verb (R-2.4). A read that times out is empty.

# tail_hex <file>: the last byte of a file as two hex digits (empty file: nothing)
tail_hex() {
  _th=$(timeout 2 tail -c 1 "$1" 2>/dev/null | od -An -tx1)
  for _t2 in $_th; do printf '%s' "$_t2"; done
}

# byte_hex <file> <n>: the byte at 1-based position n as two hex digits
byte_hex() {
  _bh=$(timeout 2 tail -c +"$2" "$1" 2>/dev/null | head -c 1 | od -An -tx1)
  for _b2 in $_bh; do printf '%s' "$_b2"; done
}

# keep only printable ASCII, tab, LF and bytes above 127; everything else becomes ? (one byte for one byte).
# The set is handed to tr as bytes, with ranges of literal bytes only (R-1.6.22): Android's tr makes no range of
# two octal escapes, and with the set written as '\11\12\40-\176\200-\377' it turned every letter into "?".
CLEAN_KEEP=$(printf '\t\n -~\200-\377')
clean_bytes() {
  tr -c "$CLEAN_KEEP" '?'
}

# reentered_answer <text> : pass on the answer of the second run of this script (R-4.3.2) with the exit code its
# closing line stands for; no closing line means the re-entry itself failed
reentered_answer() {
  _ra=$(printf '%s\n' "$1" | tail -n 1)
  case $_ra in
    '@@OK '*) _rc=0 ;;
    '@@REFUSED usage:'*) _rc=3 ;;
    '@@REFUSED '*) _rc=2 ;;
    '@@FAILED '*) _rc=4 ;;
    *) fail "could not enter init's mount namespace" ;;
  esac
  printf '%s\n' "$1"
  exit $_rc
}

# need_init_ns <verb> <args...>: R-4.3.2. Run in init's mount namespace, entering it once if needed. A namespace
# link that cannot be read (this shell's own included) is a refusal: nothing is entered then.
need_init_ns() {
  _na=$(readlink "$TR/proc/self/ns/mnt" 2>/dev/null)
  _nb=$(readlink "$TR/proc/1/ns/mnt" 2>/dev/null)
  [ -n "$_na" ] && [ -n "$_nb" ] || refuse "this shell is not in init's mount namespace (a namespace link cannot be read)"
  if [ "$_na" = "$_nb" ]; then return 0; fi
  if [ $TEST = 0 ] && [ -z "${ASOFT_NS_REENTERED:-}" ]; then
    [ -n "$BB" ] || refuse "this shell is not in init's mount namespace and there is no busybox to enter it"
    _ro=$(a_run env ASOFT_NS_REENTERED=1 "$BB" nsenter -t 1 -m -- "$SH" "$0" "$@" 2> /dev/null < /dev/null)
    reentered_answer "$_ro"
  fi
  refuse "this shell is not in init's mount namespace"
}

# stage_parent_ok: the stage's parent folder is a real folder and root's (R-2.3, R-3.3): only then nobody else
# can make, rename or exchange the stage
stage_parent_ok() {
  _sq=${STAGE%/*}
  plain_dir "$_sq" && is_roots "$_sq"
}

# stage_file_ok <path>: nothing there, or a regular file with one link (R-4.5); a link (a dangling one too), a
# special file or a file with a second link is not
stage_file_ok() {
  [ -e "$1" ] || [ -L "$1" ] || return 0
  plain_file "$1" || return 1
  [ "$(stat -c %h "$1" 2>/dev/null)" = 1 ]
}

# check_stage_files <name...>: refuse, naming it, when a named file of the stage is not stage_file_ok
check_stage_files() {
  for _cf in "$@"; do
    stage_file_ok "$STAGE/$_cf" || refuse "$_cf is a link, a special file or has more than one link"
  done
}

# session_status: sets S_OPEN (1/0) and S_STATE (the control state, "unknown" when open only by rule b,
# "never" when there is none) by R-2.7. A state written in another boot is ignored.
session_status() {
  S_OPEN=0
  S_STATE=never
  _sb=$(cat "$TR/proc/sys/kernel/random/boot_id" 2>/dev/null)
  _ct=$STAGE/control
  _cs=
  _cv=0
  rd1 "$_ct/boot"
  if [ -n "$_sb" ] && [ "$RD" = "$_sb" ]; then
    _cv=1
    if read_state "$_ct/state"; then
      _cs=$STATE
    elif [ -f "$_ct/state" ]; then
      _cs=unknown
    fi
  fi
  if [ $_cv = 1 ]; then
    case $_cs in
      starting|running|returning) S_OPEN=1; S_STATE=$_cs; return 0 ;;
    esac
  fi
  if [ -f "$_ct/xnuhost.pid" ] && [ -f "$_ct/mntns" ]; then
    rd1 "$_ct/xnuhost.pid"
    _sp=$RD
    rd1 "$_ct/mntns"
    _sn=$RD
    if is_uint "$_sp" && [ -n "$_sn" ] && [ "$(ns_of "$_sp")" = "$_sn" ]; then
      S_OPEN=1
      S_STATE=unknown
      return 0
    fi
  fi
  if [ -n "$_cs" ]; then S_STATE=$_cs; fi
  return 0
}

# session_row: the "session open|none <state>" row of status and logs
session_row() {
  session_status
  if [ $S_OPEN = 1 ]; then result "session open $S_STATE"; else result "session none $S_STATE"; fi
}

# scripts_ok <name...>: every named script of bin/ is a regular file that is root's
scripts_ok() {
  for _so in "$@"; do
    plain_file "$STAGE/bin/$_so" && is_roots "$STAGE/bin/$_so" || return 1
  done
  return 0
}

# run_pre <xnuhost> <abi> <render> <app 0|1>: run the session script's preflight (in this namespace) and print
# its answer cleaned up: only answer lines, exactly one closing line, last. Exit status: 0 ok, 2 refused, 4 else.
run_pre() {
  (
    if [ "$4" = 1 ]; then
      ASOFT_APP=1
      ASOFT_ACK=1
      export ASOFT_APP ASOFT_ACK
    else
      unset ASOFT_APP ASOFT_ACK
    fi
    "$SH" "$STAGE/bin/asoft_session.sh" --preflight "$1" "$2" "$3" 2>&1 < /dev/null
  ) | awk '
    function cut(tag) { return substr($0, 1, length(tag) + 500) }
    { gsub(/\r/, ""); gsub(/[^ -~]/, "?") }
    closing != "" { next }
    /^@@STEP / { print cut("@@STEP "); next }
    /^@@RESULT / { print cut("@@RESULT "); next }
    /^\| / || $0 == "|" { if (rows < 4000) { print substr($0, 1, 4010); rows++ } next }
    /^@@OK / { closing = cut("@@OK "); code = 0; next }
    /^@@REFUSED / { closing = cut("@@REFUSED "); code = 2; next }
    /^@@FAILED / { closing = cut("@@FAILED "); code = 4; next }
    END {
      if (closing == "") { print "@@FAILED no reply came from the preflight"; exit 4 }
      print closing
      exit code
    }'
}

# art_env: R-4.8: " -v NAME=value" for each of Android's runtime variables that is set here with a plain value
# (letters, digits and / . _ : + - only); the session's app_process helpers (boot screen, display helper) need them,
# and without them app_process starts nothing and says nothing (S25 Ultra, 2026-11-24)
art_env() {
  for _ae1 in BOOTCLASSPATH DEX2OATBOOTCLASSPATH SYSTEMSERVERCLASSPATH STANDALONE_SYSTEMSERVER_JARS ANDROID_ROOT \
      ANDROID_DATA ANDROID_STORAGE ANDROID_ASSETS ANDROID_ART_ROOT ANDROID_I18N_ROOT ANDROID_TZDATA_ROOT; do
    eval "_ae2=\${$_ae1:-}"
    case $_ae2 in
      '' | *[!A-Za-z0-9/._:+-]*) ;;
      *) printf ' -v %s=%s' "$_ae1" "$_ae2" ;;
    esac
  done
}

# spawn_detached <name> <logfile> <script> <args...>: R-4.8 / R-4.10: start <stage>/bin/<script> detached in init's
# mount namespace, output appended to the log, through env -i. SD_APP=1 adds ASOFT_APP=1 ASOFT_ACK=1. Android's
# runtime variables with plain values go to the session and to the return alike (their screens are app_process programs).
spawn_detached() {
  _sd1=$1
  _sd2=$2
  _sd3=$3
  shift 3
  set -- "$SH" "$STAGE/bin/$_sd3" "$@"
  if [ -n "$BB" ]; then
    set -- "$BB" nsenter -t 1 -m -- "$BB" setsid "$@"
  else
    if command -v setsid > /dev/null 2>&1; then set -- setsid "$@"; fi
    if command -v nsenter > /dev/null 2>&1; then set -- nsenter -t 1 -m -- "$@"; fi
  fi
  _sd4="-I -v PATH=/system/bin:/system/xbin"
  if [ "${SD_APP:-0}" = 1 ]; then _sd4="$_sd4 -v ASOFT_APP=1 -v ASOFT_ACK=1"; fi
  if [ $TEST = 1 ]; then _sd4="$_sd4 -v ASOFT_TEST_ROOT=$ASOFT_TEST_ROOT"; fi
  _sd4="$_sd4$(art_env)"
  set -f
  a_spawn "$_sd1" $_sd4 -o "$_sd2" -- "$@"
  _sd5=$?
  set +f
  return $_sd5
}

# rotate_log <file>: R-4.9: a log over 524288 bytes is replaced by its last whole lines within 131072 bytes
rotate_log() {
  plain_file "$1" || return 0
  _rs=$(stat -c %s "$1" 2>/dev/null)
  num_gt "${_rs:-0}" 524288 || return 0
  rm -f "$1.new"
  ( set -C; tail -c 131073 "$1" | tail -n +2 > "$1.new" ) 2> /dev/null && mv "$1.new" "$1"
  rm -f "$1.new"
  return 0
}

# ---- status ------------------------------------------------------------------------------------

# tool_path <path>: the tool's path as the phone sees it (no test prefix), or none
tool_path() {
  if [ -z "$1" ]; then printf 'none'; else printf '%s' "${1#$TR}"; fi
}

# json_rows <file> <name> <is_roots|is_apps>: R-4.4 item 6 for the file; the last argument names the owner test
# (the runtime's file must be root's, the image set's manifest the app's)
json_rows() {
  _jf=$1
  if [ ! -e "$_jf" ] && [ ! -L "$_jf" ]; then result "json $2 none"; return 0; fi
  if ! plain_file "$_jf" || ! $3 "$_jf"; then result "json $2 untrusted"; return 0; fi
  _js=$(stat -c %s "$_jf" 2>/dev/null)
  if num_gt "${_js:-0}" 65536; then result "json $2 toolarge $_js"; return 0; fi
  result "json $2 ${_js:-0}"
  tr '\n\r\t' '   ' < "$_jf" | tr -c ' -~' '?' | awk -v n="$2" '
    { s = $0; while (length(s) > 0) { print "| " n " " substr(s, 1, 1000); s = substr(s, 1001) } }'
}

verb_status() {
  [ $# -eq 0 ] || usage "status"
  if ! plain_dir "$STAGE"; then
    result "stage none"
    finish_ok status
  fi
  result "stage present"
  for _n in asoft_session.sh asoft_return.sh boot.path app.path port.conf guest.set; do
    result "script $_n $(file_sha "$STAGE/bin/$_n")"
  done
  result "tools busybox $(tool_path "$BUSYBOX") resetprop $(tool_path "$RESETPROP")"
  result "device $(word "$(getprop ro.product.model)") $(word "$(getprop ro.product.device)") $(word "$(getprop ro.soc.model)")"
  app_load || true
  # R-14.13: the system whose set the rows below are about
  if [ -n "$APP" ]; then result "set $SET"; else result "set none"; fi
  _sl=$STAGE/${ILIST:-image}
  if plain_file "$STAGE/runtime/runtime.json"; then result "runtime present"; else result "runtime none"; fi
  result "runtime-list $(file_sha "$STAGE/runtime.sha256")"
  if [ -n "$APP" ] && plain_file "$IMG/manifest.json"; then result "image present"; else result "image none"; fi
  if plain_file "$_sl.sha256" && is_roots "$_sl.sha256" && plain_file "$_sl.ids" && is_roots "$_sl.ids"; then
    result "image-lists present"
  else
    result "image-lists none"
  fi
  json_rows "$STAGE/runtime/runtime.json" runtime.json is_roots
  json_rows "${IMG:-$STAGE/no-image}/manifest.json" manifest.json is_apps
  session_row
  if [ $S_OPEN = 0 ] && plain_file "$STAGE/control/store.owner" && [ ! -e "$STAGE/control/store.given" ]; then
    result "store owed"
  elif plain_file "$STAGE/control/store.owner" && [ -e "$STAGE/control/store.given" ]; then
    result "store given"
  else
    result "store none"
  fi
  _oc=
  if [ -f "$STAGE/return.outcome" ] && is_roots "$STAGE/return.outcome"; then
    rd1 "$STAGE/return.outcome"
    case $RD in
      'inplace '*|'failsafe '*|'reboot '*) _oc=$(printf '%s' "$RD" | clean_bytes | cut -c 1-200) ;;
    esac
  fi
  if [ -n "$_oc" ]; then result "outcome $_oc"; else result "outcome none"; fi
  _cc=
  if [ -f "$STAGE/return.cause" ] && is_roots "$STAGE/return.cause"; then
    rd1 "$STAGE/return.cause"
    case $RD in
      'keys '*|'guest '*|'asked '*|'app '*|'engine '*|'noready '*|'nostart '*|'failed '*|'manual '*)
        _cc=$(printf '%s' "$RD" | clean_bytes | cut -c 1-200) ;;
    esac
  fi
  if [ -n "$_cc" ]; then result "cause $_cc"; else result "cause none"; fi
  # the session's numbers for the works report (written by the return next to return.cause): three epoch seconds
  _rn=
  if [ -f "$STAGE/return.run" ] && is_roots "$STAGE/return.run"; then
    rd1 "$STAGE/return.run"
    case $RD in
      *[!0-9' ']*|''|*'  '*|' '*|*' ') ;;
      *' '*' '*)
        # exactly three words: what follows the first space has one space
        _rr=${RD#* }
        case $_rr in *' '*' '*) ;; *) _rn=$(printf '%s' "$RD" | cut -c 1-80) ;; esac ;;
    esac
  fi
  if [ -n "$_rn" ]; then result "run $_rn"; else result "run none"; fi
  finish_ok status
}

# ---- setup -------------------------------------------------------------------------------------

verb_setup() {
  [ $# -eq 0 ] || usage "setup"
  for _d in logs view; do
    if [ ! -e "$STAGE/$_d" ] && [ ! -L "$STAGE/$_d" ]; then
      mkdir "$STAGE/$_d" 2>/dev/null && own_root "$STAGE/$_d" 0700 || fail "could not make $_d/"
    fi
  done
  for _d in bin logs view; do
    if [ -L "$STAGE/$_d" ]; then refuse "$_d is a link, not a folder"; fi
    if [ ! -d "$STAGE/$_d" ]; then refuse "$_d is missing or is not a folder"; fi
    is_roots "$STAGE/$_d" || refuse "$_d is not root's (owner or permissions)"
  done
  for _d in control session; do
    if [ -L "$STAGE/$_d" ]; then refuse "$_d is a link"; fi
  done
  check_stage_files start.log return.log return.outcome return.cause return.run start.log.new return.log.new return.outcome.new
  result "stage present"
  finish_ok setup
}

# ---- put ---------------------------------------------------------------------------------------

# put_refuse <new> <why>: remove the partial file and refuse
put_refuse() {
  rm -f "$1"
  refuse "$2"
}

verb_put() {
  [ $# -eq 3 ] || usage "put <name> <bytes> <sha256>"
  _pn=$1
  _pb=$2
  _ps=$3
  case $_pn in
    asoft_session.sh|asoft_return.sh) _pm=1048576 ;;
    boot.path) _pm=512 ;;
    app.path) _pm=64 ;;
    port.conf) _pm=8192 ;;
    guest.set) _pm=16 ;;
    *) usage "put <name> <bytes> <sha256>" ;;
  esac
  match '^[1-9][0-9]{0,6}$' "$_pb" && num_ge "$_pm" "$_pb" || usage "put <name> <bytes> <sha256>"
  match '^[0-9a-f]{64}$' "$_ps" || usage "put <name> <bytes> <sha256>"
  session_status
  if [ $S_OPEN = 1 ]; then refuse "a session is open; the scripts are never replaced under a running session"; fi
  real_dir_roots "$STAGE/bin" || refuse "bin/ is not root's; set the mode up again"
  _pw=$STAGE/bin/$_pn.new
  rm -f "$_pw"
  ( set -C; head -c "$_pb" > "$_pw" ) 2> /dev/null || put_refuse "$_pw" "could not make $_pn.new"
  _pz=$(stat -c %s "$_pw" 2>/dev/null)
  [ "$_pz" = "$_pb" ] || put_refuse "$_pw" "the file came in damaged or short (short input)"
  _ph=$(sha256sum "$_pw" 2>/dev/null)
  [ "${_ph%% *}" = "$_ps" ] || put_refuse "$_pw" "the file came in damaged or short (checksum differs)"
  if [ "$_pn" = boot.path ] || [ "$_pn" = app.path ]; then
    _pl=$(tr -cd '\n' < "$_pw" | awk 'END { print NR }')
    [ "$_pl" -le 1 ] || put_refuse "$_pw" "$_pn must be one line"
    if [ "$_pl" = 1 ] && [ "$(tail_hex "$_pw")" != 0a ]; then put_refuse "$_pw" "$_pn must be one line"; fi
    _pp=$(cat "$_pw")
    match '^[A-Za-z0-9._/=~+-]+$' "$_pp" && [ ${#_pp} -le 300 ] || put_refuse "$_pw" "$_pn is not a plain path"
    case $_pp in *..*) put_refuse "$_pw" "$_pn must not contain .." ;; esac
    if [ "$_pn" = boot.path ]; then
      match '^/data/app/[^/]+/com\.asoft\.ios[^/]*/base\.apk$' "$_pp" || put_refuse "$_pw" "boot.path is not this app's apk"
    else
      match '^/data/data/com\.asoft\.ios(\.dev)?$' "$_pp" || put_refuse "$_pw" "app.path is not this app's data folder"
    fi
    _pmode=0600
  elif [ "$_pn" = port.conf ]; then
    # the whole file is checked before it can reach the stage (R-15.2): a bad file is never half used
    port_load "$_pw" || put_refuse "$_pw" "port.conf is refused: $PORT_ERR"
    _pmode=0600
  elif [ "$_pn" = guest.set ]; then
    # R-14.13: one word and its line feed, a system the scripts know
    case "$(cat "$_pw")" in
      hosted27|hostedmac) ;;
      *) put_refuse "$_pw" "guest.set must be hosted27 or hostedmac and a line feed" ;;
    esac
    [ "$(tail_hex "$_pw")" = 0a ] && [ "$(tr -cd '\n' < "$_pw" | awk 'END { print NR }')" = 1 ] || put_refuse "$_pw" "guest.set must be one line"
    # a Data store a session left with root's owner is given back to the system it belongs to first (R-14.8)
    _pg=hosted27
    if [ -f "$STAGE/bin/guest.set" ] && [ ! -L "$STAGE/bin/guest.set" ]; then _pg=$(cat "$STAGE/bin/guest.set" 2>/dev/null); fi
    if [ "$(cat "$_pw")" != "$_pg" ] && plain_file "$STAGE/control/store.owner" && [ ! -e "$STAGE/control/store.given" ]; then
      put_refuse "$_pw" "the Data store of the last session ($_pg) is still root's: give it back first (store-fix)"
    fi
    _pmode=0600
  else
    [ "$(head -n 1 "$_pw")" = '#!/system/bin/sh' ] || put_refuse "$_pw" "the script does not start with #!/system/bin/sh"
    if grep -q "$(printf '\r')" "$_pw"; then put_refuse "$_pw" "the script contains a CR byte"; fi
    [ "$(tail_hex "$_pw")" = 0a ] || put_refuse "$_pw" "the script does not end with a line feed"
    _pmode=0700
  fi
  if ! own_root "$_pw" "$_pmode" || ! mv "$_pw" "$STAGE/bin/$_pn" 2>/dev/null; then
    rm -f "$_pw"
    fail "moving $_pn into its place failed"
  fi
  result "put $_pn $_pb $_ps"
  finish_ok put
}

# ---- preflight and start -----------------------------------------------------------------------

# valid_render <word>: the start's word (R-4.7): full or fast (the render size), then ,nofastmem (the system's Fast memory
# off), ,hz60 (iOS told the panel runs
# at 60 Hz), ,fps (the engine's frame counter), ,cell (iOS gets the modem), ,swap (the guest's RAM is not kept out of the
# phone's swap), ,cover (a folding phone's cover screen shows the guest) and macOS's input words when wanted, in that order. The parts
# are taken off from the end, so each is there once at most and only in its place.
valid_render() {
  _vr=$1
  # macOS's input words come last: ,tp0-N or ,tp1-N (N 10..1000), then ,kbd-a, ,kbd-b or ,kbd-c
  case $_vr in *,kbd-[abc]) _vr=${_vr%,kbd-?} ;; esac
  case $_vr in
    *,tp[01]-*)
      _vr_n=${_vr##*,tp?-}
      case $_vr_n in [1-9][0-9]|[1-9][0-9][0-9]|1000) _vr=${_vr%,tp?-"$_vr_n"} ;; esac
      ;;
  esac
  case $_vr in *,cover) _vr=${_vr%,cover} ;; esac
  case $_vr in *,swap) _vr=${_vr%,swap} ;; esac
  case $_vr in *,cell) _vr=${_vr%,cell} ;; esac
  case $_vr in *,fps) _vr=${_vr%,fps} ;; esac
  case $_vr in *,hz60) _vr=${_vr%,hz60} ;; esac
  case $_vr in *,nofastmem) _vr=${_vr%,nofastmem} ;; esac
  case $_vr in
    full|fast) return 0 ;;
  esac
  return 1
}

check_engine_args() {
  valid_xnuhost "$1" && match '^[0-9]{1,4}$' "$2" && valid_render "$3"
}

verb_preflight() {
  _u="preflight <xnuhost> <abi> <render>"
  [ $# -eq 3 ] || usage "$_u"
  check_engine_args "$1" "$2" "$3" || usage "$_u"
  need_init_ns preflight "$@"
  scripts_ok asoft_session.sh || refuse "the session script is missing or not root's; put the scripts again"
  run_pre "$1" "$2" "$3" 0
  exit $?
}

verb_start() {
  _u="start <versionCode> <ack> <xnuhost> <abi> <render> <returnMax>"
  [ $# -eq 6 ] || usage "$_u"
  match '^[0-9]{1,10}$' "$1" || usage "$_u"
  { [ "$2" = 0 ] || [ "$2" = 1 ]; } || usage "$_u"
  check_engine_args "$3" "$4" "$5" || usage "$_u"
  match '^[1-9][0-9]{1,2}$' "$6" && [ "$6" -ge 30 ] && [ "$6" -le 600 ] || usage "$_u"
  need_init_ns start "$@"
  [ "$2" = 1 ] || refuse "the experimental step was not confirmed"
  scripts_ok asoft_session.sh asoft_return.sh || refuse "the session script or the return script is missing or not root's; put the scripts again"
  _pf=$(run_pre "$3" "$4" "$5" 1)
  _pl=$(printf '%s\n' "$_pf" | tail -n 1)
  case $_pl in
    '@@OK preflight'*) ;;
    '@@REFUSED '*) printf '%s\n' "$_pf"; exit 2 ;;
    *) printf '%s\n' "$_pf"; exit 4 ;;
  esac
  check_stage_files start.log return.log start.log.new return.log.new
  rotate_log "$STAGE/start.log"
  rotate_log "$STAGE/return.log"
  # no session is open (the preflight said so): an old state must not pass for the new session's first sign of life
  rm -f "$STAGE/control/state"
  _ep=$(now)
  printf '=== start %s epoch %s versionCode %s render %s returnMax %s ===\n' "$(ts)" "$_ep" "$1" "$5" "$6" >> "$STAGE/start.log" \
    || fail "could not write start.log"
  SD_APP=1
  spawn_detached session "$STAGE/start.log" asoft_session.sh --session "$3" "$4" "$5" "$6" \
    || fail "could not start the session"
  _n=0
  while [ ! -f "$STAGE/control/state" ] && [ $_n -lt 25 ]; do
    nap 0.2
    _n=$((_n + 1))
  done
  [ -f "$STAGE/control/state" ] || fail "the session did not begin (see start.log)"
  result "started"
  finish_ok start
}

# ---- return ------------------------------------------------------------------------------------

verb_return() {
  [ $# -eq 0 ] || usage "return"
  session_status
  [ $S_OPEN = 1 ] || finish_ok "return nothing"
  scripts_ok asoft_return.sh || { app_load || true; guest_name; refuse "the return script is missing or not root's; restart the phone to leave $G_NAME"; }
  need_init_ns return
  SD_APP=0
  _rl=$STAGE/return.log
  stage_file_ok "$_rl" || _rl=/dev/null
  spawn_detached return "$_rl" asoft_return.sh app || fail "could not start the return"
  result "return started"
  finish_ok "return started"
}

# ---- logs --------------------------------------------------------------------------------------

# log_path <id>: the file of a log id (empty for a bad id)
log_path() {
  case $1 in
    session) printf '%s' "$STAGE/session/xnuhost.log" ;;
    start) printf '%s' "$STAGE/start.log" ;;
    return) printf '%s' "$STAGE/return.log" ;;
    display) printf '%s' "$STAGE/control/display.log" ;;
    feeder) printf '%s' "$STAGE/control/feeder.log" ;;
    xnuhost-*)
      _lp=${1#xnuhost-}
      if match '^[0-9]{1,18}$' "$_lp"; then printf '%s' "$STAGE/logs/$1.log"; fi
      ;;
  esac
}

# log_ok <path>: a regular file with one link whose folder is not a link
log_ok() {
  [ -n "$1" ] || return 1
  [ ! -L "${1%/*}" ] && plain_file "$1" || return 1
  _lk=$(stat -c %h "$1" 2>/dev/null)
  [ "$_lk" = 1 ]
}

# log_block <id> <path>: the log's rows for the logs verb
log_block() {
  _lz=$(stat -c %s "$2" 2>/dev/null)
  _lm=$(stat -c %Y "$2" 2>/dev/null)
  result "log $1 ${_lz:-0} ${_lm:-0}"
  _lg=0
  if num_gt "${_lz:-0}" 16384; then _lg=1; fi
  # a big log gives its last 16384 bytes (and the byte before them, so that a first line which the window
  # starts inside is known to be partial and is dropped); when no line is left, the one line is the row
  { if [ $_lg = 1 ]; then timeout 2 tail -c 16385 "$2"; else timeout 2 head -c 16384 "$2"; fi; } 2>/dev/null | clean_bytes | cut -b 1-400 | awk -v id="$1" -v big="$_lg" '
    { L[NR] = $0 }
    END {
      from = (big == 1 && NR >= 2) ? 2 : 1
      if (NR - from + 1 > 60) from = NR - 59
      for (i = from; i <= NR; i++) print "| " id " " L[i]
    }'
}

verb_logs() {
  [ $# -eq 0 ] || usage "logs"
  session_row
  for _id in session start return display feeder; do
    _lf=$(log_path "$_id")
    if log_ok "$_lf"; then log_block "$_id" "$_lf"; fi
  done
  if plain_dir "$STAGE/logs"; then
    for _f in $(ls "$STAGE/logs" 2>/dev/null); do
      case $_f in
        xnuhost-*.log)
          _lx=${_f#xnuhost-}
          _lx=${_lx%.log}
          if match '^[0-9]{1,18}$' "$_lx"; then printf '%s\n' "$_lx"; fi
          ;;
      esac
    done | awk '{ print length($0), $0 }' | sort -k1,1nr -k2,2r | while read -r _ln _lx; do
      _lf=$STAGE/logs/xnuhost-$_lx.log
      if log_ok "$_lf"; then log_block "xnuhost-$_lx" "$_lf"; fi
    done
  fi
  finish_ok logs
}

# lf_before <file> <end>: byte offset just after the last LF before offset end (0 when there is none).
# Only called when the byte before end is not a LF.
lf_before() {
  _lb1=4096
  while :; do
    _lb2=$(calc "$2" - "$_lb1")
    if num_lt "$_lb2" 0; then _lb2=0; fi
    _lb3=$(calc "$2" - "$_lb2")
    _lb4=$(timeout 2 tail -c +"$(calc "$_lb2" + 1)" "$1" 2>/dev/null | head -c "$_lb3" | clean_bytes \
      | awk -v base="$_lb2" 'BEGIN { p = base } { sl = p; p += length($0) + 1 } END { if (NR <= 1) print -1; else printf "%.0f", sl }')
    if [ "$_lb4" != -1 ]; then printf '%s' "$_lb4"; return 0; fi
    if [ "$_lb2" = 0 ]; then printf 0; return 0; fi
    _lb1=$(calc "$_lb1" x 4)
  done
}

verb_logfile() {
  _u="logfile <id> <end> <bytes>"
  [ $# -eq 3 ] || usage "$_u"
  match '^(session|start|return|display|feeder|xnuhost-[0-9]{1,18})$' "$1" || usage "$_u"
  match '^[0-9]{1,18}$' "$2" || usage "$_u"
  match '^[1-9][0-9]{0,6}$' "$3" && num_ge 1048576 "$3" || usage "$_u"
  _fp=$(log_path "$1")
  log_ok "$_fp" || refuse "no such log"
  _size=$(stat -c %s "$_fp" 2>/dev/null)
  _size=${_size:-0}
  _end=$(awk -v e="$2" -v s="$_size" 'BEGIN { if (e + 0 == 0 || e + 0 > s + 0) e = s; printf "%.0f", e }')
  _adj=$_end
  if num_lt "$_end" "$_size" && [ "$(byte_hex "$_fp" "$_end")" != 0a ]; then
    _adj=$(lf_before "$_fp" "$_end")
  fi
  _lo=$(calc "$_adj" - "$3")
  if num_lt "$_lo" 0; then _lo=0; fi
  _rs=0
  if num_gt "$_lo" 0; then _rs=$(calc "$_lo" - 1); fi
  _un=0
  if [ "$_adj" = "$_size" ] && num_gt "$_size" 0 && [ "$(tail_hex "$_fp")" != 0a ]; then _un=1; fi
  timeout 2 tail -c +"$(calc "$_rs" + 1)" "$_fp" 2>/dev/null | head -c "$(calc "$_adj" - "$_rs")" | clean_bytes | awk \
    -v id="$1" -v size="$_size" -v rs="$_rs" -v lo="$_lo" -v un="$_un" '
    { n++; len[n] = length($0); txt[n] = substr($0, 1, 2001) }
    END {
      p = rs
      for (i = 1; i <= n; i++) { off[i] = p; p += len[i] + ((i == n && un) ? 0 : 1) }
      first = (lo + 0 > 0) ? 2 : 1
      if (n - first + 1 > 4000) first = n - 3999
      if (n == 0) { printf "@@RESULT chunk %s %s %.0f %.0f\n", id, size, lo, lo; exit }
      if (n < first) {
        # one line longer than the window: the window itself, minus the byte read before it, is the row
        printf "@@RESULT chunk %s %s %.0f %.0f\n", id, size, lo, p
        print "| " substr(txt[1], 2, 2000)
        exit
      }
      printf "@@RESULT chunk %s %s %.0f %.0f\n", id, size, off[first], p
      for (i = first; i <= n; i++) print "| " substr(txt[i], 1, 2000)
    }'
  finish_ok logfile
}

# ---- runtime, image-list, store-fix (section 14) --------------------------------------------------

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

# unlisted_in <dir> <good lines>: up to three non-directory entries of the folder (a link counts) that the list does not name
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

# foreign_below <dir>: the first folder at or below dir that is not the app's
foreign_below() {
  find "$1" -type d 2>/dev/null | while read -r _fb; do
    if ! is_apps "$_fb"; then printf '%s\n' "$_fb"; break; fi
  done
}

# listed_files <dir> <good lines>: the first problem of the listed files as "P <text>", else "K <bytes>" (their sizes
# added up with awk); every one must be a regular file, not a link, and the app's
listed_files() {
  printf '%s\n' "$2" | {
    _lfb=0
    while read -r _lfg _lfh _lfn; do
      [ "$_lfg" = G ] || continue
      _lff=$1/$_lfn
      if [ -L "$_lff" ] || [ ! -f "$_lff" ]; then printf 'P %s is missing, is a link or is not a regular file\n' "$_lfn"; exit 0; fi
      if ! is_apps "$_lff"; then printf "P %s is not the app's\n" "$_lfn"; exit 0; fi
      _lfz=$(stat -c %s "$_lff" 2>/dev/null)
      _lfb=$(calc "$_lfb" + "${_lfz:-0}")
    done
    printf 'K %s\n' "$_lfb"
  }
}

# no_session <what>: refuse when a session is open (R-2.7)
no_session() {
  session_status
  if [ $S_OPEN = 1 ]; then refuse "a session is open; $1"; fi
}

verb_runtime() {
  [ $# -eq 1 ] && [ "$1" = none ] || usage "runtime none"
  no_session "the runtime is never replaced under a running session"
  app_load || refuse "bin/app.path is missing or not root's; put it again"
  _rsrc=$APP/files/rooted/runtime
  _rlst=$APP/files/rooted/runtime.sha256
  apps_chain "$_rsrc" || refuse "no runtime folder of the app's at files/rooted/runtime (absent, or another owner)"
  { plain_file "$_rlst" && is_apps "$_rlst"; } || refuse "no runtime list of the app's at files/rooted/runtime.sha256 (absent, or another owner)"
  [ -s "$_rlst" ] || refuse "the app's runtime list is empty"
  _rgood=$(list_parse "$_rlst")
  _rx=$(printf '%s\n' "$_rgood" | sed -n 's/^B //p')
  [ -z "$_rx" ] || refuse "the app's runtime list has bad lines: $_rx"
  list_has_name "$_rgood" runtime.json || refuse "the app's runtime list does not name runtime.json"
  _rx=$(printf '%s\n' "$_rgood" | awk '$1 == "G" && ($3 == "xnuhost.conf" || $3 ~ /\/xnuhost\.conf$/) { print $3; exit }')
  [ -z "$_rx" ] || refuse "the app's runtime list names $_rx; this mode takes its identity from the image set"
  _rn=$(printf '%s\n' "$_rgood" | grep -c '^G ')
  [ "$_rn" -le 256 ] || refuse "the app's runtime list names $_rn files, more than 256"
  _rx=$(unlisted_in "$_rsrc" "$_rgood")
  [ -z "$_rx" ] || refuse "files in the app's runtime folder that are not on its list: $_rx"
  _rv=$(listed_files "$_rsrc" "$_rgood")
  case $_rv in
    K*) ;;
    P*) refuse "the app's runtime: ${_rv#P }" ;;
    *) refuse "the app's runtime: the check gave no answer" ;;
  esac
  _rbytes=${_rv#K }
  num_ge 268435456 "$_rbytes" || refuse "the app's runtime holds $_rbytes bytes, more than 268435456"
  _rx=$(foreign_below "$_rsrc")
  [ -z "$_rx" ] || refuse "the app's runtime has a folder that is not the app's: ${_rx#$_rsrc/}"
  # nothing was changed so far
  _rnew=$STAGE/runtime.new
  _rnewl=$STAGE/runtime.sha256.new
  rm -rf "$_rnew" "$_rnewl"
  mkdir "$_rnew" 2>/dev/null && own_root "$_rnew" 0700 || fail "could not make runtime.new"
  ( set -C; printf '%s\n' "$_rgood" | awk '$1 == "G" { print $2 "  " $3 }' > "$_rnewl" ) 2>/dev/null || { rm -rf "$_rnew"; fail "could not make runtime.sha256.new"; }
  own_root "$_rnewl" 0600 || { rm -rf "$_rnew" "$_rnewl"; fail "could not set runtime.sha256.new up"; }
  while read -r _rh _rname; do
    _rd=${_rname%/*}
    if [ "$_rd" != "$_rname" ]; then mkdir -p "$_rnew/$_rd" 2>/dev/null || { rm -rf "$_rnew" "$_rnewl"; fail "could not make a folder for $_rname"; }; fi
    cp "$_rsrc/$_rname" "$_rnew/$_rname" 2>/dev/null || { rm -rf "$_rnew" "$_rnewl"; fail "could not copy $_rname"; }
    _rm=0600
    case $(stat -c %A "$_rsrc/$_rname" 2>/dev/null) in ???x*) _rm=0700 ;; esac
    own_root "$_rnew/$_rname" "$_rm" || { rm -rf "$_rnew" "$_rnewl"; fail "could not set the owner of $_rname"; }
    _rc=$(a_sha256 "$_rnew/$_rname")
    if [ "${_rc%% *}" != "$_rh" ]; then
      rm -rf "$_rnew" "$_rnewl"
      fail "the copy of $_rname differs from its checksum; the staged runtime is as it was"
    fi
  done < "$_rnewl"
  rm -rf "$STAGE/runtime.old"
  if [ -e "$STAGE/runtime" ] || [ -L "$STAGE/runtime" ]; then
    mv "$STAGE/runtime" "$STAGE/runtime.old" 2>/dev/null || { rm -rf "$_rnew" "$_rnewl"; fail "could not move the old runtime away"; }
  fi
  mv "$_rnew" "$STAGE/runtime" 2>/dev/null || fail "could not put the new runtime in place"
  mv "$_rnewl" "$STAGE/runtime.sha256" 2>/dev/null || fail "could not put the new runtime list in place"
  rm -rf "$STAGE/runtime.old"
  result "runtime $_rn $_rbytes $(file_sha "$STAGE/runtime.sha256")"
  finish_ok runtime
}

verb_image_list() {
  [ $# -eq 0 ] || usage "image-list"
  no_session "the image lists are never made under a running session"
  app_load || refuse "bin/app.path is missing or not root's; put it again"
  apps_chain "$IMG" || refuse "no image folder of the app's at files/$SET/image (absent, or another owner)"
  _ix=$(foreign_below "$IMG")
  [ -z "$_ix" ] || refuse "a folder of the image set is not the app's: ${_ix#$IMG/}"
  _ix=$(find "$IMG" ! -type d ! -type f 2>/dev/null | head -n 1)
  [ -z "$_ix" ] || refuse "not a plain file or folder in the image set: ${_ix#$IMG/}"
  _inames=$(find "$IMG" -type f 2>/dev/null | awk -v pre="$IMG/" '{ print substr($0, length(pre) + 1) }' | LC_ALL=C sort)
  _ix=$(printf '%s\n' "$_inames" | awk '
    function segok(s) { return s ~ /^[A-Za-z0-9_][A-Za-z0-9._+-]*$/ }
    NF == 0 { next }
    {
      ok = (length($0) <= 200 && index($0, "..") == 0)
      m = split($0, S, "/")
      for (i = 1; i <= m; i++) if (!segok(S[i])) ok = 0
      if (!ok) { print $0; exit }
    }')
  [ -z "$_ix" ] || refuse "a name in the image set breaks the name rule: $_ix"
  printf '%s\n' "$_inames" | grep -qx 'manifest.json' || refuse "the image set has no manifest.json"
  _iw=$STAGE/$ILIST.sha256.new
  _ii=$STAGE/$ILIST.ids.new
  rm -f "$_iw" "$_ii"
  ( set -C; true > "$_iw"; true > "$_ii" ) 2>/dev/null || { rm -f "$_iw" "$_ii"; fail "could not make the new image lists"; }
  own_root "$_iw" 0600 && own_root "$_ii" 0600 || { rm -f "$_iw" "$_ii"; fail "could not set the new image lists up"; }
  _icount=0
  _ibytes=0
  set -f
  for _in in $_inames; do
    printf '@@STEP %.480s\n' "$_in"
    _if=$IMG/$_in
    _i1=$(stat -c '%d:%i:%s:%Y' "$_if" 2>/dev/null) || _i1=
    _ih=$(a_sha256 "$_if")
    _ih=${_ih%% *}
    _i2=$(stat -c '%d:%i:%s:%Y' "$_if" 2>/dev/null) || _i2=
    if [ -z "$_i1" ] || [ "$_i1" != "$_i2" ]; then
      rm -f "$_iw" "$_ii"
      fail "$_in changed while it was being read; the old image lists are kept"
    fi
    if ! match '^[0-9a-f]{64}$' "$_ih"; then
      rm -f "$_iw" "$_ii"
      fail "$_in could not be read; the old image lists are kept"
    fi
    printf '%s  %s\n' "$_ih" "$_in" >> "$_iw"
    printf '%s %s\n' "$_i1" "$_in" >> "$_ii"
    _isz=$(printf '%s' "$_i1" | cut -d: -f3)
    _ibytes=$(calc "$_ibytes" + "${_isz:-0}")
    _icount=$((_icount + 1))
  done
  set +f
  mv "$_iw" "$STAGE/$ILIST.sha256" 2>/dev/null && mv "$_ii" "$STAGE/$ILIST.ids" 2>/dev/null || { rm -f "$_iw" "$_ii"; fail "could not put the new image lists in place"; }
  result "image-list $_icount $_ibytes"
  finish_ok image-list
}

# split_owner "<uid> <gid> <context>": _gu, _gg and _gc of it; fails when a part is missing or holds other characters
split_owner() {
  _gu=${1%% *}
  _gr=${1#* }
  _gg=${_gr%% *}
  _gc=${_gr#* }
  is_uint "$_gu" && is_uint "$_gg" && [ "$_gc" != "$_gr" ] && match '^[A-Za-z0-9_:,.]+$' "$_gc"
}

# give_store: R-14.8, the root script's copy (the return has its own). Reads control/store.owner and gives the Data store
# back to the app. Returns 0 when given, 1 when it could not. A record a crash of the phone left empty, or one of an app
# that was installed again since (another uid), is not used: the owner is then the app's own folder's (#1007).
give_store() {
  RD=
  rd1 "$STAGE/control/store.owner" || RD=
  if ! split_owner "$RD" || { is_uint "$APP_UID" && [ "$_gu" != "$APP_UID" ]; }; then
    _go=$(stat -c '%u %g %C' "$APP/files/$SET" 2>/dev/null) || _go=
    split_owner "$_go" || return 1
    [ "$_gu" != 0 ] || return 1
    printf '@@STEP %s\n' "the record of the Data store's owner is no use; the owner of the app's folder is taken (uid $_gu)"
  fi
  plain_dir "$DATA" || return 1
  a_run chown -R -h "$_gu:$_gg" "$DATA_L" || return 1
  a_run chcon -R -h "$_gc" "$DATA_L" || return 1
  { true > "$STAGE/control/store.given"; } 2>/dev/null || return 1
  return 0
}

verb_store_fix() {
  [ $# -eq 0 ] || usage "store-fix"
  session_status
  if [ $S_OPEN = 1 ] || ! plain_file "$STAGE/control/store.owner" || [ -e "$STAGE/control/store.given" ] || ! plain_dir "$STAGE/control"; then
    result "store none"
    finish_ok store-fix
  fi
  app_load || refuse "bin/app.path is missing or not root's; put it again"
  plain_dir "$DATA" || refuse "no Data store folder at files/$SET/run/data, or it is a link or a file"
  give_store || fail "the Data store could not be given back to the app"
  _gn=$(find "$DATA" 2>/dev/null | awk 'END { print NR }')
  printf '@@STEP %s\n' "the Data store was given back to the app ($_gn entries)"
  result "store given"
  finish_ok store-fix
}

# stage_mounted: prints "pid <n>" for the first process table that shows the stage as a mount point or as the root of a
# mount (a bind of the view, the runtime or the session left behind); nothing when none does
stage_mounted() {
  grep -l -F -e /adb/asoft-ios "$TR"/proc/[0-9]*/mountinfo 2>/dev/null | while read -r _smf; do
    if awk -v st="$STAGE_L" '
      function under(p, d) { return p == d || index(p, d "/") == 1 }
      under($5, st) || under($4, "/adb/asoft-ios") { f = 1 }
      END { exit !f }' "$_smf" 2>/dev/null; then
      _smp=${_smf%/mountinfo}
      printf 'pid %s\n' "${_smp##*/}"
      break
    fi
  done
}

# live_helper: prints "<pid> <file>" for the first pid listed in the control and session files that is alive. A list
# written in an earlier boot is stale and not looked at (its pids belong to other processes now); one with no boot
# record counts. The return leaves the pid files where they are, so within the same boot Android hands such a pid to
# an unrelated process sooner or later: a pid counts only while its command line is one of the session's.
session_proc() {
  for _sp in asoft_session.sh asoft_return.sh RootedBootScreen oneios-display OneiOSDisplay xnuhost; do
    if proc_has "$1" "$_sp"; then return 0; fi
  done
  return 1
}

live_helper() {
  _lb=$(cat "$TR/proc/sys/kernel/random/boot_id" 2>/dev/null)
  rd1 "$STAGE/control/boot" || RD=
  if [ -n "$RD" ] && [ -n "$_lb" ] && [ "$RD" != "$_lb" ]; then return 0; fi
  for _lf in "$STAGE"/control/*.pid "$STAGE/control/keys/pids" "$STAGE/session/xnuhost.pid"; do
    [ -f "$_lf" ] && [ ! -L "$_lf" ] || continue
    while read -r _lp _lr; do
      is_uint "$_lp" || continue
      if pid_alive "$_lp" && session_proc "$_lp"; then
        printf '%s %s\n' "$_lp" "${_lf#$STAGE/}"
        return 0
      fi
    done < "$_lf"
  done
  return 0
}

# remove: deletes the stage folder (the fixed path STAGE, nothing from the arguments) and nothing else: the app's
# files stay. It refuses while a session may be alive or anything of the stage is mounted. A Data store that is still
# owed to the app is given back first. Answers "stage none" when there is no stage, else "stage removed <bytes>".
verb_remove() {
  [ $# -eq 0 ] || usage "remove"
  if [ ! -e "$STAGE" ] && [ ! -L "$STAGE" ]; then
    result "stage none"
    finish_ok remove
  fi
  plain_dir "$STAGE" || refuse "the stage is a link or a file, not a folder: nothing was removed"
  session_status
  [ $S_OPEN = 0 ] || refuse "a rooted session is open (state $S_STATE): return to Android first"
  _rl=$(live_helper)
  [ -z "$_rl" ] || refuse "a process of the rooted session is still alive (pid ${_rl%% *}, ${_rl#* }): wait for it or restart the phone"
  _rm=$(stage_mounted)
  [ -z "$_rm" ] || refuse "the stage is still mounted (${_rm}): restart the phone, then remove it"
  if plain_file "$STAGE/control/store.owner" && [ ! -e "$STAGE/control/store.given" ]; then
    app_load || refuse "the Data store is still owed to the app and bin/app.path is missing: set the mode up again first"
    plain_dir "$DATA" || refuse "the Data store is still owed to the app and its folder is missing: nothing was removed"
    give_store || fail "the Data store could not be given back to the app: nothing was removed"
    printf '@@STEP %s\n' "the Data store was given back to the app"
  fi
  _rk=$(timeout 60 du -sk "$STAGE" 2>/dev/null)
  _rk=${_rk%%[!0-9]*}
  rm -rf "$STAGE" 2>/dev/null
  if [ -e "$STAGE" ] || [ -L "$STAGE" ]; then
    fail "the stage could not be removed completely"
  fi
  if is_uint "$_rk"; then
    result "stage removed $(calc "$_rk" x 1024)"
  else
    result "stage removed unknown"
  fi
  finish_ok remove
}

# ---- main --------------------------------------------------------------------------------------

if [ $TEST = 1 ]; then
  if [ "$MYUID" = 0 ]; then
    printf '@@REFUSED ASOFT_TEST_ROOT is refused under uid 0 (it belongs to the test suite)\n'
    exit 3
  fi
elif [ "$MYUID" != 0 ]; then
  refuse "not root"
fi

VERB=${1:-}
if [ $# -gt 0 ]; then shift; fi
# R-4.3.4, R-2.3: the tools first (the awk fallback must be there before the first use), then the stage's parent
case $VERB in
  status|setup|put|preflight|start|return|logs|logfile|runtime|image-list|store-fix|remove)
    find_tools
    have_awk || refuse "no awk on this phone: a root manager's busybox is needed"
    stage_parent_ok || refuse "the stage's parent folder is not root's; the rooted mode needs /data/adb as root made it"
    ;;
esac
case $VERB in
  status) verb_status "$@" ;;
  setup) verb_setup "$@" ;;
  put) verb_put "$@" ;;
  preflight) verb_preflight "$@" ;;
  start) verb_start "$@" ;;
  return) verb_return "$@" ;;
  logs) verb_logs "$@" ;;
  logfile) verb_logfile "$@" ;;
  runtime) verb_runtime "$@" ;;
  image-list) verb_image_list "$@" ;;
  store-fix) verb_store_fix "$@" ;;
  remove) verb_remove "$@" ;;
  *) usage "$VERBS" ;;
esac
exit 3
