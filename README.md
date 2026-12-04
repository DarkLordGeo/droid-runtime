# DroidRuntime

A native Android app (Kotlin, Jetpack Compose, Material 3) for installing, configuring, launching and managing Linux software in Termux without typing terminal commands. It's built around a browser manager for Termux's native Chromium, with persistent profiles, extensions, Playwright automation and service management.

## How it works

```
DroidRuntime UI ──► AppViewModel ──► TermuxBridge (interface)
                                        │  RunCommandBridge: RUN_COMMAND intent + PendingIntent result
                                        ▼
                              Termux RunCommandService
                                        │  argv only, no shell string interpolation
                                        ▼
                         ~/.drt/bin/drt   (app/src/main/assets/drt.sh)
                         predefined operations, every argument validated
```

- **TermuxBridge** (`termux/TermuxBridge.kt`) is the only component that knows about intents. It sends `com.termux.RUN_COMMAND` with `RUN_COMMAND_PATH`, `ARGUMENTS`, `STDIN` and a mutable `PendingIntent`, then collects `stdout`, `stderr`, `exitCode` and Termux's `err`/`errmsg`. It has timeouts and readable error messages.
- **Helper script `drt`** is bundled in the APK and deployed into Termux over stdin. It's redeployed automatically when its `DRT_VERSION` changes. The app can only run the operations defined in this script. Names, ports, URLs and package names are regex-validated inside it. The one exception is Automation, where scripts you write yourself run exactly as shown in the editor.
- **Install engine** (`engine/Recipes.kt`): declarative recipes (id, name, archs, dependencies, repos, packages, verify/start/stop/status/uninstall). Installs run as detached jobs with log files, poll-based progress and exit codes. Each install runs `apt update`, `full-upgrade`, enables repos, installs, then `dpkg --configure -a` and verifies. All of these are idempotent, so re-running "Install" also repairs an interrupted install.
- **Long-running work** (installs, browsers, daemons) holds `termux-wake-lock`. Without it, TermuxService stops itself when it has no sessions, tasks or wake lock, and Android then kills its child processes. The lock is released once nothing is running.
- **State**: DataStore (profiles, jobs, run history). Runtime state is always read live from Termux, never cached as "success".

## Using the app

Five sections, built around tasks:

| Section | What it's for |
|---|---|
| **Home** | Answers *Is it ready? What's running? What next?* Readiness with a "Continue setup" button, a suggested next step, warnings that need attention (each with a fix button), running browsers, servers and jobs, quick actions, and recent activity. CPU, memory and processes sit under a collapsed **Diagnostics** section. |
| **Browsers** | A guided setup (check requirements → install Chromium → verify → create a profile → open) until the first profile exists. After that, profile cards show status, mode, extensions, storage and last opened, with **Open / Show / Stop**, plus **Configure**, **Extensions**, **View log** and **Delete** in the menu. New profiles get a default name and mode; debugging port and data folder are under Configure → Advanced. |
| **Extensions** (from Browsers) | Install from a .zip/.crx or a folder, turn each one on per profile, and **Check** that it works: DroidRuntime opens the profile if needed, finds the extension in Chromium's DevTools, confirms its background worker runs and its page renders, then stores the result next to the extension. |
| **Automation** | Jobs from templates or scratch (shell script or browser task), schedule chips, an on/off switch, status labels (Running / Completed / Failed / Scheduled / Disabled), the last result in plain words, the next run from WorkManager, and history with full logs. |
| **Services** | One card per service: Not installed / Ready / Running / Stopped / Stopped unexpectedly, the address to connect to, memory use, Start/Stop/Restart, and logs and removal in the menu. |
| **Settings** | Termux connection and setup, background reliability (battery, Termux:Boot), and an **Advanced** section for internals. |

Every action gives feedback: progress with the current step while it runs, a snackbar with the verified result, and on failure a plain explanation with the raw output under "Technical details". Destructive actions ask for confirmation. Dark by default; follows the system light theme.

## Browser window and touch input

Window-mode profiles render through **Termux:X11** (a native X server app). DroidRuntime sets it up so the browser behaves like a phone browser:

- **Direct touch.** Termux:X11 defaults to *trackpad emulation*: a finger drag moves a relative mouse cursor and a tap clicks wherever that cursor currently is, not where you touched. That made Chromium effectively unusable by finger. DroidRuntime switches it to *Direct touch* (`touchMode=3`), so Chromium receives real XInput2 touch events: taps land under the finger, one-finger scrolling, pinch zoom, and touch text selection.
- **Openbox as a layout manager.** With no window manager, Chromium's window had a fixed size and didn't follow the screen when the keyboard opened or the phone rotated. DroidRuntime runs Openbox with a config that maximizes every window, draws no decorations and has **no key or mouse bindings**, so it never intercepts input. Chromium uses the system frame, so no desktop minimize/maximize/close buttons appear.
- **Control bar.** Termux:X11's extra-keys row becomes `◀ ▶ ⟳ URL +Tab ⇥ ⌨ Exit` (Alt+Left, Alt+Right, F5, Ctrl+L, Ctrl+T, Tab, keyboard toggle, close the window). It's part of Termux:X11's own input layer, not an overlay. **Exit** returns to DroidRuntime and leaves Chromium running; **Show** brings it back. Android Back toggles the keyboard (Termux:X11's default).
- The settings go through `termux-x11-preference`'s stdin form, because on Android 14+ its `key:value` form cuts values at the first `:`.

## Extension settings and reports

Extensions can expose their own settings and reports to DroidRuntime (tap an extension to open its details). An extension opts in by defining `globalThis.droidRuntimeBridge(message)` in its service worker and answering `drt.describe`, `drt.set`, `drt.report` and `drt.reports` (format documented in `engine/Bridge.kt`). DroidRuntime:

- Builds the form from the extension's schema: numbers with allowed ranges, lists, switches, and **secrets**. Secrets are write-only and masked: the app shows only whether one is set; a new value is sent to the extension once on stdin and is never stored, logged or put in command arguments.
- Never starts or restarts Chromium just to show status or settings: opening details and refreshing are read-only. If the browser isn't running, details offer **Start browser**; a stuck or changed extension is reloaded only through **Advanced → Reload extension**, which says it restarts the browser.
- Copies reports to `~/.drt/reports/<extension>/` in Termux, lists them, shows each one (totals, follows, problems, raw JSON) and exports them through Android's file picker.

**Browser tab.** One card shows the browser's state in plain words: *Setting up your browser…* (with the real step, e.g. step 2 of 4), *Starting browser…*, *Ready* → **Open browser**, *Not running* → **Start browser**, or a short failure with a recovery button and **Technical details**. Starting runs in the background without opening a window; the window opens only on **Open browser**. Profiles, debugging port, process, logs and installation checks are under **Profiles** and **Advanced & diagnostics**.

**Extensions list.** Each card has the name, one line of description, one status (**Working / Paused / Needs attention / Not working / Not checked / Off**) and one main button (Turn on, Check, Start, Open). Status comes from the extension's own `drt.status` when it reports one, otherwise from the load check, which asks Chromium for `chrome-extension://<id>/manifest.json` (served only for a loaded extension).

**Extension details**, top to bottom: status with the extension's own actions (e.g. Start daily run / Pause / Run discovery), **Recent activity** (succeeded/failed count and list), settings (secrets are paste-and-done), **Reports**, **Use in browser**, **Permissions** in plain words, and **Advanced** (version, extension ID, folder, last check details, browser log, Reload extension, Remove).

**Offline:** DroidRuntime watches Android's validated-internet state. While offline, a banner shows on every screen, install buttons become "Needs internet to install", internet-only actions explain why they can't run instead of failing, and offline-capable things (starting servers, opening the browser, reports) keep working.

When an extension's files change, the next start of each profile clears that profile's cached service workers. Chromium otherwise kept running the old background script after an update.

## Install

1. Install **Termux from GitHub or F-Droid** (≥ 0.109). The Google Play build has no RUN_COMMAND support, and the app detects and explains this. Optional: **Termux:X11** for visible Chromium windows, **Termux:Boot** for start-on-boot.
2. Build or copy the APK and install it:
   ```bash
   ./gradlew assembleDebug
   ```
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
3. Open DroidRuntime. The setup wizard checks each step live:
   - open Termux once so it installs its bootstrap
   - grant **Run commands in Termux environment**
   - in Termux, run the shown command to set `allow-external-apps=true` (there's a copy button)
   - **Test connection**: deploys the helper
   - **Install base tools** (jq, unzip, procps, curl)
4. Browsers → Chromium → **Install** (about 900 MB). Then **New profile** → **Start**.

## Tests

```bash
./gradlew testDebugUnitTest      # JVM: output parsers, recipe integrity, app/helper contract
```
```bash
bash scripts/test-drt.sh         # helper suite: validation/injection, jobs, profiles, extensions
```

`scripts/test-drt.sh` uses an isolated temporary `HOME`. It also runs inside Termux on a device:
`adb push scripts/test-drt.sh app/src/main/assets/drt.sh /data/local/tmp/` and then run
`TMPDIR=$PREFIX/tmp bash /data/local/tmp/test-drt.sh /data/local/tmp/drt.sh` (via `run-as com.termux` on the GitHub debug build).
`ContractTest` fails the build if Kotlin calls a helper operation that `drt.sh` doesn't define.

Current results: 31/31 JVM tests (including `PresentationTest` for readiness, status labels, error explanations and defaults), 91/91 helper tests on the host (bash 5.3), and 91/91 inside Termux on the device.

## Tested on hardware

Device: arm64 phone, Android 16 (SDK 36), Termux 0.118.3 (GitHub build), Termux:X11 nightly. Every item below was done through the app UI on the phone and checked independently.

| Area | Result |
|---|---|
| Detects Play-build Termux (no `RunCommandService`) and GitHub build | ✅ |
| Runtime permission prompt and wizard; detects missing `allow-external-apps` from Termux's error | ✅ |
| Helper deploy and auto-upgrade through RUN_COMMAND stdin | ✅ |
| Chromium 158.0.8127.107 install with live step progress and log; recovery from a broken partial upgrade | ✅ |
| Persistent profile (`~/.drt/profiles/<name>/data`), start/stop, crash detection, RSS and storage, logs | ✅ |
| Headless mode: DevTools on 127.0.0.1:9222, page loaded (checked over `adb forward`) | ✅ |
| Visible mode via Termux:X11, sized to the display, readable scale | ✅ |
| Extension upload (SAF picker → chunked stdin), manifest/i18n parsing, per-profile enable | ✅ |
| Custom MV3 extension content script runs (`[DRT-EXT-OK]` title marker) | ✅ |
| **uBlock Origin Lite 2026.1127.1828** (from GitHub releases): ad and analytics scripts redirected to uBOL's neutered surrogates | ✅ |
| Node.js, Python, PostgreSQL 18.7, Redis 8.12, Nginx install, start/stop, status and logs (psql query, `PONG`, HTTP 200) | ✅ |
| Playwright (playwright-core 1.65.2) job over CDP, output and history in app | ✅ |
| **GitHub Network Builder** (local MV3 extension): installed through the app, check passed (service worker `background.js` running, `dashboard.html` rendered as "GitHub Network Builder"). Extension ID computed by the app matched Chromium's; dashboard confirmed visually in window mode. Its own suite: build ✓, `tsc` ✓, 7/7 tests ✓. No token entered and no follows performed. | ✅ |
| **Touch in the browser window** (on device, real taps): link tap navigates, one-finger scroll, address bar and in-page text field typed with the soft keyboard (wikipedia.org → search "termux"), ◀/▶/⟳/URL/+Tab keys, tab switching, Exit back to DroidRuntime and Show again, landscape rotation reflow and tap, keyboard-open reflow; history and cookies kept across stop/start | ✅ |
| **Extension settings bridge** (GitHub Network Builder 1.1.0): settings form loaded from the extension, daily limit 25→10 saved and confirmed in the extension's own storage, invalid token rejected with the extension's message, report generated, copied to the phone and opened in the viewer; typed value not found in any Termux file or app log | ✅ |
| **Simplified UI** (on device): Browser card Ready → Stop → *Not running* → Start (no window opened, *Starting browser…* then *Ready*); extensions list one status per card; details screen sections; Pause from details → *Paused*, still *Paused* after a browser stop/start; opening details and refreshing status left the running Chromium process (same PID, up 1 day) untouched | ✅ |
| Dashboard: Android memory/storage, Termux CPU (1 s sampled), Termux process list | ✅ |
| Scheduled jobs (WorkManager): 15 min job ran on its own at 19:30 with the app in the background, exit 0, output recorded | ✅ |

## Known limitations

- **Google Play Termux is not supported.** It removed RUN_COMMAND. Switching to the GitHub/F-Droid build requires uninstalling, which deletes Termux data.
- **CPU usage covers Termux processes only.** Android 8+ blocks `/proc/stat` for apps, so there's no device-wide CPU figure, and the dashboard says so.
- **Playwright:** only `playwright-core` with `connectOverCDP` to Termux Chromium. Playwright's own browser downloads don't run on Android/bionic. A preload shim reports `process.platform` as `linux` because playwright-core rejects `android` while building its registry.
- **Extensions** are loaded unpacked with `--load-extension`. Changes apply after a profile restart. MV2 extensions don't load in Chromium 158. Extensions installed from the Web Store inside a visible profile are listed but can't be toggled by the app.
- **Visible mode** has no window manager; the window is sized to the display. Termux:X11 must be opened (the app does this).
- **Background execution isn't guaranteed.** Doze, OEM battery managers and Android 12+'s phantom-process killer can stop Termux. Recommended: set Termux battery to Unrestricted. If processes die, run `adb shell device_config put activity_manager max_phantom_processes 2147483647`. Schedules use WorkManager (at least 15 min, may be deferred).
- Chromium runs with Termux's packaging (no Chromium sandbox inside Android's app sandbox).
- Results of a RUN_COMMAND call are lost if the app process dies mid-call. Detached jobs keep running, and the app re-attaches to running installs on start.

## Development report

- Termux's Play build on the test device had no `RunCommandService`. It was replaced with the GitHub build (with the owner's consent). The app detects this case and explains it.
- First Chromium install failed: `ffmpeg` couldn't link against an older `libc++`, a partial upgrade on Termux's rolling release. Fix: the engine always runs `full-upgrade` and `dpkg --configure -a`, so "Install" also works as repair.
- `info` took 21 s because `/proc` lists every PID on the device and the script forked `awk` for each one. Rewriting it with bash builtins brought it to 1.6 s.
- Bionic's regex engine rejects `{0,2000}` bounds, so URL validation was split into a length check plus a pattern.
- Termux builds nginx with `--pid-path=$PREFIX/tmp/nginx.pid`. Status detection now uses that path with a `pgrep` fallback.
- Tests found three more bugs, all fixed: extension fields had a trailing space; a user-stopped job was reported as "lost"; `browser-start` created the profile directory before validating geometry, so a rejected request left a stray profile behind.
- Polling went from 2–3 RUN_COMMAND calls per refresh to 1 (`status`). Android had started throttling Termux's notifications (`Package enqueue rate … Shedding`).
- Compose: the recipe cards didn't recompose after installs because `isInstalled()` read `StateFlow.value` outside the composition. It now reads the collected state.

## Layout

```
app/src/main/assets/drt.sh            helper script (all Termux-side logic)
app/src/main/java/dev/droidruntime/
  termux/   TermuxConstants, TermuxBridge (+RunCommandBridge), TermuxDetector
  engine/   Recipes (declarative), Jobs (job polling, AutomationRunner)
  data/     Store (DataStore: profiles, jobs, history)
  work/     JobWorker (WorkManager schedules)
  ui/       Theme, Components, screens/{Setup,Dashboard,Browsers,Extensions,Services,Automation,Settings}
  AppViewModel.kt, MainActivity.kt
```
