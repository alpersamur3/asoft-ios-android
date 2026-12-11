# T-36 to T-49: the whole --session timeline against the fake phone. The helpers are not started (the layer's spawn
# emulation only writes their pid files); the return is a stub that notes its argument in .asoft/return_calls.

test_T36() {
  sess_phone
  run_sess
  assert_rc 0
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  for _n in 1 2 3 4 5; do assert_contains "$OUT" "=== [$_n/5] "; done
  assert_trace_order '^WRITE /sys/fs/cgroup/cgroup.procs SELF$' '^SPAWN watcher ' '^SPAWN keys ' '^SPAWN poll ' \
    '^WRITE /sys/power/wake_lock asoft_session$' '^SPAWN bootscreen ' '^PROP ctl.stop zygote$' '^SIGNAL KILL 1500$' \
    '^WRITE /sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit -1$' '^WRITE /sys/kernel/gpu/gpu_max_clock 903$' \
    '^WRITE /sys/class/kgsl/kgsl-3d0/max_gpuclk 900000000$' '^SPAWN stop-loop ' '^SPAWN usb-watch ' '^WRITE /dev/watchdog V$' \
    '^SPAWN feeder ' '^SPAWN inner ' '^SPAWN display '
  assert_trace_count '^SPAWN keys ' 1
  assert_trace_count '^SPAWN poll ' 1
  assert_trace_count '^SPAWN watcher ' 1
  # the kills: system_server and zygote64, nothing else
  assert_trace_count '^SIGNAL KILL ' 2
  assert_trace_order '^SIGNAL KILL 1500$' '^SIGNAL KILL 1400$'
  # the helpers' command lines: every one names the staged script and its mode (R-6.30)
  assert_trace_order "^SPAWN watcher [0-9]+ $STAGE/bin/busybox setsid $SH $STAGE/bin/asoft_session.sh --watch 600\$"
  assert_trace_order "^SPAWN keys [0-9]+ .*asoft_session.sh --keys /dev/input/event2 [0-9]+\\.[0-9]+\$"
  assert_trace_order "^SPAWN poll [0-9]+ .*asoft_session.sh --keys-poll [0-9]+\\.[0-9]+ /dev/input/event2\$"
  assert_trace_order "^SPAWN stop-loop [0-9]+ .*asoft_session.sh --stop-loop\$" "^SPAWN usb-watch [0-9]+ .*asoft_session.sh --usb-watch\$" \
    "^SPAWN feeder [0-9]+ .*asoft_session.sh --feed\$"
  assert_trace_order "^SPAWN inner [0-9]+ [^ ]+ setsid [^ ]+ unshare -m $SH $STAGE/bin/asoft_session.sh --inner bin/xnuhost full\$"
  # the session's own state, records and files
  assert_file_eq "$STAGE/control/state" running
  assert_file "$STAGE/control/stopped"
  assert_file "$STAGE/control/xnuhost.pid"
  assert_file_eq "$STAGE/control/mntns" 'mnt:[4026539999]'
  assert_nofile "$STAGE/control/stop.lock"
  assert_file_eq "$STAGE/control/boot" "$(cat "$T/proc/sys/kernel/random/boot_id")"
  assert_file "$STAGE/session/xnuhost.log"
  assert_dir "$STAGE/session/tmp"
  assert_mode "$STAGE/control" 700
  assert_mode "$STAGE/session" 700
  assert_mode "$STAGE/control/base" 700
  assert_mode "$STAGE/bin/busybox" 700
  assert_dir "$DATA"
  assert_eq 1 "$(wc -l < "$STAGE/control/keys/session" | tr -d ' ')"
  assert_file_eq "$STAGE/control/keys/up" UP
  assert_file_eq "$STAGE/control/keys/down" UP
  # the wakelock is held and the guest's records are there
  assert_grep "$T/sys/power/wake_lock" '^asoft_session$'
  assert_file "$STAGE/control/clocks.set"
  # nothing was written to Android's USB or thermal nodes, and the return was not run
  assert_no_trace '^RUN return'
  assert_no_trace 'thermal'
  assert_no_trace '^SPAWN return'
  # the spawns' command lines come after the busybox copy (the copy is the first spawn-like line)
  assert_trace_order '^SPAWN busybox-copy ' '^SPAWN watcher '
  # the switch ends in the guest's namespace record
  [ -z "$(cat "$STAGE/control/xnuhost.pid")" ] && fail "xnuhost.pid is empty"
  # two key devices: one reader per device and one more process (the poll)
  sess_reset
  sess_phone
  fake_keydev /dev/input/event3 KEY_VOLUMEUP
  run_sess
  assert_rc 0
  assert_trace_count '^SPAWN keys ' 2
  assert_eq 3 "$(wc -l < "$STAGE/control/keys/pids" | tr -d ' ')" "two readers and the poll"
}
reg T-36 session_timeline

# the whole screen word goes through to the inner shell; a word out of order is a usage error and nothing starts
test_T36s() {
  sess_phone
  run_sess bin/xnuhost 1 fast,hz60,fps,cell 600
  assert_rc 0
  assert_trace_order "^SPAWN inner [0-9]+ [^ ]+ setsid [^ ]+ unshare -m $SH $STAGE/bin/asoft_session.sh --inner bin/xnuhost fast,hz60,fps,cell\$"
  : > "$TD/trace"
  run_sess bin/xnuhost 1 fast,fps,hz60 600
  assert_rc 3
  assert_contains "$ERR" "usage: asoft_session.sh --session <xnuhost> <abi> <render> <returnMax>"
  assert_no_trace '^SPAWN '
}
reg T-36s session_screen_word

test_T37() {
  sess_phone
  hook_snap stopped
  run_sess
  assert_rc 0
  [ -f "$TD/snaps" ] || fail "no snapshots"
  _s=$(snap_at '^PROP ctl.stop zygote$')
  assert_eq 'Y|starting' "$_s" "at the first stop command the stopped mark exists"
  # at every trace line before it the mark does not exist
  _n=$(awk -F'|' '{ l = $1; sub(/^[0-9]+ [0-9]+ /, "", l); if (l ~ /^PROP ctl.stop zygote$/) exit; if ($2 != "N") bad++ } END { print bad + 0 }' "$TD/snaps")
  assert_eq 0 "$_n" "the stopped mark exists before the first stop command"
  # the state is starting until the engine is spawned and running at the display helper
  assert_eq 'Y|starting' "$(snap_at '^SPAWN inner ')"
  assert_eq 'Y|running' "$(snap_at '^SPAWN display ')"
  _bad=$(awk -F'|' '{ l = $1; sub(/^[0-9]+ [0-9]+ /, "", l); if (l ~ /^SPAWN display /) exit; if ($3 != "" && $3 != "starting") n++ } END { print n + 0 }' "$TD/snaps")
  assert_eq 0 "$_bad" "the state is starting at every trace line before the display helper"
  # R-6.6.5: the mark cannot be written (a hook makes it a folder right before the stop lock): nothing is stopped,
  # the lock is not left behind, the session ends as for a fault of the way back
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ bootscreen\ *' 'mkdir "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stopped"'
  run_sess
  assert_rc 4
  assert_file_eq "$STAGE/control/state" failed
  assert_trace_order '^RUN return switch-not-armed$'
  assert_file_eq "$TD/return_calls" switch-not-armed
  assert_no_trace '^PROP ctl.stop'
  assert_no_trace '^SIGNAL KILL'
  assert_nofile "$STAGE/control/stop.lock"
  assert_contains "$OUT" "control/stopped could not be written"
  assert_contains "$OUT" "was NOT stopped"
  # R-6.14: the clocks.set mark cannot be written (a folder is there after the stop): no clock node is written and
  # the session goes on
  sess_reset
  sess_phone
  hook_act_on '*PROP\ ctl.stop\ zygote' 'mkdir "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/clocks.set" 2> /dev/null'
  run_sess
  assert_rc 0
  assert_no_trace '^WRITE /sys/(devices/system/cpu/cpufreq|kernel/gpu|class/kgsl)'
  assert_contains "$OUT" "control/clocks.set could not be written; the clock limits are not lifted"
  assert_trace_order '^PROP ctl.stop zygote$' '^SPAWN stop-loop ' '^SPAWN feeder ' '^SPAWN inner ' '^SPAWN display '
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
}
reg T-37 session_stop_mark_and_state_order

test_T38() {
  sess_phone
  set_pids vold 410
  add_proc 413 vold vold
  run_sess
  assert_rc 0
  _b=$STAGE/control/base
  for _f in boot_id selinux props pids mounts backlight clocks usb; do assert_file "$_b/$_f"; done
  assert_nofile "$_b/wifi_on"
  assert_eq 8 "$(ls "$_b" | wc -l | tr -d ' ')" "only the eight baseline files"
  assert_file_eq "$_b/boot_id" "$(cat "$T/proc/sys/kernel/random/boot_id")"
  assert_file_eq "$_b/selinux" Enforcing
  assert_grep "$_b/props" '^\[ro.product.device\]: \[pa3q\]$'
  assert_file_eq "$_b/pids" "vold 410,413
keystore2 411
surfaceflinger 600
servicemanager 412"
  assert_grep "$_b/mounts" '^/data$'
  assert_grep "$_b/mounts" '^/system$'
  assert_file_eq "$_b/backlight" '/sys/class/backlight/panel0-backlight/brightness 1234'
  assert_file_eq "$_b/clocks" "/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit 2265600 -1
/sys/devices/system/cpu/cpufreq_limit/cpufreq_min_limit -1 -1
/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 400000 307200
/sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq 3532800 3532800
/sys/devices/system/cpu/cpufreq/policy6/scaling_min_freq 400000 307200
/sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq 3532800 3532800
/sys/kernel/gpu/gpu_max_clock 600 903
/sys/class/kgsl/kgsl-3d0/max_gpuclk 700000000 900000000"
  assert_file_eq "$_b/usb" "adb=1
config=mtp,adb
state=mtp,adb
persist=
controller=
udc=
adbd=running
configfs=
repair=0"
  # no pids: a dash; the repair marker and the variable switch the repairs on; adb from a setting
  sess_reset
  sess_phone
  set_pids vold
  del_prop sys.usb.config
  del_prop sys.usb.state
  put_file "$TD/settings/adb_enabled" 1
  set_prop sys.usb.controller a600000.dwc3
  put_file "$T/config/usb_gadget/g1/UDC" a600000.dwc3
  true > "$STAGE/usb-repair"
  run_sess
  assert_rc 0
  assert_file_eq "$STAGE/control/base/pids" "vold -
keystore2 411
surfaceflinger 600
servicemanager 412"
  assert_file_eq "$STAGE/control/base/usb" "adb=1
config=
state=
persist=
controller=a600000.dwc3
udc=a600000.dwc3
adbd=running
configfs=
repair=1"
  sess_reset
  sess_phone
  RUN_ENV="ASOFT_USB_REPAIR=1"
  set_prop sys.usb.controller ../evil
  put_file "$T/config/usb_gadget/g1/UDC" none
  run_sess
  assert_rc 0
  assert_grep "$STAGE/control/base/usb" '^controller=$'
  assert_grep "$STAGE/control/base/usb" '^udc=$'
  assert_grep "$STAGE/control/base/usb" '^repair=1$'
  # nodes that are not integers are left out of the clocks file
  sess_reset
  sess_phone
  put_file "$T/sys/devices/system/cpu/cpufreq_limit/cpufreq_max_limit" "abc"
  put_file "$T/sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq" "x"
  run_sess
  assert_no_grep "$STAGE/control/base/clocks" 'cpufreq_max_limit'
  assert_no_grep "$STAGE/control/base/clocks" 'policy6'
  assert_grep "$STAGE/control/base/clocks" 'policy0/scaling_min_freq'
}
reg T-38 session_baseline

test_T39() {
  sess_phone
  put_file "$STAGE/session/xnuhost.log" "an earlier session"
  put_file "$STAGE/session/ready"
  put_file "$STAGE/session/return.request" "old"
  put_file "$STAGE/return.cause" "keys 1 booted"
  mkdir -p "$STAGE/control/stop.lock"
  put_file "$STAGE/control/state" returned
  _i=1
  while [ $_i -le 7 ]; do
    put_file "$STAGE/logs/xnuhost-$_i.log" "old $_i"
    touch -d "2020-01-0$_i 00:00:00" "$STAGE/logs/xnuhost-$_i.log"
    _i=$((_i + 1))
  done
  touch -d "2021-01-01 00:00:00" "$STAGE/session/xnuhost.log"
  run_sess
  assert_rc 0
  assert_eq 5 "$(ls "$STAGE/logs" | wc -l | tr -d ' ')" "exactly five logs remain"
  assert_nofile "$STAGE/logs/xnuhost-1.log"
  assert_nofile "$STAGE/logs/xnuhost-2.log"
  assert_nofile "$STAGE/logs/xnuhost-3.log"
  assert_file "$STAGE/logs/xnuhost-7.log"
  assert_file "$STAGE/logs/xnuhost-6.log"
  assert_file "$STAGE/logs/xnuhost-5.log"
  assert_file "$STAGE/logs/xnuhost-4.log"
  _moved=$(grep -l 'an earlier session' "$STAGE"/logs/*.log)
  case $_moved in */xnuhost-17000[0-9]*.log) ;; *) fail "the old session log was not moved to xnuhost-<epoch>.log: $_moved" ;; esac
  assert_nofile "$STAGE/session/ready"
  assert_nofile "$STAGE/session/return.request"
  assert_nofile "$STAGE/return.cause" "the last session's cause is gone with the rebuild"
  assert_nofile "$STAGE/control/stop.lock"
  assert_file_eq "$STAGE/control/state" running
  assert_eq 0 "$(wc -c < "$STAGE/session/xnuhost.log" | tr -d ' ')" "the new session log starts empty"
  # an empty old log is not kept
  sess_reset
  sess_phone
  put_file "$STAGE/session/xnuhost.log"
  run_sess
  assert_rc 0
  assert_eq 0 "$(ls "$STAGE/logs" 2> /dev/null | wc -l | tr -d ' ')"
  # a failed move of the old log is printed (never a reason to stop); busybox ash has its own mv, no fake there
  if [ "${SH##*/}" != ash ]; then
    sess_reset
    sess_phone
    write_fake mv <<'EOF2'
#!/bin/sh
echo "mv: no space left on device" >&2
exit 1
EOF2
    put_file "$STAGE/session/xnuhost.log" "an earlier session"
    run_sess
    assert_rc 0
    assert_contains "$OUT" "could not keep the old session log"
    assert_contains "$OUT" "no space left on device"
    assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  fi
  # the Data store is the app's: an existing one keeps its mode (R-14.1)
  sess_reset
  sess_phone
  chmod 755 "$DATA"
  run_sess
  assert_rc 0
  assert_mode "$DATA" 755
  # session is a link: refused before anything is moved
  sess_reset
  sess_phone
  mkdir -p "$TW/elsewhere"
  put_file "$TW/elsewhere/xnuhost.log" "must stay"
  ln -s "$TW/elsewhere" "$STAGE/session"
  put_file "$STAGE/logs/xnuhost-1.log" old
  run_sess
  assert_rc 2
  assert_contains "$OUT" "session is a link"
  assert_file "$TW/elsewhere/xnuhost.log"
  assert_file "$STAGE/logs/xnuhost-1.log"
  assert_eq 1 "$(ls "$STAGE/logs" | wc -l | tr -d ' ')"
  assert_nofile "$STAGE/control"
  assert_no_trace '^PROP '
  assert_no_trace '^SPAWN '
  # control or logs as links
  for _lk in control logs; do
    sess_reset
    sess_phone
    rm -rf "$STAGE/$_lk"
    ln -s "$TW/elsewhere" "$STAGE/$_lk"
    run_sess
    assert_rc 2 "$_lk is a link"
    assert_contains "$OUT" "$_lk is a link"
    assert_no_trace '^SPAWN '
  done
}
reg T-39 session_folders_and_logs

test_T40() {
  for _flt in spawn_fail/watcher spawn_fail/keys no_wakelock_effect; do
    sess_reset
    sess_phone
    case $_flt in
      spawn_fail/*) mkdir -p "$TD/spawn_fail"; true > "$TD/$_flt" ;;
      *) true > "$TD/$_flt" ;;
    esac
    run_sess
    assert_rc 4 "fault $_flt"
    assert_file_eq "$STAGE/control/state" failed "fault $_flt"
    assert_trace_order '^RUN return switch-not-armed$'
    assert_no_trace '^PROP ctl.stop'
    assert_no_trace '^SIGNAL KILL'
    assert_no_trace '^SPAWN inner'
    assert_nofile "$STAGE/control/stopped"
    assert_contains "$OUT" "arming the way back failed"
    assert_contains "$OUT" "Android was NOT stopped"
    assert_file_eq "$TD/return_calls" switch-not-armed
    # the way back was waited for 25 rounds when a helper or a key reader never appeared
    case $_flt in
      spawn_fail/*) assert_trace_count '^SLEEP 0.2$' 25 ;;
      *) assert_trace_count '^SLEEP 0.2$' 0 ;;
    esac
  done
  # a key reader that is not alive
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ poll*' 'rm -rf "$ASOFT_TEST_ROOT/proc/20002"'
  run_sess
  assert_rc 4
  assert_contains "$OUT" "key reader"
  assert_file_eq "$STAGE/control/state" failed
}
reg T-40 session_way_back_not_armed

# T-41. The specification's second given (a request that arrives after the lock was taken and before `stopped`) has
# no case of its own: no traced action lies between the two looks to hang a hook on. The cases below are the request
# right before the lock, one earlier in step 2, a lock that a return holds, and a lock released by its holder.
test_T41() {
  sess_phone
  hook_act_on '*SPAWN\ bootscreen*' 'echo asked > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/return.request"'
  run_sess
  assert_rc 4
  assert_no_trace '^PROP ctl.stop'
  assert_no_trace '^SIGNAL KILL'
  assert_nofile "$STAGE/control/stopped"
  assert_nofile "$STAGE/control/stop.lock"
  assert_contains "$OUT" "the return request came before the stop"
  assert_contains "$OUT" "asked"
  # asked before step 2's last check (not a case of the specification): Android's framework is not stopped either
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ poll*' 'echo early > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/return.request"'
  run_sess
  assert_rc 4
  assert_no_trace '^SPAWN bootscreen'
  assert_no_trace '^PROP ctl.stop'
  assert_contains "$OUT" "before Android's framework is stopped"
  # a return holds the lock: it stays, and the session gave up after 75 rounds of 0.2 s
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ bootscreen*' 'mkdir -p "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stop.lock"; echo 4242 > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stop.lock/return"'
  run_sess
  assert_rc 4
  assert_dir "$STAGE/control/stop.lock"
  assert_file "$STAGE/control/stop.lock/return"
  assert_no_trace '^PROP ctl.stop'
  assert_nofile "$STAGE/control/stopped"
  assert_trace_count '^SLEEP 0.2$' 75
  # a lock that is released after 3 s by its holder: the session gets it
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ bootscreen*' 'mkdir -p "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stop.lock"'
  hook_nap_after 3 'rmdir "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/stop.lock"'
  run_sess
  assert_rc 0
  assert_trace_order '^SLEEP 0.2$' '^PROP ctl.stop zygote$'
}
reg T-41 session_return_requested_before_the_stop

test_T42() {
  sess_phone
  hook_act_on '*PROP\ ctl.stop\ zygote' 'echo late > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/return.request"'
  run_sess
  assert_rc 4
  assert_file "$STAGE/control/stopped"
  assert_trace_order '^PROP ctl.stop zygote$'
  assert_no_trace '^SPAWN inner'
  assert_no_trace '^SPAWN display'
  assert_contains "$OUT" "the return request came before the guest was started"
  assert_nofile "$STAGE/control/stop.lock"
  # the state is still starting: the return (a stub here) does the rest; with the real return the stopped mark is what
  # it restores in place by
  assert_file_eq "$STAGE/control/state" starting
}
reg T-42 session_return_requested_after_the_stop_mark

test_T43() {
  # no engine pid and an inner shell that left no pid file: the wait ends after 10 rounds
  sess_phone
  sess_quick_stop
  mkdir -p "$TD/spawn_fail"
  true > "$TD/spawn_fail/inner"
  hook_act_on '*SPAWN\ inner*' 'echo "line one" >> "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/xnuhost.log"; echo "the last line" >> "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/xnuhost.log"'
  run_sess
  assert_rc 4
  assert_file_eq "$STAGE/control/state" failed
  assert_trace_order '^SPAWN inner ' '^RUN return switch-failed$'
  assert_file_eq "$TD/return_calls" switch-failed
  assert_contains "$OUT" "the engine did not start"
  assert_contains "$OUT" "line one|the last line"
  assert_eq 10 "$(trace_count '^SLEEP 0.2$')" "10 rounds when the inner shell is gone"
  assert_nofile "$STAGE/control/xnuhost.pid"
  assert_no_trace '^SPAWN display'
  # an inner shell that lives but never writes the engine pid: 150 rounds
  sess_reset
  sess_phone
  sess_quick_stop
  add_proc 31000 sh sh
  mkdir -p "$TD/spawn_fail"
  true > "$TD/spawn_fail/inner"
  hook_act_on '*SPAWN\ inner*' 'echo 31000 > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/inner.pid"'
  run_sess
  assert_rc 4
  assert_eq 150 "$(trace_count '^SLEEP 0.2$')" "150 rounds when the inner shell lives"
  assert_trace_order '^RUN return switch-failed$'
}
reg T-43 session_engine_did_not_start

test_T44() {
  sess_phone
  # the layer gives the engine the namespace 4026539999: make that init's own
  put_link 'mnt:[4026539999]' "$T/proc/1/ns/mnt"
  run_sess
  assert_rc 4
  assert_file_eq "$STAGE/control/state" failed
  assert_trace_order '^RUN return switch-failed$'
  assert_contains "$OUT" "the engine did not start"
  assert_nofile "$STAGE/control/mntns"
  assert_nofile "$STAGE/control/xnuhost.pid"
}
reg T-44 session_engine_in_init_namespace

# T-45. The lock appearing between the write of running and the check after it cannot be staged on a PC (specification
# section 11): there is no traced action between the two. The cases are the state changed during step 4, the return's
# lock there when the engine was recorded, and a word that must never be overwritten.
test_T45() {
  # the state changed to returning during step 4: running is not written, the session ends
  sess_phone
  hook_act_on '*SPAWN\ inner*' 'echo returning > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  run_sess
  assert_rc 4
  assert_file_eq "$STAGE/control/state" returning
  assert_no_trace '^SPAWN display'
  # the return's lock exists when the state would be written: not running, returning
  sess_reset
  sess_phone
  hook_snap stopped
  hook_act_on '*SPAWN\ inner*' 'mkdir -p "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/returning.lock"'
  run_sess
  assert_rc 0
  assert_file_eq "$STAGE/control/state" returning
  assert_eq 'Y|returning' "$(snap_at '^SPAWN display ')"
  # a word that is neither starting nor running is never overwritten
  sess_reset
  sess_phone
  hook_act_on '*SPAWN\ inner*' 'echo failed > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  run_sess
  assert_rc 4
  assert_file_eq "$STAGE/control/state" failed
}
reg T-45 session_running_only_from_starting

test_T46() {
  sess_phone
  rm -f "$STAGE/runtime/bin/oneios-display"
  run_sess
  assert_rc 0
  assert_no_trace '^SPAWN display'
  assert_contains "$OUT" "no display helper"
  assert_contains "$OUT" "nothing of the guest will be on the display"
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  assert_nofile "$STAGE/control/display.pid"
  # present: the command shape of R-6.28, its pid recorded, in the engine-less init namespace, joined to the cgroup
  sess_reset
  sess_phone
  run_sess
  assert_rc 0
  assert_trace_order "^SPAWN display [0-9]+ $STAGE/bin/busybox setsid $STAGE/runtime/bin/oneios-display --session $STAGE/session --takeover --wait 60 --logical 1440x3120\$"
  _p=$(cat "$STAGE/control/display.pid")
  assert_match '^[0-9]+$' "$_p"
  assert_trace_order "^WRITE /proc/$_p/oom_score_adj 0\$" "^WRITE /sys/fs/cgroup/asoft_session/cgroup.procs $_p\$"
  # a helper that died at once (no process for the pid hint): the pid may belong to someone else by now, so it is
  # neither moved to a cgroup nor given an oom_score_adj; the session goes on (R-6.28, R-1.6.8)
  sess_reset
  sess_phone
  mkdir -p "$TD/spawn_fail"
  true > "$TD/spawn_fail/display"
  run_sess
  assert_rc 0
  assert_trace_order '^SPAWN display '
  assert_no_trace '^WRITE /proc/[0-9]+/oom_score_adj'
  assert_no_trace '^WRITE /sys/fs/cgroup/asoft_session/cgroup.procs [0-9]'
  assert_contains "$OUT" "the display helper is not there"
  assert_contains "$OUT" "=== SESSION LAUNCHED ==="
  assert_file_eq "$STAGE/control/state" running
  # R-6.28: the command line is looked at up to 10 times, 0.1 s apart: ten looks, nine waits when it never shows
  assert_trace_count '^SLEEP 0.1$' 9
  # a new job still shows the shell's own command line until its exec: the helper is recognised at the fourth look
  sess_reset
  sess_phone
  mkdir -p "$TD/spawn_fail"
  true > "$TD/spawn_fail/display"
  hook_act_on '*SPAWN\ display\ *' '_p=$(printf "%s\n" "$1" | awk "{ print \$5 }"); printf "%s\n" "$_p" > "$ASOFT_TEST_ROOT/.asoft/disp_pid"; mkdir -p "$ASOFT_TEST_ROOT/proc/$_p"; printf "%s" "sh /x/asoft_session.sh --session" > "$ASOFT_TEST_ROOT/proc/$_p/cmdline"'
  hook_nap '_f=$ASOFT_TEST_ROOT/.asoft; [ -f "$_f/disp_pid" ] || exit 0; _n=$(cat "$_f/naps" 2> /dev/null || echo 0); _n=$((_n + 1)); echo "$_n" > "$_f/naps"; if [ "$_n" = 3 ]; then printf "%s" "/x/oneios-display --session" > "$ASOFT_TEST_ROOT/proc/$(cat "$_f/disp_pid")/cmdline"; fi'
  run_sess
  assert_rc 0
  _p=$(cat "$STAGE/control/display.pid")
  assert_trace_count '^SLEEP 0.1$' 3 "the helper showed after three waits"
  assert_trace_order "^WRITE /proc/$_p/oom_score_adj 0\$" "^WRITE /sys/fs/cgroup/asoft_session/cgroup.procs $_p\$"
  assert_contains "$OUT" "display helper started"
  # a display helper that is a link, or not executable, or not root's is not used
  for _bad in link notexec groupw; do
    sess_reset
    sess_phone
    case $_bad in
      link) rm -f "$STAGE/runtime/bin/oneios-display"; ln -s /bin/true "$STAGE/runtime/bin/oneios-display" ;;
      notexec) chmod 600 "$STAGE/runtime/bin/oneios-display" ;;
      groupw) chmod 770 "$STAGE/runtime/bin/oneios-display" ;;
    esac
    run_sess
    assert_rc 0 "display helper $_bad"
    assert_no_trace '^SPAWN display'
  done
}
reg T-46 session_display_helper

test_T47() {
  _apk=/data/app/~~x==/com.asoft.ios-y==/base.apk
  cat > "$TW/cases" <<'EOF'
off@no boot screen: ASOFT_BOOTSCREEN=0
nobootpath@no bootpath
groupw@group-writable boot.path
dots@boot.path with ..
foreign@not this app
noapk@missing apk
linkapk@link as apk
noapp@no app_process
EOF
  while read -r _line; do
    _id=${_line%%@*}
    sess_reset
    sess_phone
    case $_id in
      off) RUN_ENV="ASOFT_BOOTSCREEN=0" ;;
      nobootpath) rm -f "$STAGE/bin/boot.path" ;;
      groupw) chmod 660 "$STAGE/bin/boot.path" ;;
      dots) printf '/data/app/~~x==/com.asoft.ios-y==/../base.apk\n' > "$STAGE/bin/boot.path" ;;
      foreign) printf '/data/app/~~x==/com.other.app-y==/base.apk\n' > "$STAGE/bin/boot.path" ;;
      noapk) rm -f "$T$_apk" ;;
      linkapk) rm -f "$T$_apk"; ln -s /etc/hostname "$T$_apk" ;;
      noapp) rm -f "$T/system/bin/app_process" ;;
    esac
    run_sess
    assert_rc 0 "boot screen case $_id"
    assert_no_trace '^SPAWN bootscreen' "case $_id"
    assert_contains "$OUT" "boot screen not started" "case $_id"
    assert_contains "$OUT" "display stays dark until iOS draws" "case $_id"
    assert_trace_order '^SPAWN inner '
    assert_nofile "$STAGE/control/bootscreen.pid"
  done < "$TW/cases"
  # all good: the command shape of R-6.24, the stop mark removed first, the pid recorded
  sess_reset
  sess_phone
  put_file "$STAGE/control/bootscreen.stop"
  run_sess
  assert_rc 0
  assert_nofile "$STAGE/control/bootscreen.stop"
  assert_trace_order "^SPAWN bootscreen [0-9]+ CLASSPATH=$T$_apk $STAGE/bin/busybox setsid $T/system/bin/app_process /system/bin com.asoft.ios.RootedBootScreen $T$_apk $STAGE 1800\$"
  assert_match '^[0-9]+$' "$(cat "$STAGE/control/bootscreen.pid")"
  assert_contains "$OUT" "boot screen started"
  # a CR at the end of boot.path does not matter
  sess_reset
  sess_phone
  printf '%s\r\n' "$_apk" > "$STAGE/bin/boot.path"
  run_sess
  assert_trace_count '^SPAWN bootscreen ' 1
}
reg T-47 session_boot_screen

test_T48() {
  sess_phone
  set_prop sys.usb.config mtp
  set_prop persist.sys.usb.config mtp
  run_sess
  assert_rc 0
  assert_no_trace '^SPAWN usb-watch'
  assert_grep "$STAGE/control/base/usb" '^adb=0$'
  assert_contains "$OUT" "no USB watcher: USB debugging is off"
  assert_trace_order '^SPAWN stop-loop ' '^SPAWN feeder '
  # adb from the persistent config only
  sess_reset
  sess_phone
  set_prop sys.usb.config mtp
  set_prop persist.sys.usb.config mtp,adb
  run_sess
  assert_trace_count '^SPAWN usb-watch ' 1
  assert_trace_order "^SPAWN usb-watch [0-9]+ .*asoft_session.sh --usb-watch\$"
}
reg T-48 session_usb_watcher_only_with_adb

test_T49() {
  sess_phone
  rm -f "$T/proc/1500/fd/3" "$T/proc/1500/fd/4"
  put_link /dev/watchdog1 "$T/proc/1500/fd/3"
  put_link /dev/softdog "$T/proc/1500/fd/4"
  put_link /dev/watchdog1 "$T/proc/1500/fd/5"
  put_link /dev/null "$T/proc/1500/fd/6"
  put_link /dev/watchdogX/zz "$T/proc/1500/fd/7"
  put_link /dev/other "$T/proc/1500/fd/8"
  # only /dev/watchdog and /dev/watchdog1 are character devices; /dev/softdog is not, /dev/watchdogX/zz is not
  printf '/dev/watchdog\n/dev/watchdog1\n' > "$TD/chardevs"
  run_sess
  assert_rc 0
  assert_file_eq "$STAGE/control/softdog_nodes" "/dev/softdog
/dev/watchdog1
/dev/watchdogX/zz"
  assert_trace_count '^WRITE /dev/[a-z0-9]* V$' 2
  assert_trace_order '^WRITE /dev/watchdog V$' '^WRITE /dev/watchdog1 V$' '^SPAWN feeder '
  assert_no_trace '^WRITE /dev/softdog V'
  assert_no_trace '^WRITE /dev/watchdogX'
  # the nodes are recorded before system_server is gone
  assert_trace_order '^PROP ctl.stop zygote$' '^WRITE /dev/watchdog V$'
  # no system_server descriptors at all: an empty file
  sess_reset
  sess_phone
  rm -rf "$T/proc/1500/fd"
  run_sess
  assert_rc 0
  assert_file "$STAGE/control/softdog_nodes"
  assert_eq 0 "$(wc -c < "$STAGE/control/softdog_nodes" | tr -d ' ')"
  assert_trace_count '^WRITE /dev/[a-z0-9]* V$' 2
}
reg T-49 session_watchdog_nodes
