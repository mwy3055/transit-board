package com.hsk.transitboard

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import io.github.hsk.updater.compose.AndroidUpdater
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppInfoSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(context) {
        context.applicationInfo.loadIcon(context.packageManager).toBitmap().asImageBitmap()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "앱 정보",
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "앱 정보 닫기")
                }
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Image(icon, contentDescription = null, modifier = Modifier.size(64.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "버전 ${BuildConfig.VERSION_NAME} · 빌드 ${BuildConfig.VERSION_CODE}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (BuildConfig.BUILD_TYPE == "release") {
                ReleaseActions()
            } else {
                Text(
                    "정식 버전에서만 업데이트를 확인할 수 있습니다.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReleaseActions() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val session = remember(context) {
        val updater = AndroidUpdater(context)
        ManualUpdate {
            updater.check()?.let { update ->
                AvailableRelease(update.tag) {
                    if (updater.canInstall()) {
                        updater.install(update)
                        InstallResult.Submitted
                    } else {
                        context.startActivity(updater.settingsIntent())
                        InstallResult.PermissionRequested
                    }
                }
            }
        }
    }
    val status = session.status
    val busy = status == UpdateStatus.Checking || status == UpdateStatus.Downloading
    val message = when (status) {
        UpdateStatus.Current -> "현재 최신 버전입니다."
        UpdateStatus.CheckFailed -> "업데이트를 확인하지 못했습니다. 네트워크 연결을 확인하고 다시 시도해 주세요."
        is UpdateStatus.Available -> status.message ?: "${status.release.tag} 버전으로 업데이트할 수 있습니다."
        UpdateStatus.Submitted -> "Android 설치 화면에서 업데이트를 확인해 주세요."
        else -> null
    }
    if (message != null) {
        Text(
            message,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            color = if (status == UpdateStatus.CheckFailed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Button(
        onClick = { scope.launch { session.act() } },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else {
            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(8.dp))
        Text(
            when (status) {
                UpdateStatus.Checking -> "업데이트 확인 중"
                UpdateStatus.Downloading -> "업데이트 준비 중"
                is UpdateStatus.Available -> "업데이트 설치"
                UpdateStatus.CheckFailed -> "다시 확인"
                else -> "업데이트 확인"
            },
        )
    }

    val tag = (status as? UpdateStatus.Available)?.release?.tag ?: "v${BuildConfig.VERSION_NAME}"
    var notesError by remember(tag) { mutableStateOf(false) }
    OutlinedButton(
        onClick = { notesError = !context.openReleaseNotes(tag) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text("GitHub 릴리스 노트")
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
    }
    if (notesError) {
        Text(
            "릴리스 노트를 열 수 없습니다. 링크를 열 앱을 확인해 주세요.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

// Use the release repository supplied by the updater plugin, including for forks.
private fun Context.openReleaseNotes(tag: String): Boolean = try {
    val metadata = packageManager.getApplicationInfo(packageName, PackageManager.GET_META_DATA).metaData
    val slug = requireNotNull(metadata?.getString("io.github.hsk.updater.repository"))
    val (owner, repository) = slug.split('/')
    val url = Uri.Builder().scheme("https").authority("github.com")
        .appendPath(owner).appendPath(repository)
        .appendPath("releases").appendPath("tag").appendPath(tag)
        .build()
    startActivity(Intent(Intent.ACTION_VIEW, url))
    true
} catch (_: Exception) {
    false
}
