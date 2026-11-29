package ais.tee.ui.components

import ais.tee.R
import ais.tee.data.model.AiBrandMark
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** One Android resource adapter for the portable brand catalog. */
internal fun brandMarkDrawable(mark: AiBrandMark): Int? = when (mark) {
    AiBrandMark.OPENAI -> R.drawable.ic_ai_openai
    AiBrandMark.CLAUDE -> R.drawable.ic_ai_claude
    AiBrandMark.GEMINI -> R.drawable.ic_ai_gemini
    AiBrandMark.DEEPSEEK -> R.drawable.ic_ai_deepseek
    AiBrandMark.KIMI -> R.drawable.ic_ai_kimi
    AiBrandMark.MISTRAL -> R.drawable.ic_ai_mistral
    AiBrandMark.QWEN -> R.drawable.ic_ai_qwen
    AiBrandMark.GROK -> R.drawable.ic_ai_grok
    AiBrandMark.ZAI -> R.drawable.ic_ai_zai
    AiBrandMark.COPILOT -> R.drawable.ic_ai_copilot
    AiBrandMark.META -> R.drawable.ic_ai_meta
    AiBrandMark.VENICE -> R.drawable.ic_ai_venice
    AiBrandMark.OPENROUTER -> R.drawable.ic_ai_openrouter
    AiBrandMark.AIHUBMIX -> R.drawable.ic_ai_aihubmix
    AiBrandMark.VERCEL -> R.drawable.ic_ai_vercel
    AiBrandMark.OLLAMA -> R.drawable.ic_ai_ollama
    AiBrandMark.MINIMAX -> R.drawable.ic_ai_minimax
    AiBrandMark.HUNYUAN -> R.drawable.ic_ai_hunyuan
    AiBrandMark.GEMMA -> R.drawable.ic_ai_gemma
    AiBrandMark.MUSE -> R.drawable.ic_ai_muse
    AiBrandMark.CODEX -> R.drawable.ic_ai_codex
    AiBrandMark.CLAUDECODE -> R.drawable.ic_ai_claudecode
    AiBrandMark.PERPLEXITY -> R.drawable.ic_ai_perplexity
    AiBrandMark.COHERE -> R.drawable.ic_ai_cohere
    AiBrandMark.CHARACTER_AI, AiBrandMark.CUSTOM, AiBrandMark.COMPARE, AiBrandMark.UNKNOWN -> null
}

/** Decorative next to model/provider text. Theme tint, no network or credential access. */
@Composable
internal fun AiBrandIcon(
    mark: AiBrandMark,
    modifier: Modifier = Modifier.size(20.dp),
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    contentDescription: String? = null,
) {
    val drawable = brandMarkDrawable(mark)
    if (drawable != null) {
        Icon(painterResource(drawable), contentDescription, modifier = modifier, tint = tint)
    } else {
        val fallback = when (mark) {
            AiBrandMark.CHARACTER_AI -> Icons.Default.Groups
            AiBrandMark.CUSTOM -> Icons.Default.Dns
            AiBrandMark.COMPARE -> Icons.Default.Hub
            else -> Icons.Default.SmartToy
        }
        Icon(fallback, contentDescription, modifier = modifier, tint = tint)
    }
}
