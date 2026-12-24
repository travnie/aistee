# Android performance

Aistee keeps Android performance tests in the `:benchmark` module.

- `BaselineProfileGenerator` captures startup, the account-backed Web provider-switch journey and native chat journeys (opening the conversation list, then reopening and scrolling the local long-chat fixture, imported once).
- `StartupBenchmark` measures cold and warm startup.
- `ProviderSwitchBenchmark` measures frame timing for a warmed account-backed Web provider switch, with both provider WebViews prewarmed before each sample.
- `NativeChatBenchmark` measures native list-detail round trips, reopening a long conversation from the list and long-conversation scrolling. The long-chat fixture is imported as canonical local Aistee Markdown, so benchmark setup never calls provider APIs or consumes stored API keys.
- GitHub CI runs Macrobenchmark in dry-run mode only to verify that release/profileable journeys stay executable.
- Treat performance numbers from CI emulators as non-authoritative; compare real metrics on a physical device using the benchmark release variant.

## Baseline Profiles

Methods ART precompiles at install (faster cold start, less first-scroll jank); `startup-prof.txt` also guides dex layout.

- `baselineProfile.filter` (`app/build.gradle.kts`) keeps `ais.tee.**` and drops library rules outside startup (AndroidX/Compose ship their own). Startup rules, libraries included, are unfiltered and sit in both files (dex layout needs them).
- Stale profile = some speed lost, never a failure: CI warns, does not block.
- Refresh occasionally, or when startup or a covered journey changes materially: commit the files from the CI artifact `aistee-baseline-profile`, or generate locally.

Local generation, connected API 33+ device or emulator (CI: API 36 with external WebView requests blocked), from the repository root:

```bash
./gradlew :app:generateBaselineProfile \
  -Pandroidx.baselineprofile.forceonlyconnecteddevices \
  -Pandroid.testInstrumentationRunnerArguments.class=ais.tee.benchmark.BaselineProfileGenerator \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile \
  --stacktrace
```

Release source of truth: `app/src/**/generated/baselineProfiles/`. `assembleRelease` and unit tests do not regenerate it.

CI drift report compares stable `Lais/tee/` method rules; ignores H/S/P hotness prefixes, compiler-numbered lambdas, Compose singleton lambdas and R8 synthetic type switches.

Changed benchmark journeys -> run the Macrobenchmark dry-run command from `.github/workflows/performance-ci.yml` before the PR.

## Adaptive UI verification

- `NativeChatWorkspaceTest` covers the list, chat and optional project pane while resizing from 1400 to 900 to 400 dp and back; it verifies cursor position, saved layout restoration, project/revision checks and explicit insertion.
- A separate 900 dp scenario uses 1.5× type and checks cancelled and committed back gestures and incognito.
- The expanded-width `WebViewNavigationRetentionTest` exercises the retained renderer and a native draft on Android; `WebUserTurnTimelineTest` uses intercepted local HTML to exercise the reading bar.
- Keep sign-in and folding hardware checks separate from these fixtures.

Use the existing Robolectric/Roborazzi screenshots, Compose tests and device smoke journeys. Do not install a second screenshot framework or replace the current adaptive navigation shell.

- Cover the affected compact, medium and expanded layouts, including chat list/detail, WebView chrome, composer + IME, system back, and local Library previews. For larger navigation changes, representative test widths are **400 / 610 / 900 dp**; add tall/short and **1.5× font scale** cases where content can clip.
- Prefer semantic actions/assertions and stable test tags only when accessible semantics are insufficient.
- For visual changes, **manually compare** generated screenshots with a known-good CI artifact across the affected layouts; no automated image-diff gate exists yet.
- Add committed baselines and an explicit verification task only as a separate tested change.
- Keep external provider pages and network services mocked or blocked; CI's compact/wide screenshots and Roborazzi **record-only** artifacts are the starting point, not a second test stack. CI currently runs with `roborazzi.test.record=true`: it records PNGs but does **not** verify them against committed baselines.
- New Web activity selectors, account flows and permission dialogs need a real WebView/device check before claiming provider support. Metadata-only selectors must not collect provider message text, page bodies or credentials.

Current screenshot fixtures:

- `AdaptiveMarkdownTableScreenshotTest` (record-only) captures the existing Markdown table screen at **400 dp / 1.5× font**, **610 dp / landscape** and **900 dp / expanded**. PNGs join the existing `aistee-screenshots-jvm` CI artifact for human comparison; they do **not** enforce visual baseline diffs, and other surfaces and width/font-scale combinations remain future test cases.
- `AdaptiveWebTimelineScreenshotTest` records the experimental loaded-message picker at the same **400 / 610 / 900 dp** widths, including **1.5× font** on compact; semantic checks keep Close and the final bounded target reachable. `WebUserTurnTimelineTest` adds real-WebView synthetic route/draft/selection/opt-out checks; its screenshot joins the Android smoke reports; these fixtures do not verify signed-in provider markup.
- `AdaptiveNativeChatScreenshotTest` (record-only) extends the same coverage to the native chat surfaces: conversations pane, message column (Markdown list, small Markdown table, error bubble) and full chat hub at **400 / 610 / 900 dp**. Compact captures use **1.5× and 2× font** for the pane and messages, **1.5×** for the hub; semantic assertions keep the new-chat action and the conversation search field reachable; PNGs also join the `aistee-screenshots-jvm` CI artifact for human comparison; they do **not** enforce visual baseline diffs.
