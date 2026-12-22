package ais.tee.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import ais.tee.data.engine.devicePromptAllowed

internal object DeviceAiHandoff {
    const val GALLERY_PACKAGE = "com.google.ai.edge.gallery"
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val GALLERY_RELEASES = "https://github.com/google-ai-edge/gallery/releases/latest"
    const val GEMINI_WEB = "https://gemini.google.com/"

    // Based on gallery's exported ACTION_VIEW filter and GalleryDeepLink resolver.
    // Pin the receiving package, never put the prompt in a browser fallback or log.
    fun galleryPromptIntent(prompt: String): Intent {
        require(devicePromptAllowed(prompt))
        val uri = Uri.Builder().scheme(GALLERY_PACKAGE).authority("llm_agent_chat")
            .appendQueryParameter("query", prompt).build()
        return galleryIntent(uri)
    }

    fun galleryModelsIntent(): Intent =
        galleryIntent(Uri.Builder().scheme(GALLERY_PACKAGE).authority("global_model_manager").build())

    private fun galleryIntent(uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri)
        .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(GALLERY_PACKAGE)

    fun openGalleryPrompt(context: Context, prompt: String): Boolean =
        launch(context, galleryPromptIntent(prompt))

    fun openGalleryModels(context: Context): Boolean = launch(context, galleryModelsIntent())

    // Public launcher only; no private Google activity or unsupported prompt extra.
    fun openGemini(context: Context): Boolean =
        context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)?.let { launch(context, it) } ?: false

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
