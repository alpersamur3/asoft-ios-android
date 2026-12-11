# T-01 to T-05: format and hygiene of every script that exists in scripts/ (root, session, return, dev).
# They cover the scripts of the other authors as soon as those files are there.

test_T01() {
  _n=0
  for _f in $(script_files); do
    _n=$((_n + 1))
    _first=$(head -n 1 "$_f")
    assert_eq '#!/system/bin/sh' "$_first" "first line of $_f"
    if tr -d '\r' < "$_f" | cmp -s - "$_f"; then :; else fail "$_f contains a CR"; fi
    _last=$(tail -c 1 "$_f" | od -An -tx1)
    _last=$(printf '%s' $_last)
    assert_eq 0a "$_last" "last byte of $_f"
    if LC_ALL=C grep -q '[^ -~]' "$_f"; then
      LC_ALL=C grep -n '[^ -~]' "$_f" | head -3
      fail "$_f has a byte that is not printable ASCII (tabs and non-ASCII are not allowed)"
    fi
  done
  [ $_n -ge 2 ] || fail "found only $_n scripts"
  # the stubs are staged by put: same content rules
  for _f in "$TESTS"/stubs/*.sh; do
    assert_eq '#!/system/bin/sh' "$(head -n 1 "$_f")" "first line of $_f"
    if tr -d '\r' < "$_f" | cmp -s - "$_f"; then :; else fail "$_f contains a CR"; fi
  done
}
reg T-01 script_format portable

test_T02() {
  for _f in $(script_files); do
    for _s in "$SH" dash bash; do
      command -v "$_s" > /dev/null 2>&1 || continue
      "$_s" -n "$_f" 2> "$TW/syntax" || fail "$_s -n $_f: $(cat "$TW/syntax")"
    done
  done
}
reg T-02 syntax portable

test_T03() {
  _first=
  for _f in $(script_files); do
    if has_layer "$_f"; then
      layer_text "$_f" > "$TW/block"
      [ -s "$TW/block" ] || fail "the layer block of $_f is empty"
      if [ -z "$_first" ]; then
        _first=$_f
        cp "$TW/block" "$TW/block.first"
      elif ! cmp -s "$TW/block" "$TW/block.first"; then
        fail "the layer block of $_f differs from the one of $_first"
      fi
      if [ -n "${ASOFT_LAYER:-}" ] && [ -f "$ASOFT_LAYER" ]; then
        cmp -s "$TW/block" "$ASOFT_LAYER" || fail "the layer block of $_f is not layer.inc"
      fi
    else
      case $_f in */asoft_dev.sh) ;; *) fail "$_f has no LAYER-BEGIN / LAYER-END pair" ;; esac
    fi
    _l=$(lint_layer_calls "$_f")
    [ -z "$_l" ] || fail "$_f acts outside the layer:${EOL}$_l"
  done
  # the dev script has no block (R-13.1)
  if [ -f "$SCRIPTS/asoft_dev.sh" ] && has_layer "$SCRIPTS/asoft_dev.sh"; then fail "asoft_dev.sh must have no layer block"; fi
  [ -n "$_first" ] || fail "no script with a layer block"
}
reg T-03 layer_identity_and_lint portable

# R-1.6.22: Android's tr makes no range of two octal escapes, so no script gives tr a range that starts at one
test_T03t() {
  for _f in $(script_files) "$SCRIPTS/asoft_launcher.sh.in"; do
    [ -f "$_f" ] || continue
    _l=$(grep -nE '(^|[^A-Za-z_])tr [^#]*\\[0-7]{1,3}-' "$_f" | grep -vE '^[0-9]+:[[:space:]]*#' || true)
    [ -z "$_l" ] || fail "$_f gives tr a range from an octal escape:${EOL}$_l"
  done
  # the lint sees the form that failed on the phone, and takes the one that works there
  printf '%s\n' "  tr -c '\\11\\12\\40-\\176\\200-\\377' '?'" > "$TW/tr.bad"
  grep -qE '(^|[^A-Za-z_])tr [^#]*\\[0-7]{1,3}-' "$TW/tr.bad" || fail "the lint does not see an octal range"
  printf '%s\n' '  tr -c "$CLEAN_KEEP" ?' "  tr '\\0' '?'" "  tr -c ' -~' ' '" > "$TW/tr.good"
  if grep -qE '(^|[^A-Za-z_])tr [^#]*\\[0-7]{1,3}-' "$TW/tr.good"; then fail "the lint refuses a set without an octal range"; fi
  # what the set keeps: tab, LF, printable ASCII and the bytes above 127; a control byte, CR and DEL become ?
  good_phone
  printf 'inplace 5 a\tb \303\251 \001\r\177 z\n' > "$STAGE/return.outcome"
  run_root status
  assert_eq "$(printf '@@RESULT outcome inplace 5 a\tb \303\251 ??? z')" "$(grep '^@@RESULT outcome ' "$OUTF")" "the outcome row"
}
reg T-03t tr_sets_have_no_octal_ranges

# R-1.6.23: Android's regex (bionic, toybox's and busybox's grep, sed and awk on the phone) refuses a repetition count
# above 255 ("invalid repetition count(s)"), where glibc's takes it: an app's line was left out on the S25 that way
_rep_over() { grep -onE '(^|[^$])\{[0-9]+(,[0-9]*)?\}' "$1" | awk -F'[{},]' '{ for (i = 2; i <= NF; i++) if ($i + 0 > 255) { print; break } }'; }
test_T03r() {
  for _f in $(script_files) "$SCRIPTS/asoft_launcher.sh.in"; do
    [ -f "$_f" ] || continue
    _l=$(_rep_over "$_f")
    [ -z "$_l" ] || fail "$_f gives a regex a repetition count above 255:${EOL}$_l"
  done
  printf '%s\n' "  grep -E '^[0-9a-f]{40} app/[A-Za-z0-9.-]{1,200}/[ -~]{1,400}\$' x" > "$TW/rep.bad"
  [ -n "$(_rep_over "$TW/rep.bad")" ] || fail "the lint does not see {1,400}"
  printf '%s\n' "  grep -E '^[0-9a-f]{40} [a-z]{1,255}\$' x" '  echo "${10}" ${x}' > "$TW/rep.good"
  [ -z "$(_rep_over "$TW/rep.good")" ] || fail "the lint refuses counts of 255 and below"
}
reg T-03r regex_counts_fit_android portable

test_T04() {
  for _f in $(script_files); do
    _l=$(lint_forbidden "$_f")
    [ -z "$_l" ] || fail "$_f:${EOL}$_l"
  done
  # the layer's own text must obey the same rules (it has no marker lines, so all of it counts as code)
  if [ -n "${ASOFT_LAYER:-}" ] && [ -f "$ASOFT_LAYER" ]; then
    _l=$(lint_forbidden "$ASOFT_LAYER")
    [ -z "$_l" ] || fail "layer.inc:${EOL}$_l"
  fi
}
reg T-04 forbidden_constructs portable

# the lint finds what it is meant to find: an acting command behind exec, as an argument of xargs or inside
# sh -c "...", a special builtin with a redirection after && || ;, and arithmetic on sizes or with *
test_T04b() {
  cat > "$TW/bad.sh" <<'EOF'
#!/system/bin/sh
exec mount -o remount /x
exec env -i A=1 setsid foo
echo x | xargs reboot
xargs -n 1 kill
sh -c "sleep 1"
"$SH" -c 'a; setprop x y'
[ -f x ] && : > f
a || eval "x" 2> /dev/null
a; shift 2> /dev/null
n=$((ms * 2))
n=$((size_of + 1))
n=$((a * b))
ok=$((n + 1))
t=$(( $(now) - t0 ))
exec 3< f
exec env -i A=1 /data/runtime/bin/xnuhost
env -i kill 1
env -u HOME -i mount a b
nice -n 5 setsid foo
nice -10 reboot
eval "kill 1"
eval 'setprop a b'
busybox mount x y
/data/adb/ksu/bin/busybox setsid foo
env -i A=1 /data/runtime/bin/xnuhost
nice -n 5 ls
eval "echo hi"
busybox --list
EOF
  _nums() { sed 's/:.*//' | LC_ALL=C sort -un | tr '\n' ' '; }
  assert_eq "2 3 4 5 6 7 18 19 20 21 22 23 24 25 " "$(lint_layer_calls "$TW/bad.sh" | _nums)" "acting commands outside the layer"
  assert_eq "8 9 10 11 12 13 " "$(lint_forbidden "$TW/bad.sh" | _nums)" "special builtins and arithmetic"
  _l=$(lint_forbidden "$TW/bad.sh")
  assert_contains "$_l" 'special builtin : with a redirection'
  assert_contains "$_l" 'arithmetic'
}
reg T-04b lint_finds_the_bypasses portable

test_T05() {
  [ -f "$SCRIPTS/asoft_session.sh" ] || skip "no asoft_session.sh yet"
  # no list of phones in any script: a phone is accepted by the stage's port.conf alone (R-1.7, removed)
  for _g in $(script_files); do
    grep -q 'DEVICES-BEGIN\|DEVICES-END\|devices_list' "$_g" && fail "$_g still has a list of phones"
    _hits=$(grep -E '^[^#]*(SM-S9[0-9]{2}|e3q|pa3q|SM8[0-9]{3})' "$_g")
    [ -z "$_hits" ] || fail "$_g names a phone:${EOL}$_hits"
  done
}
reg T-05 no_list_of_phones portable
