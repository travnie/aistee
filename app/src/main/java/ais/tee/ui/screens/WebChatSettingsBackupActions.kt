package ais.tee.ui.screens

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import ais.tee.data.preferences.WebChatPreferencesStore
import ais.tee.data.preferences.WebChatSettingsImportResult
import ais.tee.data.preferences.readWebChatBookmarkBackup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class WebChatSettingsBackupActions(
    val busy: Boolean,
    val export: () -> Unit,
    val importBackup: () -> Unit,
)

/**
 * Portable backup of Aistee-owned Web chat settings (provider layout, reading controls,
 * tracker blocking, turn-navigation opt-out, preferred identity method). Plaintext JSON
 * with provider IDs and UI flags only; the caller discloses that no links or page data
 * are included. Import validates before writing and never overwrites on failure.
 */
@Composable
internal fun rememberWebChatSettingsBackupActions(
    onMessage: (String) -> Unit,
    onRestored: () -> Unit,
): WebChatSettingsBackupActions {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val showMessage by rememberUpdatedState(onMessage)
    val restored by rememberUpdatedState(onRestored)
    var busy by remember { mutableStateOf(false) }

    fun transfer(uri: Uri, failureMessage: String, operation: (Uri) -> String) {
        busy = true
        scope.launch {
            val slow = launch {
                delay(15_000L)
                showMessage("Settings backup transfer is still in progress.")
            }
            val message = try {
                withContext(Dispatchers.IO) { operation(uri) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                failureMessage
            } finally {
                slow.cancel()
                busy = false
            }
            showMessage(message)
        }
    }

    fun exportDocument(uri: Uri?) {
        if (uri == null) return
        transfer(uri, "Could not export Web chat settings") { destination ->
            val bytes = WebChatPreferencesStore(context).exportSettingsArchive().encodeToByteArray()
            try {
                val output = requireNotNull(context.contentResolver.openOutputStream(destination, "wt"))
                output.use { it.write(bytes) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@transfer "Could not export Web chat settings. The selected file may be incomplete."
            }
            "Exported Web chat settings (provider layout and per-provider reading controls)."
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> exportDocument(uri) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            transfer(uri, "Could not read Web chat settings backup") { source ->
                val raw = context.contentResolver.openInputStream(source).use { input ->
                    requireNotNull(readWebChatBookmarkBackup(requireNotNull(input)))
                }
                when (val result = WebChatPreferencesStore(context).importSettingsArchive(raw)) {
                    is WebChatSettingsImportResult.Imported -> {
                        restored()
                        "Imported Web chat settings for ${result.providers} providers."
                    }
                    is WebChatSettingsImportResult.Rejected -> result.reason
                }
            }
        }
    }

    fun launchPicker(launch: () -> Unit) {
        if (busy) return
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            showMessage("No document picker is available.")
        }
    }

    return WebChatSettingsBackupActions(
        busy = busy,
        export = { launchPicker { exportLauncher.launch("aistee-web-chat-settings.json") } },
        importBackup = { launchPicker { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) } },
    )
}
