<div align="center">

# :zap: Aistee

**One AI workbench, many providers. Your data stays yours.**

Kotlin Multiplatform · Android first · Local-first tools

[![Android CI](https://img.shields.io/github/actions/workflow/status/travnie/aistee/android-ci.yml?branch=main&label=Android%20%2B%20KMP&logo=android&logoColor=white&style=flat-square)](https://github.com/travnie/aistee/actions/workflows/android-ci.yml)
[![Performance](https://img.shields.io/github/actions/workflow/status/travnie/aistee/performance-ci.yml?branch=main&label=performance&logo=githubactions&logoColor=white&style=flat-square)](https://github.com/travnie/aistee/actions/workflows/performance-ci.yml)
[![Latest APK](https://img.shields.io/badge/APK-rolling-818CF8?logo=android&logoColor=white&style=flat-square)](https://github.com/travnie/aistee/releases/download/aistee-latest/aistee.apk)
[![Last commit](https://img.shields.io/github/last-commit/travnie/aistee?color=A78BFA&logo=git&style=flat-square)](https://github.com/travnie/aistee/commits/main)
[![License](https://img.shields.io/badge/license-MPL--2.0-818CF8?logo=opensourceinitiative&logoColor=white&style=flat-square)](https://spdx.org/licenses/MPL-2.0)

[![Kotlin Multiplatform](https://img.shields.io/badge/Kotlin%20Multiplatform-7F52FF?logo=kotlin&logoColor=white&style=flat-square)](https://kotlinlang.org/docs/multiplatform.html) ![Gradle](https://img.shields.io/badge/Gradle-02303A?logo=gradle&logoColor=fff&style=flat-square)
[![Material 3](https://img.shields.io/badge/Material%203-4285F4?logo=jetpackcompose&logoColor=white&style=flat-square)](https://m3.material.io/) [![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white&style=flat-square)](https://developer.android.com/about/versions/oreo)

<a href="https://deepwiki.com/travnie/aistee"><img src="https://img.shields.io/badge/travnie-aistee-blue.svg?logo=data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAACwAAAAyCAYAAAAnWDnqAAAAAXNSR0IArs4c6QAAA05JREFUaEPtmUtyEzEQhtWTQyQLHNak2AB7ZnyXZMEjXMGeK/AIi+QuHrMnbChYY7MIh8g01fJoopFb0uhhEqqcbWTp06/uv1saEDv4O3n3dV60RfP947Mm9/SQc0ICFQgzfc4CYZoTPAswgSJCCUJUnAAoRHOAUOcATwbmVLWdGoH//PB8mnKqScAhsD0kYP3j/Yt5LPQe2KvcXmGvRHcDnpxfL2zOYJ1mFwrryWTz0advv1Ut4CJgf5uhDuDj5eUcAUoahrdY/56ebRWeraTjMt/00Sh3UDtjgHtQNHwcRGOC98BJEAEymycmYcWwOprTgcB6VZ5JK5TAJ+fXGLBm3FDAmn6oPPjR4rKCAoJCal2eAiQp2x0vxTPB3ALO2CRkwmDy5WohzBDwSEFKRwPbknEggCPB/imwrycgxX2NzoMCHhPkDwqYMr9tRcP5qNrMZHkVnOjRMWwLCcr8ohBVb1OMjxLwGCvjTikrsBOiA6fNyCrm8V1rP93iVPpwaE+gO0SsWmPiXB+jikdf6SizrT5qKasx5j8ABbHpFTx+vFXp9EnYQmLx02h1QTTrl6eDqxLnGjporxl3NL3agEvXdT0WmEost648sQOYAeJS9Q7bfUVoMGnjo4AZdUMQku50McDcMWcBPvr0SzbTAFDfvJqwLzgxwATnCgnp4wDl6Aa+Ax283gghmj+vj7feE2KBBRMW3FzOpLOADl0Isb5587h/U4gGvkt5v60Z1VLG8BhYjbzRwyQZemwAd6cCR5/XFWLYZRIMpX39AR0tjaGGiGzLVyhse5C9RKC6ai42ppWPKiBagOvaYk8lO7DajerabOZP46Lby5wKjw1HCRx7p9sVMOWGzb/vA1hwiWc6jm3MvQDTogQkiqIhJV0nBQBTU+3okKCFDy9WwferkHjtxib7t3xIUQtHxnIwtx4mpg26/HfwVNVDb4oI9RHmx5WGelRVlrtiw43zboCLaxv46AZeB3IlTkwouebTr1y2NjSpHz68WNFjHvupy3q8TFn3Hos2IAk4Ju5dCo8B3wP7VPr/FGaKiG+T+v+TQqIrOqMTL1VdWV1DdmcbO8KXBz6esmYWYKPwDL5b5FA1a0hwapHiom0r/cKaoqr+27/XcrS5UwSMbQAAAABJRU5ErkJggg==" alt="DeepWiki"></a> <a href="https://doi.org/10.5281/zenodo.22307997"><img src="https://zenodo.org/badge/DOI/10.5281/zenodo.22307997.svg" alt="DOI"></a>  
<a href="https://app.codacy.com/gh/travnie/aistee/dashboard?utm_source=gh&utm_medium=referral&utm_content=&utm_campaign=Badge_grade"><img src="https://app.codacy.com/project/badge/Grade/4afd14185a5246519f43693a4ef1c2a6" alt="Codacy code quality grade"/></a> ![CodeRabbit](https://img.shields.io/coderabbit/prs/github/travnie/aistee?utm_source=oss&utm_medium=github&utm_campaign=travnie%2Faistee&labelColor=171717&color=FF570A&link=https%3A%2F%2Fcoderabbit.ai&label=CodeRabbit+Reviews) <a href="https://app.deepsource.com/gh/travnie/aistee/" target="_blank"><img alt="DeepSource" title="DeepSource" src="https://app.deepsource.com/gh/travnie/aistee.svg/?label=active+issues&show_trend=false&token=GNeeCBgsa1IFYO9g4ocUQ2Uj"/></a>

[**:package: Install**](#package-install) · [**:sparkles: Highlights**](#sparkles-highlights) · [**:electric_plug: Providers**](#electric_plug-providers) · [**:books: Docs**](#books-docs) · [**:hammer_and_wrench: Develop**](#hammer_and_wrench-development)

</div>

> [!NOTE]
> **Early prototype.** Android is the first client; shared provider/domain logic lives in Kotlin Multiplatform; desktop and iOS are planned, not released.

## :package: Install

[![Download signed APK](https://img.shields.io/badge/Download%20signed%20APK-238636?style=for-the-badge&logo=android&logoColor=white)](https://github.com/travnie/aistee/releases/download/aistee-latest/aistee.apk)

Minimum Android version: **8.0 (API 26)**.

## :sparkles: Highlights

| | Already implemented |
| --- | --- |
| :globe_with_meridians: **Web chats** | Provider-owned WebView sessions, uploads, favorites, encrypted bookmarks with reviewed browser import, Prompt Vault transfers and an optional reading bar |
| :speech_balloon: **Native + API** | Gemini, OpenAI, Claude, DeepSeek, compatible gateways and eligible ChatGPT-plan sign-in; compare, streaming and provider-scoped history |
| :card_file_box: **Local workspace** | Projects, editable Library assets, optional side-by-side chat and Library, Markdown/Docbench previews |
| :toolbox: **Tools & skills** | Token counting, Bench actions, QR generation, explicit skill trust, sandbox execution and [scoped MCP tools](docs/mcp-verification.md) |
| :iphone: **Android** | Adaptive Material 3 UI, conversation widgets, notifications and native Direct Reply |
| :closed_lock_with_key: **Privacy** | No Aistee account wall, encrypted native API keys, App lock and privacy controls |

See [implemented features](docs/implemented.md) for the delivered inventory and [product ideas](docs/product-ideas.md) for open work.

## What it is

- Account-backed WebViews with persistent provider sessions; native/API chat and compare for direct providers and OpenAI-compatible gateways; local tooling: profiles, prompts, skills, Project Library, Bench integrations. Inventory: [Highlights](#sparkles-highlights).
- Android also accepts shared text, images and application files. Web content is staged for the selected provider; file delivery requires explicit confirmation.

## :electric_plug: Providers

**Web sessions, API keys, gateways and external apps are separate authorization and funding routes.** A consumer login does not become an API key.

<a name="provider-support-matrix"></a>

<details>
<summary><strong>Expand provider support matrix</strong> (login, uploads, activity)</summary>


**Full** means the Aistee integration is implemented; provider-side login/page changes can still break an embedded web client. **Partial** means a known embedded-flow limitation remains.

| Provider / surface | Status | Authentication | Uploads | Activity | Notes |
| --- | --- | --- | --- | --- | --- |
| ChatGPT Web | Full | Provider WebView | Yes | Generating + unread | Persistent session; mobile/desktop mode; Codex Cloud shortcut |
| Claude Web | Full | Provider WebView | Yes | Generating + unread | Persistent session |
| Claude Code (official app) | External handoff | Claude-owned app/site | Via Claude | Not tracked by Aistee | Studio Tools → Agents; optional plan/code task, GitHub repo + branch, explicit confirmation, no token proxy |
| Gemini Chat Web | Partial | Fresh Google OAuth may reject embedded user-agents | Yes | Generating + unread | Existing sessions work; embedded OAuth is provider-limited |
| Google AI Studio | Browser tab preview | Google account in browser, first sign-in unverified | Via AI Studio | Browser-owned | Web chat picker → AI Studio. Encrypted Draft Vault, saved prompts and Studio instruction copy |
| Google Antigravity | Browser tab preview | Google account in browser; remote session unverified | Provider-owned | Browser-owned | [Remote Control dashboard](https://antigravity.google.com/) ([docs](https://antigravity.google/docs/remote-control/)); local Draft Vault, Prompt Vault and Studio instruction copy |
| DeepSeek Web | Full | Provider WebView | Yes | Generating + unread | Persistent session |
| DeepSeek API | Direct provider | API key | N/A | Native request state | `deepseek-flash` / `deepseek-v4-pro`; per-chat thinking effort, cache-hit usage and default-off selected-project read-only Library tools |
| Kimi Web | Full | Provider WebView | Yes | Generating + unread | Persistent session |
| Mistral Vibe Web | Full | Provider WebView | Yes | Generating + unread | Provider-scoped activity tracking |
| Qwen Web | Partial | Provider sign-in surface; embedded flow unverified | Documented; embedded unverified | Not yet | Needs device verification |
| Microsoft Copilot Web | Partial | Microsoft auth in-provider; other embedded methods unverified | Documented; embedded unverified | Not yet | Provider-owned navigation is bounded in-WebView |
| Z.ai Web | Partial | Provider sign-in surface; embedded flow unverified | Page-driven | Not yet | Needs device verification |
| Grok Web | Partial | Provider sign-in surface; embedded flow unverified | Documented; embedded unverified | Not yet | Needs device verification |
| Character.AI Web | Partial | Provider sign-in surface; embedded flow unverified | Documented; embedded unverified | Not yet | Needs device verification |
| Venice Web | Partial | Provider sign-in surface; embedded flow unverified | Documented; embedded unverified | Not yet | Needs device verification |
| Meta AI Web | Partial | Provider sign-in surface; embedded flow unverified | Not verified | Not yet | Needs device verification |
| [OpenAI dots](https://help.openai.com/articles/20001530) | Partial | ChatGPT account; embedded flow unverified | Not verified | Not yet | Own tab, desktop site by default |
| [Muse.ai Web](https://muse.ai/) | Partial | [Meta account](https://www.meta.com/help/superintelligence/1331373868832401/); embedded flow unverified | Not verified | Not yet | Additional providers in Web Chat; browser tab available |
| OpenRouter Free | Native gateway | API key | N/A | Native request state | `openrouter/free`; excluded from default All Models compare |
| xAI Grok (Responses API) | Direct provider | xAI API key | N/A | Native request state | `POST /v1/responses`, cancellable streaming, live `/v1/models` catalog; separate from Grok Web/SuperGrok billing |
| AIHubMix Free | Native gateway | API key | N/A | Native request state | Zero-cost text models; excluded from default All Models compare |
| Vercel AI Gateway | Native gateway | API key | N/A | Native request state | Live compatible text-model catalog; account/key budgets remain the spend boundary |
| Custom endpoint | Native gateway | Your HTTPS base URL, optional key | N/A | Native request state | Any OpenAI-compatible server; live `/models` catalog; excluded from default All Models compare |

Direct Gemini, OpenAI, Claude and DeepSeek chats: provider-scoped history and cancellable streaming; DeepSeek adds per-chat thinking effort and current canonical model ids. Gateway catalogs refresh live; All Models uses direct providers only, avoiding duplicate aggregator routes.

Provider verification and API research: [docs/provider-capability-research.md](docs/provider-capability-research.md). Native transport and account-plan work: [docs/provider-runtime.md](docs/provider-runtime.md).

</details>

## Runtime boundaries

- Web provider account sessions stay provider-owned. Aistee does not copy passwords, cookies or provider WebView tokens; its separate, user-authorized **Sign in with ChatGPT** grant is stored encrypted for the supported account-plan API route.
- WebViews are pooled and evicted under memory pressure; provider tweaks are static, host-scoped and bundled with the app.
- Failed Web page loads offer explicit GET retry or provider home navigation. Subresource errors and provider HTTP responses keep the provider page visible; the recovery action never replays POSTs.
- Diagnostics exclude page text, full URLs, form values, file names and credentials.
- Aistee has no account wall. Local chats, projects, files, tools, settings and backup/import/export remain usable without an Aistee cloud account.
- Native API keys are encrypted at rest with an Android Keystore-backed AES-GCM key and are never logged or exported.
- [`trvny/.ai`](https://github.com/trvny/.ai) remains the canonical portable profiles/instructions/skills source. Aistee consumes it through an explicit boundary instead of vendoring a copy.

## :building_construction: Architecture

```text
shared (Kotlin Multiplatform)
├── provider/model registry
├── profile + prompt tools
└── portable domain logic

platform clients
├── Android app
│   ├── WebView host + file chooser
│   ├── provider tweaks / mobile performance
│   └── Custom Tabs / intents / Keystore
├── Desktop app (planned)
└── iOS app (planned)
```

Backends are optional. Add one only when a feature requires server-side state or execution.

## :compass: Current focus

- verify embedded sign-in, upload and activity probes for the newer Web providers,
- add browser-backed auth handoff only where a provider exposes a verifiable contract,
- continue measured Material 3 Adaptive / large-screen UX work,
- keep security and privacy as release gates across storage, WebViews, tools, exports, widgets and notifications.

## :books: Docs

[Documentation index](docs/README.md): delivered features, provider runtime, provider capability research, product ideas, skills runtime, MCP verification, Android performance, design, third-party notices.

## :hammer_and_wrench: Development

Android keeps minSdk 26; compile/target SDK levels live in `app/build.gradle.kts`; portable logic in `shared`, platform APIs in platform modules/source sets (full rules: [AGENTS.md](AGENTS.md)). Long-chat responsiveness, reliable uploads and provider isolation are product constraints, not optional polish.

## :scroll: [License](LICENSE) <picture><source media="(prefers-color-scheme: dark)" srcset="https://github.com/github/github-mcp-server/blob/main/pkg/octicons/icons/law-dark.png"><source media="(prefers-color-scheme: light)" srcset="https://github.com/github/github-mcp-server/blob/main/pkg/octicons/icons/law-light.png"><img src="https://github.com/github/github-mcp-server/blob/main/pkg/octicons/icons/law-light.png" width="20" height="20" alt="law"></picture>

```
2026 ©️ travny/trvny
```
[MPL-2.0](https://spdx.org/licenses/MPL-2.0)

## :speech_balloon: Cytat z szuflady

<!-- markdownlint-disable MD033 -->
<!--STARTS_HERE_QUOTE_README-->
<i>❝“Software is like entropy: It is difficult to grasp, weighs nothing, and obeys the Second Law of Thermodynamics; i.e., it always increases.”— Norman Augustine❞</i>
<!--ENDS_HERE_QUOTE_README-->
<!-- markdownlint-enable MD033 -->
