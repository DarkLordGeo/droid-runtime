#!/data/data/com.termux/files/usr/bin/bash
# DroidRuntime helper. Deployed into $HOME/.drt/bin/drt by the DroidRuntime app.
#
# This is the ONLY entry point the app executes through Termux's RUN_COMMAND.
# Every operation is predefined below and every argument is validated, so UI
# input is never interpolated into a shell command line.
DRT_VERSION=27
set -u
P="${PREFIX:-/data/data/com.termux/files/usr}"
D="$HOME/.drt"
mkdir -p "$D/bin" "$D/logs" "$D/jobs" "$D/state" "$D/profiles" "$D/extensions" "$D/uploads" "$D/pw" "$D/lib" "$D/reports"

die() { echo "error: $*" >&2; exit 2; }
name_ok() { [[ "$1" =~ ^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$ ]] || die "invalid name: '$1'"; }
port_ok() { [[ "$1" =~ ^[0-9]{4,5}$ ]] && (( $1 >= 1024 && $1 <= 65535 )) || die "invalid port: '$1'"; }
# Bionic's regex engine rejects large {m,n} bounds, so check URL length separately.
url_ok() { (( ${#1} <= 2048 )) && [[ "$1" =~ ^(https?://|chrome://|about:)[^[:space:]]+$ ]]; }
pkg_ok() { [[ "$1" =~ ^[a-z0-9][a-z0-9+.-]*$ ]] || die "invalid package: '$1'"; }
alive() { [ -n "${1:-}" ] && kill -0 "$1" 2>/dev/null; }
has() { command -v "$1" >/dev/null 2>&1; }
readpid() { [ -f "$1" ] && head -n1 "$1" | tr -dc '0-9'; }

# Start a detached process in its own session so RUN_COMMAND returns immediately.
detach() { # log cmd...
  local log=$1; shift
  if has setsid; then setsid nohup "$@" </dev/null >>"$log" 2>&1 &
  else nohup "$@" </dev/null >>"$log" 2>&1 & fi
  echo $!
}

# Kill a pid and its process group.
kill_tree() {
  local pid=$1
  alive "$pid" || return 0
  kill -TERM -- "-$pid" 2>/dev/null; kill -TERM "$pid" 2>/dev/null
  for _ in 1 2 3 4 5 6 7 8 9 10; do alive "$pid" || return 0; sleep 0.5; done
  kill -KILL -- "-$pid" 2>/dev/null; kill -KILL "$pid" 2>/dev/null
}

# Termux's service stops itself (and Android then kills our detached processes) once it has no
# sessions, tasks or wake lock. Hold the wake lock while anything long-running is alive.
wake_hold() { has termux-wake-lock && termux-wake-lock >/dev/null 2>&1; true; }
wake_release() {
  local f
  for f in "$D"/state/*.pid; do [ -f "$f" ] && alive "$(readpid "$f")" && return 0; done
  for s in postgresql redis nginx; do alive "$(svc_pid "$s")" && return 0; done
  has termux-wake-unlock && termux-wake-unlock >/dev/null 2>&1; true
}

# Sum of utime+stime ticks of all processes visible to this uid.
cpu_ticks() { local f; for f in /proc/[0-9]*/stat; do [ -r "$f" ] && cat "$f"; done 2>/dev/null | awk '{sub(/^.*\) /,""); s+=$12+$13} END{print s+0}'; }

# ---------------------------------------------------------------- jobs
job_start() { # id [args...]  (job script on stdin)
  local id=$1; shift; name_ok "$id"
  local pid; pid=$(readpid "$D/state/$id.pid")
  alive "$pid" && die "job '$id' is already running (pid $pid)"
  cat > "$D/jobs/$id.sh"
  rm -f "$D/state/$id.exit"
  echo "[drt] job $id started $(date '+%F %T')" > "$D/logs/$id.log"
  wake_hold
  pid=$(detach /dev/null bash -c 'bash "$1" "${@:5}" >>"$2" 2>&1; echo $? > "$3"; rm -f "$4"; bash "$HOME/.drt/bin/drt" wake-release' _ \
        "$D/jobs/$id.sh" "$D/logs/$id.log" "$D/state/$id.exit" "$D/state/$id.pid" "$@")
  echo "$pid" > "$D/state/$id.pid"
  echo "pid=$pid"
}

job_status() { # id [bytes]
  local id=$1 n=${2:-8000}; name_ok "$id"; [[ "$n" =~ ^[0-9]{1,6}$ ]] || die "bad size"
  local pid; pid=$(readpid "$D/state/$id.pid")
  if alive "$pid"; then echo "state=running"
  elif [ -f "$D/state/$id.exit" ]; then echo "state=done"; echo "exit=$(tr -dc '0-9' < "$D/state/$id.exit")"
  elif [ -f "$D/logs/$id.log" ]; then echo "state=lost"
  else echo "state=none"; fi
  echo "pid=${pid:-}"
  echo "---"
  [ -f "$D/logs/$id.log" ] && tail -c "$n" "$D/logs/$id.log"
  return 0
}

job_stop() {
  name_ok "$1"
  local pid; pid=$(readpid "$D/state/$1.pid")
  kill_tree "$pid"
  # The wrapper is killed before it can record an exit code; record 143 (SIGTERM) so a
  # user-stopped job reads as finished rather than as lost.
  if [ -n "$pid" ] && [ ! -f "$D/state/$1.exit" ]; then echo 143 > "$D/state/$1.exit"; echo "[drt] stopped by user" >> "$D/logs/$1.log"; fi
  rm -f "$D/state/$1.pid"; wake_release; echo "stopped"
}

# ---------------------------------------------------------------- system
info() {
  echo "drt=$DRT_VERSION"
  echo "arch=$(uname -m)"
  echo "kernel=$(uname -r)"
  echo "termux_version=${TERMUX_VERSION:-}"
  echo "cores=$(nproc 2>/dev/null || echo 0)"
  df -k "$HOME" | awk 'NR==2{print "disk_total_kb="$2; print "disk_avail_kb="$4}'
  echo "drt_used_kb=$(du -sk "$D" 2>/dev/null | cut -f1)"
  echo "pkgs=$(dpkg-query -W -f='.\n' 2>/dev/null | wc -l)"
  local t1 t2; t1=$(cpu_ticks); sleep 1; t2=$(cpu_ticks)
  local dt=$((t2 - t1)); (( dt < 0 )) && dt=0   # a process exiting between samples can make this negative
  echo "cpu_ticks_per_s=$dt"
  echo "self=$$"
  echo "---"
  # Processes owned by Termux (Android hides other apps' processes). Builtins only: /proc lists
  # every pid on the device and forking per entry takes tens of seconds.
  local f pid ppid rss cmd line st
  for f in /proc/[0-9]*; do
    [ -r "$f/cmdline" ] || continue
    pid=${f#/proc/}
    [ "$pid" = "$$" ] && continue
    read -r st < "$f/stat" 2>/dev/null || continue
    st=${st##*) }; set -- $st; ppid=$2
    [ "$ppid" = "$$" ] && continue
    rss=0
    while read -r line; do [[ "$line" == VmRSS:* ]] && { set -- $line; rss=$2; break; }; done < "$f/status" 2>/dev/null
    cmd=$(tr '\0' ' ' < "$f/cmdline" 2>/dev/null)
    [ -z "$cmd" ] && continue
    echo "proc|$pid|$rss|${cmd:0:160}"
  done
  return 0
}

pkgs() { # pkg...
  for p in "$@"; do
    pkg_ok "$p"
    local v; v=$(dpkg-query -W -f='${db:Status-Abbrev}|${Version}' "$p" 2>/dev/null)
    case "$v" in ii*) echo "$p=${v#*|}";; *) echo "$p=";; esac
  done
}

# ---------------------------------------------------------------- install engine
install() { # jobid repos(comma|-) pkg...
  local id=$1 repos=$2; shift 2
  [ "$repos" = "-" ] || { IFS=, read -ra R <<< "$repos"; for r in "${R[@]}"; do pkg_ok "$r"; done; }
  (( $# > 0 )) || die "no packages"
  for p in "$@"; do pkg_ok "$p"; done
  echo 'exec bash "$HOME/.drt/bin/drt" _install "$@"' | job_start "$id" "$repos" "$@"
}

_install() {
  local repos=$1; shift
  export DEBIAN_FRONTEND=noninteractive
  # Recommended packages are skipped: e.g. openbox recommends a Qt6 settings GUI whose xdg-utils
  # dependency fails to configure in Termux and leaves dpkg half-configured.
  local APT=(apt-get -y --no-install-recommends -o Dpkg::Options::=--force-confold -o Dpkg::Options::=--force-confdef)
  local avail; avail=$(df -k "$HOME" | awk 'NR==2{print $4}')
  echo "[drt] arch: $(uname -m), free storage: $((avail / 1024)) MB"
  if (( avail < 400000 )); then echo "[drt] ERROR: less than 400 MB free storage"; exit 28; fi
  echo "[drt] step 1/6: updating package lists"
  "${APT[@]}" update || { echo "[drt] ERROR: apt update failed. Check network or run termux-change-repo."; exit 10; }
  # Termux is a rolling release: partial upgrades break dynamic linking (CANNOT LINK EXECUTABLE),
  # so always upgrade everything first. This also completes any interrupted install.
  echo "[drt] step 2/6: upgrading installed packages (Termux is a rolling release)"
  dpkg --configure -a || true
  "${APT[@]}" full-upgrade || { echo "[drt] ERROR: package upgrade failed"; exit 14; }
  echo "[drt] step 3/6: enabling repositories: $repos"
  if [ "$repos" != "-" ]; then
    IFS=, read -ra R <<< "$repos"
    "${APT[@]}" install "${R[@]}" || exit 11
    "${APT[@]}" update || exit 10
    "${APT[@]}" full-upgrade || exit 14
  fi
  echo "[drt] step 4/6: installing $*"
  "${APT[@]}" install "$@" || { echo "[drt] ERROR: package installation failed"; exit 12; }
  echo "[drt] step 5/6: finishing configuration"
  dpkg --configure -a || { echo "[drt] ERROR: some packages could not be configured"; exit 15; }
  echo "[drt] step 6/6: verifying"
  local bad=0
  for p in "$@"; do
    local v; v=$(dpkg-query -W -f='${db:Status-Abbrev}|${Version}' "$p" 2>/dev/null)
    case "$v" in ii*) echo "[drt] ok $p ${v#*|}";; *) echo "[drt] MISSING $p"; bad=1;; esac
  done
  (( bad == 0 )) || exit 13
  echo "[drt] success"
}

uninstall() { # jobid pkg...
  local id=$1; shift; for p in "$@"; do pkg_ok "$p"; done
  echo 'export DEBIAN_FRONTEND=noninteractive; echo "[drt] removing $*"; apt-get -y remove "$@" && apt-get -y autoremove && echo "[drt] success"' | job_start "$id" "$@"
}

chromium_bin() { for b in chromium-browser chromium; do has "$b" && { command -v "$b"; return 0; }; done; return 1; }

verify() { # recipe-id
  case "$1" in
    chromium) local b; b=$(chromium_bin) || die "chromium not installed"; "$b" --version 2>/dev/null | head -n1 ;;
    x11) dpkg-query -W -f='termux-x11 ${Version}\n' termux-x11-nightly 2>/dev/null | grep . || die "termux-x11-nightly not installed" ;;
    nodejs) echo "node $(node --version) / npm $(npm --version 2>/dev/null)" ;;
    python) python --version 2>&1 ;;
    postgresql) postgres --version ;;
    redis) redis-server --version ;;
    nginx) nginx -v 2>&1 ;;
    playwright) node --require "$D/pw/android-shim.cjs" -e "console.log('playwright-core ' + require('$D/pw/node_modules/playwright-core/package.json').version)" ;;
    *) die "unknown recipe $1" ;;
  esac
}

playwright_setup() { # jobid
  echo 'set -e
echo "[drt] step 1/2: installing nodejs"
DEBIAN_FRONTEND=noninteractive apt-get -y install nodejs
cd "$HOME/.drt/pw"
[ -f package.json ] || npm init -y >/dev/null
echo "[drt] step 2/2: npm install playwright-core (driver only, browsers are not downloaded)"
PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 npm install --no-fund --no-audit playwright-core
echo "Object.defineProperty(process, '"'"'platform'"'"', { value: '"'"'linux'"'"' });" > android-shim.cjs
echo "[drt] success"' | job_start "$1"
}

# ---------------------------------------------------------------- services
svc_pid() {
  case "$1" in
    postgresql) readpid "$P/var/lib/postgresql/postmaster.pid" ;;
    redis) readpid "$D/state/redis.pid" ;;
    # Termux builds nginx with --pid-path=$PREFIX/tmp/nginx.pid; fall back to the master process.
    nginx) local n; n=$(readpid "$P/tmp/nginx.pid"); [ -n "$n" ] || n=$(pgrep -o -x nginx 2>/dev/null); echo "$n" ;;
  esac
}
svc_log() {
  case "$1" in
    postgresql) echo "$D/logs/postgresql.log" ;;
    redis) echo "$D/logs/redis.log" ;;
    nginx) echo "$P/var/log/nginx/error.log" ;;
    *) die "no log for $1" ;;
  esac
}
svc() { # action id
  local a=$1 s=$2
  case "$s" in postgresql|redis|nginx) ;; *) die "unknown service $s";; esac
  case "$a" in
    start)
      alive "$(svc_pid "$s")" && { echo "already running"; return 0; }
      wake_hold
      case "$s" in
        postgresql)
          local data="$P/var/lib/postgresql"
          if [ ! -f "$data/PG_VERSION" ]; then echo "initialising database cluster"; mkdir -p "$data"; initdb -D "$data" || exit 1; fi
          pg_ctl -D "$data" -l "$D/logs/postgresql.log" -w start ;;
        redis) redis-server --daemonize yes --pidfile "$D/state/redis.pid" --logfile "$D/logs/redis.log" --dir "$D/state" ;;
        nginx) mkdir -p "$P/var/log/nginx" "$P/tmp"; nginx ;;
      esac
      sleep 1; alive "$(svc_pid "$s")" || { echo "service did not stay up; see logs"; tail -n 20 "$(svc_log "$s")" 2>/dev/null; exit 1; }
      echo "started" ;;
    stop)
      case "$s" in
        postgresql) pg_ctl -D "$P/var/lib/postgresql" -m fast -w stop ;;
        redis) redis-cli shutdown 2>/dev/null || kill_tree "$(svc_pid redis)" ;;
        nginx) nginx -s quit 2>/dev/null || kill_tree "$(svc_pid nginx)" ;;
      esac
      for _ in 1 2 3 4 5 6 7 8 9 10; do alive "$(svc_pid "$s")" || { wake_release; echo "stopped"; return 0; }; sleep 0.5; done
      die "service still running" ;;
    logs) tail -c 12000 "$(svc_log "$s")" 2>/dev/null; [ "$s" = nginx ] && { echo "--- access.log"; tail -c 4000 "$P/var/log/nginx/access.log" 2>/dev/null; }; return 0 ;;
    *) die "unknown action $a" ;;
  esac
}

# One line per service: svc|id|state|pid|rss_kb
svc_status() {
  for s in postgresql redis nginx; do
    local pid; pid=$(svc_pid "$s")
    if alive "$pid"; then
      local rss; rss=$(ps -o rss= -p "$pid" --ppid "$pid" 2>/dev/null | awk '{s+=$1} END{print s+0}')
      echo "svc|$s|running|$pid|$rss"
    elif [ -n "$pid" ]; then echo "svc|$s|crashed|$pid|0"
    else echo "svc|$s|stopped||0"; fi
  done
}

# ---------------------------------------------------------------- browser
x11_running() { pgrep -f 'com.termux.x11' >/dev/null 2>&1 || pgrep -x termux-x11 >/dev/null 2>&1; }

# Window mode runs Openbox purely as a layout manager: every window maximized, no decorations and
# no key or mouse bindings, so it never intercepts input. It resizes Chromium when the X screen
# changes size (soft keyboard shown, rotation).
openbox_ensure() {
  has openbox || return 1
  cat > "$D/openbox-rc.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<openbox_config xmlns="http://openbox.org/3.4/rc">
  <focus><focusNew>yes</focusNew><followMouse>no</followMouse></focus>
  <placement><policy>Smart</policy></placement>
  <theme><name>Clearlooks</name><titleLayout></titleLayout><keepBorder>no</keepBorder><animateIconify>no</animateIconify></theme>
  <desktops><number>1</number></desktops>
  <margins><top>0</top><bottom>0</bottom><left>0</left><right>0</right></margins>
  <keyboard></keyboard>
  <mouse></mouse>
  <applications>
    <application class="*"><decor>no</decor><maximized>true</maximized><focus>yes</focus></application>
  </applications>
</openbox_config>
XML
  local pid; pid=$(readpid "$D/state/openbox.pid")
  if ! alive "$pid"; then
    pid=$(DISPLAY=:0 detach "$D/logs/openbox.log" openbox --config-file "$D/openbox-rc.xml")
    echo "$pid" > "$D/state/openbox.pid"
    sleep 1
  fi
  alive "$(readpid "$D/state/openbox.pid")"
}

# Termux:X11 defaults to trackpad emulation: a finger drag moves a relative mouse cursor and a tap
# clicks wherever that cursor is, not where the finger is. Direct touch sends real XInput2 touch
# events, which Chromium handles natively (tap where touched, finger scrolling, touch selection).
# The extra-keys bar becomes a browser control bar. Values are constants; nothing comes from the UI.
X11_BAR="[[{macro: 'ALT LEFT', display: '◀'}, {macro: 'ALT RIGHT', display: '▶'}, {key: 'F5', display: '⟳'}, {macro: 'CTRL l', display: 'URL'}, {macro: 'CTRL t', display: '+Tab'}, {key: 'TAB', display: '⇥'}, 'KEYBOARD', {key: 'EXIT', display: 'Exit'}]]"
x11_prefs() {
  has termux-x11-preference || die "Termux:X11 package is not installed"
  # The tool needs the Termux:X11 activity alive and otherwise hangs, hence the timeout.
  # On Android 14+ the key:value argument form cuts values at their first ':', so the bar (which
  # contains colons) goes through the tool's stdin form, the one used to restore a preference dump.
  printf '"%s"="%s"\n' touchMode 3 showAdditionalKbd true additionalKbdVisible true extra_keys_config "$X11_BAR" \
    | timeout 20 termux-x11-preference || die "Termux:X11 did not accept the settings (is its window open?)"
  timeout 20 termux-x11-preference list | grep -q "^\"touchMode\"=\"Direct touch\"" || die "touch mode was not applied"
}

browser_start() { # profile mode port exts(comma|-) url(-) [WxH@scale]
  local prof=$1 mode=$2 port=$3 exts=$4 url=$5 geom=${6:-}
  name_ok "$prof"; port_ok "$port"
  case "$mode" in headless|x11) ;; *) die "bad mode";; esac
  [ "$url" = "-" ] || url_ok "$url" || die "bad url"
  # Validate every argument before touching disk so a rejected request leaves no trace.
  local gw="" gh="" gs=""
  if [ -n "$geom" ]; then
    [[ "$geom" =~ ^([0-9]{3,4})x([0-9]{3,4})@([1-3](\.[0-9]{1,2})?)$ ]] || die "bad geometry"
    gw=${BASH_REMATCH[1]} gh=${BASH_REMATCH[2]} gs=${BASH_REMATCH[3]}
  fi
  local list="" e
  if [ "$exts" != "-" ]; then
    IFS=, read -ra E <<< "$exts"
    for e in "${E[@]}"; do
      name_ok "$e"; [ -f "$D/extensions/$e/manifest.json" ] || die "extension '$e' is not installed"
      list="${list:+$list,}$D/extensions/$e"
    done
  fi
  local bin; bin=$(chromium_bin) || die "Chromium is not installed"
  local dir="$D/profiles/$prof"
  local pid; pid=$(readpid "$D/state/browser-$prof.pid")
  alive "$pid" && die "profile '$prof' is already running (pid $pid)"
  # A Chromium on this profile's data dir without a pid file is unmanaged (e.g. its pid file was
  # lost). It can't pick up changed extensions or flags, and two Chromiums can't share a data dir,
  # so stop it and start fresh.
  local orphan; orphan=$(pgrep -o -f -- "--user-data-dir=$dir/data" 2>/dev/null)
  if alive "$orphan"; then
    echo "[drt] stopping unmanaged Chromium (pid $orphan) on this profile" >> "$D/logs/browser-$prof.log.pre"
    kill -TERM "$orphan" 2>/dev/null; for _ in $(seq 1 16); do alive "$orphan" || break; sleep 0.5; done
    kill_tree "$orphan"
  fi
  curl -s -m 1 "http://127.0.0.1:$port/json/version" >/dev/null 2>&1 && die "port $port is already in use"
  mkdir -p "$dir/data"
  # Chromium keeps an extension's service-worker script registered in the profile and does not
  # always replace it when an unpacked extension's files change, so updated extensions would keep
  # running old background code. When any loaded extension changed since this profile last
  # started, drop the profile's service-worker cache (sites re-register theirs on next visit).
  local stamps="" e2
  if [ "$exts" != "-" ]; then
    for e2 in "${E[@]}"; do stamps+="$e2=$(cat "$D/extensions/$e2/.drt-stamp" 2>/dev/null)"$'\n'; done
  fi
  if [ -n "$stamps" ] && [ "$stamps" != "$(cat "$dir/ext-stamps" 2>/dev/null)"$'\n' ]; then
    # Also on the first start with recorded stamps: an older profile may already hold stale workers.
    if [ -d "$dir/data/Default/Service Worker" ]; then
      rm -rf "$dir/data/Default/Service Worker"
      echo "[drt] extensions changed; cleared cached service workers" >> "$D/logs/browser-$prof.log.pre"
    fi
    printf '%s' "$stamps" > "$dir/ext-stamps"
  fi
  local flags=(--user-data-dir="$dir/data" --no-first-run --no-default-browser-check --disable-dev-shm-usage --hide-crash-restore-bubble
               --password-store=basic --remote-debugging-port="$port")
  [ -n "$list" ] && flags+=(--load-extension="$list")
  local log="$D/logs/browser-$prof.log"
  echo "[drt] $(date '+%F %T') starting $prof mode=$mode port=$port" > "$log"
  [ -f "$log.pre" ] && { cat "$log.pre" >> "$log"; rm -f "$log.pre"; }
  if [ "$mode" = headless ]; then
    flags+=(--headless=new --remote-debugging-address=127.0.0.1)
  else
    has termux-x11 || die "Termux:X11 package (termux-x11-nightly) is not installed"
    if ! x11_running; then
      detach "$D/logs/x11.log" termux-x11 :0 -ac >/dev/null
      sleep 2
    fi
    export DISPLAY=:0
    # No window manager runs inside Termux:X11, so size the window to the display explicitly.
    if openbox_ensure; then
      # Use the (decoration-less) system frame so Chromium doesn't draw desktop min/max/close buttons.
      local prefs="$dir/data/Default/Preferences"
      if [ -f "$prefs" ] && has jq; then
        jq '.browser.custom_chrome_frame = false' "$prefs" > "$prefs.drt" 2>/dev/null && mv "$prefs.drt" "$prefs" || rm -f "$prefs.drt"
      else mkdir -p "$dir/data/Default"; [ -f "$prefs" ] || echo '{"browser":{"custom_chrome_frame":false}}' > "$prefs"; fi
      flags+=(--start-maximized)
      [ -n "$gs" ] && flags+=(--force-device-scale-factor="$gs")
    elif [ -n "$gw" ]; then flags+=(--window-position=0,0 --window-size="$gw,$gh" --force-device-scale-factor="$gs")
    else flags+=(--start-maximized); fi
  fi
  [ "$url" = "-" ] || flags+=("$url")
  echo "[drt] $bin ${flags[*]}" >> "$log"
  wake_hold
  pid=$(detach "$log" "$bin" "${flags[@]}")
  echo "$pid" > "$D/state/browser-$prof.pid"
  echo "$mode $port" > "$D/state/browser-$prof.meta"
  echo "pid=$pid"
  for _ in $(seq 1 30); do
    if curl -s -m 1 "http://127.0.0.1:$port/json/version" | grep -o '"Browser": *"[^"]*"' ; then echo "cdp=ok"; return 0; fi
    alive "$pid" || { echo "cdp=dead"; tail -n 25 "$log"; exit 1; }
    sleep 0.5
  done
  echo "cdp=pending"
}

browser_stop() {
  name_ok "$1"; local pid; pid=$(readpid "$D/state/browser-$1.pid")
  # SIGTERM to the browser process alone lets Chromium flush the profile and exit cleanly;
  # the whole process group is only killed if it does not exit in time.
  if alive "$pid"; then kill -TERM "$pid" 2>/dev/null; for _ in $(seq 1 16); do alive "$pid" || break; sleep 0.5; done; fi
  kill_tree "$pid"; rm -f "$D/state/browser-$1.pid"; wake_release; echo "stopped"; }

# profile|name|state|pid|mode|port|rss_kb|size_kb|cdp
browser_status() {
  local d
  for d in "$D"/profiles/*/; do
    [ -d "$d" ] || continue
    local n; n=$(basename "$d")
    local pid; pid=$(readpid "$D/state/browser-$n.pid")
    local mode="" port=""; [ -f "$D/state/browser-$n.meta" ] && read -r mode port < "$D/state/browser-$n.meta"
    local st=stopped rss=0 cdp=no
    if alive "$pid"; then
      st=running
      rss=$(ps -e -o rss=,args= 2>/dev/null | grep -F -- "--user-data-dir=$d" | grep -v grep | awk '{s+=$1} END{print s+0}')
      curl -s -m 1 "http://127.0.0.1:$port/json/version" >/dev/null 2>&1 && cdp=yes
    elif [ -n "$pid" ]; then st=crashed; fi
    echo "profile|$n|$st|$pid|$mode|$port|$rss|$(du -sk "$d" 2>/dev/null | cut -f1)|$cdp"
  done
}

browser_open() { # profile url : opens a tab in a running profile through the DevTools HTTP API
  name_ok "$1"; url_ok "$2" || die "bad url"
  local mode port; read -r mode port < "$D/state/browser-$1.meta" 2>/dev/null || die "profile has not been started"
  alive "$(readpid "$D/state/browser-$1.pid")" || die "profile is not running"
  curl -s -m 5 -X PUT "http://127.0.0.1:$port/json/new?$2" | grep -o '"url": *"[^"]*"' || die "DevTools did not accept the request"
}

profile_delete() {
  name_ok "$1"; alive "$(readpid "$D/state/browser-$1.pid")" && die "stop the profile first"
  rm -rf "${D:?}/profiles/$1" "$D/state/browser-$1".* "$D/logs/browser-$1.log"; echo "deleted"
}

# ---------------------------------------------------------------- extensions
ext_field() { # dir field
  local dir=$1 v; v=$(jq -r ".$2 // empty" "$dir/manifest.json" 2>/dev/null)
  if [[ "$v" =~ ^__MSG_(.+)__$ ]]; then
    local key=${BASH_REMATCH[1]} loc; loc=$(jq -r '.default_locale // "en"' "$dir/manifest.json")
    local m; m=$(jq -r --arg k "$key" 'to_entries[] | select(.key|ascii_downcase == ($k|ascii_downcase)) | .value.message' "$dir/_locales/$loc/messages.json" 2>/dev/null | head -n1)
    [ -n "$m" ] && v=$m
  fi
  # Fields are '|'-separated on output, so escape '|' and fold newlines; no trailing newline/space.
  v=${v//|//}; v=${v//$'\n'/ }; printf '%s\n' "${v:0:200}"
}

ext_list() { # ext|dir|name|version|manifest_version|description|permissions(comma-separated)
  local d perms
  for d in "$D"/extensions/*/; do
    [ -f "$d/manifest.json" ] || continue
    # API permissions, host permissions and content-script matches: what the extension can touch.
    perms=$(jq -r '[(.permissions // [])[], (.host_permissions // [])[], ((.content_scripts // [])[] | (.matches // [])[])]
                   | map(select(type == "string")) | unique | join(",")' "$d/manifest.json" 2>/dev/null | tr -d '|\n' | cut -c1-1000)
    echo "ext|$(basename "$d")|$(ext_field "$d" name)|$(ext_field "$d" version)|$(ext_field "$d" manifest_version)|$(ext_field "$d" description)|$perms"
  done
}

ext_profile() { # profile -> pext|id|name|version
  name_ok "$1"
  local m
  for m in "$D/profiles/$1/data/Default/Extensions"/*/*/manifest.json; do
    [ -f "$m" ] || continue
    local d; d=$(dirname "$m")
    echo "pext|$(basename "$(dirname "$d")")|$(ext_field "$d" name)|$(ext_field "$d" version)"
  done
}

ext_place() { # name srcdir
  local name=$1 src=$2 root
  root=$(dirname "$(find "$src" -maxdepth 3 -name manifest.json | head -n1)" 2>/dev/null)
  [ -n "$root" ] && [ -f "$root/manifest.json" ] || die "no manifest.json found in package"
  jq -e '.manifest_version' "$root/manifest.json" >/dev/null || die "manifest.json is invalid"
  rm -rf "${D:?}/extensions/$name"; mkdir -p "$D/extensions"
  cp -r "$root" "$D/extensions/$name"
  date +%s%N > "$D/extensions/$name/.drt-stamp"
  echo "installed $name: $(ext_field "$D/extensions/$name" name) $(ext_field "$D/extensions/$name" version)"
}

ext_upload() { # begin|chunk|finish name
  name_ok "$2"; local f="$D/uploads/$2"
  case "$1" in
    begin) rm -f "$f.b64" "$f.zip"; rm -rf "$f.d"; : > "$f.b64"; echo ok ;;
    chunk) cat >> "$f.b64"; echo "bytes=$(wc -c < "$f.b64")" ;;
    finish)
      has unzip || die "unzip is not installed (run environment setup)"
      base64 -d "$f.b64" > "$f.zip" || die "upload is corrupt"
      mkdir -p "$f.d"
      unzip -q -o "$f.zip" -d "$f.d"; local rc=$?
      (( rc <= 1 )) || die "unzip failed ($rc)"
      ext_place "$2" "$f.d"; rm -rf "$f.b64" "$f.zip" "$f.d" ;;
    *) die "bad upload action" ;;
  esac
}

ext_install_dir() { # name path
  name_ok "$1"
  local real; real=$(realpath -e -- "$2" 2>/dev/null) || die "path does not exist: $2"
  case "$real" in "$HOME"/*|/storage/emulated/0/*|/sdcard/*) ;; *) die "path must be inside Termux home or shared storage";; esac
  [ -d "$real" ] || die "not a directory"
  ext_place "$1" "$real"
}

# Chromium's id for an unpacked extension: sha256 of the manifest "key" (DER) when present,
# otherwise of the absolute directory path; first 32 hex digits mapped 0-f -> a-p.
ext_id() {
  local dir=$1 key hex
  key=$(jq -r '.key // empty' "$dir/manifest.json" 2>/dev/null)
  if [ -n "$key" ]; then hex=$(printf '%s' "$key" | base64 -d 2>/dev/null | sha256sum | cut -c1-32)
  else hex=$(printf '%s' "$(realpath "$dir")" | sha256sum | cut -c1-32); fi
  echo "$hex" | tr '0-9a-f' 'a-p'
}

# Verifies an extension is really loaded in a running profile, using the DevTools HTTP API:
# its service worker / background page is alive, and one of its pages opens and renders.
ext_check() { # profile extdir
  name_ok "$1"; name_ok "$2"
  local dir="$D/extensions/$2"
  [ -f "$dir/manifest.json" ] || die "extension '$2' is not installed"
  local mode port; read -r mode port < "$D/state/browser-$1.meta" 2>/dev/null || die "profile has not been started"
  alive "$(readpid "$D/state/browser-$1.pid")" || die "profile is not running"
  local id; id=$(ext_id "$dir")
  local base="http://127.0.0.1:$port" list
  list=$(curl -s -m 5 "$base/json/list") || die "DevTools is not responding"
  echo "id=$id"
  echo "name=$(ext_field "$dir" name)"
  echo "version=$(ext_field "$dir" version)"
  local n; n=$(jq --arg p "chrome-extension://$id/" '[.[] | select(.url | startswith($p))] | length' <<< "$list")
  echo "targets=$n"
  echo "worker=$(jq -r --arg p "chrome-extension://$id/" '[.[] | select((.type == "service_worker" or .type == "background_page") and (.url | startswith($p)))] | if length > 0 then "yes" else "no" end' <<< "$list")"
  # Universal "is it loaded" test, also for extensions with no worker or pages (content scripts
  # only): Chromium serves chrome-extension://<id>/manifest.json only for a loaded extension and
  # shows chrome-error:// otherwise.
  local mt murl
  mt=$(curl -s -m 5 -X PUT "$base/json/new?chrome-extension://$id/manifest.json" | jq -r '.id // empty' 2>/dev/null)
  if [ -n "$mt" ]; then
    sleep 1.5
    murl=$(curl -s -m 5 "$base/json/list" | jq -r --arg i "$mt" '.[] | select(.id == $i) | .url' 2>/dev/null)
    curl -s -m 5 "$base/json/close/$mt" >/dev/null
  fi
  [[ "${murl:-}" == "chrome-extension://$id/"* ]] && echo "loaded=yes" || echo "loaded=no"
  # Pick a page to render: options page, action popup, or the first HTML file in the package root.
  local page; page=$(jq -r '.options_ui.page // .options_page // .action.default_popup // .browser_action.default_popup // empty' "$dir/manifest.json")
  [ -n "$page" ] || page=$(cd "$dir" && ls *.html 2>/dev/null | head -n1)
  if [ -n "$page" ]; then
    page=${page#/}
    echo "page=$page"
    local t tid title
    t=$(curl -s -m 5 -X PUT "$base/json/new?chrome-extension://$id/$page") || true
    tid=$(jq -r '.id // empty' <<< "$t" 2>/dev/null)
    sleep 3
    title=$(curl -s -m 5 "$base/json/list" | jq -r --arg i "$tid" '.[] | select(.id == $i) | .title' 2>/dev/null)
    echo "page_title=$(printf '%s' "$title" | tr '|\n' '/ ' | cut -c1-120)"
    [ -n "$tid" ] && curl -s -m 5 "$base/json/close/$tid" >/dev/null
  else echo "page="; fi
  echo "---"
  jq -r --arg p "chrome-extension://$id/" '.[] | select(.url | startswith($p)) | "target|\(.type)|\(.url)"' <<< "$list"
}

# Prints the extension's own icon (largest declared size up to 128px) as base64.
ext_icon() {
  name_ok "$1"; local dir="$D/extensions/$1"
  [ -f "$dir/manifest.json" ] || die "extension '$1' is not installed"
  local f
  f=$(jq -r '[(.icons // {}), (.action.default_icon // {} | if type == "string" then {"16": .} else . end)]
      | add | to_entries | map(select((.key | tonumber? // 0) <= 128)) | sort_by(.key | tonumber? // 0) | last | .value // empty' "$dir/manifest.json")
  f=${f#/}
  [ -n "$f" ] && [ -f "$dir/$f" ] || die "no icon"
  case "$(realpath "$dir/$f")" in "$(realpath "$dir")"/*) ;; *) die "icon outside extension";; esac
  [ "$(wc -c < "$dir/$f")" -le 262144 ] || die "icon too large"
  base64 -w0 "$dir/$f"
}

# ---------------------------------------------------------------- extension bridge
# Talks to an extension's service worker through Chromium's DevTools protocol (127.0.0.1 only)
# and calls globalThis.droidRuntimeBridge(message). The message comes from stdin so secrets
# (e.g. an API token the user typed) never appear in arguments, logs or files.
write_cdp_client() {
  cat > "$D/lib/cdp-call.mjs" <<'JS'
const [port, extId, page] = process.argv.slice(2);
const fail = (m) => { process.stdout.write(JSON.stringify({ ok: false, error: m })); process.exit(3); };
let input = "";
for await (const c of process.stdin) input += c;
let msg; try { msg = JSON.parse(input); } catch { fail("invalid request"); }
if (!msg || typeof msg.type !== "string" || !msg.type.startsWith("drt.")) fail("only drt.* messages are allowed");
const base = `http://127.0.0.1:${port}`;
let ver; try { ver = await (await fetch(base + "/json/version")).json(); } catch { fail("the browser profile is not responding"); }
const ws = new WebSocket(ver.webSocketDebuggerUrl);
await new Promise((res) => { ws.onopen = res; ws.onerror = () => fail("could not connect to DevTools"); });
let seq = 0; const pending = new Map();
ws.onmessage = (e) => { const m = JSON.parse(e.data); const p = pending.get(m.id); if (!p) return; pending.delete(m.id); m.error ? p.rej(new Error(m.error.message)) : p.res(m.result); };
const send = (method, params = {}, sessionId) => new Promise((res, rej) => {
  const id = ++seq; pending.set(id, { res, rej }); ws.send(JSON.stringify({ id, method, params, ...(sessionId ? { sessionId } : {}) }));
});
const prefix = `chrome-extension://${extId}/`;
const worker = async () => (await send("Target.getTargets")).targetInfos.find((t) => t.type === "service_worker" && t.url.startsWith(prefix));
const timer = setTimeout(() => fail("timed out waiting for the extension"), 60000);
let w = await worker(), tab = null;
try {
  // MV3 workers stop when idle; opening one of the extension's pages wakes it.
  if (!w && page) {
    tab = (await send("Target.createTarget", { url: prefix + page, background: true })).targetId;
    for (let i = 0; i < 40 && !w; i++) { await new Promise((r) => setTimeout(r, 250)); w = await worker(); }
  }
  if (!w) fail("the extension's background worker is not running (is the extension enabled in this profile?)");
  const { sessionId } = await send("Target.attachToTarget", { targetId: w.targetId, flatten: true });
  const r = await send("Runtime.evaluate", {
    expression: `globalThis.droidRuntimeBridge ? globalThis.droidRuntimeBridge(${JSON.stringify(msg)}) : ({ ok: false, error: "This extension doesn't offer DroidRuntime settings" })`,
    awaitPromise: true, returnByValue: true,
  }, sessionId);
  if (r.exceptionDetails) fail("the extension raised an error: " + (r.exceptionDetails.exception?.description ?? r.exceptionDetails.text).split("\n")[0]);
  process.stdout.write(JSON.stringify(r.result.value ?? { ok: false, error: "no response" }));
} finally {
  clearTimeout(timer);
  if (tab) await send("Target.closeTarget", { targetId: tab }).catch(() => {});
  ws.close();
}
process.exit(0);
JS
}

ext_call() { # profile extdir  (JSON message on stdin)
  name_ok "$1"; name_ok "$2"
  local dir="$D/extensions/$2"
  [ -f "$dir/manifest.json" ] || die "extension '$2' is not installed"
  has node || die "Node.js is not installed. Install it on the Services screen."
  local mode port; read -r mode port < "$D/state/browser-$1.meta" 2>/dev/null || die "profile has not been started"
  alive "$(readpid "$D/state/browser-$1.pid")" || die "profile is not running"
  local page; page=$(jq -r '.options_ui.page // .options_page // .action.default_popup // empty' "$dir/manifest.json")
  [ -n "$page" ] || page=$(cd "$dir" && ls *.html 2>/dev/null | head -n1)
  write_cdp_client
  node "$D/lib/cdp-call.mjs" "$port" "$(ext_id "$dir")" "${page#/}"
}

report_sync() { # profile extdir : copies the extension's reports into ~/.drt/reports/<ext>/
  name_ok "$1"; name_ok "$2"
  local out; out=$(echo '{"type":"drt.reports"}' | ext_call "$1" "$2") || { echo "$out"; exit 1; }
  jq -e '.ok == true' <<< "$out" >/dev/null || die "$(jq -r '.error // "the extension returned an error"' <<< "$out")"
  local dir="$D/reports/$2" n=0 id
  mkdir -p "$dir"
  while IFS= read -r line; do
    id=$(jq -r '.id' <<< "$line" | tr -cd 'A-Za-z0-9_-' | cut -c1-80)
    [ -n "$id" ] || continue
    [ -f "$dir/$id.json" ] && continue
    jq . <<< "$line" > "$dir/$id.json"; n=$((n + 1))
  done < <(jq -c '.data[]' <<< "$out")
  echo "new=$n"
  echo "total=$(ls "$dir"/*.json 2>/dev/null | wc -l)"
}

# report|file|kind|label|generatedAt|followedInPeriod|errors|warnings   (newest first)
report_list() {
  name_ok "$1"; local f
  for f in $(ls -1 "$D/reports/$1"/*.json 2>/dev/null | sort -r); do
    jq -r --arg f "$(basename "$f")" '"report|\($f)|\(.kind)|\(.period.label)|\(.generatedAt)|\(.totals.followedInPeriod)|\(.totals.errors)|\(.totals.warnings)"' "$f" 2>/dev/null
  done
  return 0
}

report_read() {
  name_ok "$1"; [[ "$2" =~ ^[A-Za-z0-9_-]{1,80}\.json$ ]] || die "bad report name"
  [ -f "$D/reports/$1/$2" ] || die "report not found"
  cat "$D/reports/$1/$2"
}

ext_remove() { name_ok "$1"; rm -rf "${D:?}/extensions/$1"; echo removed; }

# ---------------------------------------------------------------- playwright
pw_run() { # jobid port  (user code on stdin)
  local id=$1 port=$2; name_ok "$id"; port_ok "$port"
  [ -f "$D/pw/node_modules/playwright-core/package.json" ] || die "Playwright is not installed"
  # playwright-core refuses process.platform == "android" while building its browser registry,
  # even though only connectOverCDP is used. Termux is Linux userland, so report linux.
  echo "Object.defineProperty(process, 'platform', { value: 'linux' });" > "$D/pw/android-shim.cjs"
  local f="$D/jobs/$id.mjs"
  {
    echo "import { chromium } from '$D/pw/node_modules/playwright-core/index.mjs';"
    echo "const browser = await chromium.connectOverCDP('http://127.0.0.1:$port');"
    echo "const context = browser.contexts()[0] ?? await browser.newContext();"
    echo "const page = await context.newPage();"
    echo "let code = 0;"
    echo "try {"
    cat
    echo ""
    echo "} catch (e) { console.error(e?.stack ?? String(e)); code = 1; }"
    echo "finally { await page.close().catch(() => {}); }"
    echo "process.exit(code);"
  } > "$f"
  echo 'exec node --require "$HOME/.drt/pw/android-shim.cjs" "$1"' | job_start "$id" "$f"
}

# ---------------------------------------------------------------- dispatch
op=${1:-}; shift || true
case "$op" in
  version) echo "drt=$DRT_VERSION" ;;
  wake-release) wake_release ;;
  x11-prefs) x11_prefs ;;
  info) info ;;
  pkgs) pkgs "$@" ;;
  job-start) job_start "$@" ;;
  job-status) job_status "$@" ;;
  job-stop) job_stop "$@" ;;
  install) install "$@" ;;
  _install) _install "$@" ;;
  uninstall) uninstall "$@" ;;
  verify) verify "$@" ;;
  playwright-setup) playwright_setup "$@" ;;
  svc) svc "$@" ;;
  svc-status) svc_status ;;
  status) browser_status; svc_status ;;
  browser-start) browser_start "$@" ;;
  browser-stop) browser_stop "$@" ;;
  browser-status) browser_status ;;
  browser-log) name_ok "$1"; tail -c 16000 "$D/logs/browser-$1.log" 2>/dev/null; true ;;
  browser-open) browser_open "$@" ;;
  profile-create) name_ok "$1"; mkdir -p "$D/profiles/$1/data"; echo created ;;
  profile-delete) profile_delete "$@" ;;
  ext-list) ext_list ;;
  ext-profile) ext_profile "$@" ;;
  ext-upload) ext_upload "$@" ;;
  ext-install-dir) ext_install_dir "$@" ;;
  ext-remove) ext_remove "$@" ;;
  ext-id) name_ok "$1"; [ -f "$D/extensions/$1/manifest.json" ] || die "extension '$1' is not installed"; ext_id "$D/extensions/$1" ;;
  ext-check) ext_check "$@" ;;
  ext-icon) ext_icon "$@" ;;
  ext-call) ext_call "$@" ;;
  report-sync) report_sync "$@" ;;
  report-list) report_list "$@" ;;
  report-read) report_read "$@" ;;
  pw-run) pw_run "$@" ;;
  *) die "unknown operation '$op'" ;;
esac
