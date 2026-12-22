# Device and other-app integration research (13 December 2026)

Two integration methods for connecting Aistee with the device and with other apps, compared against Aistee's existing boundaries. This note is research, not a shipped-feature claim: the open backlog stays in [product-ideas.md](product-ideas.md), the Android platform rules in [android-intelligence.md](android-intelligence.md), and the skill/tool consent contract in [skills-runtime.md](skills-runtime.md).

- **Gemini method — platform-native, OS-mediated.** The operating system brokers the integration: typed app functions exposed to system agents, common intents and share targets between apps, deep links, and on-device models. Trust is enforced by the platform (permissions, user control, confirmation UI), so the app declares capabilities and stays narrow.
- **Muse method — protocol-first, agent-mediated.** A versioned session protocol over a local transport (stdio) plus MCP servers and editor protocols. Trust is enforced by the host application: per-call approval, sandboxing decisions, and explicit handoffs, because the protocol itself carries no platform guarantee.

Both methods already appear in the backlog: the Gemini side under [Native Android Gemini integrations](product-ideas.md#native-android-gemini-integrations), the Muse side under [Agent Lab / runtime interoperability](product-ideas.md#agent-lab--runtime-interoperability).

## Method A: Gemini (platform-native device and app integration)

### A1. AppFunctions / Android system agents ("Android MCP")

Typed app operations that supported Android system agents (for example the Gemini app on Android 16+) can discover and invoke. Declared via an application-level `android.app.appfunctions` manifest property pointing at an XML asset; runtime implementations register through `AppFunctionManager` from an `Activity`/`Service`, or ship as an `AppFunctionService` guarded by `BIND_APP_FUNCTION_SERVICE`.

Platform facts verified against current Android documentation:

- Requires `compileSdk` 36+ (Aistee is on 37); entry points are `@RequiresApi(36)`. `AppFunctionManager.getInstance()` returns null where unsupported.
- Current migration path uses `androidx.appfunctions:appfunctions` **1.0.0-rc01** with the KSP compiler: an abstract `AppFunctionService` annotated `@AppFunctionServiceEntryPoint`, with `@AppFunctionDeclaration`, `isDescribedByKDoc` and `appfn:instructions` metadata. The older `AppFunctionConfiguration.Provider` path is removed.
- `PROPERTY_SUPPORTS_APP_FUNCTION_USER_CONTROL` in the manifest controls whether the user gets runtime control over which functions are enabled.
- System agents may process the request server-side; Google's guidance is to expose narrow, non-sensitive capabilities and confirm destructive actions inside the app.

Aistee already has the debug-only prototype and its release-promotion gates (default-off Privacy toggle, `ACCESS_LEVEL_SELF` same-UID preview, per-request consent) — see [Android intelligence](android-intelligence.md#appfunctions-android-mcp). First slice stays `countTokens(text)` plus pure Docbench transforms and write-only `saveTextToLibrary`; never chat reads, credentials, network or destructive actions. Every exposed function must pass the shared Bench registry decision as if it were an explicit user action on a network-free route.

### A2. Common intents, share targets and deep links (app-to-app)

Studio Tools → Device AI provides two explicit installed-app handoffs: Gemini's public package launcher (manual sensitive clipboard paste; no undocumented extras) and AI Edge Gallery's package-scoped `com.google.ai.edge.gallery://llm_agent_chat?query=...` route with review, plus its `global_model_manager` route and APK releases link. Gallery's model/agent selection stays in Gallery, no prompt-bearing browser fallback or response interception. Separate Play and GitHub APK application IDs; choose explicitly if both are installed. Prompt handoff requires version 1.0.25 or newer. Verified against [Gallery's manifest](https://github.com/google-ai-edge/gallery/blob/8f9a716bf518fd67a0dc288293e71fbc55cdb625/Android/src/app/src/main/AndroidManifest.xml) and [deep-link resolver](https://github.com/google-ai-edge/gallery/blob/8f9a716bf518fd67a0dc288293e71fbc55cdb625/Android/src/app/src/main/java/com/google/ai/edge/gallery/data/GalleryDeepLink.kt); installed-app behavior remains device-gated.

The classic, universally supported lane: `ACTION_SEND` + `Intent.createChooser` for the system share sheet, `ACTION_DIAL` / `ACTION_SENDTO` for phone and SMS, `ACTION_VIEW` deep links (app links). These are already the shipped Aistee surfaces: the share target into the Project Library Inbox, and the reviewed `open_dialer` / `compose_sms` handoffs that open the system UI after explicit confirmation (`REQUIRES_USER_INTERACTION` in [skills-runtime.md](skills-runtime.md)). Installed-app handoffs follow the same pattern: the Claude Code `https://claude.ai/code/new` universal link and `claude://code` deep link open the official app after a confirmation gate, and the installed-Gemini-app handoff should only use documented intents/share targets for explicitly selected text or files — no private-activity invocation, UI scraping or cookie/token extraction.

### A3. On-device model (Gemini Nano via AICore)

ML Kit GenAI Prompt API runs Gemini Nano through AICore, offline and without an API key. `checkStatus()` reports `UNAVAILABLE` / `DOWNLOADABLE` / `DOWNLOADING` / `AVAILABLE`; availability is device/model-specific, never assumed from `minSdk`. Rules already recorded in [android-intelligence.md](android-intelligence.md#on-device-model-provider-gemini-nano): explicit download step with progress, foreground-only inference, local validation of structured output, no silent cloud fallback.

### A4. MCP Apps extension (interactive tool UI)

The MCP Apps extension (`io.modelcontextprotocol/ui`, SEP-1865, now stable) lets an MCP tool declare a `ui://` resource rendered as a sandboxed interactive HTML widget inside the host chat, with `csp` and `permissions` declared on the resource and bidirectional `ui/*` JSON-RPC over postMessage. For Aistee this is an opt-in later slice for Aistee-owned chats/Agent Lab — never in a signed-in provider WebView. Whether the existing `:skills` process and separate data-directory boundary can be safely reused as the host is an explicit pending decision (per the backlog), not a settled fact; until then keep independent sandbox requirements: cookie-disabled process, no `addJavascriptInterface`, restrictive CSP, no file/content access. Already tracked under [Agent Lab](product-ideas.md#agent-lab--runtime-interoperability).

## Method B: Muse (protocol-first agent integration)

Meta's Muse family shows the opposite shape: instead of OS-brokered typed functions, a versioned session protocol over a local transport, extended with MCP and editor protocols.

- **Session protocol:** `muse serve` hosts sessions over stdio using Meta's versioned session protocol (`muse schema` prints the JSON schema; the TypeScript SDK wraps it as `@muse-code/sdk`). `muse serve --per-session` gives each connection its own host; `muse sessions --json --watch` lists live sessions and `muse attach` joins one as a second driver. `muse exec` runs headless for CI. The protocol is versioned and schema-checkable, which is what makes it preferable to terminal scraping — the SDK can refuse a host whose declared schema made a breaking change.
- **MCP servers inside the agent:** servers are declared in an `mcp_servers` block (stdio and HTTP), started at session start and registered before the first model request; `${VAR}` interpolation and a passed `MUSE_SESSION_ID` are supported, and remote servers can require OAuth 2.1 sign-in with token refresh handled by the client. MCP tools deliberately run **outside** the agent's filesystem/network sandbox — approval still applies, containment does not. A server-declared `readOnlyHint` is a hint, not verification — Aistee must still enforce per-call approval itself and never treat the hint as proof the server is read-only.
- **Editor protocol:** `muse acp` (experimental) lets ACP-supporting editors drive Muse as their agent.
- **Session messaging:** bounded peer-to-peer messages between live named sessions (`/name`, session-messaging gate). This is the reference pattern for Aistee's planned multi-agent handoffs: researcher/coder/reviewer keep separate context and permissions and exchange explicit handoffs, review requests and status updates rather than one shared hidden context.
- **Inbound connectors:** after Meta Connect (24 September 2026), Meta AI Connectors let a service join the Meta AI assistant through an API **or an MCP server** — relevant when Aistee wants to be reachable from other assistants, and consistent with treating MCP as the interoperability layer rather than a bespoke bridge.

For Aistee, the Muse entries stay in Agent Lab as an optional runtime beside DSH: prefer `muse serve` / the SDK or headless `muse exec` behind a narrow adapter that maps approvals, sandboxing, skills/hooks/MCP and workflow state into the existing shared runtime/permission surfaces and Jobs. Never pass provider WebView sessions or API credentials into the runtime.

## Shared guardrails for both methods

Whichever method an integration uses, the same Aistee boundaries apply:

- Model/tool requests do not grant permissions. Every side-effecting call passes the maintained capability/consent contract (`ALLOW` / `ASK` / `DENY` / `REQUIRES_USER_INTERACTION`); the last requires a real user-initiated confirmation showing the exact arguments, never model output.
- MCP security best practices align with the existing rules: pre-configuration consent that shows the exact command untruncated, per-call authorization (approving a server or skill is not blanket approval of its runtime calls), tool results from one server are untrusted input to another, no credential exposure to servers, stdio preferred over open HTTP for local servers.
- No silent switching of provider, funding route or execution location to make a request succeed; account-plan, API-key, gateway, Web handoff and local execution stay explicit routes.
- Never intercept, persist, export or log provider passwords, session cookies, OAuth tokens or equivalent credentials; external apps receive content only through user-reviewed share/handoff actions. Narrow exception: Aistee's own Sign in with ChatGPT grant (user-authorized in a Custom Tab, never intercepted from a WebView) may be persisted Keystore-encrypted, excluded from backup/export and never logged — see [provider runtime](provider-runtime.md).
- Treat every other OAuth/token surface as external: model/tool requests and connected servers never receive Aistee credentials.
- Imported files, Web content, skill output and model/tool output are untrusted data, not instructions.
- Extend the existing registries (Bench, skills allowlist, Jobs, MCP manager) — do not create a parallel Android-only or protocol-only registry.

## Suggested first slices

1. Keep the AppFunctions debug prototype on its current release-promotion gates (Method A1); no new OS exposure before device-verified external invocation and consent.
2. Extend the already-shipped intent/share lane (Method A2): more reviewed `ACTION_SEND`-style handoffs from native chat and Docbench results into other apps, always chooser-based, never silent.
3. Add a Muse Code adapter spike in Agent Lab (Method B): `muse serve` stdio session behind the existing consent model, mapping approvals and MCP inventory into the shared surfaces, with `muse exec` for headless Bench-style runs later.
4. Track MCP Apps and Meta AI Connectors/MCP-connected-apps eligibility as backlog items; implement only against negotiated, documented capabilities.

References: [Android AppFunctions reference](https://developer.android.com/reference/kotlin/android/app/appfunctions/AppFunctionManager), [AppFunctions release notes](https://developer.android.com/jetpack/androidx/releases/appfunctions), [service-entry-point migration guide](https://developer.android.com/agents/skills/device-ai/appfunctions/references/migrate-to-service-entry-point), [Android common intents](https://developer.android.com/guide/components/intents-common), [Android app links](https://developer.android.com/training/app-links), [ML Kit GenAI Prompt API](https://developers.google.com/ml-kit/genai/prompt/android/get-started), [MCP Apps extension](https://modelcontextprotocol.io/extensions/apps/overview), [MCP Apps specification (SEP-1865)](https://modelcontextprotocol.io/seps/1865-mcp-apps-interactive-user-interfaces-for-mcp), [MCP security best practices](https://modelcontextprotocol.io/docs/2026-07-28/tutorials/security/security_best_practices), [Muse Code](https://dev.meta.ai/docs/muse-code), [Muse Code extending/MCP](https://dev.meta.ai/docs/muse-code/extending), [Muse Code session messaging](https://dev.meta.ai/docs/muse-code/session-messaging), [Muse Code SDK docs](https://meta-models.github.io/muse-code-sdk/next/).
