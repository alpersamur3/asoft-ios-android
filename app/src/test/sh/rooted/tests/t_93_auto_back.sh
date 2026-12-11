#!/bin/sh
# t_93_auto_back.sh: T-128 to T-135, what the return finds on the phone itself (R-6.14a, R-7.28a, R-15.8a): the home
# app the session records before the switch, the second zygote from the baseline, and the sweep of services that ran
# at the switch and are stopped when Android is back.

# _ab_cmd: a fake `cmd` whose answers come from .asoft/cmd_role and .asoft/cmd_resolve (nothing when the file is absent)
_ab_cmd() {
  write_fake cmd <<'EOF'
#!/bin/sh
D=$ASOFT_TEST_ROOT/.asoft
case "$1 $2" in
  "role get-role-holders") [ -f "$D/cmd_role" ] && cat "$D/cmd_role" ;;
  "package resolve-activity") [ -f "$D/cmd_resolve" ] && cat "$D/cmd_resolve" ;;
esac
exit 0
EOF
}

# _ab_session_launcher: a session phone with the fake `cmd`
_ab_session_launcher() {
  sess_reset
  sess_phone
  _ab_cmd
}

test_T128() {
  # the role holder wins, the line is said
  _ab_session_launcher
  printf 'com.acme.home\n' > "$TD/cmd_role"
  printf 'priority=0 preferredOrder=0 match=0x0\ncom.other.home/.Main\n' > "$TD/cmd_resolve"
  run_sess
  assert_rc 0
  assert_file_eq "$STAGE/control/base/launcher" "com.acme.home"
  assert_contains "$OUT" "baseline home app: com.acme.home (from the HOME role holder)"
  # no role holder: the last line of the resolved HOME activity, the part before the slash (CR LF ends read the same)
  _ab_session_launcher
  printf 'priority=0 preferredOrder=0 match=0x0\r\ncom.other.home/.Main\r\n' > "$TD/cmd_resolve"
  run_sess
  assert_rc 0
  assert_file_eq "$STAGE/control/base/launcher" "com.other.home"
  assert_contains "$OUT" "baseline home app: com.other.home (from the HOME activity the package manager resolves)"
}
reg T-128 session_records_home_app

test_T129() {
  # the chooser, bad shapes and several words are not recorded; nothing is recorded and the start goes on
  for _v in 'android' 'a' 'com.acme.home;reboot' 'com..acme' '.com.acme' 'com.acme.' '1com.acme' 'com.1acme.x' \
    'a.b.c.d.e.f.g.h' 'com.acme.home com.other.home' 'com/acme.home'; do
    _ab_session_launcher
    printf '%s\n' "$_v" > "$TD/cmd_role"
    printf '%s\n' "$_v" > "$TD/cmd_resolve"
    run_sess
    assert_rc 0 "[$_v]"
    assert_nofile "$STAGE/control/base/launcher"
    assert_contains "$OUT" "baseline home app: none found" "[$_v]"
  done
  # the resolver names the chooser: not recorded
  _ab_session_launcher
  printf 'priority=0\nandroid/com.android.internal.app.ResolverActivity\n' > "$TD/cmd_resolve"
  run_sess
  assert_rc 0
  assert_nofile "$STAGE/control/base/launcher"
  # seven parts are the most
  _ab_session_launcher
  printf 'a.b.c.d.e.f.g\n' > "$TD/cmd_role"
  run_sess
  assert_file_eq "$STAGE/control/base/launcher" "a.b.c.d.e.f.g"
  # a bad role value does not hide a good resolved one
  _ab_session_launcher
  printf 'android\n' > "$TD/cmd_role"
  printf 'priority=0\ncom.acme.home/.Main\n' > "$TD/cmd_resolve"
  run_sess
  assert_file_eq "$STAGE/control/base/launcher" "com.acme.home"
  # no `cmd` at all on the phone
  sess_reset
  sess_phone
  run_sess
  assert_rc 0
  assert_nofile "$STAGE/control/base/launcher"
  assert_contains "$OUT" "baseline home app: none found"
}
reg T-129 session_home_app_bad_values

test_T130() {
  # both commands run under the 10 s bound; a hang is an empty answer and does not fail the start
  _ab_session_launcher
  sess_fake_timeout
  printf 'com.acme.home\n' > "$TD/cmd_role"
  printf 'cmd\n' > "$TD/timeout_hang"
  run_sess
  assert_rc 0
  assert_trace_order '^SPAWN stop-loop ' '^SPAWN feeder '
  assert_nofile "$STAGE/control/base/launcher"
  assert_eq 2 "$(grep -c '^10 cmd$' "$TD/timeout_calls")" "both commands were bounded"
  assert_contains "$OUT" "baseline home app: none found"
  # without the hang the first answer is enough
  _ab_session_launcher
  sess_fake_timeout
  printf 'com.acme.home\n' > "$TD/cmd_role"
  run_sess
  assert_rc 0
  assert_eq 1 "$(grep -c '^10 cmd$' "$TD/timeout_calls")" "the resolver is not asked when the role answered"
  assert_file_eq "$STAGE/control/base/launcher" "com.acme.home"
}
reg T-130 session_home_app_timeout

# _ab_unknown_am: the activity service does not answer
_ab_unknown_am() { printf '%s\n' 'Error: Unknown service' > "$TD/am"; }

test_T131() {
  # the home app recorded at the switch wins over the port's launcher (a third-party home app on a Samsung port)
  ret_session
  pc_set back.launcher com.acme.launcher "$(_rp_ctl)"
  printf 'com.other.home\n' > "$STAGE/control/base/launcher"
  _ab_unknown_am
  add_proc 1700 com.other.home com.other.home
  ret_run app
  assert_inplace
  assert_out_contains "launcher check: com.other.home (from the home app recorded at the switch (base/launcher))"
  assert_out_contains "the port's back.launcher 'com.acme.launcher' is not used"
  assert_out_contains "the launcher runs although the activity service does not answer"
  # only the port's runs: it does not count while another home app was recorded
  ret_reset
  ret_session
  pc_set back.launcher com.acme.launcher "$(_rp_ctl)"
  printf 'com.other.home\n' > "$STAGE/control/base/launcher"
  _ab_unknown_am
  ret_unlock_at never
  add_proc 1700 com.acme.launcher com.acme.launcher
  ret_run app
  assert_failsafe F-24 "$(ret_f_pattern 24)"
  # the same value in both: one line, no "not used" line
  ret_reset
  ret_session
  pc_set back.launcher com.other.home "$(_rp_ctl)"
  printf 'com.other.home\n' > "$STAGE/control/base/launcher"
  _ab_unknown_am
  add_proc 1700 com.other.home com.other.home
  ret_run app
  assert_inplace
  assert_out_contains "launcher check: com.other.home (from the home app recorded at the switch (base/launcher))"
  assert_not_contains "$OUT" "is not used"
  # nothing recorded: the port's launcher is the check
  ret_reset
  ret_session
  pc_set back.launcher com.acme.launcher "$(_rp_ctl)"
  rm -f "$STAGE/control/base/launcher"
  _ab_unknown_am
  add_proc 1700 com.acme.launcher com.acme.launcher
  ret_run app
  assert_inplace
  assert_out_contains "launcher check: com.acme.launcher (from the port's back.launcher)"
  assert_out_contains "the launcher runs although the activity service does not answer"
  # an empty recorded file counts as none
  ret_reset
  ret_session
  pc_set back.launcher com.acme.launcher "$(_rp_ctl)"
  true > "$STAGE/control/base/launcher"
  _ab_unknown_am
  add_proc 1700 com.acme.launcher com.acme.launcher
  ret_run app
  assert_inplace
  assert_out_contains "launcher check: com.acme.launcher (from the port's back.launcher)"
  # a recorded value of a bad shape: the port's launcher is the check, said
  ret_reset
  ret_session
  pc_set back.launcher com.acme.launcher "$(_rp_ctl)"
  printf 'com.acme.home;reboot\n' > "$STAGE/control/base/launcher"
  _ab_unknown_am
  add_proc 1700 com.acme.launcher com.acme.launcher
  ret_run app
  assert_inplace
  assert_out_contains "is not a plain package name; it is left out, the port's back.launcher is used"
  assert_out_contains "launcher check: com.acme.launcher (from the port's back.launcher)"
}
reg T-131 return_launcher_recorded_wins

test_T132() {
  # the port names none (absent or empty, or no port file at all): the recorded home app is the check
  for _how in absent empty nofile; do
    ret_reset
    ret_session
    case $_how in
      absent) pc_del back.launcher "$(_rp_ctl)" ;;
      empty) pc_set back.launcher '' "$(_rp_ctl)" ;;
      nofile) rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf" ;;
    esac
    printf 'com.other.home\n' > "$STAGE/control/base/launcher"
    _ab_unknown_am
    add_proc 1700 com.other.home com.other.home
    ret_run app
    assert_inplace "$_how"
    assert_out_contains "launcher check: com.other.home (from the home app recorded at the switch (base/launcher))" "$_how"
    assert_out_contains "the launcher runs although the activity service does not answer" "$_how"
  done
  # nothing from either: no check, said
  ret_reset
  ret_session
  pc_del back.launcher "$(_rp_ctl)"
  ret_unlock_at never
  _ab_unknown_am
  add_proc 1700 com.sec.android.app.launcher com.sec.android.app.launcher
  ret_run app
  assert_failsafe F-24 "$(ret_f_pattern 24)"
  assert_out_contains "launcher check: the port names no launcher and none was recorded at the switch; no launcher check"
  # the log of a missing port file no longer says there is no launcher check or no second zygote
  assert_not_contains "$OUT" "no second zygote, no launcher check"
}
reg T-132 return_launcher_from_baseline

test_T133() {
  # a recorded value of a bad shape is ignored, with a line
  for _bad in android com.acme.home\;reboot a.b.c.d.e.f.g.h 1com.acme com..x; do
    ret_reset
    ret_session
    pc_del back.launcher "$(_rp_ctl)"
    printf '%s\n' "$_bad" > "$STAGE/control/base/launcher"
    ret_unlock_at never
    _ab_unknown_am
    add_proc 1700 com.acme.home com.acme.home
    ret_run app
    assert_failsafe F-24 "$(ret_f_pattern 24)"
    assert_out_contains "the home app recorded at the switch is not a plain package name; it is left out, no launcher check" "[$_bad]"
  done
  # an empty file counts as none
  ret_reset
  ret_session
  pc_del back.launcher "$(_rp_ctl)"
  true > "$STAGE/control/base/launcher"
  ret_run app
  assert_inplace
  assert_out_contains "none was recorded at the switch"
}
reg T-133 return_launcher_bad_recorded

test_T134() {
  # the second zygote from the baseline when the port names none: restarted once, before netd
  for _how in absent empty nofile; do
    ret_reset
    ret_session
    case $_how in
      absent) pc_del back.zygote_extra "$(_rp_ctl)" ;;
      empty) pc_set back.zygote_extra '' "$(_rp_ctl)" ;;
      nofile) rm -f "$(_rp_ctl)" "$STAGE/bin/port.conf" ;;
    esac
    add_proc 3000 zygote_next zygote_next
    _rp_base_prop init.svc.zygote_next running
    ret_run app
    assert_inplace "$_how"
    assert_trace_count '^PROP ctl.restart zygote_next$' 1
    assert_trace_order '^RUN timeout 10 vdc volume abort_fuse$' '^PROP ctl.restart zygote_next$' '^PROP ctl.restart netd$'
    assert_out_contains "second zygote: zygote_next (from a zygote service that ran at the switch (base/props))" "$_how"
  done
  # the port's wins
  ret_reset
  ret_session
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  add_proc 3000 zygote_next zygote_next
  add_proc 3001 zygote_acme zygote_acme
  _rp_base_prop init.svc.zygote_next running
  _rp_base_prop init.svc.zygote_acme running
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart zygote_acme$' 1
  assert_no_trace '^PROP ctl.restart zygote_next$'
  assert_out_contains "second zygote: zygote_acme (from the port's back.zygote_extra)"
  # the port names one that did not run at the switch (another Android version than the port's): the phone's own is used
  for _how in stopped unknown; do
    ret_reset
    ret_session
    pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
    add_proc 3000 zygote_next zygote_next
    _rp_base_prop init.svc.zygote_next running
    [ $_how = unknown ] || _rp_base_prop init.svc.zygote_acme stopped
    ret_run app
    assert_inplace "$_how"
    assert_trace_count '^PROP ctl.restart zygote_next$' 1
    assert_no_trace '^PROP ctl.restart zygote_acme$'
    assert_out_contains "second zygote: the port's back.zygote_extra 'zygote_acme' was not running at the switch; the baseline is searched instead" "$_how"
    assert_out_contains "second zygote: zygote_next (from a zygote service that ran at the switch (base/props))" "$_how"
  done
  # ... and no other one ran either: none, said with the port's name
  ret_reset
  ret_session
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  ret_run app
  assert_inplace
  assert_no_trace '^PROP ctl.restart zygote_acme$'
  assert_out_contains "second zygote: the port's 'zygote_acme' did not run at the switch and no other one did; no second zygote"
  # not running at the switch, zygote and zygote_secondary themselves, other names, a bad shape: none; the log says so
  ret_reset
  ret_session
  pc_del back.zygote_extra "$(_rp_ctl)"
  add_proc 3000 zygote_next zygote_next
  _rp_base_prop init.svc.zygote_next stopped
  _rp_base_prop init.svc.zygote_secondary running
  _rp_base_prop init.svc.myzygote running
  _rp_base_prop init.svc.zyg running
  ret_run app
  assert_inplace
  assert_no_trace '^PROP ctl.restart zygote_next$'
  assert_no_trace '^PROP ctl.restart myzygote$'
  assert_out_contains "second zygote: the port names none and none ran at the switch; no second zygote"
  # more than one: the first only, the other said
  ret_reset
  ret_session
  pc_del back.zygote_extra "$(_rp_ctl)"
  add_proc 3000 zygote_next zygote_next
  add_proc 3001 zygote_third zygote_third
  _rp_base_prop init.svc.zygote_next running
  _rp_base_prop init.svc.zygote_third running
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.restart zygote_next$' 1
  assert_no_trace '^PROP ctl.restart zygote_third$'
  assert_out_contains "second zygote: 'zygote_third' ran at the switch too; only the first one is used"
}
reg T-134 return_second_zygote_from_baseline

# ---- the sweep -----------------------------------------------------------------------------------------------------

# _ab_rc <path> <lines...>: an init file of the phone
_ab_rc() {
  _af=$T$1
  shift
  mkdir -p "${_af%/*}"
  printf '%s\n' "$@" > "$_af"
}

# _ab_svc <name> [plain|oneshot|none]: a service that ran at the switch (baseline) and is stopped now; its
# definition in /vendor/etc/init/ab-<name>.rc (none: no definition anywhere). Starting it makes it run (the fake
# phone's init), unless the file .asoft/noboot-<name> is there.
_ab_svc() {
  _rp_base_prop "init.svc.$1" running
  set_prop "init.svc.$1" stopped
  case ${2:-plain} in
    plain) _ab_rc "/vendor/etc/init/ab-$1.rc" "service $1 /vendor/bin/$1" '    class hal' '    user system' ;;
    oneshot) _ab_rc "/vendor/etc/init/ab-$1.rc" "service $1 /vendor/bin/$1" '    class core' '    oneshot' ;;
  esac
  hook_act_on "*PROP?ctl.start?$1" "[ -e \"\$ASOFT_TEST_ROOT/.asoft/noboot-$1\" ] || printf 'running\\n' > \"\$ASOFT_TEST_ROOT/.asoft/prop/init.svc.$1\""
}

test_T135() {
  # a stopped, non-oneshot service that ran at the switch is started, after zygote, with a line; the others are not
  ret_session
  _ab_svc vendor.acme.hal plain
  _ab_svc vendor.acme.once oneshot
  _ab_svc vendor.acme.nodef none
  _rp_base_prop init.svc.vendor.acme.was_off stopped
  set_prop init.svc.vendor.acme.was_off stopped
  _ab_rc /vendor/etc/init/ab-was_off.rc 'service vendor.acme.was_off /vendor/bin/x' '    class hal'
  _rp_base_prop init.svc.vendor.acme.fine running
  set_prop init.svc.vendor.acme.fine running
  _ab_rc /vendor/etc/init/ab-fine.rc 'service vendor.acme.fine /vendor/bin/x' '    class hal'
  _rp_base_prop init.svc.xy running
  set_prop init.svc.xy stopped
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.start vendor.acme.hal$' 1
  assert_trace_order '^PROP ctl.start zygote$' '^PROP ctl.start vendor.acme.hal$'
  assert_no_trace 'vendor.acme.once'
  assert_no_trace 'vendor.acme.nodef'
  assert_no_trace 'vendor.acme.was_off'
  assert_no_trace 'vendor.acme.fine'
  assert_no_trace 'xy$'
  assert_out_contains "service sweep: vendor.acme.hal was running before, is stopped: started"
  assert_out_contains "service sweep: vendor.acme.hal is running"
  assert_out_contains "service sweep: vendor.acme.once was running before, is stopped, not started: it is a oneshot service"
  assert_out_contains "service sweep: vendor.acme.nodef was running before, is stopped, not started: definition not found"
  assert_out_contains "service sweep: 1 started, 2 left as they are"
  # the sweep comes before the return says Android is back
  assert_trace_order '^PROP ctl.start vendor.acme.hal$' '^WRITE /sys/power/wake_unlock asoft_session$'
  # a oneshot in one file and plain in another is still oneshot; a definition after `on` blocks is found
  ret_reset
  ret_session
  _ab_svc vendor.acme.two none
  _ab_rc /system/etc/init/a.rc 'service vendor.acme.two /bin/x' '    class main'
  _ab_rc /vendor/etc/init/b.rc 'on boot' '    write /sys/x 1' '' 'service vendor.acme.two /bin/x' '    user root' '    oneshot'
  ret_run app
  assert_inplace
  assert_no_trace 'vendor.acme.two'
  # CR LF files and a service whose definition says oneshot after other options in a deep partition folder
  ret_reset
  ret_session
  _ab_svc vendor.acme.crlf none
  mkdir -p "$T/odm/etc/init"
  printf 'service vendor.acme.crlf /bin/x\r\n    class hal\r\n' > "$T/odm/etc/init/ab.rc"
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.start vendor.acme.crlf$' 1
  # a file in a folder init does not read does not define
  ret_reset
  ret_session
  _ab_svc vendor.acme.deep none
  _ab_rc /vendor/etc/init/sub/deep.rc 'service vendor.acme.deep /bin/x'
  ret_run app
  assert_inplace
  assert_no_trace 'vendor.acme.deep'
  assert_out_contains "vendor.acme.deep was running before, is stopped, not started: definition not found"
}
reg T-135 return_sweep_starts_and_skips

test_T136() {
  # never a service the scripts handle themselves, the port's services, or anything the return already did
  ret_session
  pc_set back.restart_services vendor.acme.port "$(_rp_ctl)"
  pc_set back.zygote_extra zygote_acme "$(_rp_ctl)"
  _ab_rc /vendor/etc/init/trig.rc 'on property:init.svc.zygote=restarting' '    restart vendor.acme.trig' '    stop vendor.acme.trigstop'
  for _n in audioserver cameraserver media wificond netd bootanim adbd media.tuner zygote_secondary zygote_acme vendor.acme.port \
    vendor.acme.trig vendor.acme.trigstop vendor.acme.hwcomposer zygote_next; do
    _ab_svc "$_n" plain
    : > "$TD/noboot-$_n"
  done
  add_proc 3001 zygote_acme zygote_acme
  _ab_svc vendor.acme.free plain
  ret_run app
  assert_inplace
  # each is started or restarted by the return at most once, none by the sweep
  for _n in audioserver cameraserver media wificond netd bootanim adbd media.tuner zygote_secondary zygote_acme vendor.acme.port \
    vendor.acme.trig vendor.acme.trigstop vendor.acme.hwcomposer zygote_next; do
    _c=$(trace_count "^PROP ctl\\.(start|restart) $_n\$")
    [ "$_c" -le 1 ] || fail "$_n was acted on $_c times"
    assert_not_contains "$OUT" "service sweep: $_n was running before, is stopped: started"
  done
  assert_no_trace '^PROP ctl.start zygote_next$'
  assert_out_contains "service sweep: audioserver was running before, is stopped, not started: the return restarts it itself or leaves it alone"
  assert_out_contains "service sweep: vendor.acme.port was running before, is stopped, not started: the return restarts it itself or leaves it alone"
  assert_out_contains "service sweep: zygote_secondary was running before, is stopped, not started: the return starts the zygotes itself"
  assert_out_contains "service sweep: vendor.acme.hwcomposer was running before, is stopped, not started: a display composer"
  assert_out_contains "service sweep: vendor.acme.trig was running before, is stopped, not started: a restart trigger of zygote already did its action"
  assert_out_contains "service sweep: vendor.acme.trigstop was running before, is stopped, not started: a restart trigger of zygote already did its action"
  assert_trace_count '^PROP ctl.start vendor.acme.free$' 1
}
reg T-136 return_sweep_leaves_handled_alone

test_T137() {
  # at most 12 are started, the rest are said
  ret_session
  _i=1
  while [ $_i -le 15 ]; do
    _ab_svc "vendor.acme.s$(printf '%02d' $_i)" plain
    _i=$((_i + 1))
  done
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.start vendor\.acme\.s[0-9]+$' 12
  assert_trace_count '^PROP ctl.start vendor.acme.s12$' 1
  assert_no_trace '^PROP ctl.start vendor.acme.s13$'
  assert_out_contains "service sweep: vendor.acme.s13 was running before, is stopped, not started: the sweep starts at most 12 services"
  assert_out_contains "service sweep: vendor.acme.s15 was running before, is stopped, not started: the sweep starts at most 12 services"
  assert_out_contains "service sweep: 12 started, 3 left as they are"
  # a oneshot or a service without a definition does not use up one of the twelve
  ret_reset
  ret_session
  _i=1
  while [ $_i -le 6 ]; do
    _ab_svc "vendor.acme.a$_i" oneshot
    _ab_svc "vendor.acme.b$_i" none
    _i=$((_i + 1))
  done
  _i=1
  while [ $_i -le 12 ]; do
    _ab_svc "vendor.acme.s$(printf '%02d' $_i)" plain
    _i=$((_i + 1))
  done
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.start vendor\.acme\.s[0-9]+$' 12
}
reg T-137 return_sweep_at_most_12

test_T138() {
  # a start that does not take does not fail the return and does not restart the phone
  ret_session
  _ab_svc vendor.acme.hal plain
  : > "$TD/noboot-vendor.acme.hal"
  _ab_svc vendor.acme.ok plain
  ret_run app
  assert_inplace
  assert_trace_count '^PROP ctl.start vendor.acme.hal$' 1
  assert_out_contains "service sweep: vendor.acme.hal did not come up (state 'stopped'); the return goes on"
  assert_out_contains "service sweep: vendor.acme.ok is running"
  assert_out_contains "service sweep: 2 started, 0 left as they are"
  assert_no_trace '^PROP sys.powerctl'
  # nothing to do: one line
  ret_reset
  ret_session
  ret_run app
  assert_inplace
  assert_out_contains "service sweep: every service that ran at the switch runs again"
  assert_no_trace '^PROP ctl.start vendor'
  # no init files at all: nothing is started, every one said
  ret_reset
  ret_session
  _ab_svc vendor.acme.hal none
  ret_run app
  assert_inplace
  assert_no_trace 'vendor.acme.hal'
  assert_out_contains "vendor.acme.hal was running before, is stopped, not started: definition not found"
}
reg T-138 return_sweep_failed_start_goes_on
