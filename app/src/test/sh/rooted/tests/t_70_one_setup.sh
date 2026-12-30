# T-B1 to T-B7: one setup (section 14): the app's own image set and Data store, the runtime the root copies into its stage.

_B_APP=/data/data/com.asoft.ios.dev
_B_CTX=u:object_r:app_data_file:s0:c35,c258,c512,c768

# _b_put <name> <text> [claimed bytes]: put with the text on standard input
_b_put() {
  printf '%s' "$2" > "$TW/pf"
  RUN_IN=$TW/pf
  run_root put "$1" "${3:-$(size_of "$TW/pf")}" "$(sha_of "$TW/pf")"
  RUN_IN=/dev/null
}

# _b_fresh: a new good phone (the test's folder emptied first)
_b_fresh() {
  rm -rf "${T:?}"/* "${T:?}"/.[!.]*
  new_phone
  good_phone
}

# _b_session_open: control/ shows an open session
_b_session_open() {
  mkdir -p "$STAGE/control"
  cat "$T/proc/sys/kernel/random/boot_id" > "$STAGE/control/boot"
  printf '%s\n' running > "$STAGE/control/state"
}

# _b_other_owner <path as the phone names it>: the fake phone says another user owns it
_b_other_owner() {
  printf '%s\n' "$1" >> "$TD/other_owner"
}

test_TB1() {
  good_phone
  rm -f "$STAGE/bin/app.path"
  _b_put app.path "/data/data/com.asoft.ios${EOL}"
  assert_rc 0
  check_answer
  assert_closing '@@OK put'
  assert_eq /data/data/com.asoft.ios "$(cat "$STAGE/bin/app.path")"
  assert_mode "$STAGE/bin/app.path" 600
  _b_put app.path "$_B_APP"
  assert_rc 0
  assert_eq "$_B_APP" "$(cat "$STAGE/bin/app.path")"
  run_root status
  assert_out_line "@@RESULT script app.path $(sha_of "$STAGE/bin/app.path")"
  _keep=$(sha_of "$STAGE/bin/app.path")
  for _c in /data/data/com.other /data/data/com.asoft.ios.devx /data/data/com.asoft.ios/../x /data/local/tmp/x \
    "$_B_APP${EOL}x${EOL}" "$_B_APP${EOL}${EOL}"; do
    _b_put app.path "$_c"
    assert_rc 2 "content: $_c"
    check_answer
    assert_eq "$_keep" "$(sha_of "$STAGE/bin/app.path")" "the old file stays"
    assert_nofile "$STAGE/bin/app.path.new"
  done
  _b_put app.path "$(printf '%065d' 0)"
  assert_rc 3
  assert_match '^@@REFUSED usage: ' "$OUT"
  _b_put app.path "$_B_APP" 0
  assert_rc 3
}
reg T-B1 put_app_path

# ---- runtime none ----------------------------------------------------------------------------------------------

_b_rt_list() {
  (cd "$APP/files/rooted/runtime" && find . -type f | sed 's|^\./||' | LC_ALL=C sort | while read -r _f; do sha256sum "$_f"; done) > "$APP/files/rooted/runtime.sha256"
}

# _b_rt_src: the app's runtime source: four files, a list
_b_rt_src() {
  rm -rf "$APP/files/rooted"
  _s=$APP/files/rooted/runtime
  mkdir -p "$_s/bin"
  printf '%s\n' '{"xnuhost":"bin/xnuhost","session_abi":1}' > "$_s/runtime.json"
  printf 'engine from the app\n' > "$_s/bin/xnuhost"
  printf 'display helper\n' > "$_s/bin/oneios-display"
  printf 'notes\n' > "$_s/notes.txt"
  chmod 755 "$_s/bin/xnuhost" "$_s/bin/oneios-display"
  chmod 644 "$_s/runtime.json" "$_s/notes.txt"
  _b_rt_list
}

# _b_rt_state: one text that changes when anything of the stage's runtime changes
_b_rt_state() {
  {
    find "$STAGE/runtime" 2>/dev/null | LC_ALL=C sort
    find "$STAGE/runtime" -type f 2>/dev/null | LC_ALL=C sort | while read -r _f; do sha256sum "$_f"; done
    cat "$STAGE/runtime.sha256" 2>/dev/null
  } | sha256sum
}

_b_rt_nothing_left() {
  assert_nofile "$STAGE/runtime.new"
  assert_nofile "$STAGE/runtime.old"
  assert_nofile "$STAGE/runtime.sha256.new"
}

test_TB2() {
  good_phone
  put_file "$STAGE/runtime/oldmarker" old
  _b_rt_src
  run_root runtime none
  assert_rc 0
  check_answer
  _bytes=0
  for _f in runtime.json bin/xnuhost bin/oneios-display notes.txt; do
    _bytes=$((_bytes + $(size_of "$APP/files/rooted/runtime/$_f")))
  done
  assert_out_line "@@RESULT runtime 4 $_bytes $(sha_of "$STAGE/runtime.sha256")"
  assert_closing '@@OK runtime'
  diff -r "$APP/files/rooted/runtime" "$STAGE/runtime" > /dev/null || fail "the stage's runtime is not the source"
  assert_nofile "$STAGE/runtime/oldmarker"
  _b_rt_nothing_left
  assert_mode "$STAGE/runtime/bin/xnuhost" 700
  assert_mode "$STAGE/runtime/bin/oneios-display" 700
  assert_mode "$STAGE/runtime/runtime.json" 600
  assert_mode "$STAGE/runtime/notes.txt" 600
  assert_mode "$STAGE/runtime" 700
  assert_mode "$STAGE/runtime/bin" 700
  assert_mode "$STAGE/runtime.sha256" 600
  cmp -s "$APP/files/rooted/runtime.sha256" "$STAGE/runtime.sha256" || fail "the list differs"
  run_root status
  assert_out_line "@@RESULT runtime-list $(sha_of "$STAGE/runtime.sha256")"
  # again, with nothing there to replace
  rm -rf "$STAGE/runtime" "$STAGE/runtime.sha256"
  run_root runtime none
  assert_rc 0
  diff -r "$APP/files/rooted/runtime" "$STAGE/runtime" > /dev/null || fail "no runtime before: not the source"
  # the word is the switch: another word is a usage error
  run_root runtime other
  assert_rc 3
  run_root runtime
  assert_rc 3
  run_root runtime none extra
  assert_rc 3
}
reg T-B2 runtime_none

_b_rt_case() { # <id> <setup shell text> <words the refusal holds>
  _b_fresh
  put_file "$STAGE/runtime/oldmarker" old
  ph_runtime_sums
  _b_rt_src
  _before=$(_b_rt_state)
  eval "$2"
  run_root runtime none
  assert_rc 2 "case $1: $OUT"
  check_answer
  assert_contains "$OUT" "$3" "case $1"
  assert_eq "$_before" "$(_b_rt_state)" "case $1: the stage's runtime as it was"
  _b_rt_nothing_left
}

test_TB2b() {
  _R=$APP/files/rooted
  _b_rt_case nolist 'rm -f "$_R/runtime.sha256"' "list"
  _b_rt_case emptylist 'true > "$_R/runtime.sha256"' "empty"
  _b_rt_case malformed 'printf "junk\n" >> "$_R/runtime.sha256"' "bad lines"
  _b_rt_case nojson 'grep -v " runtime.json\$" "$_R/runtime.sha256" > "$TW/l"; cat "$TW/l" > "$_R/runtime.sha256"' "runtime.json"
  _b_rt_case conftop 'printf c > "$_R/runtime/xnuhost.conf"; _b_rt_list' "xnuhost.conf"
  _b_rt_case confbelow 'printf c > "$_R/runtime/bin/xnuhost.conf"; _b_rt_list' "xnuhost.conf"
  _b_rt_case unlisted 'printf x > "$_R/runtime/extra.txt"' "extra.txt"
  _b_rt_case unlistedlink 'ln -s /etc/hostname "$_R/runtime/extra.lnk"' "extra.lnk"
  _b_rt_case missing 'rm -f "$_R/runtime/notes.txt"' "notes.txt"
  _b_rt_case link 'rm -f "$_R/runtime/notes.txt"; ln -s /etc/hostname "$_R/runtime/notes.txt"' "notes.txt"
  _b_rt_case fileowner '_b_other_owner "$_B_APP/files/rooted/runtime/notes.txt"' "not the app's"
  _b_rt_case dirowner '_b_other_owner "$_B_APP/files/rooted/runtime/bin"' "not the app's"
  _b_rt_case listowner '_b_other_owner "$_B_APP/files/rooted/runtime.sha256"' "list"
  _b_rt_case nosource 'rm -rf "$_R/runtime"' "runtime folder"
  _b_rt_case noapppath 'rm -f "$STAGE/bin/app.path"' "app.path"
  _b_rt_case session '_b_session_open' "session is open"
  _b_rt_case toomany 'i=0; while [ $i -lt 257 ]; do printf x > "$_R/runtime/f$i.txt"; i=$((i + 1)); done; _b_rt_list' "256"
}
reg T-B2b runtime_none_refusals

test_TB2c() {
  # a copy whose checksum differs (a hook changes it after the layer's hash line) is a failure; the old runtime stays
  good_phone
  put_file "$STAGE/runtime/oldmarker" old
  ph_runtime_sums
  _b_rt_src
  _before=$(_b_rt_state)
  hook_act_on '*RUN\ sha256sum\ */runtime.new/bin/xnuhost' 'printf x >> "$ASOFT_TEST_ROOT/data/adb/asoft-ios/runtime.new/bin/xnuhost"'
  run_root runtime none
  assert_rc 4
  check_answer
  assert_closing_kind '@@FAILED'
  assert_eq "$_before" "$(_b_rt_state)"
  _b_rt_nothing_left
  assert_trace_order '^RUN sha256sum /data/adb/asoft-ios/runtime.new/bin/oneios-display$' '^RUN sha256sum /data/adb/asoft-ios/runtime.new/bin/xnuhost$'
}
reg T-B2c runtime_none_corrupt_copy

# ---- image-list ------------------------------------------------------------------------------------------------

test_TB3() {
  good_phone
  mkdir -p "$IMG/sub"
  printf 'part of the image\n' > "$IMG/sub/part.bin"
  chmod 600 "$IMG/sub/part.bin"
  ph_image_sums
  cp "$STAGE/image.sha256" "$TW/exp.sha"
  cp "$STAGE/image.ids" "$TW/exp.ids"
  rm -f "$STAGE/image.sha256" "$STAGE/image.ids"
  run_root image-list
  assert_rc 0
  check_answer
  cmp -s "$TW/exp.sha" "$STAGE/image.sha256" || fail "image.sha256: $(cat "$STAGE/image.sha256")"
  cmp -s "$TW/exp.ids" "$STAGE/image.ids" || fail "image.ids: $(cat "$STAGE/image.ids")"
  assert_mode "$STAGE/image.sha256" 600
  assert_mode "$STAGE/image.ids" 600
  assert_eq "manifest.json os.img sub/part.bin" "$(awk '{ print $2 }' "$STAGE/image.sha256" | tr '\n' ' ' | sed 's/ $//')" "sorted"
  _bytes=$(($(size_of "$IMG/manifest.json") + $(size_of "$IMG/os.img") + $(size_of "$IMG/sub/part.bin")))
  assert_out_line "@@RESULT image-list 3 $_bytes"
  assert_out_line "@@STEP sub/part.bin"
  assert_closing '@@OK image-list'
  assert_nofile "$STAGE/image.sha256.new"
  assert_nofile "$STAGE/image.ids.new"
  run_root status
  assert_out_line "@@RESULT image-lists present"
  # the preflight accepts what it made
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
}
reg T-B3 image_list

_b_il_case() { # <id> <setup> <words>
  _b_fresh
  eval "$2"
  _s1=$(sha_of "$STAGE/image.sha256")
  _s2=$(sha_of "$STAGE/image.ids")
  run_root image-list
  assert_rc 2 "case $1: $OUT"
  check_answer
  assert_contains "$OUT" "$3" "case $1"
  assert_eq "$_s1" "$(sha_of "$STAGE/image.sha256")" "case $1"
  assert_eq "$_s2" "$(sha_of "$STAGE/image.ids")" "case $1"
  assert_nofile "$STAGE/image.sha256.new"
  assert_nofile "$STAGE/image.ids.new"
}

test_TB3b() {
  _b_il_case link 'ln -s /etc/hostname "$IMG/lnk"' "lnk"
  _b_il_case fifo 'mkfifo "$IMG/ff"' "ff"
  _b_il_case badname 'printf x > "$IMG/bad name.bin"' "name rule"
  _b_il_case nomanifest 'rm -f "$IMG/manifest.json"' "manifest.json"
  _b_il_case folderowner 'mkdir "$IMG/sub"; _b_other_owner "$_B_APP/files/hosted27/image/sub"' "not the app's"
  _b_il_case noimage 'rm -rf "$IMG"' "image folder"
  _b_il_case noapppath 'rm -f "$STAGE/bin/app.path"' "app.path"
  _b_il_case session '_b_session_open' "session is open"
  # a file that changes while it is read
  _b_fresh
  _s1=$(sha_of "$STAGE/image.sha256")
  hook_act_on '*RUN\ sha256sum\ */image/os.img' 'printf x >> "$ASOFT_TEST_ROOT/data/data/com.asoft.ios.dev/files/hosted27/image/os.img"'
  run_root image-list
  assert_rc 4
  check_answer
  assert_closing_kind '@@FAILED'
  assert_eq "$_s1" "$(sha_of "$STAGE/image.sha256")"
  assert_nofile "$STAGE/image.sha256.new"
  assert_nofile "$STAGE/image.ids.new"
}
reg T-B3b image_list_refusals

# ---- the preflight ---------------------------------------------------------------------------------------------

_b_pf_case() { # <id> <setup> <words>
  _b_fresh
  eval "$2"
  run_session --preflight bin/xnuhost 1 full
  assert_rc 2 "case $1: $OUT"
  assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')" "case $1: one line"
  assert_contains "$OUT" "$3" "case $1"
  assert_trace_empty
}

test_TB4() {
  _b_fresh
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_contains "$OUT" "@@RESULT preflight image 2 checked 2 rehashed"
  # group and other bits below the app's folder are not looked at (files/ is 0771 and hosted27 0777 on the phone)
  chmod 771 "$APP/files"
  chmod 777 "$APP/files/hosted27"
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  _b_pf_case imageowner '_b_other_owner "$_B_APP/files/hosted27/image/os.img"' "not the app's"
  _b_pf_case manifestowner '_b_other_owner "$_B_APP/files/hosted27/image/manifest.json"' "not the app's"
  _b_pf_case imagedirowner '_b_other_owner "$_B_APP/files/hosted27/image"' "not a real folder of the app's"
  _b_pf_case nodata 'rm -rf "$DATA"' "Data store"
  _b_pf_case datalink 'rm -rf "$DATA"; ln -s /tmp "$DATA"' "Data store"
  _b_pf_case dataowner '_b_other_owner "$_B_APP/files/hosted27/run/data"' "Data store"
  _b_pf_case uid9999 'printf "9999\n" > "$TD/app_uid"' "not as Android makes it"
  _b_pf_case appmode 'chmod 755 "$APP"' "not as Android makes it"
  _b_pf_case appgroupbit 'chmod 710 "$APP"' "not as Android makes it"
  _b_pf_case parentwrite 'chmod 777 "$T/data/data"' "not as Android makes it"
  _b_pf_case applink 'mv "$APP" "$APP.real"; ln -s "$APP.real" "$APP"' "not as Android makes it"
  _b_pf_case noapppath 'rm -f "$STAGE/bin/app.path"' "app.path"
  _b_pf_case noimage 'rm -rf "$IMG"' "no iOS image set"
  _b_pf_case imageid 'touch -d "2001-01-01 00:00:00" "$IMG/os.img"' "changed since"
  _b_pf_case mountimage 'ph_mountinfo "300 100 0:60 / /data/data/com.asoft.ios.dev/files/hosted27/image rw - tmpfs tmpfs rw"' "session is open or never returned"
  _b_pf_case mountuser 'ph_mountinfo "300 100 0:60 / /data/user/0/com.asoft.ios.dev/files/hosted27/image rw - tmpfs tmpfs rw"' "session is open or never returned"
  _b_pf_case mountroot 'ph_mountinfo "300 100 0:60 /data/com.asoft.ios.dev/files/hosted27/image /somewhere rw - ext4 /dev/x rw"' "session is open or never returned"
}
reg T-B4 preflight_new_places

# ---- the session -----------------------------------------------------------------------------------------------

test_TB5() {
  sess_phone
  hook_act_on '*SPAWN\ inner\ *' 'cp "$ASOFT_TEST_ROOT/data/adb/asoft-ios/control/store.owner" "$ASOFT_TEST_ROOT/.asoft/owner_at_inner" 2> /dev/null'
  run_sess
  assert_rc 0
  assert_file "$TD/owner_at_inner"
  assert_eq "$(stat -c %u "$DATA") $(stat -c %g "$DATA") $_B_CTX" "$(cat "$TD/owner_at_inner")"
  assert_nofile "$STAGE/control/store.given"
  # the binds name the new sources
  inner_phone
  run_inner
  assert_rc 0
  assert_trace_order '^MOUNT --bind /data/adb/asoft-ios/runtime /data/adb/asoft-ios/view/runtime$' \
    '^MOUNT --bind /data/data/com.asoft.ios.dev/files/hosted27/image /data/adb/asoft-ios/view/image$' \
    '^MOUNT --bind /data/data/com.asoft.ios.dev/files/hosted27/run/data /data/adb/asoft-ios/view/data$' '^EXEC '
  assert_no_trace 'local/tmp/oneios'
  # the session never makes or changes the Data store folder
  sess_reset
  sess_phone
  rm -rf "$DATA"
  run_sess
  assert_rc 4
  assert_nofile "$DATA"
}
reg T-B5 session_new_places_and_store_owner

test_TB5b() {
  for _ctx in '?' 'a b' 'u:object_r:x;y' ''; do
    sess_reset
    sess_phone
    printf '%s\n' "$_ctx" > "$TD/store_context"
    run_sess
    assert_rc 4 "context [$_ctx]: $OUT"
    assert_eq failed "$(cat "$STAGE/control/state")" "context [$_ctx]"
    assert_no_trace '^SPAWN inner '
    assert_eq switch-failed "$(cat "$TD/return_calls")" "context [$_ctx]"
    assert_nofile "$STAGE/control/store.owner"
  done
}
reg T-B5b session_store_context_unreadable

# ---- the return ------------------------------------------------------------------------------------------------

_b_owner_line() { printf '%s %s %s\n' "$(/usr/bin/id -u)" "$(/usr/bin/id -g)" "$_B_CTX" > "$STAGE/control/store.owner"; }

test_TB6() {
  ret_session
  _b_owner_line
  ret_run
  assert_inplace
  _u=$(/usr/bin/id -u)
  _g=$(/usr/bin/id -g)
  assert_trace_order '^RUN rmdir /sys/fs/cgroup/asoft_session$' "^RUN chown -R -h $_u:$_g $_B_APP/files/hosted27/run/data\$" \
    "^RUN chcon -R -h $_B_CTX $_B_APP/files/hosted27/run/data\$" '^PROP ctl.restart '
  assert_file "$STAGE/control/store.given"
  assert_contains "$OUT" "the Data store was given back to the app"
  # a failing chown is logged and the return goes on
  ret_reset
  ret_session
  _b_owner_line
  printf 'chown\n' > "$TD/run_fail"
  ret_run
  assert_inplace
  assert_nofile "$STAGE/control/store.given"
  assert_contains "$OUT" "chown of the Data store failed"
  run_root status
  assert_out_line "@@RESULT store owed"
  # no record: nothing to give back
  ret_reset
  ret_session
  ret_run
  assert_inplace
  assert_no_trace '^RUN ch(own|con) '
}
reg T-B6 return_gives_the_store_back

test_TB6b() {
  # Proof 1 refuses a mount of the app's image folder: by mount point (both names) and by root in the filesystem
  for _m in "700 22 0:60 / /data/data/com.asoft.ios.dev/files/hosted27/image rw - ext4 /dev/x rw" \
    "700 22 0:60 / /data/user/0/com.asoft.ios.dev/files/hosted27/image rw - ext4 /dev/x rw" \
    "700 22 0:60 /data/com.asoft.ios.dev/files/hosted27/image /elsewhere rw - ext4 /dev/x rw"; do
    ret_reset
    ret_session
    _b_owner_line
    ph_mountinfo "$_m"
    ret_run
    assert_failsafe F-6 'F-6'
    assert_no_trace '^RUN chown '
  done
  # a mount somewhere else in the app's folder is none of its business
  ret_reset
  ret_session
  ph_mountinfo "700 22 0:60 /data/com.asoft.ios.dev/files /elsewhere rw - ext4 /dev/x rw"
  ret_run
  assert_inplace
}
reg T-B6b return_proof_1_new_searches

# ---- store-fix -------------------------------------------------------------------------------------------------

test_TB7() {
  good_phone
  # none: no record
  run_root store-fix
  assert_rc 0
  check_answer
  assert_out_line "@@RESULT store none"
  assert_closing '@@OK store-fix'
  assert_trace_empty
  # owed
  mkdir -p "$STAGE/control"
  _b_owner_line
  run_root status
  assert_out_line "@@RESULT store owed"
  run_root store-fix
  assert_rc 0
  assert_out_line "@@RESULT store given"
  assert_trace_count '^RUN chown -R -h ' 1
  assert_trace_count '^RUN chcon -R -h ' 1
  assert_file "$STAGE/control/store.given"
  run_root status
  assert_out_line "@@RESULT store given"
  # given: nothing is owed any more
  run_root store-fix
  assert_out_line "@@RESULT store none"
  assert_trace_count '^RUN chown -R -h ' 1
  # a session is open: nothing is owed yet
  rm -f "$STAGE/control/store.given"
  _b_session_open
  run_root status
  assert_out_line "@@RESULT store none"
  run_root store-fix
  assert_rc 0
  assert_out_line "@@RESULT store none"
  assert_trace_count '^RUN chown -R -h ' 1
  # a failing chown
  printf '%s\n' returned > "$STAGE/control/state"
  printf 'chown\n' > "$TD/run_fail"
  run_root store-fix
  assert_rc 4
  assert_closing_kind '@@FAILED'
  assert_nofile "$STAGE/control/store.given"
  rm -f "$TD/run_fail"
  # a record that cannot be used (empty after a crash of the phone; another uid after the app was installed again):
  # the owner of the app's own folder is taken
  _u=$(/usr/bin/id -u)
  _g=$(/usr/bin/id -g)
  printf '%s\n' "$_B_CTX" > "$TD/store_context"
  if [ "$_u" != 0 ]; then
    for _rec in '' 'x y z' "4242 4242 $_B_CTX"; do
      rm -f "$STAGE/control/store.given"
      printf '%s' "$_rec" > "$STAGE/control/store.owner"
      printf '%s\n' "$_u" > "$TD/app_uid"
      run_root store-fix
      assert_rc 0 "record [$_rec]: $OUT"
      assert_out_line "@@RESULT store given"
      assert_contains "$OUT" "the owner of the app's folder is taken (uid $_u)"
    done
    assert_no_trace '^RUN chown -R -h 4242'
  fi
  # and when that cannot be read either, nothing is given
  rm -f "$STAGE/control/store.given"
  printf '%s\n' 'a b' > "$TD/store_context"
  : > "$STAGE/control/store.owner"
  run_root store-fix
  assert_rc 4
  # usage
  run_root store-fix x
  assert_rc 3
}
reg T-B7 store_fix_and_status_rows
