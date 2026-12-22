package ais.tee.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import ais.tee.data.engine.devicePromptAllowed

internal enum class GalleryInstall(val packageName: String, val label: String) {
    APK("com.google.aiedge.gallery", "GitHub APK"),
    PLAY("com.google.ai.edge.gallery", "Google Play"),
}

internal object DeviceAiHandoff {
    const val GALLERY_SCHEME = "com.google.ai.edge.gallery"
    const val GEMINI_PACKAGE = "com.google.android.apps.bard"
    const val GALLERY_RELEASES = "https://github.com/google-ai-edge/gallery/releases/latest"
    const val GEMINI_WEB = "https://gemini.google.com/"

    // Verified against release 1.0.25's build.gradle, manifest, resolver and prompt confirmation.
    // The GitHub APK application ID differs from the Play listing and the shared URI scheme.
    fun galleryPromptIntent(install: GalleryInstall, prompt: String): Intent {
        require(devicePromptAllowed(prompt))
        val uri = Uri.Builder().scheme(GALLERY_SCHEME).authority("llm_agent_chat")
            .appendQueryParameter("query", prompt).build()
        return galleryIntent(install, uri)
    }

    fun galleryModelsIntent(install: GalleryInstall): Intent =
        galleryIntent(install, Uri.Builder().scheme(GALLERY_SCHEME).authority("global_model_manager").build())

    private fun galleryIntent(install: GalleryInstall, uri: Uri): Intent = Intent(Intent.ACTION_VIEW, uri)
        .addCategory(Intent.CATEGORY_BROWSABLE).setPackage(install.packageName)

    @Suppress("DEPRECATION")
    private fun installedVersion(context: Context, packageName: String): String? =
        try {
            context.packageManager.getPackageInfo(packageName, 0).versionName
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: SecurityException) {
            null
        }

    fun installedGalleries(context: Context): List<GalleryInstall> =
        GalleryInstall.entries.filter { installedVersion(context, it.packageName) != null }

    // Only pass a prompt to a verified release family with downstream agent confirmation.
    // No implicit browser fallback, downgrade or switch to another install.
    fun supportedGalleryPromptVersion(version: String?): Boolean {
        val match = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)(?:[+_-][A-Za-z0-9._-]+)?$").matchEntire(version.orEmpty())
            ?: return false
        val (major, minor, patch) = match.destructured
        val a = major.toIntOrNull() ?: return false
        val b = minor.toIntOrNull() ?: return false
        val c = patch.toIntOrNull() ?: return false
        return a > 1 || (a == 1 && (b > 0 || (b == 0 && c >= 25)))
    }

    fun galleryPromptSupported(context: Context, install: GalleryInstall): Boolean =
        supportedGalleryPromptVersion(installedVersion(context, install.packageName))

    fun openGalleryPrompt(context: Context, install: GalleryInstall, prompt: String): Boolean =
        galleryPromptSupported(context, install) && launch(context, galleryPromptIntent(install, prompt))

    fun openGalleryModels(context: Context, install: GalleryInstall): Boolean =
        launch(context, galleryModelsIntent(install))

    // Public launcher only; no private Google activity or unsupported prompt extra.
    fun openGemini(context: Context): Boolean = try {
        context.packageManager.getLaunchIntentForPackage(GEMINI_PACKAGE)?.let { launch(context, it) } ?: false
    } catch (_: SecurityException) {
        false
    }

    private fun launch(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}
