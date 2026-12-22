# Provider runtime notes

This document tracks provider runtime constraints and technical TODOs. The WebView provider matrix stays in the main README.

## Product priority

Aistee is account-backed web chat first. Work that improves the normal ChatGPT, Claude, Gemini, DeepSeek, Kimi, Vibe and other provider web experiences takes priority over adding more API-key-only surfaces. Native/API chat remains useful for compare, diagnostics and provider experiments, but it is the secondary path when priorities compete.

For WebViews, prefer verified provider behavior over speculative DOM hooks: keep session/login handling provider-owned, preserve uploads and focused-composer insertion, and add activity selectors only after the provider surface is verified.

## Current shape

Portable provider/model/profile data lives in `shared`. Android currently owns HTTP transport in `AiChatService`, while `StudioViewModel` coordinates chat state and rendered profile instructions.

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

The custom endpoint is the user's own base URL: HTTPS only, no query, fragment or userinfo. Chat goes to `<base>/chat/completions`, models come from `<base>/models` plus an optional configured fallback model. The key is optional and sent only when set. Requests to it never follow redirects. Each successful live reply stores an opaque fingerprint of the endpoint (never the URL); after the endpoint changes, turns produced by the previous one stay visible but are not replayed to the new one; untagged replies (errors, simulation) are never replayed. The catalog response is size-capped before parsing. Capabilities are declared conservatively (text chat, streaming, no client tools) until they can be probed.

Generation and gateway model-catalog requests are coroutine-cancellable: cancelling their coroutine cancels the underlying OkHttp call. SSE parsing is shared, accepts multi-line `data:` events, propagates provider error events, and stops at provider completion or `[DONE]` where applicable.

Transport, SSE and provider-history regressions stay in local JVM/shared tests. CI runs `:app:testDebugUnitTest` and `:shared:desktopTest`; device-dependent coverage is reserved for Android/WebView behavior rather than provider transport semantics.

## History invariants

`buildBoundedProviderTextTurns` is the source of truth for replaying text history. Keep these properties intact:

- append the current user prompt exactly once;
- replay only successful, complete, non-simulated assistant responses from the selected provider;
- replay a prior user prompt only when that provider produced a replayable response to that turn;
- scan newest-first; stop at turn/character budget, without building older turns or validating discarded replay state;
- bound history by both turn count and approximate character budget;
- reserve history budget for the current prompt and system instruction;
- keep provider-owned replay state opaque, provider/model-scoped, budgeted only when replayable, and out of serialization/UI/export/log output.

This isolation matters in compare/switch-provider flows: a provider should not receive user turns it never answered unless that behavior is explicitly redesigned.

## Prompt Studio boundary

Rendered Studio instructions can be attached to native chat as the provider's native system/developer instruction. They are not duplicated into normal user history.

For account-backed WebViews, `StudioPromptBridge` applies the rendered prompt only to a recently focused, empty eligible composer. It refuses non-empty editors and off-provider pages. Clipboard fallback remains a UI escape hatch rather than a second injection implementation.

Do not add one universal set of sampling/reasoning parameters just because the UI can expose sliders. Provider defaults and model families differ. Controls should be capability-driven and omitted when the provider recommends its default.

Example: Gemini 3 documentation recommends keeping temperature at the default `1.0`; lowering it can degrade reasoning behavior. A global temperature override would therefore be actively harmful for some current models.

## Reasoning/state gaps

### Gemini

The REST path remains stateless, but Aistee now retains the full model `Content` chunks returned by Gemini alongside visible text. Subsequent Gemini turns replay those model-owned chunks unchanged, including an empty-text final part when it carries `thoughtSignature`. This mirrors the GenerateContent SDK behavior while preserving the existing local/provider-scoped history boundary.

`providerReplayState` is ephemeral opaque transport state: it is excluded from `ModelChatMessage` serialization and is never rendered as chat text, exported to Markdown, logged, or rewritten. It is replayed and charged against the history budget only for the exact model that produced it; model switches and invalid/legacy state fall back to the existing visible-text reconstruction instead of making the chat unusable. Streaming capture runs through the terminal `STOP` event so signature-only final chunks are not dropped.

A future move to Gemini Interactions can still be evaluated, but only with an explicit privacy/storage decision because that would change the current client-managed stateless model.

### OpenAI

**Native Web Search (direct API key).** Chat actions → Send with Web Search. Explicit one-shot opt-in on documented models; normal sends unchanged. Search uses visible bounded chat history and the selected profile, without opaque replay, active-skill declarations, Bench tools or MCP. Public search queries may derive from chat context; API billing applies. No offline queue, account-plan route, compare, simulation or automatic retry. Over-budget requests stay unsent. Completed URL citations receive clickable markers in their enclosing Markdown block; oversized or unparseable answers fall back to plain text with exact offsets. Uncited exports retain Markdown v1. Cited exports use v2 byte-framed sources and optional synthetic top-level fence closers on all turns within the Markdown render limit. Both stay outside original message bytes; import validates the closer against the original body. Import accepts v1/v2; imported sources show their host, remain clickable on oversized literal answers, and never enter replay. Older v1-only apps cannot re-import cited v2 files. Real-device/provider verification remains follow-up work.

The Responses API remains client-managed and stateless with `store=false`. Aistee requests `reasoning.encrypted_content`, retains the complete ordered `response.output` array as ephemeral provider replay state, and sends those output items back between the matching user turns on the next request. This preserves encrypted reasoning items without exposing or rewriting their contents.

OpenAI replay state follows the same privacy and bounding rules as Gemini state: it is transient, provider/model-scoped, charged against the history budget only when valid and replayable, and falls back to visible assistant text after a model switch or malformed state. Streaming captures the final output array from `response.completed`, where the complete Response object is available.

A stateful alternative remains `previous_response_id`. If stateful Responses are evaluated later, remember that `instructions` are not automatically inherited through `previous_response_id`; the active Studio instruction still needs to be supplied deliberately.

### Claude

Claude reasoning is model-aware through the Anthropic Models API. Aistee reads `capabilities.thinking.types` and effort support from the same short model-metadata lookup used for `max_tokens`: adaptive-capable models receive `thinking: {type: "adaptive"}` and high effort only when reported, while legacy extended-thinking models receive a conservative budget only when `budget_tokens < max_tokens` can be satisfied. If metadata is unavailable or incomplete, generation uses the 2048 compatibility output limit and omits explicit thinking/effort controls rather than guessing capability support from the model name. That conservative outage entry is cached only briefly before metadata is retried.

Models API aliases are resolved to the returned concrete `id`. Successful alias metadata is reused briefly, while requests and replay scoping are pinned to that concrete model so an alias retarget cannot mix opaque thinking state across models. Buffered and streaming Messages responses can still report the actual serving model; a mismatch invalidates the linked requested/concrete cache entries.

When thinking is active, buffered responses retain the complete ordered assistant `content` array as ephemeral provider replay state. Streaming responses reconstruct the provider blocks from `content_block_start` plus `thinking_delta`, `signature_delta`, and `text_delta` events, delaying strict thinking-block validation until the signature delta has arrived. `thinking`, `signature`, and `redacted_thinking` data are never rendered, exported, logged, or rewritten; they are replayed only for the exact model that produced them. Responses stopped by `max_tokens` are marked partial and excluded from later history entirely. A model switch or malformed state falls back to visible assistant text.

The native path now has a typed client-tool boundary for verified direct providers. Tool-enabled turns use a bounded buffered loop so provider tool-call blocks and results can be replayed exactly within the current turn; ordinary tool-free Claude chat keeps the existing streaming path. Provider-returned thinking/redacted-thinking blocks remain opaque and are never exposed as tool input or UI text.

### DeepSeek

Current canonical model ids are `deepseek-flash` and `deepseek-v4-pro`. Saved `deepseek-v4-flash`, `deepseek-chat` and `deepseek-reasoner` selections migrate locally to `deepseek-flash`; the two older chat aliases retain their implied `none`/`high` effort during migration. This is a saved-selection compatibility boundary, not a claim that retired provider ids remain callable.

`deepSeekReasoningEffort` is nullable per conversation. Null omits `reasoning_effort` and preserves the provider default (`high`); explicit values are restricted to `none`/`low`/`high`/`max` and models in the maintained DeepSeek capability set. Foreground sends snapshot the effort with the rest of the route, so changing the picker before dispatch fails the route check instead of mutating the request; an already dispatched HTTP call retains its original value. Offline queues and Direct Reply read the same persisted conversation field. Buffered and streaming payloads share `OpenAiCompatibleProtocol`, and other providers never receive the field.

Direct DeepSeek chat completions has a service-level function-calling foundation for explicit synthetic tool definitions and executors. Buffered and SSE rounds use `tools`, `message.tool_calls` and `role=tool` messages with matching `tool_call_id`; indexed stream fragments are joined before validation. `reasoning_content` is replayed only inside the current DeepSeek/model turn and is never rendered, exported, logged or persisted as replay state.

The normal `NativeChatSendRuntime` keeps DeepSeek tools off by default. `enableDeepSeekToolCalling` is an internal single-direct-send opt-in for synthetic-tool verification and the later read-only DeepCode slice; this foundation enables no production Bench, skill, MCP, shell or Library-writing tools. Tool turns never use persona simulation. Shared round/call/result bounds apply, inconsistent terminal responses fail before execution, and a missing usage report makes aggregate usage unknown.

### Gateways

OpenRouter and other OpenAI-compatible gateways may return the model actually used. Aistee captures that response metadata when present and falls back to the requested model/route otherwise, so aliases such as `openrouter/free` can show the actual responder. Vercel AI Gateway uses the same transport path and refreshes its `/v1/models` catalog, retaining text-capable language models ordered by listed input/output token price; Vercel account and API-key budgets remain the authoritative spend controls.

## API processing modes

Native/API chat keeps processing controls intentionally small and capability-driven. OpenAI Responses chats can persist a per-conversation **Auto**, **Standard**, **Flex** or **Fast** processing mode; the request adapter maps explicit choices to `service_tier` while Auto leaves the provider/project default untouched. Flex uses a longer buffered timeout because queued low-cost work may take materially longer than an interactive request. Switching to a provider without a verified equivalent resets the conversation to Auto instead of leaking an unsupported option across transports.

Batch and background execution are separate job-shaped workflows, not fake chat toggles. **OpenAI Background Responses are now the first shipped async slice:** Studio Tools → Jobs creates a standalone Responses request with `background=true` and `store=false`, persists only local job metadata, polls through constrained WorkManager work, supports provider cancellation, and saves completed text to the selected Project Library as Markdown. The WorkManager payload carries only Aistee's local job ID; prompts and API keys are never serialized into WorkManager `Data`.

OpenAI background execution still requires temporary provider-side response storage for asynchronous execution and polling even with `store=false`; the UI states that boundary explicitly. Automatic polling is bounded and can be resumed manually from Jobs if Android scheduling or network conditions outlive the retry window.

**Claude Message Batches** use the same job model. Each Aistee batch holds one request (fixed `custom_id`). The request params come from the normal Claude request builder, so model limits and thinking settings match chat. Polling uses its own WorkManager work with exponential backoff that covers the 24-hour batch window. Results are read from the fixed `/v1/messages/batches/{id}/results` path, never from a URL in a response, so the API key only goes to `api.anthropic.com`. Batches cost half the normal price; Anthropic keeps batch requests and results for 29 days, and Jobs says so before starting.

**Gemini Batch** uses the same durable Jobs and Project Library boundary with one inline `GenerateContent` request per Aistee job. It is priced at 50% of the equivalent standard interactive request and targets completion within 24 hours; pending/running jobs can expire after 48 hours. Aistee polls only the fixed `batches/{id}` resource on `generativelanguage.googleapis.com`, supports best-effort provider cancellation, and saves successful text to Project Library. Google keeps completed batch results available for 6 weeks by default.

## Usage and comparison metadata

Gemini and Claude native chat expose a deliberate provider input-budget preflight for the current draft. Gemini builds the same initial GenerateContent input as Send and submits it to `models.countTokens`; model metadata supplies `inputTokenLimit`, so the UI labels the result exact. Claude builds the same Messages input as Send, including bounded history, the active system instruction, reasoning settings and enabled native tool declarations, then submits it to `messages/count_tokens`; Models API metadata supplies `max_input_tokens`. Anthropic documents its token count as an estimate, so Aistee labels Claude input and remaining room as estimated rather than exact. Nothing is counted remotely on each keystroke; either network call happens only after the user chooses the action.

Native/API responses retain provider-reported usage next to the existing local wall-clock latency. The portable message metadata normalizes input, output and total tokens while preserving optional cached-input and reasoning-token counts. Claude input includes direct, cache-creation and cache-read tokens so its normalized input matches Anthropic's billing/accounting semantics; Gemini keeps `thoughtsTokenCount` separate while preserving the provider's `totalTokenCount`.

Costs are recorded only when the response reports them. Aistee does not estimate provider prices in this path. OpenRouter requests usage accounting explicitly and may therefore supply a reported USD cost; other OpenAI-compatible gateways are parsed opportunistically when they return compatible usage fields. Hidden reasoning content remains opaque and is never exposed by these counters.

## Subscription/account-backed runtimes

Treat account-plan execution as a separate authentication and billing route, not as an API key discovered through login. The portable capability model should be able to distinguish at least `ACCOUNT_PLAN`, `API_KEY`, `WEB_HANDOFF`, `GATEWAY` and `LOCAL` execution sources while keeping one conversation/tool/result model above them.

OpenAI now documents **Sign in with ChatGPT** plan usage for open-source and locally hosted clients. Eligible users can authorize Responses API inference against their ChatGPT plan/credits without configuring an API key. The OSS flow uses dynamic OAuth registration: persist a stable `ext_agent_host_id` per host, begin first registration with `client_id=dynamic_agent_client`, then store the issued per-account/workspace `client_id` with the validated identity, access token and rotating refresh token. The flow needs neither a partner API key nor an embedded client secret; inference is enabled only when the granted scopes include `chatgpt.tokens.use.direct`. For the preview route, requests are intentionally narrower than ordinary API-key Responses: use `store=false`, streaming, explicit input history and documented supported fields/tools. Account-plan OAuth credentials remain separate from API keys and from ChatGPT conversation history.

Use the same account-plan access token to discover the connected account's visible model catalog from `GET /v1/models`. Keep entries marked for display, preserve the server's ordering and use the returned slug for inference. Refresh the catalog after switching account/workspace; the account-scoped catalog, not the API-key model list, is authoritative for this execution source.

**Shipped account-plan route:** Aistee models execution source separately from provider (`API_KEY`, `ACCOUNT_PLAN`, `WEB_HANDOFF`, `GATEWAY`, `LOCAL`) and keeps a capability map above the shared transport. The Responses request builder enforces account-plan streaming while preserving API-key defaults. Sign-in, refresh/revocation, account-scoped model discovery and native-chat binding are implemented as described below; no WebView cookie reuse or metered fallback. Background processing retains its own explicitly supported routes.

The request builder remains capability-driven because fields and hosted tools accepted by API-key Responses are not automatically accepted by the ChatGPT-plan route. In particular, the current preview supports function/custom tools and selected inputs but does not support hosted image generation, file search, Code Interpreter, native computer use, hosted MCP/connectors or Responses tool search.

For image generation, keep two explicit routes:
- **API key:** Image API or Responses image-generation tool using current GPT Image models such as `gpt-image-2.5-sunburst` / `gpt-image-2.5-flare`. Aistee can accept an ordinary natural-language image prompt, execute the chosen image route and save the result as an artifact/Project Library item with provider/model provenance.
- **ChatGPT plan/account:** unavailable as a direct Sign in with ChatGPT image-generation request in the current preview. When an account-plan chat/preset requests an unsupported hosted capability, the runtime resolver must stop before sending and offer explicit alternatives such as API-key execution or a provider-owned WebView/browser handoff. Never silently switch to metered API billing or emulate private consumer endpoints.

Codex is a useful first-party precedent for subscription-backed execution outside ordinary Chat: ChatGPT sign-in uses ChatGPT-plan usage/billing, while API-key sign-in uses API pricing. Aistee may evaluate Codex app-server as an Agent Lab runtime, but its auth/runtime scope must not be generalized into a universal ChatGPT token.

ChatKit is orthogonal. Its advanced/custom-server path is useful as a UI/session/tool-widget reference and can front an Aistee-owned server/runtime router, but it does not by itself convert a ChatGPT subscription into inference. A future web/desktop shell may put ChatKit in front of the same runtime router used by native chat, including a separately authorized `ACCOUNT_PLAN` Responses route; ChatKit must not mint, own or receive the Sign in with ChatGPT authorization as if it were a ChatKit credential. Keep Aistee's native Compose chat as the default unless ChatKit adds a concrete capability that justifies an embedded web surface.

Account-plan UX requirements:
- show the active funding/auth source beside model/runtime selection;
- never silently switch between plan allowance and API billing;
- expose provider usage/management links and usage-limit recovery;
- keep OAuth/access/refresh tokens in protected storage and out of logs, URLs, browser storage and exports;
- keep multiple provider registrations/workspaces separate;
- invalidate/disconnect cleanly without touching locally owned Aistee chats;
- treat each provider's account-plan capability matrix as independently verified rather than inferred from WebView login.

### Sign in with ChatGPT on Android (preview)

Integration notes for the `ACCOUNT_PLAN` credential lifecycle. Shipped: sign-in, token refresh, sign-out with revocation, and an account section in the API-keys dialog (Custom Tab + loopback). Engine: `AiChatService.generateResponse(chatGptPlan = …)` runs the `ACCOUNT_PLAN` route (streamed, `store=false`, account-scoped replay state, client-side native tools via namespaced function definitions and the existing consent/receipt boundary, documented error codes surfaced, never API-key or simulated fallback) and `fetchChatGptPlanModels` lists the account's models. Chats bind per conversation (`NativeChatConversation.chatGptPlanClientId`, "ChatGPT via" picker): a bound chat runs ChatGPT only on that account's plan, including in All Models fan-out and notification direct replies; a signed-out or ungranted account yields an error reply, never the API key. The model picker shows the account catalog. Source: OpenAI's [ChatGPT plan usage for open-source apps](https://developers.openai.com/siwc/token-sharing-open-source) docs. OpenAI's Node/Electron DevKit is a reference only (noncommercial license, not usable on Android).

- **Eligibility:** the self-serve route is for open-source, locally run apps (Aistee is MPL-2.0-licensed and runs on-device); a paid or remotely hosted app needs OpenAI's interest form. No pre-approved client ID: first sign-in uses dynamic registration (`client_id=dynamic_agent_client`, `agent_name_hint=Aistee`) and the callback returns the issued `oaiapp_…` client ID to keep per account/workspace.
- **Host ID:** generate one `urn:uuid:` (or RFC 9278 JWK-thumbprint) `ext_agent_host_id` per install before the first sign-in and keep it across sign-ins, sign-outs and account switches. It is an opaque identifier, never derived from email or user IDs.
- **Browser and callback:** open `https://auth.openai.com/api/accounts/authorize` in a Custom Tab (never a WebView). The docs require an HTTP loopback redirect on `127.0.0.1` (path `/auth/callback`; only the port may vary), so the app runs a short-lived listener bound to `127.0.0.1` for one attempt and closes it on callback, cancel or timeout. Fresh `state`, OIDC `nonce` and S256 PKCE per attempt; reject mismatched `state` or an unexpected `client_id`.
- **Scopes:** `openid profile email offline_access resource.invoke chatgpt.tokens.use.direct` with `resource=https://api.openai.com/v1`. Plan inference is enabled only if the token response grants `chatgpt.tokens.use.direct`; validate the ID token (JWKS signature, issuer, audience = issued client ID, expiry, nonce) before saving.
- **Storage:** one record per issued client ID + validated `sub`, holding the tokens, granted scopes, expiry and retained ID token (for `id_token_hint`). Encrypt with an Android Keystore key, exclude from backup/export, never log, never put tokens in URLs or WebView storage, and redact authorize URLs that carry `id_token_hint`.
- **Lifetimes:** access tokens last 1 hour; refresh tokens last 30 days and rotate on every refresh. Serialize refreshes per session (refresh and WorkManager jobs) and replace access token, refresh token, expiry and scopes atomically.
- **Sign-out:** POST the refresh token to the discovery `revocation_endpoint` with the issued client ID, retry on network/5xx failures, then clear tokens. Keep the client-ID mapping and host ID for later sign-in; if revocation is unconfirmed, say so and link ChatGPT Settings.
- **Usage:** link to ChatGPT Settings → Usage. Plus plans share one five-hour limit across all apps using the plan, so surface limit errors as plan limits, not app bugs.

**Policy:** `AGENTS.md` carries a narrow exception for this grant only: persisted Keystore-encrypted, excluded from backup/export, never logged. WebView provider sessions, cookies and tokens stay off-limits.

### GitHub Copilot SDK as an optional agent runtime

The official [Copilot SDK](https://github.com/github/copilot-sdk) can use an eligible
GitHub Copilot account (including Free allowances) via GitHub OAuth, or an explicit
BYOK route with separate API billing. It drives the Copilot CLI agent runtime through
JSON-RPC; do **not** treat a GitHub login, a Copilot WebView or a generic GitHub token
as an interchangeable Aistee inference credential. The Java SDK alone is not a
drop-in Android inference backend: prove its CLI host and execution boundary first.

Adopt the SDK's session lifecycle, streaming, pre/post tool hooks, permission
requests and MCP integration behind the **existing** Aistee runtime and capability
registries. Do not add a second chat history, memory store, tool registry or
permission system. Route/funding stays explicit (`ACCOUNT_PLAN` versus `API_KEY`
or `WEB_HANDOFF`); external agent execution location is a separate dimension.
Copilot's own opaque session state must remain provider-scoped.

Incremental acceptance plan:

1. **Host proof:** exercise a disposable, least-privileged Copilot CLI/SDK session
   on a supported JVM/desktop host with a real signed-in user, stream/cancel/resume,
   discover accessible models and verify Free/paid allowance and error reporting.
   Do not silently retry through BYOK or an owner's automation credentials.
2. **Secure pairing:** design an opt-in Android-to-agent connection with
   authenticated transport, scoped session access, expiry/revocation and per-user
   isolation. Keep CLI bound to loopback by default; never expose unauthenticated
   headless RPC to LAN/public networks or store CLI OAuth tokens in WebView state.
3. **Existing Aistee contracts:** adapt session, model, streaming and tool events
   into the KMP chat model. Feed tools through current capability decisions,
   explicit side-effect approval and local receipts. Fail closed on lost consent,
   stale sessions or host changes; make reconnect/cancel and usage visible.
4. **User-owned context:** opt-in, bounded retrieval from Project Library and
   `trvny/.ai` adapters. Surface which sources will be sent before dispatch.
   Provider-owned web history, hidden reasoning and opaque replay never migrate.
5. **Tests:** cover authorization failures, budget exhaustion, reconnect/resume,
   cancellation, malicious tool/schema output, multi-session isolation and
   offline Android without an agent host. Keep account-free Aistee usable.

Inspirations are not dependencies: Vercel AI SDK's provider registry and streaming,
Copilot SDK's agent loop and hooks, and OpenAI's separate plan-backed route each
inform the existing KMP design. Unsupported Claude/Gemini consumer OAuth bridges
remain out of scope until an official third-party contract is available.

## Web/account-chat status (checked = implemented; unchecked = open)

- [x] Never invent a fallback Studio prompt when no rendered instructions are active.
- [x] Keep WebView memory/LRU behavior responsive as the provider list grows without clearing provider-owned sessions; use a fresh non-consuming in-page generation probe before destructive LRU eviction so a response that started between native polls stays live when possible.
- [x] Throttle native activity polling for inactive live WebViews while retaining in-page completion latches.
- [x] Skip periodic native activity probes entirely for web providers without verified tracking selectors.
- [x] Keep the mature account-backed Web chats and Google AI Studio first in provider navigation. More chats for remaining Web providers.
- [x] Persist the last selected web chat and favorite chats; starred providers move to a Favorites section in provider pickers.
- [x] Recover individual WebViews after renderer-process termination without clearing provider-owned sessions; selected low-memory loss recreates the last URL, inactive loss stays evicted until selected, and a renderer crash requires explicit recovery. Reopen a recognized conversation URL (ChatGPT, Claude, Gemini, DeepSeek) or open provider home. No auth URLs, query strings, fragments, or persisted recovery state. Live provider verification pending.
- [x] Keep selected, untracked, or activity-uncertain WebView renderers at IMPORTANT priority; only hidden tracked MRU WebViews with freshly confirmed inactivity may waive renderer priority under memory pressure now that renderer termination recovery is in place.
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
- [x] Add a DeepSeek chat-completions function-calling protocol foundation with synthetic tools, buffered/SSE tests and explicit runtime opt-in; production DeepSeek tools and compatible gateways remain disabled.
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

The shared CodexAppServerProtocol handles Codex stdio JSON request/notification framing only: initialize/initialized, thread start/resume, turn start/interrupt, request-ID validation, active-thread text deltas and explicit completed/failed/interrupted outcomes. Server-initiated requests (including command and patch approvals) are surfaced for an explicit host permission decision; none are automatically approved. New threads default to read-only sandbox and on-request approval. This does not alter existing native chat, Sign in with ChatGPT credentials, provider billing, or WebView sessions.

**Not yet connected:** no Android Agent Lab UI, remote host pairing/transport, Codex process launcher, permissions bridge or token handoff in this slice. Future desktop/LAN/VPN host owns Codex process, workspace and secure permissions; Android stays a client. The host must not expose raw app-server stdio or its secrets to the network. When using plan-backed inference, follow the separately documented OAuth access-token refresh/restart/resume flow, never pass WebView cookies and never silently fall back to API-key billing.

Architecture rule: Codex app-server is an **opt-in Agent Lab extension**, never an Aistee prerequisite. Android native chats, account-backed WebViews, ChatGPT-plan inference, local projects/files/tools and import/export remain fully functional without a paired host, internet access to a host, or a host account. Do not auto-start or nag-gate a remote agent. Pairing is explicit and reversible; host offline/disconnect affects only its agent sessions. A future remote runtime must be host-neutral (any compatible user-controlled desktop/server, not a hard-coded Legion installation). Prefer capable on-device runtimes when independently practical; never move ordinary local functionality behind a remote host.

Native Android tool calling now uses a separate namespaced tool schema on the `ACCOUNT_PLAN` route. Every model-requested tool still passes through the same bounded native executor, skill approval checks and receipts as API-key tools. Account-plan tool results are replayed only under the same model and account scope, with no API fallback. This does **not** turn the Android client into a Codex host: app-server remains an optional external runtime.

**Claude and Google subscription boundaries:** no consumer-token brokering or silent metered fallback. See [subscription-backed runtime routes](terminal-agent.md#subscription-backed-runtime-routes-december-2026) for the current official CLI/ACP and Google AI Ultra pilot eligibility. Aistee is not an approved Ultra inference client. Antigravity ACP uses its independently authenticated official runtime; no direct plan-token transport.

Protocol reference: https://developers.openai.com/siwc/token-sharing-open-source/codex-app-server

### Claude Code on Android (official account handoff)

Studio Tools → Agents now offers **Claude Code** as an explicit, outbound handoff through the official https://claude.ai/code/new universal link. The user composes a task in Aistee, optionally selects a GitHub owner/repository and branch, and chooses Plan (the default) or Code mode. A confirmation gate shows the text before opening the Claude app or browser. The separate Open Claude Code sessions action uses the official claude://code Android deep link, falling back to the Claude Code website if the app is unavailable (the HTTPS fallback may open the new-session composer). There is no silent sharing of existing native chats, files, API keys or tokens. Claude handles login, model access, session storage, plan allowance and any extra usage on its own site/app.

This is an **independent Android entry point**, not a Claude inference adapter, API proxy, Agent SDK client or remote shell bridge. It works without Legion or any paired computer, subject to Claude Code availability on the user's account. It never bypasses Anthropic's published restrictions on third-party Claude OAuth or consumer credential brokerage.

Official documented URL parameters: https://support.claude.com/en/articles/14898120-open-the-claude-mobile-app-with-a-link . Future optional CLI support may integrate only the unmodified Claude Code binary independently authenticated by its end user, with consent and transport security; it must not replace the ordinary standalone Aistee workflow or silently fall back to metered Claude API billing.
