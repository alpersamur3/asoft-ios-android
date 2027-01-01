# T-182, T-183: the memory floor by system (R-6.31 step 15: 4960M for iOS 27, 6500M for macOS) and the preflight's memory
# check (R-5.17a: the guest's RAM as the engine's ram=auto will size it; under 1 GiB refused while Android runs).
# Uses _g_mac (t_75_guest_set.sh) for macOS's set.

# _rf_floor: the floor the engine was given
_rf_floor() { trace_body | grep '^EXEC ' | grep -o -- '--set ram-host-floor=[^ ]*'; }

# _mem <MiB>: a /proc/meminfo whose MemTotal is that many MiB
_mem() {
  mkdir -p "$T/proc"
  printf 'MemTotal:       %s kB\nMemFree:          372264 kB\nMemAvailable:    4670872 kB\n' "$(($1 * 1024))" > "$T/proc/meminfo"
}

test_T182() {
  # iOS 27 (no guest.set): its floor, as before
  inner_phone
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=4960M' "$(_rf_floor)"
  assert_contains "$OUT" "memory: the engine takes --set ram-host-floor=4960M (Android keeps at least that much; iOS gets the rest, at most 90%)"
  # an "8 GB" phone: what leaves iOS 3 GiB
  inner_phone
  _mem 7263
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=4191M' "$(_rf_floor)"
  # macOS: its own floor (the engine takes the command line's over its set's xnuhost.conf)
  inner_phone
  _g_mac
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=6500M' "$(_rf_floor)"
  assert_contains "$OUT" "memory: the engine takes --set ram-host-floor=6500M (Android keeps at least that much; macOS gets the rest, at most 90%)"
  # a development build's ram-floor.dev still wins, and its line names macOS's floor as the default
  inner_phone
  _g_mac
  printf '%s\n' 3584M > "$STAGE/ram-floor.dev"
  chmod 600 "$STAGE/ram-floor.dev"
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=3584M' "$(_rf_floor)"
  assert_contains "$OUT" "a development floor of 3584M from /data/adb/asoft-ios/ram-floor.dev (the default is 6500M)"
  # a value that is not used: macOS's floor, and the line says so
  inner_phone
  _g_mac
  printf '%s\n' 99M > "$STAGE/ram-floor.dev"
  run_inner
  assert_rc 0
  assert_eq '--set ram-host-floor=6500M' "$(_rf_floor)"
  assert_contains "$OUT" "from 1536M to 8192M; it is not used"
}
reg T-182 inner_floor_by_system

test_T183() {
  # no /proc/meminfo: no row, no refusal (the engine decides)
  good_phone
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_not_contains "$OUT" "preflight memory"
  # the S25 Ultra (MemTotal 11113 MiB): iOS 27 gets 6144 MiB, after the free row
  good_phone
  _mem 11113
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  check_answer
  assert_contains "$OUT" "@@RESULT preflight free 11718
@@RESULT preflight memory 6144 4960 11113
@@RESULT preflight render full"
  # macOS there: 4608 MiB, what the engine gave it on 2026-12-14
  _g_mac
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_out_line "@@RESULT preflight memory 4608 6500 11113"
  # a development floor counts
  printf '%s\n' 4096M > "$STAGE/ram-floor.dev"
  chmod 600 "$STAGE/ram-floor.dev"
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_out_line "@@RESULT preflight memory 6912 4096 11113"
  rm -f "$STAGE/ram-floor.dev"
  # a 16 GB phone: macOS's share is the rest, not 90 %
  _mem 15000
  run_session --preflight bin/xnuhost 1 full
  assert_out_line "@@RESULT preflight memory 8448 6500 15000"
  # an "8 GB" phone: iOS 27 3072 MiB, as without root (#1222); macOS 1024 MiB at 7524, under 1 GiB below that: refused, one line
  _g_fresh
  _mem 7500
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_out_line "@@RESULT preflight memory 3072 4428 7500"
  # its ends: the first phone that gets it, the last one below, and where 4960M gives as much by itself
  for _v in "6911 1792 4960" "6912 3072 3840" "8031 3072 4959" "8032 3072 4960" "8288 3328 4960"; do
    set -- $_v
    _mem "$1"
    run_session --preflight bin/xnuhost 1 full
    assert_rc 0
    assert_out_line "@@RESULT preflight memory $2 $3 $1"
  done
  _mem 7500
  _g_mac
  run_session --preflight bin/xnuhost 1 full
  assert_rc 2
  check_answer
  assert_eq 1 "$(wc -l < "$OUTF" | tr -d ' ')"
  assert_contains "$OUT" "this phone has 7500 MiB of memory: Android keeps 6500M while macOS runs, which leaves macOS less than the 1 GiB the engine needs"
  _mem 7524
  run_session --preflight bin/xnuhost 1 full
  assert_rc 0
  assert_out_line "@@RESULT preflight memory 1024 6500 7524"
  # a "6 GB" phone: iOS 27 is refused too
  _g_fresh
  _mem 5800
  run_session --preflight bin/xnuhost 1 full
  assert_rc 2
  assert_contains "$OUT" "leaves iOS less than the 1 GiB"
  # the session repeats it before it changes anything
  _g_fresh
  _mem 5800
  run_session --session bin/xnuhost 1 full 600
  assert_rc 2
  assert_contains "$OUT" "refused: this phone has 5800 MiB of memory"
  assert_no_trace 'ctl\.stop'
}
reg T-183 preflight_memory
