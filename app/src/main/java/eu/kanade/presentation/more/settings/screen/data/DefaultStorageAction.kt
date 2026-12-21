package eu.kanade.presentation.more.settings.screen.data

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.core.common.preference.Preference
import tachiyomi.domain.storage.service.DefaultStorage
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource
import java.io.File

/** Shared by onboarding and settings. This path never launches a document picker. */
@Composable
internal fun rememberDefaultStorageAction(preference: Preference<String>): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preparing by remember { mutableStateOf(false) }
    var proposedPath by rememberSaveable { mutableStateOf<String?>(null) }
    var appSpecific by rememberSaveable { mutableStateOf(false) }

    fun prepare(shared: Boolean) {
        if (preparing) return
        preparing = true
        scope.launch {
            try {
                val storage = withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    DefaultStorage.prepare(
                        sharedRoot = if (shared) Environment::getExternalStorageDirectory else null,
                        externalAppRoot = { context.getExternalFilesDir(null) },
                        internalAppRoot = { context.filesDir },
                    )
                }
                if (storage == null) {
                    context.toast(MR.strings.default_storage_unavailable)
                    return@launch
                }
                appSpecific = storage.appSpecific
                proposedPath = storage.directory.absolutePath
            } finally {
                preparing = false
            }
        }
    }

    val requestWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        prepare(shared = granted)
    }

    proposedPath?.let { path ->
        val uri = File(path).toUri().toString()
        AlertDialog(
            onDismissRequest = { proposedPath = null },
            title = { Text(stringResource(MR.strings.use_default_storage)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(path)
                    Text(stringResource(MR.strings.default_storage_info))
                    if (appSpecific) {
                        Text(stringResource(MR.strings.default_storage_uninstall_warning))
                    }
                    if (preference.isSet() && preference.get() != uri) {
                        Text(stringResource(MR.strings.default_storage_switch_notice))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preference.set(uri)
                    proposedPath = null
                }) { Text(stringResource(MR.strings.action_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { proposedPath = null }) { Text(stringResource(MR.strings.action_cancel)) }
            },
        )
    }

    return {
        val legacy = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q && Environment.isExternalStorageLegacy())
        val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
        when {
            preparing || proposedPath != null -> Unit
            !legacy -> prepare(shared = false)
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED -> prepare(shared = true)
            else -> try {
                requestWrite.launch(permission)
            } catch (_: ActivityNotFoundException) {
                prepare(shared = false)
            } catch (_: SecurityException) {
                prepare(shared = false)
            }
        }
    }
}
