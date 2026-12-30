package dev.anilbeesetti.nextplayer.downloader

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DownloadTaskState(
    val isActive: Boolean = false,
    val isCompleted: Boolean = false,
    val isCanceled: Boolean = false,
    val title: String = "",
    val qualityLabel: String = "",
    val statusText: String = "",
    val progressPercent: Int = 0,
    val speedText: String = "",
    val etaText: String = "",
    val savedLocation: String? = null,
    val errorMessage: String? = null,
    val processId: String? = null,
)

object DownloadStateHolder {
    private val mutableState = MutableStateFlow(DownloadTaskState())
    val state: StateFlow<DownloadTaskState> = mutableState.asStateFlow()

    fun update(transform: (DownloadTaskState) -> DownloadTaskState) {
        mutableState.value = transform(mutableState.value)
    }

    fun reset() {
        mutableState.value = DownloadTaskState()
    }
}
