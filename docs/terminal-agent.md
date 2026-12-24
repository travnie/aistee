# Terminal agent in Aistee: proposal

## User flow

- Entry: **Studio Tools → Terminal agent** - choose a native/API provider and a verified model, select a project workspace, write a task, start a session. Screen shows: prompt, selected model, proposed commands, terminal output, changed files, Stop action.
- Settings: per-session command policy (review each command or explicitly authorize automatic execution), run limit, output limit. Session can save its transcript or selected artifacts to Project Library; ordinary chat remains unchanged.
- Model response must be a structured tool call with command, arguments, working directory, purpose. Aistee executes it via one Android terminal adapter, returns the bounded result to the same provider/model turn, repeats within the run limit.
- User text and model output are never interpolated into a shell string by the app. Model-requested shell expressions remain executable commands and must be displayed verbatim before approval when review is enabled. UI labels provider, model, execution mode, workspace, every command receipt.
- Belongs to Aistee's **native/API** path: existing `shared` provider/model selection, `AiChatService` transport, built-in tool registry can supply a typed agent loop. Account-backed WebViews do not expose a supported third-party tool-call contract or their provider credentials.
- Do not extract cookies or silently pass Aistee API keys into a shell or another agent CLI. A CLI such as Claude Code, Codex, or Gemini CLI would be a separately configured runtime with its own authentication and model inventory; choosing a model in Aistee does not automatically configure that CLI.

## Runtime direction: built into Aistee

- [Xed-Editor](https://github.com/Xed-Editor/Xed-Editor) demonstrates the target shape on Android: in-app terminal backed by an app-managed Ubuntu root filesystem and PRoot, plus optional language servers started as processes. Terminal API exposes separate visible sessions and background commands.
- First Aistee prototype should likewise display live output and accept input **inside Aistee**, starting with a small Android shell and a real process/PTY bridge. Add a packaged or installed Linux userland only when actual agent CLI dependencies or developer tools require it.
- Xed is an architecture reference, not an SDK Aistee can call across apps or source to copy without reviewing its GPL-3.0 licensing and dependencies.

| Component | First proof | Later capability |
| --- | --- | --- |
| Terminal UI and session manager | In-app terminal pane with live output, input, resize, Stop, exit status and bounded scrollback; close processes when sessions end. | Multiple persistent tabs, keyboard shortcuts and background session recovery. |
| Android execution | Spawn a command with an argument array, explicit working directory and per-session limits; validate start/stop on the user's device. | PTY-backed interactive tools, process groups and robust Android foreground lifecycle. |
| Linux userland | Evaluate only after the shell proof: reproducible rootfs install/update, ABI compatibility, footprint, executable loading and extraction integrity. | Git, language runtimes and independently configured agent CLIs; PRoot maps paths but does not isolate Aistee secrets. |
| Language servers | Defer until there is an editable code workspace; decide whether diagnostics/completion are useful to the agent/editor. | Start LSP processes via stdio or socket per project, with install/update controls, resource limits and cleanup. |
| Optional external Termux | A separate opt-in compatibility bridge for users who already manage a Termux environment. | Noninteractive `RUN_COMMAND` dispatch and a completion result; it cannot replace the in-app live terminal. |
| Artemis | Run device UI smoke tests from a development host via ADB. | Test agent commands and terminal lifecycle on real devices. |

- Xed's published configuration binds a wide range of host paths into its Ubuntu guest, including `/data`. Aistee must design its own narrower data boundary and test what the actual process UID can read; neither a PRoot mapping nor a chosen working directory is a security boundary. Xed's extension terminal API is internal to Xed; integration into Aistee calls for an Aistee-owned runtime.
- Optional Termux `RUN_COMMAND` Intent needs its Android permission and `allow-external-apps=true`. Returns a bounded completion result via `PendingIntent`, not an in-app live stream; Android background launch behavior needs device testing.

## Reference architectures: Happy and TermFold (November 2026)

Two complementary hosts, not two more account-backed Web providers:

| Reference | Verified product shape | Aistee adaptation | Boundary |
| --- | --- | --- | --- |
| [Happy](https://github.com/slopus/happy) | Multi-model CLI/desktop agent sessions shown on mobile, encrypted relay, reconnectable control, subagents and shared session steering. Its server uses separate durable sequence-numbered updates and ephemeral presence. | Optional paired *remote* agent runtime: session list, streaming turns, tool/permission receipts, reconnect, Stop and explicit host identity. Reuse Aistee's Jobs and trace UI rather than another chat database or scheduler. | Aistee works locally with no relay account. Remote pairing, sync and E2EE are opt-in; WebView sign-ins and provider keys stay outside this transport. |
| [TermFold](https://github.com/Bibarud/TermFold) | App-managed Debian 13 via PRoot, PTY/terminal, JSON-RPC Agent Client Protocol (ACP) sessions, native permission/plan/model controls, project files, and a separate agent-controlled browser preview. | Optional *on-device* Agent Lab runtime with project-aware terminal, bounded ACP event adapter, approval cards, resumable local sessions and an isolated project preview. Reuse Project Library, existing command consent and native UI. | PRoot is not a security sandbox. Do not grant shell processes the WebView cookie store, API keys or unrestricted app-private data. No agent browser automation in signed-in provider tabs. |

### Protocol and UI contracts

- **Keep protocols separate.** ACP = the *Agent Client Protocol* (agent client ↔ CLI over stdio JSON-RPC), not the similarly named agent-to-agent REST protocol and not Happy's own encrypted session-event wire format. Normalize each runtime through one Aistee-owned session/trace event model, adapters at the edge; never label a custom wire stream "ACP-compatible" without actually implementing ACP.
- **Render capabilities only when advertised.** Accept agent-provided model/mode/reasoning choices, plans, slash commands, tool status, file locations and approval options through typed, bounded events. No invented model selector or universal permission mode. Resume needs a real persisted ID; reconnect needs explicit reconciliation instead of blind command replay.
- **Reuse Aistee ownership.** Project Library remains the source for files/artifacts, Jobs owns durable progress/cancel/error, native tool registry owns scoped approvals, ordinary Web chat screen remains provider-owned. Render only a safe bounded preview of tool output; preserve raw records as explicit, user-controlled local exports where appropriate.
- **Remote trust is scoped.** Pair a host with an explicit fingerprint/QR and revocation, verify its identity each reconnect, encrypt session content before it reaches an optional relay, sequence durable events, treat ephemeral presence as advisory. A remote client may ask to approve an action but cannot silently broaden grants. Happy's sandbox-driven permission bypass policy is not Aistee's consent policy.
- **Local host is opt-in.** First establish an Android process/PTY lifecycle and an inert ACP event mapper using synthetic fixtures. Test supported API/ABI combinations, true app-UID filesystem access, background/foreground service limits, cancel behavior, memory and thermal impact before adding a Linux image or downloading CLI packages. TermFold's [Android compatibility research](https://github.com/Bibarud/TermFold/blob/main/docs/ANDROID-COMPATIBILITY.md) reports a successful higher-target experiment on one Android 16 tablet, not broad compatibility or Play approval.
- **Agent browser is a separate surface.** If added, use a project preview WebView with isolated data and origin/URL limits, visible session ownership, explicit per-action grants and emergency Stop. Snapshot only necessary current-page elements and bounded deltas. Never repurpose signed-in ChatGPT/Claude/Gemini WebViews, inject a background controller into them or treat model output as the user's click.

### Subscription-backed runtime routes (December 2026)

**Goal:** reuse a user's eligible, provider-authorized coding subscription without confusing it with ordinary API billing. A provider account is not a universal API key. One explicit funding route per session; no automatic paid fallback.

| Route | Supported route and entitlement | Aistee integration gate |
| --- | --- | --- |
| **ChatGPT plan (already in Aistee preview)** | Official [Sign in with ChatGPT for OSS](https://developers.openai.com/siwc/token-sharing-open-source) grants optional `chatgpt.tokens.use.direct` for eligible Responses requests, with user consent and plan limits. Identity sign-in alone is not permission to infer. | Reuse `ChatGptPlanSignIn`, `ChatGptPlanCredentialStore`, `ChatGptPlanTokens`, account-bound native Responses and existing route picker. Confirm available models/scopes before exposing Agent Lab; no second OAuth vault or API-key fallback. |
| **Codex CLI (local or trusted host)** | Official [Codex login](https://learn.chatgpt.com/docs/auth?surface=cli) supports ChatGPT-plan sign-in; [Codex app-server](https://learn.chatgpt.com/docs/app-server?site_variant=chatgpt) exposes session events and approvals. OpenAI also documents a [SIWC app-server path](https://developers.openai.com/siwc/token-sharing-open-source/codex-app-server). | Prefer `codex app-server` on its own host with an authorized sign-in and typed session adapter. No reading/copying `auth.json` from unrelated installations or exposing access tokens in remote connection metadata. |
| **Claude Code (original binary)** | Anthropic lets an end user sign in to **unmodified Claude Code** with an eligible subscription. Its [legal guidance](https://code.claude.com/docs/en/legal-and-compliance#authentication-and-credential-use) prohibits third-party apps from collecting/intermediating plan OAuth tokens or routing custom Claude API calls with those credentials. | An opt-in user-owned CLI runtime, with its own provider sign-in and session UI; no Aistee Claude-subscription token login. Native Messages API continues to use an explicit API key or approved cloud-provider route. Review actual license/embedding terms before bundling. |
| **Grok Build** | Official [Grok Build](https://docs.x.ai/build/overview) offers interactive/headless CLI and ACP; `grok login` signs the CLI in. [Grok plan usage](https://docs.x.ai/grok/faq) may share a weekly allowance across Build and other Grok products. | Use a verified Grok CLI/ACP adapter with its own sign-in; probe models, permissions and plan availability. Do not turn a Grok website session into an xAI API credential. |
| **Google Antigravity** | [Official ACP](https://antigravity.google/docs/cli/acp/): `agy acp`, provider-owned sign-in. [FAQ](https://antigravity.google/docs/faq/) permits an unmodified runtime behind a custom UI, not a raw inference proxy. | Installed, independently authenticated host; ACP v1 codec in shared. UI, process isolation, real-device and session tests pending. |

- **Gemini Ultra inference:** [pilot](https://aistudio.google.com/docs/google-ai-plan-in-other-apps) through 2027-01-09; seven named apps only, Aistee not eligible. Separate quota and OAuth from Antigravity. No unapproved auth adapter or proxy.
- **Ownership:** CLI credentials stay inside the official CLI/runtime and its OS credential store. On-device execution must not expose Aistee's WebView cookies or app-private secrets. Remote hosts have separate identity, pairing and revocation; never export the Android ChatGPT grant by default.
- **UI contract:** session card states **provider · runtime · sign-in account · plan or metered API · execution host · effective permissions**. Unknown eligibility/remaining quota stays **Unknown**, not “Unlimited” or “Free”. Stop/revoke explicit. Provider limits and refresh errors stay visible.
- **No silent spend:** user chooses plan versus API route before execution. Subscription limit, unsupported tool, missing scope or revoked login stops that route; never retry on a paid key, different account or different provider without a new explicit choice. Credits used only if separately authorized.
- **Order:** finish real-device tests of the existing ChatGPT-plan preview first; then one Codex app-server session adapter; then a user-owned Claude Code process adapter with current policy review; Grok ACP and Antigravity follow supported host/device checks. Reuse the single Agent Lab/Jobs/trace and permission architecture, not another chat store.

### Practical next implementation gates

1. **Protocol/UI proof without execution:** ACP v1 framing, text/tool updates, permission cancellation and terminal outcomes covered by shared fixtures. Session/turn state, plan, permission UI and reconnect still pending. Agent Lab and the unified trace explorer are planned in [product ideas](product-ideas.md#agent-lab--runtime-interoperability), not shipped - render only to a debug/fixture view or test snapshots until a real destination exists. Test out-of-order, duplicate, unknown and oversized events. No processes, downloads, cloud sync or shell permissions.
2. **Local process proof:** debug isolated-process slice below, including real-device UID/app-private access audit and reliable Stop. ACP stdio transport only after processes can be safely owned and closed; don't spawn a CLI just because a JSON model validates.
3. **Optional remote handoff:** pair one trusted host/runtime, reconnect without duplicate side effects, show tool/permission receipts and protect encrypted local state. Session collaboration and multi-agent steering come after single-user correctness.
4. **Linux and browser expansion:** opt-in rootfs/runtime provisioning, update/reset/export workflow, verified agent CLI compatibility, background behavior, separately isolated project browser controls. Before model-driven CLI execution, require verified OS-enforced isolation from Aistee-private credentials, cookies and files; informed consent alone cannot replace that boundary. Only harmless user-initiated process/PTY proofs may run without it, with no models or secrets. A working directory or PRoot mapping is not isolation. Do not copy TermFold's target-SDK or shared-UID assumptions without measuring Aistee's supported devices.

### Debug isolated-process proof

Status: **debug sources and tests only; device verification pending. Not a terminal, agent runtime or shipped capability.**

- `DeviceShellProbeService` exists only in the debug source set and debug manifest with `android:isolatedProcess="true"` and `android:exported="false"`. Release manifests and release source sets contain no probe service or client.
- IPC accepts only a fixed `ECHO` or `SLEEP` enum. Command paths, arguments, working directory, stdin, workspace and model content never cross the boundary. The service maps the enum to a closed argument array.
- The app-private canary path is derived from the service's own `filesDir`; clients cannot supply paths. Results never include canary content. `canaryReadable = null` means not checked or inconclusive, never permission denial; only an explicit `false` records `EACCES`/`EPERM`/`SecurityException`.
- JVM tests cover closed argv, invalid modes, bounded output and canary error classification. Instrumentation tests require a different service UID/PID, the expected canary path with explicit permission denial, bounded fixed output, confirmed process termination after Stop, bounded connection/result waits and owner-only Stop.
- Android documents `isolatedProcess` as isolated from the system with no permissions of its own. Native executable launch, SELinux behavior, filesystem denial and lifecycle still require the instrumentation proof on supported devices; a manifest flag alone is not evidence.
- If launch fails, the canary is readable or its status is inconclusive, the proof fails and model-driven shell remains disabled. Network and external-storage access remain separate unverified gates. Next gate after a passing device proof: user-initiated exact-argv review through the existing `CapabilityDecision` boundary and an explicit file-descriptor workspace bridge. No automatic execution, camera, microphone or accessibility in this slice.
- Platform reference: [Android `<service>` element, `android:isolatedProcess`](https://developer.android.com/guide/topics/manifest/service-element#isolatedProcess).

## Authority and data boundary

- Terminal command has broader effects than an ordinary built-in tool. Existing `ALLOW / DENY / ASK / REQUIRES_USER_INTERACTION` decision must be applied to a **specific** command request. Imported skills and WebView page content never acquire terminal execution by being present in context.
- Default to command review. Automatic execution is a deliberate session choice with a visible scope and Stop control; must not be represented as confined to the selected folder unless that restriction is enforced by a real isolation boundary. A working directory and a prompt instruction are not isolation.
- Show a command's exact invocation, exit status, truncated-output indicator, changed-file summary. Bound agent turns, execution time, input/output bytes, retained history. Terminal output and repository files are untrusted model input.
- Keep shell history, transcripts, and backups free of Aistee API keys by default. Do not mount or copy private chat/WebView storage into the runtime. User-selected document URIs need an explicit import/export or file-descriptor bridge; Android app-private paths are not shared between Aistee and Termux.
- Evaluate automatic execution only after testing the runtime's effective filesystem, network, and secret access. If commands run under Aistee's app UID, assume they can reach the app's private data until proven otherwise.

## Small implementation slices

1. **In-app shell proof:** add an experimental terminal pane and session controller; start a harmless native command, stream output while it runs, accept input, resize and Stop on a real device. Validate process termination and measure which private Aistee paths the process can reach. No model-driven commands in this slice.
2. **Agent session:** add a typed terminal tool to the shared registry and provider-specific native tool adapters where tool calls are already verified. Show provider/model and command approval receipts; implement a bounded loop, Stop, and a persisted result summary. Keep distinct from the existing async provider Jobs and from active imported skills.
3. **Linux/PTY expansion:** prove interactive PTY behavior, lifecycle and resource limits on supported Android versions/ABIs. If required for usable CLI agents, prototype reproducible rootfs installation and PRoot, measure APK/storage cost, and review license/dependency obligations. Static inspection of the supplied Mobile Harness APK found an arm64 runtime archive and PRoot library, but does not establish secure or portable behavior.
4. **Editor/LSP and optional Termux:** add language servers only alongside actual code editing and diagnostics. Evaluate Termux dispatch only as a user-selected fallback; its result callback does not provide the main terminal UI.
5. **Artemis testing:** from a development host, script the user journey (open Terminal agent, choose model/workspace, approve or reject a command, observe live output, stop), collect screenshots/logcat, and assert UI states. Run on a connected test device or emulator when available; avoid installing a host Python/ADB/scrcpy stack in every docs or ordinary build job.

## Sources and verification

- [Google Artemis](https://github.com/google/artemis): host-side CLI/MCP, ADB-connected device workflow, and optional Android accessibility helper.
- [Xed terminal architecture](https://xed-editor.github.io/Xed-Docs/docs/terminal/advanced.html), [terminal process API](https://xed-editor.github.io/Xed-Docs/docs/extensions/general/terminal.html) and [LSP process connections](https://xed-editor.github.io/Xed-Docs/docs/extensions/general/lsp-server.html): reference for a built-in terminal, PRoot and optional editor tooling.
- [Termux RUN_COMMAND Intent](https://github.com/termux/termux-app/wiki/RUN_COMMAND-Intent): optional external-app bridge and its completion-only result.
- Existing Aistee boundaries: [provider runtime](provider-runtime.md), [product ideas](product-ideas.md), and the built-in tool capability registry.

This is a design proposal, not a shipped feature. The in-app process/PTY experiment requires Android device validation before product promises.
