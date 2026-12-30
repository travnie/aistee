# Provider runtime notes

Provider runtime constraints and technical TODOs. WebView provider matrix: main `README.md`.

## Product priority

- Account-backed web chat first: improving the normal ChatGPT, Claude, Gemini, DeepSeek, Kimi, Vibe and other provider web experiences takes priority over more API-key-only surfaces.
- Native/API chat useful for compare, diagnostics and provider experiments, but the secondary path when priorities compete.
- WebViews: prefer verified provider behavior over speculative DOM hooks - session/login handling provider-owned, uploads and focused-composer insertion preserved, activity selectors only after the provider surface is verified.

## Current shape

Portable provider/model/profile data: `shared`. HTTP transport: Android `AiChatService`; `StudioViewModel` coordinates chat state and rendered profile instructions.

| Provider | API shape | System instructions | Streaming | Conversation state today |
| --- | --- | --- | --- | --- |
| Gemini | `generateContent` REST | `systemInstruction` | SSE | bounded provider content replay with opaque thought signatures |
| OpenAI | Responses API | `instructions` | Responses SSE | bounded provider output-item replay with encrypted reasoning, `store=false` |
| Claude | Messages API | top-level `system` | SSE | bounded provider content replay with opaque thinking blocks |
| DeepSeek | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |
| Kimi | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |
| OpenRouter | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |
| AIHubMix | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |
| Vercel AI Gateway | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |
| Custom endpoint | OpenAI-compatible chat completions | `system` message | SSE | bounded visible text replay |

Custom endpoint (user's own base URL):
- HTTPS only, no query, fragment or userinfo.
- Chat: `<base>/chat/completions`; models: `<base>/models` plus optional configured fallback model.
- Key optional, sent only when set; requests never follow redirects.
- Each successful live reply stores an opaque endpoint fingerprint (never the URL); after an endpoint change, turns from the previous endpoint stay visible but are not replayed to the new one; untagged replies (errors, simulation) never replayed.
- Catalog response size-capped before parsing.
- Capabilities declared conservatively (text chat, streaming, no client tools) until they can be probed.

- Generation and gateway model-catalog requests coroutine-cancellable: cancelling their coroutine cancels the underlying OkHttp call.
- SSE parsing shared: accepts multi-line `data:` events, propagates provider error events, stops at provider completion or `[DONE]` where applicable.
- Transport, SSE and provider-history regressions: local JVM/shared tests. CI runs `:app:testDebugUnitTest` and `:shared:desktopTest`; device-dependent coverage reserved for Android/WebView behavior rather than provider transport semantics.

## History invariants

`buildBoundedProviderTextTurns` is the source of truth for replaying text history. Keep these properties intact:

- append the current user prompt exactly once;
- replay only successful, complete, non-simulated assistant responses from the selected provider;
- replay a prior user prompt only when that provider produced a replayable response to that turn;
- scan newest-first; stop at turn/character budget, without building older turns or validating discarded replay state;
- bound history by both turn count and approximate character budget;
- reserve history budget for the current prompt and system instruction;
- keep provider-owned replay state opaque, provider/model-scoped, budgeted only when replayable, and out of serialization/UI/export/log output.

Compare/switch-provider flows: a provider should not receive user turns it never answered unless that behavior is explicitly redesigned.

## Prompt Studio boundary

- Rendered Studio instructions can attach to native chat as the provider's native system/developer instruction; not duplicated into normal user history.
- Account-backed WebViews: `StudioPromptBridge` applies the rendered prompt only to a recently focused, empty eligible composer; refuses non-empty editors and off-provider pages.
- Clipboard fallback: UI escape hatch, not a second injection implementation.
- Do not add one universal set of sampling/reasoning parameters just because the UI can expose sliders: provider defaults and model families differ. Controls should be capability-driven and omitted when the provider recommends its default.
- Example: Gemini 3 documentation recommends keeping temperature at default `1.0`; lowering it can degrade reasoning behavior. A global temperature override would therefore be actively harmful for some current models.

## Reasoning/state gaps

### Gemini

- REST path stateless; Aistee retains the full model `Content` chunks returned by Gemini alongside visible text. Subsequent Gemini turns replay those model-owned chunks unchanged, including an empty-text final part when it carries `thoughtSignature`.
- Mirrors GenerateContent SDK behavior while preserving the existing local/provider-scoped history boundary.
- `providerReplayState`: ephemeral opaque transport state; excluded from `ModelChatMessage` serialization; never rendered as chat text, exported to Markdown, logged or rewritten.
- Replayed and charged against the history budget only for the exact model that produced it; model switches and invalid/legacy state fall back to the existing visible-text reconstruction instead of making the chat unusable.
- Streaming capture runs through the terminal `STOP` event so signature-only final chunks are not dropped.
- A future move to Gemini Interactions can still be evaluated, but only with an explicit privacy/storage decision because that would change the current client-managed stateless model.

### OpenAI

**Native Web Search (direct API key):**
- Chat actions → Send with Web Search; explicit one-shot opt-in on documented models; normal sends unchanged.
- Search uses visible bounded chat history and the selected profile, without opaque replay, active-skill declarations, Bench tools or MCP. Public search queries may derive from chat context; API billing applies.
- No offline queue, account-plan route, compare, simulation or automatic retry. Over-budget requests stay unsent.
- Completed URL citations receive clickable markers in their enclosing Markdown block; oversized or unparseable answers fall back to plain text with exact offsets.
- Exports: uncited retain Markdown v1; cited use v2 byte-framed sources and optional synthetic top-level fence closers on all turns within the Markdown render limit. Both stay outside original message bytes; import validates the closer against the original body.
- Import accepts v1/v2; imported sources show their host, remain clickable on oversized literal answers, and never enter replay. Older v1-only apps cannot re-import cited v2 files.
- Real-device/provider verification: follow-up work.

- Responses API client-managed and stateless with `store=false`. Aistee requests `reasoning.encrypted_content`, retains the complete ordered `response.output` array as ephemeral provider replay state, and sends those output items back between the matching user turns on the next request - preserves encrypted reasoning items without exposing or rewriting their contents.
- OpenAI replay state follows the same privacy and bounding rules as Gemini state: transient, provider/model-scoped, charged against the history budget only when valid and replayable, and falls back to visible assistant text after a model switch or malformed state. Streaming captures the final output array from `response.completed`, where the complete Response object is available.
- Stateful alternative: `previous_response_id`. If stateful Responses are evaluated later, `instructions` are not automatically inherited through `previous_response_id`; the active Studio instruction still needs to be supplied deliberately.

### Claude

- Claude reasoning model-aware through the Anthropic Models API. Aistee reads `capabilities.thinking.types` and effort support from the same short model-metadata lookup used for `max_tokens`: adaptive-capable models receive `thinking: {type: "adaptive"}` and high effort only when reported, while legacy extended-thinking models receive a conservative budget only when `budget_tokens < max_tokens` can be satisfied.
- If metadata is unavailable or incomplete, generation uses the 2048 compatibility output limit and omits explicit thinking/effort controls rather than guessing capability support from the model name. That conservative outage entry is cached only briefly before metadata is retried.
- Models API aliases resolve to the returned concrete `id`. Successful alias metadata reused briefly, while requests and replay scoping are pinned to that concrete model so an alias retarget cannot mix opaque thinking state across models.
- Buffered and streaming Messages responses can still report the actual serving model; a mismatch invalidates the linked requested/concrete cache entries.
- When thinking is active, buffered responses retain the complete ordered assistant `content` array as ephemeral provider replay state. Streaming responses reconstruct the provider blocks from `content_block_start` plus `thinking_delta`, `signature_delta`, and `text_delta` events, delaying strict thinking-block validation until the signature delta has arrived.
- `thinking`, `signature`, and `redacted_thinking` data: never rendered, exported, logged, or rewritten; replayed only for the exact model that produced them.
- Responses stopped by `max_tokens`: marked partial and excluded from later history entirely. A model switch or malformed state falls back to visible assistant text.
- Native path: typed client-tool boundary for verified direct providers. Tool-enabled turns use a bounded buffered loop so provider tool-call blocks and results can be replayed exactly within the current turn; ordinary tool-free Claude chat keeps the existing streaming path.
- Provider-returned thinking/redacted-thinking blocks remain opaque and are never exposed as tool input or UI text.

### DeepSeek

- Canonical model ids: `deepseek-flash` and `deepseek-v4-pro`. Saved `deepseek-v4-flash`, `deepseek-chat` and `deepseek-reasoner` selections migrate locally to `deepseek-flash`; the two older chat aliases retain their implied `none`/`high` effort during migration.
- Saved-selection compatibility boundary, not a claim that retired provider ids remain callable.
- `deepSeekReasoningEffort` nullable per conversation. Null omits `reasoning_effort` and preserves the provider default (`high`); explicit values are restricted to `none`/`low`/`high`/`max` and models in the maintained DeepSeek capability set.
- Foreground sends snapshot the effort with the rest of the route, so changing the picker before dispatch fails the route check instead of mutating the request; an already dispatched HTTP call retains its original value.
- Offline queues and Direct Reply read the same persisted conversation field. Buffered and streaming payloads share `OpenAiCompatibleProtocol`, and other providers never receive the field.
- Direct DeepSeek chat completions: service-level function-calling foundation for explicit synthetic tool definitions and executors. Buffered and SSE rounds use `tools`, `message.tool_calls` and `role=tool` messages with matching `tool_call_id`; indexed stream fragments are joined before validation.
- `reasoning_content` replayed only inside the current DeepSeek/model turn; never rendered, exported, logged or persisted as replay state.
- Normal `NativeChatSendRuntime`: DeepSeek tools off by default. `enableDeepSeekToolCalling` is set only for a single direct send with explicit offered definitions; the foundation alone enables no production Bench, skill, MCP, shell or Library-writing tools.
- **DeepCode Library read-only slice:** the canonical `deepcode-library` Bench switch is default-off. When enabled, only direct DeepSeek sends from the visible native-chat tab without MCP or incognito receive `library_list`, `library_read` and `library_search`; other Bench tools, skills, MCP and every Library write remain excluded. Other providers and queued/Direct Reply sends do not receive these definitions.
- Library calls are scoped to the active conversation's selected project and revalidated before every result reaches the model. Project/conversation changes, leaving the chat tab or app foreground, generation stop, switch-off or Quick privacy revoke the scope and cancel the whole tool turn; buffered and SSE dispatches share the same revocation gate, so results from earlier calls are not sent after revocation. Revocation is latched, and privacy/visibility/Bench revisions prevent a toggle round-trip from restoring the old turn. An active scope watcher cancels in-flight work, while one-shot scoped POST bodies block OkHttp status, redirect and connection retries. Receipts contain only coarse scope/destination/outcome labels.
- Dedicated `loadReadOnly` / `loadTextAssetReadOnly` store paths normalize metadata in memory but never save migration/recovery changes or otherwise write `index.json`; they read the base file or legacy backup directly without `AtomicFile.openRead`, and skip asset recovery and legacy content hashing. Project filtering and a scope callback precede asset `readBytes`. List returns at most 50 metadata records; read pages default to 12,000 and cap at 16,000 UTF-16 units without splitting surrogate pairs, with a 1 MB per-asset work limit and a clear error above it. Search uses one immutable index snapshot for budget checks and reads, caps at 20 matches, 50 scanned assets and 1 MB, with bounded excerpts. Shared 40,000-character tool-result bound still applies. Returned content is untrusted, not instructions.
- Tool turns never use persona simulation. Shared round/call/result bounds apply, inconsistent terminal responses fail before execution, and a missing usage report makes aggregate usage unknown. Live DeepSeek API verification remains pending.

### Gateways

- OpenRouter and other OpenAI-compatible gateways may return the model actually used; Aistee captures that response metadata when present and falls back to the requested model/route otherwise, so aliases such as `openrouter/free` can show the actual responder.
- Vercel AI Gateway: same transport path, refreshes its `/v1/models` catalog, retaining text-capable language models ordered by listed input/output token price; Vercel account and API-key budgets remain the authoritative spend controls.

## API processing modes

- Native/API chat: processing controls intentionally small and capability-driven. OpenAI Responses chats can persist a per-conversation **Auto**, **Standard**, **Flex** or **Fast** processing mode; the request adapter maps explicit choices to `service_tier` while Auto leaves the provider/project default untouched.
- Flex: legacy, being retired; exact supported API model IDs only, longer buffered timeout. GPT-6.2/6.3 and future models do not support it. An old Flex selection on an unsupported OpenAI model fails closed; user must choose another tier or Jobs. Never silently retry at Standard prices. [Flex](https://developers.openai.com/api/docs/guides/flex-processing).
- API credits: eligible paid ChatGPT Pro/Business subscribers claim credits in official billing, linked to an owned API organization; use its project API key. Plus/Go/Free are not eligible. Credits expire at billing cycle end; purchased credits can be consumed afterward. Aistee links to the official claim guide and grant dashboard; no balance estimation, auto-recharge, account-linking or fallback. [API credits](https://developers.openai.com/api/docs/guides/chatgpt-api-credits).
- Batch and background execution: separate job-shaped workflows, not fake chat toggles.
- **OpenAI Background Responses: first shipped async slice.** Studio Tools → Jobs creates a standalone Responses request with `background=true` and `store=false`, persists only local job metadata, polls through constrained WorkManager work, supports provider cancellation, and saves completed text to the selected Project Library as Markdown.
- Discounted Background completion windows: `2h` (30% off Standard model tokens) and `8h` (40% off) on [supported models](../shared/src/commonMain/kotlin/ais/tee/data/model/ProviderRuntimeCapabilities.kt) (`openAiDiscountedBackgroundModels`), API key only; `background=true`, `service_tier=default`, non-streaming, `background_options.completion_window`. Soonest remains the default. Persist selected window with job metadata and extend bounded polling for discounted runs.
- WorkManager payload carries only Aistee's local job ID; prompts and API keys are never serialized into WorkManager `Data`.
- OpenAI background execution still requires temporary provider-side response storage for asynchronous execution and polling even with `store=false`; the UI states that boundary explicitly. Automatic polling is bounded and can be resumed manually from Jobs if Android scheduling or network conditions outlive the retry window.
- **OpenAI Batch**: explicit single standalone Responses request through the Files API (JSONL, purpose=batch) and Batch API; 24-hour window, 50% below Standard token rates. Same Jobs, cancellation, bounded polling and Library result capture. Match by `custom_id`, retrieve fixed OpenAI output/error file paths, preserve successful output even if batch expires/cancels. Files expire after 30 days by default; completed requests are billed. No automatic resubmission, no plan funding or multi-request import yet. [Batch API](https://developers.openai.com/api/docs/guides/batch).
- **Claude Message Batches**: same job model; each Aistee batch holds one request (fixed `custom_id`). Request params come from the normal Claude request builder, so model limits and thinking settings match chat.
- Polling: own WorkManager work with exponential backoff that covers the 24-hour batch window. Results are read from the fixed `/v1/messages/batches/{id}/results` path, never from a URL in a response, so the API key only goes to `api.anthropic.com`.
- Batches cost half the normal price; Anthropic keeps batch requests and results for 29 days, and Jobs says so before starting.
- **Gemini Batch**: same durable Jobs and Project Library boundary, one inline `GenerateContent` request per Aistee job. Priced at 50% of the equivalent standard interactive request and targets completion within 24 hours; pending/running jobs can expire after 48 hours.
- Aistee polls only the fixed `batches/{id}` resource on `generativelanguage.googleapis.com`, supports best-effort provider cancellation, and saves successful text to Project Library. Google keeps completed batch results available for 6 weeks by default.

## Usage and comparison metadata

- Gemini and Claude native chat: deliberate provider input-budget preflight for the current draft.
- Gemini: builds the same initial GenerateContent input as Send and submits it to `models.countTokens`; model metadata supplies `inputTokenLimit`, so the UI labels the result exact.
- Claude: builds the same Messages input as Send, including bounded history, the active system instruction, reasoning settings and enabled native tool declarations, then submits it to `messages/count_tokens`; Models API metadata supplies `max_input_tokens`.
- Anthropic documents its token count as an estimate, so Aistee labels Claude input and remaining room as estimated rather than exact. Nothing is counted remotely on each keystroke; either network call happens only after the user chooses the action.
- Native/API responses retain provider-reported usage next to the existing local wall-clock latency. The portable message metadata normalizes input, output and total tokens while preserving optional cached-input and reasoning-token counts.
- Claude input includes direct, cache-creation and cache-read tokens so its normalized input matches Anthropic's billing/accounting semantics; Gemini keeps `thoughtsTokenCount` separate while preserving the provider's `totalTokenCount`.
- Costs recorded only when the response reports them; Aistee does not estimate provider prices in this path.
- OpenRouter requests usage accounting explicitly and may therefore supply a reported USD cost; other OpenAI-compatible gateways are parsed opportunistically when they return compatible usage fields.
- Hidden reasoning content remains opaque and is never exposed by these counters.

## Subscription/account-backed runtimes

Treat account-plan execution as a separate authentication and billing route, not as an API key discovered through login. The portable capability model should be able to distinguish at least `ACCOUNT_PLAN`, `API_KEY`, `WEB_HANDOFF`, `GATEWAY` and `LOCAL` execution sources while keeping one conversation/tool/result model above them.

- OpenAI documents **Sign in with ChatGPT** plan usage for open-source and locally hosted clients: eligible users can authorize Responses API inference against their ChatGPT plan/credits without configuring an API key.
- OSS flow uses dynamic OAuth registration: persist a stable `ext_agent_host_id` per host, begin first registration with `client_id=dynamic_agent_client`, then store the issued per-account/workspace `client_id` with the validated identity, access token and rotating refresh token.
- Flow needs neither a partner API key nor an embedded client secret; inference is enabled only when the granted scopes include `chatgpt.tokens.use.direct`.
- Preview route requests intentionally narrower than ordinary API-key Responses: `store=false`, streaming, explicit input history and documented supported fields/tools. Account-plan OAuth credentials remain separate from API keys and from ChatGPT conversation history.
- Same account-plan access token discovers the connected account's visible model catalog from `GET /v1/models`: keep entries marked for display, preserve the server's ordering and use the returned slug for inference.
- Refresh the catalog after switching account/workspace; the account-scoped catalog, not the API-key model list, is authoritative for this execution source.
- **Shipped account-plan route:** Aistee models execution source separately from provider (`API_KEY`, `ACCOUNT_PLAN`, `WEB_HANDOFF`, `GATEWAY`, `LOCAL`) and keeps a capability map above the shared transport.
- Responses request builder enforces account-plan streaming while preserving API-key defaults.
- Sign-in, refresh/revocation, account-scoped model discovery and native-chat binding are implemented as described below; no WebView cookie reuse or metered fallback. Background processing retains its own explicitly supported routes.
- Request builder remains capability-driven: fields and hosted tools accepted by API-key Responses are not automatically accepted by the ChatGPT-plan route. Current preview supports function/custom tools and selected inputs but not hosted image generation, file search, Code Interpreter, native computer use, hosted MCP/connectors or Responses tool search.

For image generation, keep two explicit routes:
- **API key:** Image API or Responses image-generation tool using current GPT Image models such as `gpt-image-2.5-sunburst` / `gpt-image-2.5-flare`. Aistee can accept an ordinary natural-language image prompt, execute the chosen image route and save the result as an artifact/Project Library item with provider/model provenance.
- **ChatGPT plan/account:** unavailable as a direct Sign in with ChatGPT image-generation request in the current preview. When an account-plan chat/preset requests an unsupported hosted capability, the runtime resolver must stop before sending and offer explicit alternatives such as API-key execution or a provider-owned WebView/browser handoff; never silently switch to metered API billing or emulate private consumer endpoints.

- Codex: first-party precedent for subscription-backed execution outside ordinary Chat - ChatGPT sign-in uses ChatGPT-plan usage/billing, API-key sign-in uses API pricing. Aistee may evaluate Codex app-server as an Agent Lab runtime, but its auth/runtime scope must not be generalized into a universal ChatGPT token.
- ChatKit orthogonal: advanced/custom-server path useful as a UI/session/tool-widget reference and can front an Aistee-owned server/runtime router, but does not by itself convert a ChatGPT subscription into inference.
- A future web/desktop shell may put ChatKit in front of the same runtime router used by native chat, including a separately authorized `ACCOUNT_PLAN` Responses route; ChatKit must not mint, own or receive the Sign in with ChatGPT authorization as if it were a ChatKit credential.
- Keep Aistee's native Compose chat as the default unless ChatKit adds a concrete capability that justifies an embedded web surface.

Account-plan UX requirements:
- show the active funding/auth source beside model/runtime selection;
- never silently switch between plan allowance and API billing;
- expose provider usage/management links and usage-limit recovery;
- keep OAuth/access/refresh tokens in protected storage and out of logs, URLs, browser storage and exports;
- keep multiple provider registrations/workspaces separate;
- invalidate/disconnect cleanly without touching locally owned Aistee chats;
- treat each provider's account-plan capability matrix as independently verified rather than inferred from WebView login.

### Sign in with ChatGPT on Android (preview)

Integration notes for the `ACCOUNT_PLAN` credential lifecycle. Shipped: sign-in, token refresh, sign-out with revocation, and an account section in the API-keys dialog (Custom Tab + loopback).

- Engine: `AiChatService.generateResponse(chatGptPlan = …)` runs the `ACCOUNT_PLAN` route (streamed, `store=false`, account-scoped replay state, client-side native tools via namespaced function definitions and the existing consent/receipt boundary, documented error codes surfaced, never API-key or simulated fallback); `fetchChatGptPlanModels` lists the account's models.
- Chats bind per conversation (`NativeChatConversation.chatGptPlanClientId`, "ChatGPT via" picker): a bound chat runs ChatGPT only on that account's plan, including in All Models fan-out and notification direct replies; a signed-out or ungranted account yields an error reply, never the API key. The model picker shows the account catalog.
- Source: OpenAI's [ChatGPT plan usage for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source) docs. OpenAI's Node/Electron DevKit: reference only (noncommercial license, not usable on Android).

- **Eligibility:** self-serve route for open-source, locally run apps (Aistee is MPL-2.0-licensed and runs on-device); a paid or remotely hosted app needs OpenAI's interest form. No pre-approved client ID: first sign-in uses dynamic registration (`client_id=dynamic_agent_client`, `agent_name_hint=Aistee`) and the callback returns the issued `oaiapp_…` client ID to keep per account/workspace.
- **Host ID:** generate one `urn:uuid:` (or RFC 9278 JWK-thumbprint) `ext_agent_host_id` per install before the first sign-in and keep it across sign-ins, sign-outs and account switches. Opaque identifier, never derived from email or user IDs.
- **Browser and callback:** open `https://auth.openai.com/api/accounts/authorize` in a Custom Tab (never a WebView). The docs require an HTTP loopback redirect on `127.0.0.1` (path `/auth/callback`; only the port may vary), so the app runs a short-lived listener bound to `127.0.0.1` for one attempt and closes it on callback, cancel or timeout. Fresh `state`, OIDC `nonce` and S256 PKCE per attempt; reject mismatched `state` or an unexpected `client_id`.
- **Scopes:** `openid profile email offline_access resource.invoke chatgpt.tokens.use.direct` with `resource=https://api.openai.com/v1`. Plan inference is enabled only if the token response grants `chatgpt.tokens.use.direct`; validate the ID token (JWKS signature, issuer, audience = issued client ID, expiry, nonce) before saving.
- **Storage:** one record per issued client ID + validated `sub`, holding the tokens, granted scopes, expiry and retained ID token (for `id_token_hint`). Encrypt with an Android Keystore key, exclude from backup/export, never log, never put tokens in URLs or WebView storage, and redact authorize URLs that carry `id_token_hint`.
- **Lifetimes:** access tokens last 1 hour; refresh tokens last 30 days and rotate on every refresh. Serialize refreshes per session (refresh and WorkManager jobs) and replace access token, refresh token, expiry and scopes atomically.
- **Sign-out:** POST the refresh token to the discovery `revocation_endpoint` with the issued client ID, retry on network/5xx failures, then clear tokens. Keep the client-ID mapping and host ID for later sign-in; if revocation is unconfirmed, say so and link ChatGPT Settings.
- **Usage:** link to ChatGPT Settings → Usage. Plus plans share one five-hour limit across all apps using the plan, so surface limit errors as plan limits, not app bugs.

**Policy:** `AGENTS.md` carries a narrow exception for this grant only: persisted Keystore-encrypted, excluded from backup/export, never logged. WebView provider sessions, cookies and tokens stay off-limits.

### GitHub Copilot SDK as an optional agent runtime

- Official [Copilot SDK](https://github.com/github/copilot-sdk) can use an eligible GitHub Copilot account (including Free allowances) via GitHub OAuth, or an explicit BYOK route with separate API billing. Drives the Copilot CLI agent runtime through JSON-RPC.
- Do **not** treat a GitHub login, a Copilot WebView or a generic GitHub token as an interchangeable Aistee inference credential. Java SDK alone not a drop-in Android inference backend: prove its CLI host and execution boundary first.
- Adopt the SDK's session lifecycle, streaming, pre/post tool hooks, permission requests and MCP integration behind the **existing** Aistee runtime and capability registries. Do not add a second chat history, memory store, tool registry or permission system.
- Route/funding stays explicit (`ACCOUNT_PLAN` versus `API_KEY` or `WEB_HANDOFF`); external agent execution location is a separate dimension. Copilot's own opaque session state must remain provider-scoped.

Incremental acceptance plan:

1. **Host proof:** exercise a disposable, least-privileged Copilot CLI/SDK session on a supported JVM/desktop host with a real signed-in user, stream/cancel/resume, discover accessible models and verify Free/paid allowance and error reporting. Do not silently retry through BYOK or an owner's automation credentials.
2. **Secure pairing:** design an opt-in Android-to-agent connection with authenticated transport, scoped session access, expiry/revocation and per-user isolation. Keep CLI bound to loopback by default; never expose unauthenticated headless RPC to LAN/public networks or store CLI OAuth tokens in WebView state.
3. **Existing Aistee contracts:** adapt session, model, streaming and tool events into the KMP chat model. Feed tools through current capability decisions, explicit side-effect approval and local receipts; fail closed on lost consent, stale sessions or host changes, and make reconnect/cancel and usage visible.
4. **User-owned context:** opt-in, bounded retrieval from Project Library and `trvny/.ai` adapters. Surface which sources will be sent before dispatch. Provider-owned web history, hidden reasoning and opaque replay never migrate.
5. **Tests:** cover authorization failures, budget exhaustion, reconnect/resume, cancellation, malicious tool/schema output, multi-session isolation and offline Android without an agent host. Keep account-free Aistee usable.

Inspirations are not dependencies: Vercel AI SDK's provider registry and streaming, Copilot SDK's agent loop and hooks, and OpenAI's separate plan-backed route each inform the existing KMP design. Unsupported Claude/Gemini consumer OAuth bridges remain out of scope until an official third-party contract is available.

## Web/account-chat status (checked = implemented; unchecked = open)

- [x] Never invent a fallback Studio prompt when no rendered instructions are active.
- [x] Keep WebView memory/LRU responsive as the provider list grows without clearing provider-owned sessions; use a fresh non-consuming in-page generation probe before destructive LRU eviction so a response that started between native polls stays live when possible.
- [x] Throttle native activity polling for inactive live WebViews while retaining in-page completion latches.
- [x] Skip periodic native activity probes entirely for web providers without verified tracking selectors.
- [x] Keep the mature account-backed Web chats and Google AI Studio first in provider navigation. More chats for remaining Web providers.
- [x] Persist the last selected web chat and favorite chats; starred providers move to a Favorites section in provider pickers.
- [x] Recover individual WebViews after renderer-process termination without clearing provider-owned sessions; selected low-memory loss recreates the last URL, inactive loss stays evicted until selected, and a renderer crash requires explicit recovery. Reopen a recognized conversation URL (ChatGPT, Claude, Gemini, DeepSeek) or open provider home. No auth URLs, query strings, fragments, or persisted recovery state. Live provider verification pending.
- [x] Keep selected, untracked, or activity-uncertain WebView renderers at IMPORTANT priority; only hidden tracked MRU WebViews with freshly confirmed inactivity may waive renderer priority under memory pressure, with renderer termination recovery in place.
- [x] Provider diagnostics and copied reports show WebView support for document-start scripts, message listeners and renderer responsiveness callbacks. Runtime check failures show unknown. Activity tracking reports selector configuration. Signed-in provider checks remain manual.
- [ ] Continue provider-specific mobile performance tweaks where they are measurable and safely scoped.
- [ ] Web stars and timelines: provider-scoped turn-anchor candidates (ChatGPT, Claude, Gemini) are counted in Provider diagnostics (user/assistant/stable-id counts only, never text or attribute values). A Web timeline ships per provider only after on-device counts confirm the selectors; stars only where a stable message id exists, keyed by provider + conversation path + id with no page text stored. Web quote stays design-only until a trustworthy excerpt source exists.

### Manual/account verification (later)

- [ ] **Turn anchors (blocks Web timeline/stars):** on device, open a long chat in ChatGPT, Claude and Gemini, open Provider diagnostics, copy each `turns=user N/assistant M/stable-id K` line and compare with the real message counts. A `user` or `assistant` count that is `0` or differs from the real count means that selector needs fixing before any timeline UI. `stable-id` is only probed for ChatGPT: there it must match the turn total before stars ship (a `0` still allows a timeline); for Claude and Gemini `stable-id 0` is expected and they stay timeline-only.
- [ ] Verify embedded sign-in and file upload for Qwen, Copilot, Z.ai, Grok, Character.AI, Venice and Meta AI.
- [ ] Add generation/unread tracking for newer web providers only after stable provider-scoped controls are verified.

## API/runtime implemented

- [x] Make gateway model-catalog refresh cancellable through the same OkHttp coroutine bridge used by generation.
- [x] Add a provider capability model for transport, instruction placement, response metadata and state strategy; extend it as reasoning controls land.
- [x] Add a provider-neutral client-tool contract with bounded execution loops for Gemini GenerateContent, OpenAI Responses and Anthropic Messages; keep OpenAI-compatible gateways disabled until their routed-model tool guarantees are explicit.
- [x] Add a DeepSeek chat-completions function-calling protocol foundation with synthetic tools, buffered/SSE tests and explicit runtime opt-in; compatible gateways remain disabled.
- [x] Add default-off, selected-project read-only DeepCode Library tools for direct DeepSeek sends from the visible native-chat tab, with no-write store reads, whole-turn revocation checks, bounded work/results and coarse receipts; live API verification remains pending.
- [x] Preserve Gemini thought signatures in stateless `generateContent` by replaying full model `Content` chunks unchanged.
- [x] Preserve OpenAI stateless reasoning items with `reasoning.encrypted_content` while keeping `store=false`.
- [x] Add Claude thinking/effort only through model-aware capabilities; preserve opaque thinking blocks when enabled.
- [x] Record and display the actual routed model returned by OpenRouter when available.
- [x] Resolve Claude runtime metadata from the Anthropic Models API with a short independent lookup budget; cache verified model data, cache alias mappings briefly, and use a short-lived 2048/no-reasoning outage entry so repeated failures do not block every generation while recovery remains automatic.
- [x] Add a provider-aware Prompt Studio preview showing effective instruction placement, history strategy and transport metadata without exposing API keys or hidden reasoning state.
- [x] Parse provider usage/token metadata so comparisons can include latency and provider-reported token/cost information when the API returns it.
- [x] Keep transport/SSE/history tests JVM-testable; device testing should be required only for Android/WebView behavior.

## References

- Google Gemini thought signatures: https://ai.google.dev/gemini-api/docs/generate-content/thought-signatures
- Google Gemini 3 guidance: https://ai.google.dev/gemini-api/docs/generate-content/gemini-3
- OpenAI Responses API: https://developers.openai.com/api/reference/resources/responses/methods/create
- OpenAI Background mode: https://developers.openai.com/api/docs/guides/background
- Anthropic Message Batches: https://platform.claude.com/docs/en/build-with-claude/batch-processing
- DeepSeek function calling: https://api-docs.deepseek.com/guides/tool_calls
- DeepSeek thinking mode and tool calls: https://api-docs.deepseek.com/guides/thinking_mode
- OpenAI model guidance: https://developers.openai.com/api/docs/guides/latest-model
- OpenAI Sign in with ChatGPT: https://developers.openai.com/siwc
- OpenAI Sign in with ChatGPT OSS registration/sign-in: https://developers.openai.com/siwc/token-sharing-open-source/sign-in
- OpenAI Sign in with ChatGPT model discovery/inference: https://developers.openai.com/siwc/token-sharing-open-source/models-and-inference
- OpenAI Sign in with ChatGPT plan-usage preview limits: https://developers.openai.com/siwc/token-sharing-open-source/preview-limitations
- OpenAI ChatKit: https://developers.openai.com/api/docs/guides/chatkit
- OpenAI custom ChatKit: https://developers.openai.com/api/docs/guides/custom-chatkit
- OpenAI image generation: https://developers.openai.com/api/docs/guides/image-generation
- Anthropic prompting/thinking guidance: https://docs.anthropic.com/en/docs/build-with-claude/prompt-engineering/prompt-templates-and-variables
- Anthropic Models API: https://platform.claude.com/docs/en/api/models/retrieve
- OpenRouter routing/fallbacks: https://openrouter.ai/docs/guides/routing/model-fallbacks
- Vercel AI Gateway OpenAI-compatible API: https://vercel.com/docs/ai-gateway/sdks-and-apis/openai-chat-completions

Keep this file focused on provider/runtime behavior. Product-facing provider status belongs in `README.md`; implementation details should live next to code when they become stable enough to stop being TODOs.

### Agent Lab: Codex app-server protocol foundation

- Shared CodexAppServerProtocol handles Codex stdio JSON request/notification framing only: initialize/initialized, thread start/resume, turn start/interrupt, request-ID validation, active-thread text deltas and explicit completed/failed/interrupted outcomes.
- Server-initiated requests (including command and patch approvals) surfaced for an explicit host permission decision; none automatically approved.
- New threads default to read-only sandbox and on-request approval. Does not alter existing native chat, Sign in with ChatGPT credentials, provider billing, or WebView sessions.
- **Not yet connected:** no Android Agent Lab UI, remote host pairing/transport, Codex process launcher, permissions bridge or token handoff in this slice.
- Future desktop/LAN/VPN host owns Codex process, workspace and secure permissions; Android stays a client. The host must not expose raw app-server stdio or its secrets to the network.
- When using plan-backed inference, follow the separately documented OAuth access-token refresh/restart/resume flow; never pass WebView cookies, never silently fall back to API-key billing.
- Architecture rule: Codex app-server is an **opt-in Agent Lab extension**, never an Aistee prerequisite.
- Android native chats, account-backed WebViews, ChatGPT-plan inference, local projects/files/tools and import/export remain fully functional without a paired host, internet access to a host, or a host account.
- Do not auto-start or nag-gate a remote agent. Pairing is explicit and reversible; host offline/disconnect affects only its agent sessions.
- A future remote runtime must be host-neutral (any compatible user-controlled desktop/server, not a hard-coded Legion installation).
- Prefer capable on-device runtimes when independently practical; never move ordinary local functionality behind a remote host.
- Native Android tool calling uses a separate namespaced tool schema on the `ACCOUNT_PLAN` route. Every model-requested tool still passes through the same bounded native executor, skill approval checks and receipts as API-key tools.
- Account-plan tool results are replayed only under the same model and account scope, with no API fallback. This does **not** turn the Android client into a Codex host: app-server remains an optional external runtime.
- **Claude and Google subscription boundaries:** no consumer-token brokering or silent metered fallback. See [subscription-backed runtime routes](terminal-agent.md#subscription-backed-runtime-routes-december-2026) for the current official CLI/ACP and Google AI Ultra pilot eligibility.
- Aistee is not an approved Ultra inference client. Antigravity ACP uses its independently authenticated official runtime; no direct plan-token transport.

Protocol reference: https://developers.openai.com/siwc/token-sharing-open-source/codex-app-server

### Claude Code on Android (official account handoff)

- Studio Tools → Agents offers **Claude Code** as an explicit, outbound handoff through the official https://claude.ai/code/new universal link.
- User composes a task in Aistee, optionally selects a GitHub owner/repository and branch, and chooses Plan (the default) or Code mode. A confirmation gate shows the text before opening the Claude app or browser.
- Separate Open Claude Code sessions action: official claude://code Android deep link, falling back to the Claude Code website if the app is unavailable (the HTTPS fallback may open the new-session composer).
- No silent sharing of existing native chats, files, API keys or tokens. Claude handles login, model access, session storage, plan allowance and any extra usage on its own site/app.

This is an **independent Android entry point**, not a Claude inference adapter, API proxy, Agent SDK client or remote shell bridge. It works without Legion or any paired computer, subject to Claude Code availability on the user's account, and never bypasses Anthropic's published restrictions on third-party Claude OAuth or consumer credential brokerage.

Official documented URL parameters: https://support.claude.com/en/articles/14898120-open-the-claude-mobile-app-with-a-link . Future optional CLI support may integrate only the unmodified Claude Code binary independently authenticated by its end user, with consent and transport security; it must not replace the ordinary standalone Aistee workflow or silently fall back to metered Claude API billing.
