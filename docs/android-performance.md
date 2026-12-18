# Android performance

Aistee keeps Android performance tests in the `:benchmark` module.

- `BaselineProfileGenerator` captures startup, the account-backed Web provider-switch journey and native chat journeys (opening the conversation list, then reopening and scrolling the local long-chat fixture, imported once).
- `StartupBenchmark` measures cold and warm startup.
- `ProviderSwitchBenchmark` measures frame timing for a warmed account-backed Web provider switch, with both provider WebViews prewarmed before each sample.
- `NativeChatBenchmark` measures native list-detail round trips, reopening a long conversation from the list and long-conversation scrolling. The long-chat fixture is imported as canonical local Aistee Markdown, so benchmark setup never calls provider APIs or consumes stored API keys.
- GitHub CI runs Macrobenchmark in dry-run mode only to verify that release/profileable journeys stay executable.
- Treat performance numbers from CI emulators as non-authoritative; compare real metrics on a physical device using the benchmark release variant.

## Before opening an Android PR

Regenerate Baseline Profiles when changing startup, covered Web provider switching, native chat list/detail/scroll journeys, the profile generator, or release/R8 configuration. Documentation-only and unrelated changes do not need this step.

With a connected API 33+ device or emulator (CI uses API 36 with external WebView requests blocked for deterministic performance measurements), run from the repository root:

```bash
./gradlew :app:generateBaselineProfile \
  -Pandroidx.baselineprofile.forceonlyconnecteddevices \
  -Pandroid.testInstrumentationRunnerArguments.class=ais.tee.benchmark.BaselineProfileGenerator \
  -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=BaselineProfile \
  --stacktrace
```

Inspect `git diff -- app/src/release/generated/baselineProfiles/`. Commit generated `baseline-prof.txt` and/or `startup-prof.txt` with the feature when stable Aistee-owned rule coverage expands. Do not blindly replace committed profiles with every emulator-specific difference: CI checks newly missing stable `Lais/tee/` method rules, ignoring hotness prefixes and unstable generated lambdas.

If benchmark journeys themselves changed, also run the Macrobenchmark dry-run command maintained in `.github/workflows/performance-ci.yml` before opening the PR.

Without an emulator, mark profile regeneration as unverified in the PR. Use the CI-uploaded `aistee-baseline-profile` artifact to investigate mismatches, commit any required profiles, and do not merge while profile coverage is failing. `assembleRelease` and unit tests do not regenerate these files.

Generate the shipping profile with `:app:generateBaselineProfile`. The generated profile under `app/src/**/generated/baselineProfiles/` is the release source of truth and should be regenerated when startup or covered critical journeys materially change.

CI regenerates the profiles and compares stable Aistee-owned (Lais/tee/) method rules. Ignores H/S/P hotness prefixes, framework rules, compiler-numbered lambdas, Compose singleton lambdas and R8 synthetic type switches.

## Adaptive UI verification

`NativeChatWorkspaceTest` covers the list, chat and optional project pane while resizing from 1400 to 900 to 400 dp and back. It verifies cursor position, saved layout restoration, project/revision checks and explicit insertion. A separate 900 dp scenario uses 1.5× type and checks cancelled and committed back gestures and incognito. The expanded-width `WebViewNavigationRetentionTest` exercises the retained renderer and a native draft on Android. `WebUserTurnTimelineTest` uses intercepted local HTML to exercise the reading bar. Keep sign-in and folding hardware checks separate from these fixtures.

Use the existing Robolectric/Roborazzi screenshots, Compose tests and device smoke journeys. Do not install a second screenshot framework or replace the current adaptive navigation shell.

- Cover the affected compact, medium and expanded layouts, including chat list/detail, WebView chrome, composer + IME, system back, and local Library previews. For larger navigation changes, representative test widths are **400 / 610 / 900 dp**; add tall/short and **1.5× font scale** cases where content can clip.
- Prefer semantic actions/assertions and stable test tags only when accessible semantics are insufficient. For visual changes, **manually compare** generated screenshots with a known-good CI artifact across the affected layouts; no automated image-diff gate exists yet. Add committed baselines and an explicit verification task only as a separate tested change.
- Keep external provider pages and network services mocked or blocked. CI's compact/wide screenshots and Roborazzi **record-only** artifacts are the starting point, not a second test stack. CI currently runs with `roborazzi.test.record=true`: it records PNGs but does **not** verify them against committed baselines.
- New Web activity selectors, account flows and permission dialogs need a real WebView/device check before claiming provider support. Metadata-only selectors must not collect provider message text, page bodies or credentials.

The record-only `AdaptiveMarkdownTableScreenshotTest` now captures the existing Markdown table screen at **400 dp / 1.5× font**, **610 dp / landscape** and **900 dp / expanded**. These PNGs join the existing `aistee-screenshots-jvm` CI artifact for human comparison. They do **not** enforce visual baseline diffs, and other surfaces and width/font-scale combinations remain future test cases.

`AdaptiveWebTimelineScreenshotTest` records the experimental loaded-message picker at the same **400 / 610 / 900 dp** widths, including **1.5× font** on compact. Semantic checks keep Close and the final bounded target reachable. `WebUserTurnTimelineTest` adds real-WebView synthetic route/draft/selection/opt-out checks; its screenshot joins the Android smoke reports. These fixtures do not verify signed-in provider markup.

The record-only `AdaptiveNativeChatScreenshotTest` extends the same coverage to the native chat surfaces: the conversations pane, a message column (Markdown list, small Markdown table, error bubble) and the full chat hub at **400 / 610 / 900 dp**. Compact captures use **1.5× and 2× font** for the pane and messages, **1.5×** for the hub. Semantic assertions keep the new-chat action and the conversation search field reachable. These PNGs also join the `aistee-screenshots-jvm` CI artifact for human comparison; they do **not** enforce visual baseline diffs.
