package com.hsk.transitboard

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException

internal data class AvailableRelease(
    val tag: String,
    val install: suspend () -> InstallResult,
)

internal enum class InstallResult { PermissionRequested, Submitted }

internal sealed interface UpdateStatus {
    data object Idle : UpdateStatus
    data object Checking : UpdateStatus
    data object Current : UpdateStatus
    data object CheckFailed : UpdateStatus
    data class Available(val release: AvailableRelease, val message: String? = null) : UpdateStatus
    data object Downloading : UpdateStatus
    data object Submitted : UpdateStatus
}

/** One session per app-info sheet. A check can offer a release, but never starts an install. */
internal class ManualUpdate(private val check: suspend () -> AvailableRelease?) {
    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Idle)
        private set

    suspend fun act() {
        val previous = status
        if (previous == UpdateStatus.Checking || previous == UpdateStatus.Downloading) return
        try {
            if (previous is UpdateStatus.Available) {
                status = UpdateStatus.Downloading
                status = when (previous.release.install()) {
                    InstallResult.PermissionRequested -> previous.copy(
                        message = "이 앱의 설치 권한을 허용한 뒤 업데이트 설치를 다시 눌러 주세요.",
                    )
                    InstallResult.Submitted -> UpdateStatus.Submitted
                }
            } else {
                status = UpdateStatus.Checking
                status = check()?.let { UpdateStatus.Available(it) } ?: UpdateStatus.Current
            }
        } catch (cancelled: CancellationException) {
            status = previous
            throw cancelled
        } catch (_: Exception) {
            status = if (previous is UpdateStatus.Available) {
                previous.copy(message = "설치를 시작하지 못했습니다. 잠시 후 다시 시도해 주세요.")
            } else {
                UpdateStatus.CheckFailed
            }
        }
    }
}
