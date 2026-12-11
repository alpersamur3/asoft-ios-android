# T-50 to T-55: the guest's start (--inner), run in the foreground on a fake phone.

# inner_last: the last line of the output
_inner_last() {
  printf '%s\n' "$OUT" | tail -n 1
}

# T-50: the mounts in order, the cover last, every read-only remount naming its path twice. That every mount goes
# through the busybox copy is T-03's lint (the layer's mount function uses it); the inner's own line naming it is
# checked below.
test_T50() {
  inner_phone
  # copy the inner's output at the first mount: the busybox line must already be in it
  hook_act_on '*MOUNT\ --make-rprivate*' "cp \"$TW/run.out\" \"$TW/at_first_mount\""
  run_inner
  assert_rc 0
  assert_trace_order '^MOUNT --make-rprivate /$' '^MOUNT -t tmpfs -o mode=0755,size=1m,nosuid,nodev tmpfs /data/adb/asoft-ios/view$' \
    '^MOUNT --bind /data/adb/asoft-ios/runtime /data/adb/asoft-ios/view/runtime$' \
    '^MOUNT --bind /data/data/com.asoft.ios.dev/files/hosted27/image /data/adb/asoft-ios/view/image$' \
    '^MOUNT --bind /data/data/com.asoft.ios.dev/files/hosted27/run/data /data/adb/asoft-ios/view/data$' \
    '^MOUNT --bind /data/adb/asoft-ios/session /data/adb/asoft-ios/view/session$' \
    '^MOUNT -o remount,bind,ro /data/adb/asoft-ios/view/runtime /data/adb/asoft-ios/view/runtime$' \
    '^MOUNT -o remount,bind,ro /data/adb/asoft-ios/view/image /data/adb/asoft-ios/view/image$' \
    '^MOUNT --move /data/adb/asoft-ios/view /data$' '^RUN ro-probe /data/runtime$' '^RUN ro-probe /data/image$' '^EXEC '
  assert_trace_count '^MOUNT' 9
  # the cover is the last mount
  _last=$(trace_body | grep '^MOUNT' | tail -n 1)
  assert_eq 'MOUNT --move /data/adb/asoft-ios/view /data' "$_last"
  # every read-only remount names its path twice
  trace_body | grep 'remount,bind,ro' | while read -r _k _o _r _p1 _p2; do
    [ "$_p1" = "$_p2" ] || { echo "remount names $_p1 and $_p2"; exit 1; }
  done || fail "a remount did not name its path twice"
  assert_eq 2 "$(trace_body | grep -c 'remount,bind,ro ')"
  assert_grep "$TW/at_first_mount" ' busybox /data/adb/asoft-ios/bin/busybox$'
  assert_contains "$OUT" "mount --move"
  # --move fails: --rbind follows at once, the inner still goes on to the engine
  inner_phone
  true > "$TD/move_fail"
  run_inner
  assert_rc 0
  trace_body | grep -A1 '^MOUNT --move' | tail -n 1 | grep -q '^MOUNT --rbind /data/adb/asoft-ios/view /data$' \
    || fail "MOUNT --move is not directly followed by MOUNT --rbind: $(trace_body)"
  assert_contains "$OUT" "mount --rbind"
  assert_trace_order '^MOUNT --rbind ' '^RUN ro-probe /data/runtime$' '^RUN ro-probe /data/image$' '^EXEC '
}
reg T-50 inner_mounts

test_T51() {
  inner_phone
  RUN_ENV="ONEIOS_RETURN_MAX=5 ASOFT_APP=1 ASOFT_ACK=1 HOME=/x LD_PRELOAD=/x"
  run_inner
  assert_rc 0
  _want='/data/runtime/bin/xnuhost --session-abi 1 --mode takeover --runtime /data/runtime --image /data/image --data /data/data --session /data/session --set ram-host-floor=4960M ENV ASOFT_PORT=/data/session/port.conf ONEIOS_DATA=/data/data ONEIOS_IMAGE=/data/image ONEIOS_MODE=takeover ONEIOS_RUNTIME=/data/runtime ONEIOS_SESSION=/data/session ONEIOS_SESSION_ABI=1 PATH=/system/bin:/system/xbin TMPDIR=/data/session/tmp'
  assert_eq "EXEC $_want" "$(trace_body | grep '^EXEC ')"
  assert_trace_count '^EXEC ' 1
  # the engine is the last thing: nothing is traced after it
  assert_eq EXEC "$(trace_body | tail -n 1 | cut -d' ' -f1)"
}
reg T-51 inner_engine_command_and_environment

# a fake engine that prints a help text. The re-check (T-55a) wants an arm64 ELF header, so the file starts with
# the header's bytes (one of them a line end) and the shell that the system's exec falls back to runs the rest.
_inner_engine() {
  printf '\177ELF\002\n#padding1234\267\000\nprintf "%%s\\n" "%s"\n' "$1" > "$STAGE/runtime/bin/xnuhost"
  chmod 700 "$STAGE/runtime/bin/xnuhost"
  ph_runtime_sums
}

test_T52() {
  # the memory floor comes first, always (R-6.31 step 15)
  _tail='--session /data/session --set ram-host-floor=4960M'
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast] [--mode m]'
  run_inner bin/xnuhost fast
  assert_rc 0
  assert_trace_order "$_tail --set render=fast ENV "
  assert_contains "$OUT" "--set render=fast"
  # no render setting in the help text: not added, and the log says full size
  inner_phone
  _inner_engine 'usage: xnuhost [--mode m]'
  run_inner bin/xnuhost fast
  assert_rc 0
  assert_no_trace 'render=fast'
  assert_contains "$OUT" "no render setting"
  assert_contains "$OUT" "full size"
  # full never adds it, and never asks the engine
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost full
  assert_rc 0
  assert_no_trace 'render=fast'
  assert_not_contains "$OUT" "render fast"
  # the frame rate and the frame counter, after the render size and in that order
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost fast,hz60,fps
  assert_rc 0
  assert_trace_order "$_tail --set render=fast --set hz=60 --set display-fps=1 ENV "
  assert_contains "$OUT" "frame rate 60"
  assert_contains "$OUT" "frame counter"
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost full,fps
  assert_rc 0
  assert_trace_order "$_tail --set display-fps=1 ENV "
  assert_no_trace 'render=fast'
  assert_no_trace 'hz=60'
  # the modem, last: the engine's default is off, so only the word turns it on
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost fast,hz60,fps,cell
  assert_rc 0
  assert_trace_order "$_tail --set render=fast --set hz=60 --set display-fps=1 --set baseband=auto ENV "
  assert_contains "$OUT" "mobile network"
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost full,cell
  assert_rc 0
  assert_trace_order "$_tail --set baseband=auto ENV "
  assert_no_trace 'render=fast'
  assert_no_trace 'display-fps'
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  run_inner bin/xnuhost fast,fps
  assert_rc 0
  assert_no_trace 'baseband'
  # a word out of order, or with a part twice, is a usage error
  for _w in fast,fps,hz60 fast,cell,fps full,cell,cell fast,hz60,hz60 cell full,; do
    inner_phone
    _inner_engine 'usage: xnuhost [--render full|fast]'
    run_inner bin/xnuhost "$_w"
    assert_no_trace '^EXEC '
  done
}
reg T-52 inner_render

# the engine's --help is asked under timeout 10 (R-1.6.21); a timeout is an empty answer: full size
test_T52b() {
  if [ "${SH##*/}" = ash ]; then skip "busybox ash does not run a fake timeout"; fi
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  sess_fake_timeout
  true > "$TD/timeout_via_sh"
  run_inner bin/xnuhost fast
  assert_rc 0
  assert_grep "$TD/timeout_calls" '^10 .*/xnuhost$'
  assert_contains "$OUT" "--set render=fast"
  inner_phone
  _inner_engine 'usage: xnuhost [--render full|fast]'
  sess_fake_timeout
  true > "$TD/timeout_via_sh"
  printf '%s
' "$TD/view/runtime/bin/xnuhost" > "$TD/timeout_hang"
  run_inner bin/xnuhost fast
  assert_rc 0
  assert_contains "$OUT" "no render setting"
  assert_no_trace 'render=fast'
}
reg T-52b inner_help_under_timeout

test_T53() {
  inner_phone
  hook_act_on '*WRITE\ /sys/fs/cgroup/asoft_session/cgroup.procs\ SELF' 'if [ -e "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/xnuhost.pid" ]; then echo present > "$ASOFT_TEST_ROOT/.asoft/pid_at_cgroup"; else echo absent > "$ASOFT_TEST_ROOT/.asoft/pid_at_cgroup"; fi'
  hook_act_on '*WRITE\ /proc/self/oom_score_adj\ 500' 'if [ -e "$ASOFT_TEST_ROOT/data/adb/asoft-ios/session/xnuhost.pid" ]; then echo present > "$ASOFT_TEST_ROOT/.asoft/pid_at_oom"; else echo absent > "$ASOFT_TEST_ROOT/.asoft/pid_at_oom"; fi'
  run_inner
  assert_rc 0
  assert_trace_order '^WRITE /sys/fs/cgroup/asoft_session/cgroup.procs SELF$' '^WRITE /proc/self/oom_score_adj 500$' '^EXEC '
  assert_file_eq "$TD/pid_at_cgroup" absent "the pid file must not exist when the cgroup write happens"
  assert_file_eq "$TD/pid_at_oom" present "the pid file must exist when oom_score_adj is written"
  _p=$(cat "$STAGE/session/xnuhost.pid")
  is_pid_text=$(printf '%s' "$_p" | grep -Ec '^[0-9]+$')
  assert_eq 1 "$is_pid_text"
  assert_file_eq "$STAGE/control/inner.pid" "$_p"
}
reg T-53 inner_cgroup_before_pid_before_oom

test_T54() {
  # id@what to do@the step the inner must name
  cat > "$TW/faults" <<'EOF'
nssame@ns@checks
nobusybox@nobb@checks
leaksystem@leak system@view
leakadb@leak adb@view
leakcontrol@leak control@view
missing@missing@view
rwruntime@rw runtime@view
rwimage@rw image@view
notexec@notexec@recheck
statereturning@statereturning@state
statehook@statehook@lastlook
statefailed@statefailed@lastlook
stateempty@stateempty@state
EOF
  while read -r _line; do
    _id=${_line%%@*}
    _rest=${_line#*@}
    _what=${_rest%%@*}
    _step=${_rest#*@}
    inner_phone
    case $_what in
      ns) put_link 'mnt:[4026531841]' "$T/proc/self/ns/mnt" ;;
      nobb) rm -f "$STAGE/bin/busybox" ;;
      'leak '*) printf '%s\n' "${_what#leak }" > "$TD/view_leak" ;;
      missing)
        # a fake ls that leaves one entry out (busybox ash prefers its own ls, so the case cannot run there)
        if [ "${SH##*/}" = ash ]; then continue; fi
        write_fake ls <<'EOF2'
#!/bin/sh
/bin/ls "$@" | grep -v '^session$'
EOF2
        ;;
      'rw '*) printf '%s\n' "${_what#rw }" > "$TD/view_rw" ;;
      notexec) chmod 600 "$STAGE/runtime/bin/xnuhost" ;;
      statereturning) printf 'returning\n' > "$STAGE/control/state" ;;
      statefailed) hook_act_on '*MOUNT\ --move*' 'printf "failed\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"' ;;
      stateempty) true > "$STAGE/control/state" ;;
      statehook) hook_act_on '*MOUNT\ --move*' 'printf "returning\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"' ;;
    esac
    run_inner
    assert_rc 70 "fault $_id"
    assert_eq "asoft inner: exit status 70, last step $_step" "$(_inner_last)" "fault $_id: last line"
    assert_no_trace '^EXEC ' "fault $_id"
    assert_contains "$OUT" "asoft inner: " "fault $_id"
  done < "$TW/faults"
}
reg T-54 inner_faults

# the state is rewritten in place and the outer writes running as soon as it has recorded the engine, so both
# looks accept starting and running, and both read an empty text once more after 0.1 s (R-6.31.8, R-6.31.16, R-1.6.14)
test_T54b() {
  _state=$STAGE/control/state
  _lastlook='*WRITE\ /proc/self/oom_score_adj\ 500*'
  _fill='printf "starting\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  _empty='true > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  # running at the first look
  inner_phone
  printf 'running\n' > "$_state"
  run_inner
  assert_rc 0 "running at step 8"
  assert_trace_count '^EXEC ' 1
  # the outer wrote running right before the last look (the oom_score_adj write comes just before it)
  inner_phone
  hook_act_on "$_lastlook" 'printf "running\n" > "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state"'
  run_inner
  assert_rc 0 "running at the last look: $OUT"
  assert_trace_count '^EXEC ' 1
  assert_trace_count '^SLEEP ' 0
  # an empty text is read once more after 0.1 s: at step 8 ...
  inner_phone
  true > "$_state"
  hook_nap "$_fill"
  run_inner
  assert_rc 0 "empty at step 8, filled during the wait: $OUT"
  assert_trace_count '^SLEEP 0.1$' 1
  assert_trace_count '^EXEC ' 1
  # ... and at the last look
  inner_phone
  hook_act_on "$_lastlook" "$_empty"
  hook_nap "$_fill"
  run_inner
  assert_rc 0 "empty at the last look, filled during the wait: $OUT"
  assert_trace_count '^SLEEP 0.1$' 1
  assert_trace_count '^EXEC ' 1
  # still empty after the second read: the guest is not started, and the wait was one 0.1 s nap
  inner_phone
  hook_act_on "$_lastlook" "$_empty"
  run_inner
  assert_rc 70
  assert_eq "asoft inner: exit status 70, last step lastlook" "$(_inner_last)"
  assert_contains "$OUT" "(state '')"
  assert_trace_count '^SLEEP 0.1$' 1
  assert_no_trace '^EXEC '
  inner_phone
  true > "$_state"
  run_inner
  assert_rc 70
  assert_eq "asoft inner: exit status 70, last step state" "$(_inner_last)"
  assert_trace_count '^SLEEP 0.1$' 1
  assert_no_trace '^EXEC '
  # any other word at the last look (returning, failed) still ends it
  for _w in returning failed returned; do
    inner_phone
    hook_act_on "$_lastlook" "printf \"$_w\n\" > \"\$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/state\""
    run_inner
    assert_rc 70 "word $_w at the last look"
    assert_no_trace '^EXEC ' "word $_w"
  done
}
reg T-54b inner_state_looks

test_T55() {
  inner_phone
  rm -f "$T/sys/fs/cgroup/cgroup.controllers"
  run_inner
  assert_rc 0
  assert_contains "$OUT" "no cgroup v2"
  assert_trace_count '^EXEC ' 1
  assert_no_trace 'asoft_session/cgroup.procs'
  assert_no_trace 'mkdir'
  assert_nofile "$T/sys/fs/cgroup/asoft_session"
  # and with the controllers there it joins the cgroup
  inner_phone
  run_inner
  assert_contains "$OUT" "session cgroup"
  assert_dir "$T/sys/fs/cgroup/asoft_session"
  # the folder is made through the layer, before the inner joins it
  assert_trace_order '^RUN mkdir /sys/fs/cgroup/asoft_session$' '^WRITE /sys/fs/cgroup/asoft_session/cgroup.procs SELF$' '^EXEC '
}
reg T-55 inner_without_cgroup_controllers

# T-55a: the set is looked at again through the view, after the binds and before the cover (R-6.31 step 7a). A hook
# on a --bind line changes the set (or, for the last case, the view itself); the inner must stop with status 70 in
# step "recheck", say the set changed, and start no engine. Hooks run before the layer's effect of their own line, and
# the view's links point at the set's folders by path, so a change made at the first bind is what the check reads.
_recheck_hook() {
  # $1 = the line glob, $2 = shell text run once at that line (S = the stage, I = the image set, D = the Data store)
  hook_act_on "$1" "if [ ! -e \"\$ASOFT_TEST_ROOT/.asoft/did\" ]; then true > \"\$ASOFT_TEST_ROOT/.asoft/did\"; S=\$ASOFT_TEST_ROOT/data/adb/asoft-ios; I=\$ASOFT_TEST_ROOT/data/data/com.asoft.ios.dev/files/hosted27/image; D=\$ASOFT_TEST_ROOT/data/data/com.asoft.ios.dev/files/hosted27/run/data; $2; fi"
}

_recheck_case() {
  # $1 = id, $2 = the change, $3 = text the message must contain, $4 = the line glob (default: the first bind)
  inner_phone
  _rg=$4
  [ -n "$_rg" ] || _rg='*MOUNT\ --bind\ *'
  _recheck_hook "$_rg" "$2"
  run_inner
  assert_rc 70 "change $1: $OUT"
  assert_eq "asoft inner: exit status 70, last step recheck" "$(_inner_last)" "change $1: last line"
  assert_contains "$OUT" "the files changed between the preflight and the mounts" "change $1"
  assert_contains "$OUT" "$3" "change $1"
  assert_no_trace '^EXEC ' "change $1"
  assert_no_trace '^MOUNT --move' "change $1: the cover must not be made"
}

test_T55a() {
  _recheck_case runtimebyte 'printf Z | dd of="$S/runtime/runtime.json" bs=1 seek=0 count=1 conv=notrunc 2> /dev/null' "differs from its checksum"
  _recheck_case unlisted 'printf x > "$S/runtime/extra.txt"; chmod 600 "$S/runtime/extra.txt"' "does not list: extra.txt"
  _recheck_case dirwrite 'chmod 770 "$S/runtime/bin"' "not root's"
  _recheck_case engine 'rm -f "$S/runtime/bin/xnuhost"; printf "\177ELF\002\001\001\000\000\000\000\000\000\000\000\000\002\000\267\000other\n" > "$S/runtime/bin/xnuhost"; chmod 700 "$S/runtime/bin/xnuhost"' "differs from its checksum"
  _recheck_case imagesize 'printf more >> "$I/os.img"' "changed since the image was installed"
  _recheck_case imageowner 'printf "%s
" /data/data/com.asoft.ios.dev/files/hosted27/image/manifest.json >> "$ASOFT_TEST_ROOT/.asoft/other_owner"' "not the app's"
  # the folder exchanged for a copy: same bytes, new inodes, so the image ids no longer match
  _recheck_case imagecopy 'mv "$I" "$I.old"; cp -R "$I.old" "$I"' "changed since the image was installed"
  # the check reads through the view: the set's folder is untouched, but the view shows another runtime
  inner_phone
  _recheck_hook '*MOUNT\ --bind\ *image*' 'cp -R "$S/runtime" "$S/runtime.other"; printf Z | dd of="$S/runtime.other/runtime.json" bs=1 seek=0 count=1 conv=notrunc 2> /dev/null; rm -f "$ASOFT_TEST_ROOT/.asoft/view/runtime"; ln -s "$S/runtime.other" "$ASOFT_TEST_ROOT/.asoft/view/runtime"'
  run_inner
  assert_rc 70 "view shows another runtime: $OUT"
  assert_contains "$OUT" "differs from its checksum"
  assert_no_trace '^EXEC '
  # ... and the same for the image: the set's own folder is untouched, the view shows a copy that is not the one
  # the ids were recorded for (a re-check that read the image from the set would pass)
  inner_phone
  _recheck_hook '*MOUNT\ --bind\ *view/data*' 'cp -R "$I" "$I.other"; rm -f "$ASOFT_TEST_ROOT/.asoft/view/image"; ln -s "$I.other" "$ASOFT_TEST_ROOT/.asoft/view/image"'
  run_inner
  assert_rc 70 "view shows another image: $OUT"
  assert_contains "$OUT" "changed since the image was installed"
  assert_no_trace '^EXEC '
  # the re-check comes after the read-only remounts: a change made when the first remount is traced is seen
  _recheck_case afterremount 'printf Z | dd of="$S/runtime/runtime.json" bs=1 seek=0 count=1 conv=notrunc 2> /dev/null' "differs from its checksum" '*remount,bind,ro*'
  # data/ seen through the view must be a real folder that is the app's
  _recheck_case dataowner 'printf "%s
" /data/data/com.asoft.ios.dev/files/hosted27/run/data >> "$ASOFT_TEST_ROOT/.asoft/other_owner"' "data/, seen through the view, is not a real folder of the app's"
  # nothing changed: the engine starts and the log names the re-check, which comes before the cover
  inner_phone
  run_inner
  assert_rc 0
  assert_contains "$OUT" "view re-check: runtime, image and Data store as the preflight found them"
  assert_trace_count '^EXEC ' 1
  # a verification that gives no answer (the checksum function made to print nothing) is a difference, not a pass
  inner_phone
  sed -i 's|^verify_listed() {$|verify_listed() { case $1 in */runtime*) return 0 ;; esac|' "$STAGE/bin/asoft_session.sh"
  run_inner
  assert_rc 70 "no answer: $OUT"
  assert_contains "$OUT" "runtime: the check gave no answer"
  assert_no_trace '^EXEC '
  # a change after the binds, at the cover, is no longer looked at: the check is the step before the cover
  inner_phone
  _recheck_hook '*MOUNT\ --move*' 'printf more >> "$I/os.img"'
  run_inner
  assert_rc 0
  assert_trace_count '^EXEC ' 1
}
reg T-55a inner_recheck_through_view

# T-125: a development build's memory floor (R-6.31 step 15): the stage's ram-floor.dev, read before the cover
_rf_exec() { trace_body | grep '^EXEC ' | grep -o -- '--set ram-host-floor=[^ ]*'; }
test_T125() {
  # no file: the default, and no line about the file
  inner_phone
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=4960M' "$(_rf_exec)"
  assert_not_contains "$OUT" "ram-floor.dev"
  # a good file in a development build: its value, said once
  inner_phone
  printf '%s\n' 3584M > "$STAGE/ram-floor.dev"
  chmod 600 "$STAGE/ram-floor.dev"
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=3584M' "$(_rf_exec)"
  assert_contains "$OUT" "a development floor of 3584M from /data/adb/asoft-ios/ram-floor.dev (the default is 4960M)"
  assert_contains "$OUT" "memory: the engine takes --set ram-host-floor=3584M"
  # the ends of the range
  for _v in 1536M 8192M; do
    inner_phone
    printf '%s\n' "$_v" > "$STAGE/ram-floor.dev"
    run_inner
    assert_eq "--set ram-host-floor=$_v" "$(_rf_exec)" "$_v"
  done
  # values that are not used: the default, and the line says so
  for _v in 3584 1535M 8193M 03584M 10000M 3584m 'x3584M' '3584M ' abc ''; do
    inner_phone
    printf '%s\n' "$_v" > "$STAGE/ram-floor.dev"
    run_inner
    assert_rc 0 "'$_v'"
    assert_eq '--set ram-host-floor=4960M' "$(_rf_exec)" "'$_v'"
    assert_contains "$OUT" "from 1536M to 8192M; it is not used" "'$_v'"
  done
  # a link, or a file others can write: not used
  inner_phone
  printf '%s\n' 3584M > "$TW/floor"
  ln -s "$TW/floor" "$STAGE/ram-floor.dev"
  run_inner
  assert_eq '--set ram-host-floor=4960M' "$(_rf_exec)" link
  assert_contains "$OUT" "is not a regular file of root's"
  inner_phone
  printf '%s\n' 3584M > "$STAGE/ram-floor.dev"
  chmod 666 "$STAGE/ram-floor.dev"
  run_inner
  assert_eq '--set ram-host-floor=4960M' "$(_rf_exec)" writable
  assert_contains "$OUT" "is not a regular file of root's"
  # the release app (com.asoft.ios): never used
  inner_phone
  mv "$T/data/data/com.asoft.ios.dev" "$T/data/data/com.asoft.ios"
  printf '%s\n' /data/data/com.asoft.ios > "$STAGE/bin/app.path"
  printf '%s\n' 3584M > "$STAGE/ram-floor.dev"
  run_inner
  assert_rc 0 release
  assert_eq '--set ram-host-floor=4960M' "$(_rf_exec)" release
  assert_contains "$OUT" "ram-floor.dev is for development builds only; it is not used"
}
reg T-125 inner_dev_ram_floor

# T-126: the apps of .ipa files (ipa_prepare, the app's Ipa27). data/ipa of the app's holds the installer's add-on part
# (ipa-part.addon here: the app's asset, whose SHA-256 the script pins), the apps' trust lines and, while an app waits, the
# inbox. The session folder gets a kernel link with the set's add-on + the part and the set's list + the installer's line +
# the good app lines; the engine takes the link and, with an inbox, the set's disks then the inbox.
_ipa_le32() {
  printf "\\$(printf %03o $(($1 & 255)))\\$(printf %03o $((($1 >> 8) & 255)))\\$(printf %03o $((($1 >> 16) & 255)))\\$(printf %03o $((($1 >> 24) & 255)))"
}
_ipa_phone() {
  inner_phone
  printf 'a fake kernel\n' > "$IMG/kernel.kc"
  # the set's add-on: one entry (name "a/b", 8 packed bytes): 24 + 24 + 8 + 8 = 64 bytes
  { printf NGPUADD2; _ipa_le32 1; _ipa_le32 0; _ipa_le32 64; _ipa_le32 0
    _ipa_le32 4; _ipa_le32 420; _ipa_le32 1; _ipa_le32 0; _ipa_le32 8; _ipa_le32 0
    printf 'a/b\000\000\000\000\000'; printf '\000\000\000\000\000\000\000\000'; } > "$IMG/kernel.kc.gpuaddon"
  printf '%s a/b\n' 1111111111111111111111111111111111111111 > "$IMG/kernel.kc.gpuaddon.cdhashes"
  chmod 600 "$IMG/kernel.kc" "$IMG/kernel.kc.gpuaddon" "$IMG/kernel.kc.gpuaddon.cdhashes"
  ph_image_sums
  mkdir -p "$DATA/ipa"
  cp "$TESTS/ipa-part.addon" "$DATA/ipa/installer.addon"
  { printf '%s app/com.x.y/Game Name\n' 2222222222222222222222222222222222222222
    printf '%s app/com.x.y/../../etc\n' 3333333333333333333333333333333333333333
    printf 'zz app/com.x.y/bad\n'
    printf '%s other/thing\n' 4444444444444444444444444444444444444444
    printf '%s app/com.x.y/%0700d\n' 5555555555555555555555555555555555555555 0; } > "$DATA/ipa/rooted.cdhashes"
}
test_T126() {
  # the part is the one the script pins
  _h=$(sha256sum "$TESTS/ipa-part.addon")
  assert_grep "$SCRIPTS/asoft_session.sh" "^IPA_ADDON_SHA=${_h%% *}\$"
  _ipa_phone
  printf 'inbox\n' > "$DATA/ipa/inbox.img"
  run_inner
  assert_rc 0
  assert_trace_order "--set ram-host-floor=4960M --set kernel=/data/session/ipa/kernel.kc --set disk=/data/image/os.img --set data-store=/data/data/data.img --set disk=/data/data/ipa/inbox.img ENV "
  assert_eq /data/image/kernel.kc "$(readlink "$STAGE/session/ipa/kernel.kc")"
  _a=$STAGE/session/ipa/kernel.kc.gpuaddon
  _n=$((64 + $(stat -c %s "$TESTS/ipa-part.addon") - 24))
  assert_eq "$_n" "$(stat -c %s "$_a")"
  assert_eq NGPUADD2 "$(head -c 8 "$_a")"
  assert_eq 4 "$(od -An -tu4 -j 8 -N4 "$_a" | tr -d ' ')"
  assert_eq "$_n" "$(od -An -tu4 -j 16 -N4 "$_a" | tr -d ' ')"
  # the set's entry first, then the part's three, byte for byte
  assert_eq "$(tail -c +25 "$IMG/kernel.kc.gpuaddon" | od -An -tx1)" "$(head -c 64 "$_a" | tail -c +25 | od -An -tx1)"
  assert_eq "$(tail -c +25 "$TESTS/ipa-part.addon" | od -An -tx1 | tr -d ' \n')" "$(tail -c +65 "$_a" | od -An -tx1 | tr -d ' \n')"
  _l=$STAGE/session/ipa/kernel.kc.gpuaddon.cdhashes
  assert_eq "1111111111111111111111111111111111111111 a/b
c077fd288395024bb9a8c40c94abf364e183f87f oneios/sapd/asoft-ipa
2222222222222222222222222222222222222222 app/com.x.y/Game Name" "$(cat "$_l")"
  assert_contains "$OUT" "1 app line(s), and the inbox as its last disk"
  # no inbox: the link only (installed apps keep their trust)
  _ipa_phone
  run_inner
  assert_rc 0
  assert_trace_order "--set ram-host-floor=4960M --set kernel=/data/session/ipa/kernel.kc ENV "
  assert_no_trace 'ipa/inbox.img'
  # a seed in the set: the store with it, then the seed itself, then the inbox
  _ipa_phone
  printf 'seed\n' > "$IMG/data.seed"
  chmod 600 "$IMG/data.seed"
  ph_image_sums
  printf 'inbox\n' > "$DATA/ipa/inbox.img"
  run_inner
  assert_rc 0
  assert_trace_order "--set kernel=/data/session/ipa/kernel.kc --set disk=/data/image/os.img --set data-store=/data/data/data.img,/data/image/data.seed --set disk=/data/image/data.seed --set disk=/data/data/ipa/inbox.img ENV "
  # a part that is not this build's: nothing of the apps, the guest starts all the same
  _ipa_phone
  printf 'x' >> "$DATA/ipa/installer.addon"
  printf 'inbox\n' > "$DATA/ipa/inbox.img"
  run_inner
  assert_rc 0
  assert_no_trace 'kernel=/data/session'
  assert_contains "$OUT" "is not this build's"
  assert_trace_count '^EXEC ' 1
  # the part as a link: refused the same way
  _ipa_phone
  mv "$DATA/ipa/installer.addon" "$TW/part"
  ln -s "$TW/part" "$DATA/ipa/installer.addon"
  run_inner
  assert_rc 0
  assert_no_trace 'kernel=/data/session'
  assert_contains "$OUT" "no installer add-on"
  # the set without an add-on: left out
  _ipa_phone
  rm -f "$IMG/kernel.kc.gpuaddon"
  ph_image_sums
  run_inner
  assert_rc 0
  assert_no_trace 'kernel=/data/session'
  assert_contains "$OUT" "has no kernel.kc.gpuaddon"
}
reg T-126 inner_ipa_apps
