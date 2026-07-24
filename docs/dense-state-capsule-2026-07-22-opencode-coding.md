Objective

- Add a separate opencode-backed Coding Sessions mode to Agora for Android, preserving normal Agora chat behavior and state.
- Document the adb-tested but not ROM-promoted state so the next agent can continue without rediscovering opencode API traps.

Important Details

- Host/device target: comrade `100.108.8.60`; Pixel 10 Pro blazer ADB `100.69.13.12:5555`; Pixel Termux SSH `u0_a464@100.69.13.12:8022`.
- Source of truth for system-app workflow: `/home/comrade/homelab/crDroid/device/google/blazer-secur/SYSTEM_APP_UPDATE_WORKFLOW.md` and `/home/comrade/homelab/crDroid/device/google/blazer-secur/APPS_MANIFEST.md`.
- Durable state boundary: current Coding Sessions APK is temporary and adb-tested only as an updated-system-app overlay; it is not promoted to `/home/comrade/homelab/crDroid/device/google/blazer-secur/prebuilts-apk/com.termux.plenum.apk` and not in OTA source state.
- Signing/credentials policy: priv-app signer hash `ce89479e2858b65aa2131836ab4c2d16aa09284f2b40fb002620ad1aec91b124`; credentials are in local Gradle/signing config and must not be printed.
- Critical invariant: never `adb uninstall com.termux.plenum` or any `com.termux.*` system app; use `/home/comrade/bin/blazer-sysapp-update install|rollback`.
- opencode server tested at `http://100.108.8.60:4096`, version `1.18.4`; no password was required for local smoke tests.
- Correct opencode API shapes used by Agora Coding mode:
- `GET /global/health` returns `{ "healthy": true, "version": "1.18.4" }`.
- `GET /session?roots=true&limit=50` returns raw `Session[]`.
- `GET /session/{sessionID}/message` returns raw `MessageWithParts[]` with `{ info, parts }`.
- `GET /session/status` returns only active sessions; absence of the selected session means idle.
- `GET /permission` returns raw permission array, but may be empty and is nonessential in always-allow setups.
- `POST /session/{sessionID}/prompt_async` must send `{"parts":[{"type":"text","text":"..."}]}`; Kotlin serialization must encode defaults or opencode rejects with HTTP 400.
- `POST /session/{sessionID}/permissions/{permissionID}` body is `{ "response": "once" | "always" | "reject" }`.
- SSE `GET /global/event` emits `data: {"directory":"...","payload":{"type":"message.part.updated","properties":...}}`; parser handles payload-wrapped events.
- Directory context is `x-opencode-directory` header, URL-encoded like official SDK.

Work State

Completed

- Implemented separate Coding mode UI and state:
  - Evidence: `./gradlew assembleFdroidRelease` passed after all fixes on 2026-07-22.
  - Artifact: `/home/comrade/builds/android/agora/Agora/app/build/outputs/apk/fdroid/release/app-fdroid-release.apk`.
  - Status: adb-tested, temporary.
- Added opencode protocol/client/repository layer:
  - Evidence: live smoke checks against `http://100.108.8.60:4096/global/health`, `/session?roots=true&limit=2`, `/session/status`, `/permission`, and `/global/event` matched implemented shapes.
  - Artifact: `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/`.
  - Status: smoke-tested.
- Added Coding settings storage:
  - Evidence: Pixel UI saved `comrade` connection with `http://100.108.8.60:4096` and displayed `Connected 1.18.4`.
  - Artifact: `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/data/SettingsManager.kt`.
  - Status: smoke-tested.
- Added Coding viewmodel with queue handling:
  - Evidence: user confirmed idle sends and in-between sends arrive after final payload fix.
  - Artifacts: `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/viewmodel/CodingViewModel.kt`, `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/viewmodel/CodingUiState.kt`, `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/viewmodel/CodingViewModelFactory.kt`.
  - Status: user-tested and adb-tested.
- Installed temporary updated system app on Pixel:
  - Evidence: `blazer-sysapp-update install com.termux.plenum app/build/outputs/apk/fdroid/release/app-fdroid-release.apk` succeeded repeatedly; final installed APK SHA `cbb4fb7ef0e0fce9ee91fb78b9f9300aaea9174f75d2c06465787e0ff94fa893`.
  - Artifact: `/home/comrade/builds/android/agora/Agora/app/build/outputs/apk/fdroid/release/app-fdroid-release.apk`.
  - Status: temporary updated-system-app overlay, adb-tested.
- Verified launch/runtime stability:
  - Evidence: `adb -s 100.69.13.12:5555 shell am start -n com.termux.plenum/.MainActivity`, `pidof com.termux.plenum`, and `adb logcat -d -t 200 AndroidRuntime:E com.termux.plenum:E Agora:E *:S` produced no Agora crash logs after final install.
  - Status: smoke-tested.

Active

- Worktree contains the Coding Sessions implementation and this capsule; commit/push is expected after final review.
- APK is installed only as Pixel data overlay `UPDATED_SYSTEM_APP`; ROM prebuilt still contains prior manifest APK.
- UI is intentionally rudimentary for permissions because opencode is normally configured always-allow in this homelab.
- Known UI polish remaining: old tool cards can be dense/noisy; status/queued indicators are functional but not final design.

Blocked

- None known after build, live API smoke tests, Pixel install, launch, logcat crash check, and user send testing.

Next Move

1. Read-only check: `git status --short` and `git diff --stat` in `/home/comrade/builds/android/agora/Agora` before committing.
2. If the user wants OTA persistence, promote the exact tested APK through the documented flow, not by treating `/data/app` overlay as durable.
3. For promotion, repack/sign as required by `/home/comrade/homelab/crDroid/device/google/blazer-secur/OTA_UPDATE_HOWTO.md`, update `/home/comrade/homelab/crDroid/device/google/blazer-secur/APPS_MANIFEST.md`, then run `blazer-ota-guard promoted com.termux.plenum <tested-apk>` and `blazer-ota-guard preflight`.

Relevant Files

- `/home/comrade/builds/android/agora/Agora/coding-add-on.md`: original implementation/spec notes for the Coding Sessions add-on.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/MainActivity.kt`: top-level Chat/Coding mode switch; normal `ChatApp` path is preserved.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/data/SettingsManager.kt`: `CodingConnectionConfig` and encrypted coding connection storage.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/OpencodeModels.kt`: DTOs for health, sessions, messages, parts, permissions, statuses, prompt body.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/OpencodeClient.kt`: HTTP client; important `Json { ignoreUnknownKeys = true; encodeDefaults = true }`.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/OpencodeSseParser.kt`: parses payload-wrapped SSE events.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/OpencodeEventStream.kt`: reconnecting SSE flow for `/global/event`.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/opencode/OpencodeRepository.kt`: repository facade used by `CodingViewModel`.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/viewmodel/CodingViewModel.kt`: selected connection/session state, message merge, queued prompt poll/flush logic.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/viewmodel/CodingUiState.kt`: Coding state including UUID-backed `CodingPendingPrompt` to avoid duplicate LazyColumn keys.
- `/home/comrade/builds/android/agora/Agora/app/src/main/java/com/termux/agora/ui/coding/CodingScreen.kt`: drawer, connection dialog, session list, message/tool/queued prompt cards, composer.
- `/home/comrade/builds/android/agora/Agora/app/build/outputs/apk/fdroid/release/app-fdroid-release.apk`: final adb-tested APK; final temporary install SHA `cbb4fb7ef0e0fce9ee91fb78b9f9300aaea9174f75d2c06465787e0ff94fa893`.
- `/home/comrade/homelab/crDroid/device/google/blazer-secur/APPS_MANIFEST.md`: durable ROM/OTA manifest; currently not updated for this Coding Sessions APK.
- `/home/comrade/bin/blazer-sysapp-update`: required wrapper for temporary install/rollback; do not bypass with uninstall.

Verification Commands

- `./gradlew assembleFdroidRelease`: build release APK; passing means Kotlin/Compose/API changes compile.
- `curl -fsS --max-time 5 'http://100.108.8.60:4096/global/health'`: passing means opencode server reachable and health shape matches.
- `curl -fsS --max-time 5 'http://100.108.8.60:4096/session/status'`: active sessions appear as `{sessionID:{type:"busy"|"retry"}}`; absence of selected session means idle.
- `blazer-sysapp-update state com.termux.plenum`: confirms current Pixel package state and `UPDATED_SYSTEM_APP` overlay.
- `blazer-sysapp-update install com.termux.plenum /home/comrade/builds/android/agora/Agora/app/build/outputs/apk/fdroid/release/app-fdroid-release.apk`: installs temporary updated-system-app overlay.
- `adb -s 100.69.13.12:5555 shell am start -n com.termux.plenum/.MainActivity`: launches Agora explicitly by component.
- `adb -s 100.69.13.12:5555 logcat -d -t 200 AndroidRuntime:E com.termux.plenum:E Agora:E *:S`: no output means no recent Agora crash/error at this filter level.

Do Not Do

- Do not `adb uninstall com.termux.plenum` or any `com.termux.*` package.
- Do not treat `/data/app/.../com.termux.plenum.../base.apk` as ROM promotion; it is only an updated-system-app overlay.
- Do not build Android artifacts on the Pixel; build on comrade with `./gradlew` from `/home/comrade/builds/android/agora/Agora`.
- Do not remove `encodeDefaults = true` from `OpencodeClient`; it is required so `OpencodePromptPart(type="text")` serializes correctly.
- Do not assume `/session/status` returns idle entries; missing selected session is idle.

Doc Updates Needed

- `/home/comrade/homelab/crDroid/device/google/blazer-secur/APPS_MANIFEST.md`: update only if/when this APK is promoted into ROM prebuilts.
- `/home/comrade/homelab/crDroid/device/google/blazer-secur/SYSTEM_APP_UPDATE_WORKFLOW.md`: no update required unless the Agora Coding workflow becomes a durable maintained subsystem with promotion notes.
- `/home/comrade/builds/android/agora/Agora/docs/dense-state-capsule-2026-07-22-opencode-coding.md`: update after any ROM promotion or major opencode API compatibility change.
