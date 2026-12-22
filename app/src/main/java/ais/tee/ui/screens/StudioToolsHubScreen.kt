package ais.tee.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ais.tee.ui.viewmodel.StudioViewModel

internal enum class StudioToolsSection {
    SKILLS,
    BENCHES,
    AGENTS,
    MCP,
    JOBS,
    PRIVACY,
    TOKEN_ARENA,
    DEVICE_AI,
}

/**
 * Exact-arity entry point used by MainActivity for the existing Studio tools destination.
 *
 * The older SkillsBrowserScreen(viewModel, modifier) remains the maintained Skills UI. Passing an
 * explicit modifier below selects that overload, while this wrapper adds Benches without copying or
 * restructuring the existing browser.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillsBrowserScreen(viewModel: StudioViewModel) {
    var section by rememberSaveable { mutableStateOf(StudioToolsSection.SKILLS) }
    val stateHolder = rememberSaveableStateHolder()
    val mcpPreview = remember { McpPreviewState() }
    DisposableEffect(mcpPreview) {
        onDispose { mcpPreview.reset() }
    }

    // statusBarsPadding also consumes the inset, so child Scaffolds/TopAppBars do not pad for it again.
    Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
        PrimaryScrollableTabRow(selectedTabIndex = section.ordinal) {
            StudioToolsSection.entries.forEach { candidate ->
                Tab(
                    selected = section == candidate,
                    onClick = { section = candidate },
                    text = {
                        Text(
                            when (candidate) {
                                StudioToolsSection.SKILLS -> "Skills"
                                StudioToolsSection.BENCHES -> "Benches"
                                StudioToolsSection.AGENTS -> "Agents"
                                StudioToolsSection.MCP -> "MCP"
                                StudioToolsSection.JOBS -> "Jobs"
                                StudioToolsSection.PRIVACY -> "Privacy"
                                StudioToolsSection.TOKEN_ARENA -> "Token Arena"
                                StudioToolsSection.DEVICE_AI -> "Device AI"
                            }
                        )
                    }
                )
            }
        }

        when (section) {
            StudioToolsSection.SKILLS -> SkillsBrowserScreen(
                viewModel = viewModel,
                modifier = Modifier.weight(1f)
            )
            StudioToolsSection.BENCHES -> BenchToolsScreen(
                modifier = Modifier.weight(1f)
            )
            StudioToolsSection.AGENTS -> stateHolder.SaveableStateProvider("claude-code") {
                ClaudeCodeHandoffPanel(modifier = Modifier.weight(1f))
            }
            StudioToolsSection.MCP -> McpDiscoveryPanel(
                state = mcpPreview,
                modifier = Modifier.weight(1f)
            )
            StudioToolsSection.JOBS -> AsyncJobsPanel(
                viewModel = viewModel,
                modifier = Modifier.weight(1f)
            )
            StudioToolsSection.PRIVACY -> PrivacySettingsPanel(
                modifier = Modifier.weight(1f)
            )
            StudioToolsSection.DEVICE_AI -> DeviceAiPanel(modifier = Modifier.weight(1f))
            StudioToolsSection.TOKEN_ARENA -> TokenArenaPanel(
                viewModel = viewModel,
                modifier = Modifier.weight(1f),
            )
        }
    }
}
