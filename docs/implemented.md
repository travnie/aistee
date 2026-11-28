# Implemented · Aistee

Delivered feature index, reviewed **29 October 2026** against the documented main-branch behavior. This is not a second API specification: see [provider runtime](provider-runtime.md), [skills runtime](skills-runtime.md), [design](../DESIGN.md) and [Android performance](android-performance.md) for maintained details. Future work is in [product ideas](product-ideas.md).

## 🌐 Web and native provider runtime

- Provider-owned WebView chat sessions with favorites, last-selected provider, static provider tweaks, bounded renderer pool, selective activity tracking, safe renderer restart and LRU eviction.
- Direct Gemini, OpenAI and Claude streaming with provider-scoped history; compatible gateway catalogs and cancellable requests.
- Custom OpenAI-compatible endpoint as its own explicit provider: HTTPS base URL, optional key and fallback model stored with the API keys (encrypted, never logged), live `/models` catalog, no redirects, outside the default All Models compare. Local servers (Ollama, LM Studio, llama.cpp) serve cleartext by default and need HTTPS in front (tunnel or proxy); cleartext is not allowed.
- Explicit **Sign in with ChatGPT** plan route on Android: Custom Tab authorization with callback, protected credentials, refresh/sign-out, account-specific model inventory, and chat/account binding. It never silently falls back to metered API keys.
- Shared provider capability/tool contract, bounded direct-provider tool loops, Gemini thought signatures, OpenAI `store=false` encrypted reasoning, Claude model-aware effort/thinking and resolved metadata, routed OpenRouter model and provider usage reporting.
- Provider-aware Prompt Studio effective instruction/state preview. Claude Code official-app handoff is an **external** route, not an Android execution runtime.

## 🗂️ Workspace and tools

- Project/Inbox native chat grouping and reusable Project Library Markdown, text and SVG assets; exports and QR SVGs.
- Project Library v2: stable IDs, revisions, updated time, SHA-256 identity, asset kind/origin, optimistic conflict checks and safe v1 migration.
- Markdown Workspace and Docbench preview/repair/format for Markdown fences and JSON, JSON5 and YAML, with user-reviewed save-back and revision checks.
- Local `o200k_base` token counting, Bench tools, native text-to-QR SVG generation, editable `SKILL.md` bundles and isolated active-skill execution with digest-bound opt-in trust and per-call consent. No automatic network skill execution.
- Studio MCP: up to eight named endpoint configurations, encrypted on-device and excluded from Android backup, with explicit selection/update/removal and manual MCP 2026-07-28 discovery (anonymous or explicitly authorized). Tool summaries are searchable; schemas load on selection and tool specs/call drafts can be copied offline. Saving/selecting never connects or grants access; catalogs remain ephemeral. Broader OAuth registration and native-chat integration remain planned.
- MCP authorization inspection: HTTP 401 and Bearer 403 insufficient_scope produce a sign-in-required state. Explicit resource metadata checks support challenge URLs and path/root RFC 9728 fallback; issuer inspection is separately selected, with ordered OAuth/OIDC discovery and exact issuer binding. Shows resource, scopes (challenge scopes take priority), endpoints, PKCE S256 and registration advertisements. Read-only, ephemeral and cancellable; no browser launch, registration, credentials, grant, automatic call retry or native-chat execution. Conservative preview requires the metadata resource to match the complete MCP endpoint and public HTTPS metadata/endpoints without credentials, fragments or redirects. OAuth endpoint and metadata queries are preserved; resource and issuer queries remain unsupported. Responses are UTF-8/depth/size bounded; public-DNS checks apply to every connection.
- MCP OAuth preview: pre-registered public client ID or explicit legacy dynamic registration, inspected S256 and RFC 9207 issuer, external browser, one-use loopback callback, exact-resource indicator in authorization/token requests and isolated bearer exchange. Grant in RAM only (server expiry, local cap 1h; 15m default), exact endpoint on every discovery page and approved tool call. Disconnect/server change/leaving Studio discards the grant and catalog; tab switches preserve it but cancel pending work. Actual challenges and prior requested scopes are retained for explicit reauthorization. Expiry includes device sleep. Legacy RFC 7591 registration posts public native-client metadata once to the inspected endpoint using the live loopback callback; response must retain public-client binding. No management credentials retained; cancellation/failure may leave a remote registration. No client secret, WebView credentials, refresh, automatic retry, remote revocation, hosted CIMD or native-chat execution. Real issuer/device verification pending.
- Manual MCP tool calls: endpoint/tool/argument review, one-use approval, explicit denial and local cancellation, bounded untrusted text/JSON results. Cancellation stops local waiting; remote effects may continue. Unknown-outcome notices survive edits and server changes until dismissed. Existing catalog and `CapabilityDecision` boundary; model requests still require a user handoff. No automatic retries, persisted grants or native-chat execution. MCP 2026-07-28 parameter-header mappings supported for reviewed manual calls: statically reachable primitive properties, safe integers, bounded header budget, sentinel/Base64 encoding, invalid definitions excluded, no credential headers. Review names mirrored headers and warns about intermediaries; server-side full schema validation required.

## 💬 Native conversation ergonomics

- Locally persisted native chat history, branching/forks from finished replies and provider-scoped inherited-turn replay.
- Long-chat turn timeline with star markers, 48dp targets on dense rails and on-press/hover text previews.
- Persistent native starred turns and editable one-line notes (140 characters), branch-preserving star/notes behavior.
- Native quote selection and reviewed insertion, code-fence language/source copy, display and inline math TeX copy, and Markdown table CSV copy.
- Long native prompts collapse to an eight-line preview; explicit save to project as text and Project Library insertion into composer.
- Encrypted Aistee-owned Web Draft Vault: provider-specific unsent text, debounced autosave, bounded restore points and manual copy/insert. Does not inspect or persist provider-side form fields. Provider navigation marks nonblank saved local drafts, including recent shortcuts; no text or provider-side draft status is exposed.
- Local Web chat bookmarks: manually named provider-bound HTTPS page references with up to three folder levels, encrypted on-device, explicit open, rename/move, delete and corrupt-record reset. No page text, cookies, query strings or fragments are stored. Provider-side conversations are untouched; unstable or non-linkable pages can decline bookmarking.
- Portable Web bookmark backups: explicit SAF JSON export/import across registered providers, strict bounded validation and merge-only restoration. Local encryption remains authoritative; exported files are plaintext and disclose bookmarked conversation links.
- Web Prompt Vault reads existing Project Library prompt metadata; selected content is previewed locally and only staged into the provider-scoped, user-reviewed Web draft banner on explicit action. Oversized prompts offer explicit sensitive clipboard copy instead of silent truncation. No automatic provider send or second prompt store.
- Prompt Vault imports and exports individual prompts as versioned, unencrypted JSON. Imported prompts create new assets in Project Library Inbox.
- Prompt Vault bulk backup: readable, portable saved prompts (up to 500, 8 MiB) in one unencrypted JSON file; the same import action accepts single prompts and backups. Restore is merge-only into Inbox and skips prompts whose title and content are already saved, so re-importing is idempotent. Project folders are not part of the file.
- Prompt Vault import also recognizes external prompt-vault JSON through bounded import-only adapters (a `prompts` array envelope or a bare prompt array, mapping `title`/`name` plus `content`/`text`/`prompt` fields). The file itself is capped at 8 MiB bytes at document read; each imported entry is additionally capped at 8 MiB UTF-8 bytes, and at most 500 entries per file are considered. Invalid, malformed-Unicode, oversized or over-limit entries are dropped and counted (a fully rejected file still reports the rejected count), restore stays merge-only into Inbox, Aistee's own `aistee-prompt-vault` files are never reinterpreted as external, and Project Library remains canonical.
- Prompt Vault preview runs the local Text Inspector before staging or copying: hidden Unicode, mixed scripts, injection-like or encoded instructions are reported as severity counts plus the first finding's label and position. Stage and Copy wait for the check; findings are advisory and never block or rewrite the prompt.
- Web chats offer an opt-in reading width per provider. Aistee centers the existing WebView and caps its width at 720 dp where space allows.
- Experimental **Web** previous/next navigation and numbered timeline picker for loaded user messages. At most 200 ephemeral renderer-local anchors; no message-text/ID extraction or persistence. Shared provider opt-out, stale-target checks and synthetic WebView smoke coverage. Candidate selectors still need signed-in provider verification; Web stars, rich previews and quote extraction remain unshipped.

## 📲 Android UI and system integration

- Material 3 Adaptive compact/bottom and wide/rail shell, collapsible wide Web provider panel without replacing retained WebViews, responsive message width, stable Lazy item IDs, reader-aware autoscroll and list/detail panes on larger windows.
- Startup/provider-switch/native-list-detail/long-scroll Macrobenchmarks and Baseline Profiles. Deterministic streaming benchmark still planned.
- **Chats**, **Messages** and **Pinned chat** Glance widgets with stable rows and up to eight visible rows on resize; data stays based on local chats, not remote Web scraping.
- Privacy-safe MessagingStyle notifications, conversation shortcuts, `RemoteInput` native Direct Reply with WorkManager. Provider Web reply is a reviewed, explicit composer handoff, never hidden send.

## 🔐 Privacy

- Confirmed **Delete all local data** clears Aistee-owned data without claiming to delete provider-owned data or externally exported files.
- App lock, Screen privacy (`FLAG_SECURE`) and reversible Quick privacy; separate opt-in widget/notification title/message previews, off by default.
- API key entry is marked as sensitive content (Compose `sensitiveContent`), intended to hide it from screen sharing and projection on Android 15+ even when Screen privacy is off. Not yet verified on a device.
- Sensitive clipboard treatment for chat/instructions/skills; Android Keystore AES-GCM native key storage and provider-owned browser sessions.

For details and release gates, follow [Android performance](android-performance.md), [provider runtime](provider-runtime.md) and [skills runtime](skills-runtime.md).
