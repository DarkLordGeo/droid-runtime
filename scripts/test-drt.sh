#!/usr/bin/env bash
# Test suite for the DroidRuntime helper (app/src/main/assets/drt.sh).
# Runs against an isolated temporary HOME, on a Linux host or inside Termux:
#   bash scripts/test-drt.sh [path/to/drt.sh]
set -u
DRT_SRC=$(realpath "${1:-$(dirname "$0")/../app/src/main/assets/drt.sh}")
T=$(mktemp -d "${TMPDIR:-/tmp}/drt-test.XXXXXX")
trap 'rm -rf "$T"' EXIT
export HOME="$T/home"; mkdir -p "$HOME"
drt() { bash "$DRT_SRC" "$@"; }

pass=0; fail=0
ok()   { pass=$((pass + 1)); printf '  ok   %s\n' "$1"; }
bad()  { fail=$((fail + 1)); printf '  FAIL %s\n       %s\n' "$1" "${2:-}"; }
expect_rc() { # name expected_rc cmd...
  local name=$1 want=$2; shift 2
  local out; out=$("$@" 2>&1); local rc=$?
  [ "$rc" = "$want" ] && ok "$name" || bad "$name" "rc=$rc want=$want: $(echo "$out" | head -n 3)"
}
expect_out() { # name pattern cmd...
  local name=$1 pat=$2; shift 2
  local out; out=$("$@" 2>&1)
  [[ "$out" =~ $pat ]] && ok "$name" || bad "$name" "output did not match /$pat/: $(echo "$out" | head -n 5)"
}
expect_line() { # name extended-regex cmd... : some output line must match
  local name=$1 pat=$2; shift 2
  local out; out=$("$@" 2>&1)
  grep -Eq -- "$pat" <<< "$out" && ok "$name" || bad "$name" "no line matched /$pat/: $(echo "$out" | head -n 5)"
}
wait_state() { # job state timeout_s
  for _ in $(seq 1 $(( $3 * 4 ))); do drt job-status "$1" | grep -Eq "^state=$2" && return 0; sleep 0.25; done; return 1
}

echo "== syntax and dispatch"
expect_rc  "bash -n parses" 0 bash -n "$DRT_SRC"
expect_out "version" '^drt=[0-9]+$' drt version
expect_rc  "unknown op rejected" 2 drt no-such-op
expect_rc  "empty op rejected" 2 drt

echo "== argument validation (nothing reaches a shell)"
for n in 'a;b' '$(id)' '../x' '-rf' 'a b' '' "$(printf 'x%.0s' {1..41})" '`id`' 'a|b'; do
  expect_rc "name rejected: '${n:0:12}'" 2 drt profile-create "$n"
done
[ ! -e "$HOME/.drt/profiles/a;b" ] && ok "no directory created for rejected name" || bad "rejected name created a directory"
for p in 80 1023 65536 abc 9222x ''; do expect_rc "port rejected: '$p'" 2 drt browser-start ok headless "$p" - -; done
for u in 'javascript:alert(1)' 'file:///etc/passwd' 'https://a b' "https://$(printf 'a%.0s' {1..2050})"; do
  expect_rc "url rejected: '${u:0:20}'" 2 drt browser-open ok "$u"
done
expect_rc  "mode rejected" 2 drt browser-start ok fullscreen 9222 - -
for p in 'Foo' 'a;rm' '-x' 'a b'; do expect_rc "package rejected: '$p'" 2 drt install job1 - "$p"; done
expect_rc  "repo rejected" 2 drt install job1 'x11-repo;id' chromium
expect_rc  "service rejected" 2 drt svc start sshd
expect_rc  "service action rejected" 2 drt svc reload nginx
expect_rc  "recipe rejected" 2 drt verify bash
expect_rc  "geometry rejected" 2 bash -c "PATH=\"$T/fakebin:\$PATH\" bash '$DRT_SRC' browser-start ok x11 9333 - - '1x1;id'"
expect_rc  "job-status size rejected" 2 drt job-status ok 1e9
[ -z "$(ls "$HOME/.drt/profiles")" ] && ok "rejected requests created no profiles" || bad "rejected requests created no profiles" "$(ls "$HOME/.drt/profiles")"

echo "== jobs"
expect_out "job-start returns pid" '^pid=[0-9]+' bash -c "echo 'echo hello; sleep 1; echo done; exit 3' | bash '$DRT_SRC' job-start j1"
expect_out "job is running" '^state=running' drt job-status j1
expect_rc  "duplicate job refused" 2 bash -c "echo true | bash '$DRT_SRC' job-start j1"
wait_state j1 done 10 && ok "job finishes" || bad "job finishes"
expect_out "exit code captured" 'exit=3' drt job-status j1
expect_out "stdout captured" 'hello.*done' drt job-status j1
expect_out "job args passed as argv" 'arg=\$\(id\);' bash -c "echo 'echo \"arg=\$1;\"' | bash '$DRT_SRC' job-start j2 '\$(id)' >/dev/null; sleep 1; bash '$DRT_SRC' job-status j2"
echo 'sleep 30' | drt job-start j3 >/dev/null
expect_out "long job running" '^state=running' drt job-status j3
expect_out "job-stop" 'stopped' drt job-stop j3
wait_state j3 done 6 && ok "stopped job reads as done" || bad "stopped job reads as done" "$(drt job-status j3 | head -3)"
expect_out "stopped job exit 143" 'exit=143' drt job-status j3
expect_out "unknown job" '^state=none' drt job-status nope

echo "== info and packages"
expect_out "info header" 'arch=.*cores=[0-9]+.*disk_avail_kb=[0-9]+' bash -c "bash '$DRT_SRC' info | tr '\n' ' '"
expect_out "info cpu sample non-negative" 'cpu_ticks_per_s=[0-9]+' drt info
expect_out "info lists own processes" 'proc\|[0-9]+\|[0-9]+\|' drt info

echo "== profiles"
expect_out "profile-create" 'created' drt profile-create p1
[ -d "$HOME/.drt/profiles/p1/data" ] && ok "profile data dir exists" || bad "profile data dir exists"
expect_line "status lists profile" '^profile\|p1\|stopped\|' drt status
expect_out "status lists services" 'svc\|postgresql\|' drt status
echo $$ > "$HOME/.drt/state/browser-p1.pid"   # a live pid that is not ours to delete
expect_rc  "running profile cannot be deleted" 2 drt profile-delete p1
echo 999999 > "$HOME/.drt/state/browser-p1.pid"
expect_line "dead pid reported as crashed" '^profile\|p1\|crashed\|' drt browser-status
expect_out "profile-delete" 'deleted' drt profile-delete p1
[ ! -e "$HOME/.drt/profiles/p1" ] && ok "profile removed" || bad "profile removed"
expect_rc  "browser-open needs a started profile" 2 drt browser-open p1 https://example.com

echo "== extensions"
if command -v jq >/dev/null && command -v unzip >/dev/null && command -v zip >/dev/null; then
  X="$T/ext"; mkdir -p "$X/pkg/_locales/en"
  echo '{"manifest_version":3,"name":"__MSG_appName__","version":"2.1","default_locale":"en","description":"d|e"}' > "$X/pkg/manifest.json"
  echo '{"appName":{"message":"Localized Name"}}' > "$X/pkg/_locales/en/messages.json"
  (cd "$X" && zip -qr ext.zip pkg)
  drt ext-upload begin demo >/dev/null
  b64=$(base64 -w0 "$X/ext.zip"); half=$(( ${#b64} / 2 ))
  printf '%s' "${b64:0:$half}" | drt ext-upload chunk demo >/dev/null
  printf '%s' "${b64:$half}" | drt ext-upload chunk demo >/dev/null
  expect_out "chunked upload installs" 'installed demo: Localized Name 2.1' drt ext-upload finish demo
  expect_line "ext-list resolves i18n, escapes |" '^ext\|demo\|Localized Name\|2.1\|3\|d/e\|$' drt ext-list
  printf 'not base64!!' | drt ext-upload chunk bad >/dev/null 2>&1
  expect_rc  "corrupt upload rejected" 2 drt ext-upload finish bad
  mkdir -p "$X/nomanifest"; (cd "$X" && zip -qr nm.zip nomanifest)
  drt ext-upload begin nm >/dev/null; base64 -w0 "$X/nm.zip" | drt ext-upload chunk nm >/dev/null
  expect_rc  "zip without manifest rejected" 2 drt ext-upload finish nm
  mkdir -p "$HOME/unpacked"; cp "$X/pkg/manifest.json" "$HOME/unpacked/"
  jq '.permissions = ["storage", "alarms"] | .host_permissions = ["https://api.github.com/*"] | .content_scripts = [{"matches": ["<all_urls>"], "js": ["c.js"]}]' \
    "$HOME/unpacked/manifest.json" > "$T/m2" && mv "$T/m2" "$HOME/unpacked/manifest.json"
  expect_out "install unpacked dir from home" 'installed dir1' drt ext-install-dir dir1 "$HOME/unpacked"
  expect_line "ext-list lists permissions" '^ext\|dir1\|.*\|<all_urls>,alarms,https://api.github.com/\*,storage$' drt ext-list
  expect_rc  "unpacked dir outside allowed roots rejected" 2 drt ext-install-dir dir2 /etc
  expect_rc  "symlink escape rejected" 2 bash -c "ln -s /etc '$HOME/link' && bash '$DRT_SRC' ext-install-dir dir3 '$HOME/link'"
  expect_rc  "browser-start with missing extension rejected" 2 bash -c "PATH=\"$T/fakebin:\$PATH\" bash '$DRT_SRC' browser-start p2 headless 9333 ghost -"
  printf '\x89PNG\r\n\x1a\nfakeicon' > "$HOME/.drt/extensions/dir1/i48.png"
  jq '.icons = {"16": "nope.png", "48": "/i48.png", "512": "huge.png"}' "$HOME/.drt/extensions/dir1/manifest.json" > "$T/m" && mv "$T/m" "$HOME/.drt/extensions/dir1/manifest.json"
  expect_out "ext-icon picks largest <=128 that exists" "^$(base64 -w0 "$HOME/.drt/extensions/dir1/i48.png")$" drt ext-icon dir1
  jq '.icons = {"48": "../../../../etc/hostname"}' "$HOME/.drt/extensions/dir1/manifest.json" > "$T/m" && mv "$T/m" "$HOME/.drt/extensions/dir1/manifest.json"
  expect_rc  "ext-icon refuses paths outside the extension" 2 drt ext-icon dir1
  expect_rc  "ext-call needs a started profile" 2 bash -c "echo '{\"type\":\"drt.describe\"}' | bash '$DRT_SRC' ext-call nope dir1"
  expect_rc  "ext-call rejects bad names" 2 bash -c "echo '{}' | bash '$DRT_SRC' ext-call 'a;b' dir1"
  mkdir -p "$HOME/.drt/reports/dir1"
  echo '{"id":"r1","kind":"manual","period":{"label":"2026-12-03 (so far)"},"generatedAt":1,"totals":{"followedInPeriod":4,"errors":1,"warnings":2}}' > "$HOME/.drt/reports/dir1/r1.json"
  expect_line "report-list summarises reports" '^report\|r1.json\|manual\|2026-12-03 \(so far\)\|1\|4\|1\|2$' drt report-list dir1
  expect_out "report-read returns the JSON" '"followedInPeriod":4' drt report-read dir1 r1.json
  expect_rc  "report-read rejects path tricks" 2 drt report-read dir1 ../../x.json
  expect_rc  "report-read unknown report" 2 drt report-read dir1 nope.json
  expect_out "ext-id is 32 chars a-p" '^[a-p]{32}$' drt ext-id dir1
  expect_out "ext-id is derived from path" "^$(printf '%s' "$(realpath "$HOME/.drt/extensions/dir1")" | sha256sum | cut -c1-32 | tr '0-9a-f' 'a-p')$" drt ext-id dir1
  expect_rc  "ext-id unknown extension" 2 drt ext-id ghost
  expect_rc  "ext-check needs a started profile" 2 drt ext-check nope dir1
  expect_rc  "ext-check rejects bad names" 2 drt ext-check 'a;b' dir1
  [ -s "$HOME/.drt/extensions/dir1/.drt-stamp" ] && ok "install writes a change stamp" || bad "install writes a change stamp"
  # Fake Chromium that exits at once: enough to exercise the pre-launch steps.
  # Both names: drt prefers chromium-browser, which a real install provides.
  mkdir -p "$T/fakebin"; for b in chromium chromium-browser; do printf '#!/bin/sh\nexit 0\n' > "$T/fakebin/$b"; chmod +x "$T/fakebin/$b"; done
  P="$HOME/.drt/profiles/sw/data/Default/Service Worker"
  PATH="$T/fakebin:$PATH" drt browser-start sw headless 9444 dir1 - >/dev/null 2>&1
  mkdir -p "$P"; touch "$P/marker"
  PATH="$T/fakebin:$PATH" drt browser-start sw headless 9444 dir1 - >/dev/null 2>&1
  [ -f "$P/marker" ] && ok "unchanged extension keeps the worker cache" || bad "unchanged extension keeps the worker cache"
  date +%s%N > "$HOME/.drt/extensions/dir1/.drt-stamp"
  PATH="$T/fakebin:$PATH" drt browser-start sw headless 9444 dir1 - >/dev/null 2>&1
  [ ! -e "$P" ] && ok "updated extension clears the worker cache" || bad "updated extension clears the worker cache"
  expect_out "ext-remove" 'removed' drt ext-remove demo
  ! drt ext-list | grep -q '^ext|demo|' && ok "removed extension gone" || bad "removed extension gone"
  expect_line "other extension still listed" '^ext\|dir1\|' drt ext-list
else
  echo "  skip extension tests (need jq, unzip, zip)"
fi

echo "== window mode"
# Only meaningful where Termux:X11's tool is absent; on a device running it would change real settings.
if command -v termux-x11-preference >/dev/null; then echo "  skip x11-prefs negative test (termux-x11-preference present)"
else expect_rc "x11-prefs needs Termux:X11 tooling" 2 drt x11-prefs; fi
grep -q "touchMode 3" "$DRT_SRC" && ok "x11-prefs sets direct touch (mode 3)" || bad "x11-prefs sets direct touch (mode 3)"
grep -q "<keyboard></keyboard>" "$DRT_SRC" && grep -q "<mouse></mouse>" "$DRT_SRC" && ok "openbox config has no input bindings" || bad "openbox config has no input bindings"

echo "== playwright"
expect_rc  "pw-run requires playwright" 2 bash -c "echo 'x' | bash '$DRT_SRC' pw-run pw1 9222"

echo
echo "$pass passed, $fail failed"
[ "$fail" = 0 ]
