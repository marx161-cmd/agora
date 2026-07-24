# Agora Coding Add-On Plan

## Goal

Add a separate coding-focused tab/mode to Agora that talks to the user's existing `opencode serve` remote server.

This is not a replacement for Agora's normal chat. The coding mode should be isolated from Agora's local/provider/NPU chat pipeline, but reuse Agora's visual language, drawer, message cards, theme, snackbar, and "agent box" style components wherever practical.

Target result:

- Existing Agora chat keeps working unchanged.
- Drawer gets a mode switch: `Agora Chats` / `Coding Sessions`.
- In `Agora Chats`, drawer and main pane behave exactly as today.
- In `Coding Sessions`, drawer lists opencode projects/sessions and main pane shows the selected opencode session.
- Composer in coding mode sends prompts to opencode, not Agora providers.
- Tool calls, diffs, approvals, status, and errors render as native Agora-style cards/boxes.
- Later, an Agora conversation can be exported/summarized into a coding session.

## Source References

OpenCode Mobile upstream:

- Repo: `https://github.com/dzianisv/opencode-mobile`
- License: MIT. Keep attribution if code/structures are ported.
- Installed Pixel app package observed live: `cc.agentlabs.opencode`
- Current upstream release observed: `v0.4.10`

Useful upstream files/concepts to port conceptually:

- `src/lib/sdk.ts` - opencode HTTP API client and endpoint map.
- `src/lib/sse.ts` - SSE parser.
- `src/lib/headers.ts` - Basic auth + `x-opencode-directory` handling.
- `src/lib/auth.ts` - Basic auth username defaults to `opencode`.
- `src/stores/connections.ts` - saved server connection model.
- `src/stores/events.ts` - global SSE lifecycle, reconnect, event dispatch.
- `src/stores/sessions.ts` - session list/create/select/send/merge events.
- `src/components/chat/DiffView.tsx` - simple inline diff concept.
- `src/components/chat/PermissionPrompt.tsx` - allow once / always / reject behavior.
- `src/components/chat/ToolCallCard.tsx` - tool cards and edit diff rendering.

Agora local references:

- Project root: `/home/comrade/builds/android/agora/Agora`
- Main screen host: `app/src/main/java/com/termux/agora/MainActivity.kt`
- Existing main chat UI: `app/src/main/java/com/termux/agora/ui/chat/ChatApp.kt`
- Existing drawer: `app/src/main/java/com/termux/agora/ui/chat/ChatDrawerContent.kt`
- Existing message UI: `app/src/main/java/com/termux/agora/ui/chat/message/*`
- Existing HTTP helper: `app/src/main/java/com/termux/agora/api/HttpClient.kt`
- Settings/DataStore: `app/src/main/java/com/termux/agora/data/SettingsManager.kt`
- DI container: `app/src/main/java/com/termux/agora/di/AppContainer.kt`
- Existing architecture doc: `ARCHITECTURE.md`

## Non-Goals

- Do not port the React Native/Expo UI directly.
- Do not merge opencode sessions into Agora's Room conversation schema in the first pass.
- Do not route opencode prompts through Agora's `GenerationManager` or provider pipeline.
- Do not add model/provider configuration for opencode inside Agora's normal provider settings.
- Do not promote APK to ROM/OTA during development unless explicitly requested.

## High-Level Architecture

Keep the coding add-on as a parallel feature slice:

```text
MainNavigation / Chat shell
  -> mode = Agora Chats
      -> existing ChatApp + ChatViewModel + Room conversations
  -> mode = Coding Sessions
      -> CodingScreen + CodingViewModel + OpencodeRepository
          -> OpencodeClient HTTP
          -> OpencodeEventStream SSE
          -> DataStore-backed CodingConnection settings
```

Suggested new packages:

```text
app/src/main/java/com/termux/agora/opencode/
  OpencodeClient.kt
  OpencodeEventStream.kt
  OpencodeModels.kt
  OpencodeRepository.kt
  OpencodeSseParser.kt

app/src/main/java/com/termux/agora/viewmodel/
  CodingViewModel.kt
  CodingUiState.kt

app/src/main/java/com/termux/agora/ui/coding/
  CodingScreen.kt
  CodingDrawerContent.kt
  CodingMessageList.kt
  CodingComposer.kt
  CodingToolCard.kt
  CodingPermissionCard.kt
  CodingDiffCard.kt
  CodingConnectionDialog.kt
```

## UI Integration

### Preferred UX

Use the existing drawer/sidebar pattern, with a small mode switch at the top:

```text
[ Agora Chats ] [ Coding Sessions ]
```

When `Agora Chats` is selected:

- Show current `ChatDrawerContent`.
- Show current `ChatApp` main pane.
- No behavior changes.

When `Coding Sessions` is selected:

- Drawer lists opencode connection/project/session state.
- Main pane shows selected opencode session chat.
- Existing settings overlay remains reachable.
- Snackbar remains the same global snackbar host.

Implementation options:

1. Minimal skeleton:
   - Add a `MainMode` enum in `MainActivity.kt` or a small new UI state file.
   - Keep `ChatApp` unchanged.
   - In `MainNavigation`, branch between existing `ChatApp(...)` and new `CodingScreen(...)`.
   - This is easiest and safest.

2. More integrated drawer:
   - Refactor the mode switch into `ChatApp` / drawer host so the same drawer gesture controls both modes.
   - This feels best long-term but touches more existing chat code.

Recommended first pass: option 1. Get the protocol and state working before deep UI refactor.

## Data And Settings

Add DataStore settings to `SettingsManager.kt` for coding mode.

Suggested serializable models:

```kotlin
@Serializable
data class CodingConnectionConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String,
    val password: String = "",
    val defaultDirectory: String = ""
)
```

Suggested DataStore keys:

```kotlin
val CODING_CONNECTIONS_JSON = stringPreferencesKey("coding_connections_json")
val CODING_ACTIVE_CONNECTION_ID = stringPreferencesKey("coding_active_connection_id")
val CODING_LAST_SESSION_ID = stringPreferencesKey("coding_last_session_id")
val CODING_LAST_DIRECTORY = stringPreferencesKey("coding_last_directory")
```

Security note:

- Agora currently encrypts API keys using `SecretCrypto` in settings. Reuse the same pattern for opencode server passwords.
- Do not log passwords or full Basic auth headers.
- Cleartext HTTP should be allowed for local/Tailscale hosts, but blocked for public non-local hosts if credentials are present. Agora's `HttpClient.guardCleartextCredentials` already contains this policy; reuse or mirror it.

## OpenCode HTTP API Mapping

Port a subset first. Keep the Kotlin client small and add endpoints as UI needs them.

Base headers:

- `Content-Type: application/json`
- `Authorization: Basic base64("opencode:<password>")` when password is set.
- `x-opencode-directory: <directory>` when a directory/project context is selected.

Initial endpoints to implement in `OpencodeClient.kt`:

```text
GET  /global/health
GET  /global/event                         SSE stream
GET  /project                              list projects, if supported by current opencode server
GET  /project/current                      current project, if supported
GET  /session?roots=true&limit=50          list sessions
POST /session                              create session
GET  /session/{sessionID}                  get session
GET  /session/{sessionID}/message          list messages
POST /session/{sessionID}/prompt_async     send user prompt
POST /session/{sessionID}/abort            abort running session
GET  /session/{sessionID}/diff             get diff, if available
POST /session/{sessionID}/revert           optional later
POST /session/{sessionID}/unrevert         optional later
GET  /permission                           list pending permissions
POST /permission/{requestID}/reply         reply: once / always / reject
GET  /question                             list pending questions, optional first pass
POST /question/{questionID}/reply          optional first pass
POST /question/{questionID}/reject         optional first pass
GET  /agent                                optional later
GET  /command                              slash commands, optional later
GET  /provider                             optional later
GET  /config                               optional later
```

The exact paths should be checked against upstream `src/lib/sdk.ts` and the live server before finalizing.

## SSE Event Handling

Add `OpencodeSseParser.kt` equivalent to upstream `src/lib/sse.ts`.

Expected behavior:

- Read the response stream line-by-line or by buffered chunks.
- Buffer `data:` lines until a blank line.
- Ignore keepalive/comment lines.
- Decode JSON payload into `OpencodeEvent`.
- Keep parser pure and unit-testable.

Event types observed in upstream store:

```text
session.status
message.updated
message.part.updated
session.created
session.updated
session.error
permission.asked
permission.replied
question.asked
question.replied
question.rejected
```

`OpencodeEventStream` responsibilities:

- Own one active stream per active connection.
- Reconnect on transient failure with simple backoff.
- Stop on auth failure.
- Expose `Flow<OpencodeEvent>`.
- Cancel stream when active connection changes or app/viewmodel clears.

Use `OkHttpClient.newCall(request).execute()` and read from `ResponseBody.source()` or `BufferedSource.readUtf8Line()`.

## Kotlin Model Shape

Do not over-model the whole API initially. Use `JsonElement` for unknown payload sections so the app stays compatible with opencode changes.

Suggested models in `OpencodeModels.kt`:

```kotlin
@Serializable
data class OpencodeSession(
    val id: String,
    val title: String? = null,
    val version: String? = null,
    val time: JsonElement? = null,
    val parentID: String? = null,
    val directory: String? = null
)

@Serializable
data class OpencodeMessage(
    val id: String,
    val sessionID: String? = null,
    val role: String? = null,
    val time: JsonElement? = null,
    val parts: List<OpencodePart> = emptyList()
)

@Serializable
data class OpencodePart(
    val id: String? = null,
    val type: String,
    val text: String? = null,
    val tool: String? = null,
    val state: JsonElement? = null,
    val input: JsonElement? = null,
    val output: JsonElement? = null
)

@Serializable
data class OpencodePermission(
    val id: String,
    val sessionID: String? = null,
    val title: String? = null,
    val metadata: JsonElement? = null
)
```

Make fields permissive (`?`, defaults, `ignoreUnknownKeys = true`) because opencode event payloads may vary by version.

## CodingViewModel Responsibilities

Keep the viewmodel independent from `ChatViewModel`.

State to expose:

```kotlin
data class CodingUiState(
    val connections: List<CodingConnectionConfig> = emptyList(),
    val activeConnectionId: String? = null,
    val isConnected: Boolean = false,
    val connectionError: String? = null,
    val sessions: List<OpencodeSession> = emptyList(),
    val selectedSessionId: String? = null,
    val messages: List<OpencodeMessage> = emptyList(),
    val pendingPermissions: List<OpencodePermission> = emptyList(),
    val isLoading: Boolean = false,
    val isStreaming: Boolean = false,
    val composerText: String = ""
)
```

Actions:

```text
loadConnections()
addOrUpdateConnection(config)
removeConnection(id)
selectConnection(id)
testConnection(config)
loadSessions()
createSession(directory?)
selectSession(sessionId)
sendPrompt(text, attachments?)
abortSelectedSession()
approvePermission(permissionId, mode = once / always / reject)
refreshPendingPermissions()
disconnectEventStream()
```

State merge rules:

- On `message.updated`, replace or insert message by id.
- On `message.part.updated`, update the matching part inside the matching message, creating placeholders if needed.
- On `session.created` / `session.updated`, upsert session.
- On `permission.asked`, upsert pending permission.
- On `permission.replied`, remove pending permission.
- On `session.error`, surface snackbar/error card.

## UI Components

### CodingScreen

Main coding mode host.

Contains:

- Coding top bar: connection/server indicator, selected directory/session title, settings/connect button.
- `CodingMessageList`.
- `CodingComposer`.
- optional connection dialog.

### CodingDrawerContent

Shows:

- Mode switch row: `Agora Chats` / `Coding Sessions`.
- Active connection selector.
- Add/test connection button.
- Directory/project selector if available.
- Session list grouped by project/directory.
- New session button.

First pass can show a simple list and a plus button.

### CodingMessageList

Render opencode message parts as Agora-style boxes:

- Text parts -> markdown renderer reused from Agora message rendering.
- Reasoning/thinking parts -> collapsible thought/agent box.
- Tool calls -> `CodingToolCard`.
- Permission waits -> `CodingPermissionCard`.
- Diffs -> `CodingDiffCard`.
- Errors -> red/orange Agora-style card.

### CodingToolCard

Use existing Agora tool-call style where possible.

Suggested labels:

```text
bash / shell
read
write
edit
apply_patch
grep / rg
glob
task
webfetch
```

Display:

- Tool name.
- Short status: queued/running/done/error/waiting approval.
- Important input summary.
- Expandable raw JSON for debugging.
- Output preview with copy button.

### CodingPermissionCard

Use explicit buttons:

- `Deny`
- `Allow once`
- `Always allow`

Map to opencode replies:

- `reject`
- `once`
- `always`

Show:

- Tool name / action.
- Command or file path.
- Risk label if easy to infer.

### CodingDiffCard

First pass:

- Show file path.
- Show additions/removals count.
- Expand to show patch text or old/new diff.

Later pass:

- Port the simple LCS diff logic from OpenCode Mobile's `diff-compute.ts` into Kotlin.
- Render side-by-side or unified colored rows in Compose.

## Context Export From Agora To Coding

Add later after basic coding session works.

UX:

- In Agora conversation menu: `Send context to Coding`.
- Options:
  - `Current visible branch`
  - `Last N messages`
  - `Summarize then send`
  - `Raw transcript`

Implementation path:

1. Gather current Agora conversation messages from `ChatViewModel`.
2. Convert to compact markdown:

```text
# Context from Agora

Conversation: <title>
Date: <timestamp>

## Summary
<optional generated summary>

## Relevant Messages
User: ...
Assistant: ...

## Task
Continue from this context. Ask clarifying questions if needed.
```

3. Let user pick an existing coding session or create a new one.
4. Send the context as the first opencode prompt.

Important: do not automatically dump huge conversations into opencode. Provide preview/truncation.

## Build/Dependencies

No new network dependency should be needed for the skeleton because Agora already has:

- OkHttp
- kotlinx.serialization
- coroutines/Flow
- DataStore
- Compose Material 3

If a dedicated EventSource library is tempting, avoid it initially. A small custom SSE parser is easier to audit and matches upstream.

## Implementation Stages For DeepSeek Skeleton

### Stage 1 - Models + Client

Create:

- `opencode/OpencodeModels.kt`
- `opencode/OpencodeClient.kt`
- `opencode/OpencodeSseParser.kt`

Implement:

- Basic auth headers.
- `x-opencode-directory` header.
- `health()`.
- `listSessions()`.
- `createSession()`.
- `getSession()`.
- `getMessages()`.
- `sendPromptAsync()`.
- `listPermissions()`.
- `replyPermission()`.

Do not wire UI yet beyond compile checks.

### Stage 2 - Repository + ViewModel

Create:

- `opencode/OpencodeRepository.kt`
- `opencode/OpencodeEventStream.kt`
- `viewmodel/CodingUiState.kt`
- `viewmodel/CodingViewModel.kt`

Implement:

- Load saved connection settings.
- Test connection.
- Load sessions.
- Select session and load messages.
- Send prompt.
- Start SSE stream for active connection.
- Merge core event types into state.

Use permissive JSON parsing and extensive `DebugLog` lines without secrets.

### Stage 3 - Minimal UI

Create:

- `ui/coding/CodingScreen.kt`
- `ui/coding/CodingDrawerContent.kt`
- `ui/coding/CodingComposer.kt`
- `ui/coding/CodingMessageList.kt`
- `ui/coding/CodingConnectionDialog.kt`

Wire into `MainActivity.kt` with a mode switch.

First-pass UI can be plain but must be functional:

- Add connection URL/password.
- Test connection.
- List sessions.
- Create/select session.
- Show messages.
- Send prompt.

### Stage 4 - Agent Boxes

Create:

- `ui/coding/CodingToolCard.kt`
- `ui/coding/CodingPermissionCard.kt`
- `ui/coding/CodingDiffCard.kt`

Port visual behavior, not React Native components.

Render opencode parts into Agora-style cards.

### Stage 5 - Context Export

Add `Send context to Coding` from an Agora conversation menu.

Keep it simple:

- Raw/trimmed transcript first.
- Summary option later.

## Verification

Build from project root on comrade:

```bash
./gradlew assembleFdroidRelease
```

For fast device testing, use the existing system-app flow, not uninstall:

```bash
blazer-sysapp-update install com.termux.plenum app/build/outputs/apk/fdroid/release/app-fdroid-release.apk
```

Never run `adb uninstall com.termux.plenum`.

Manual test checklist:

- Existing Agora chat opens and sends normally.
- Drawer mode switch does not break existing chat list.
- Add opencode connection to `http://<server>:4096` with password.
- Test connection succeeds.
- Coding sessions load.
- New coding session can be created.
- Prompt sends and streaming output appears.
- Tool call appears as a card.
- Permission prompt can be allowed/rejected.
- Diff output is readable.
- Switching back to Agora chat preserves normal chat state.
- Rotate/background/foreground does not lose the selected coding session.

## Likely Pitfalls

- opencode API may change field names. Keep models nullable and unknown-key tolerant.
- SSE reconnection can duplicate events. Always upsert by ids.
- Session messages and event parts may arrive out of order. Merge defensively.
- Avoid storing coding sessions in Agora Room at first. The opencode server is source of truth.
- Passwords must not be logged.
- `prompt_async` returns before output is complete; rely on SSE updates for streaming.
- If no SSE is connected, sending may appear stuck. `sendPrompt` should ensure event stream is active.
- Tool approval state may be server-global, but UI should filter by selected session where possible.
- Cleartext HTTP to public hosts with password should be blocked or require explicit local/Tailscale host.

## Suggested First Skeleton Prompt

Use this with DeepSeek:

```text
Implement the first skeleton of Agora's separate opencode-backed Coding mode using coding-add-on.md as the source of truth.

Do Stage 1 through Stage 3 only. Keep existing Agora chat behavior unchanged. Add a separate CodingViewModel, opencode client/repository/event stream, and a minimal CodingScreen wired from MainActivity with a mode switch. Do not implement context export yet. Do not port React Native UI code. Use OkHttp/kotlinx.serialization/coroutines/DataStore already present in Agora. Keep API models permissive and nullable. Do not log credentials. Build with ./gradlew assembleFdroidRelease and report compile errors/fixes.
```
