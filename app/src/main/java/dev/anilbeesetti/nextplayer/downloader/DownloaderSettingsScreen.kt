package dev.anilbeesetti.nextplayer.downloader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import com.yausername.youtubedl_android.YoutubeDL
import dev.anilbeesetti.nextplayer.core.ui.R as coreUiR
import dev.anilbeesetti.nextplayer.core.ui.components.ClickablePreferenceItem
import dev.anilbeesetti.nextplayer.core.ui.components.ListSectionTitle
import dev.anilbeesetti.nextplayer.core.ui.components.NextTopAppBar
import dev.anilbeesetti.nextplayer.core.ui.components.playbackScreenInsets
import dev.anilbeesetti.nextplayer.core.ui.designsystem.NextIcons
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

@Serializable
data object DownloaderSettingsRoute : NavKey

fun NavBackStack<NavKey>.navigateToDownloaderSettings() {
    add(element = DownloaderSettingsRoute)
}

fun EntryProviderScope<NavKey>.downloaderSettingsEntry(onNavigateUp: () -> Unit) {
    entry<DownloaderSettingsRoute> {
        DownloaderSettingsScreen(onNavigateUp = onNavigateUp)
    }
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
private fun DownloaderSettingsScreen(onNavigateUp: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val engineStatus by DownloaderEngine.status.collectAsStateWithLifecycle()
    var ytdlpVersion by remember { mutableStateOf<String?>(null) }
    var isUpdating by remember { mutableStateOf(false) }
    var updateFeedback by remember { mutableStateOf<String?>(null) }
    var updateFailed by remember { mutableStateOf(false) }

    LaunchedEffect(engineStatus) {
        ytdlpVersion = DownloaderEngine.getYtDlpVersion(context)
    }

    Scaffold(
        contentWindowInsets = playbackScreenInsets(),
        topBar = {
            NextTopAppBar(
                title = stringResource(id = coreUiR.string.downloader_title),
                navigationIcon = {
                    FilledTonalIconButton(onClick = onNavigateUp) {
                        Icon(
                            imageVector = NextIcons.ArrowBack,
                            contentDescription = stringResource(id = coreUiR.string.navigate_up),
                        )
                    }
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            ListSectionTitle(text = stringResource(id = coreUiR.string.downloader_title))
            ClickablePreferenceItem(
                title = stringResource(id = coreUiR.string.downloader_engine_status),
                description = when (val status = engineStatus) {
                    EngineStatus.Idle, EngineStatus.Initializing ->
                        stringResource(id = coreUiR.string.downloader_engine_initializing)

                    EngineStatus.Ready ->
                        stringResource(id = coreUiR.string.downloader_engine_ready)

                    is EngineStatus.Failed -> status.message
                },
                icon = NextIcons.Download,
                onClick = {},
                isFirstItem = true,
            )
            ClickablePreferenceItem(
                title = stringResource(id = coreUiR.string.downloader_ytdlp_version),
                description = ytdlpVersion ?: "Bundled",
                icon = NextIcons.Update,
                onClick = {},
            )
            ClickablePreferenceItem(
                title = stringResource(id = coreUiR.string.downloader_save_location),
                description = stringResource(id = coreUiR.string.downloader_save_location_summary),
                icon = NextIcons.Folder,
                onClick = {},
                isLastItem = true,
            )

            Spacer(modifier = Modifier.height(16.dp))

            Button(
                onClick = {
                    if (isUpdating) return@Button
                    isUpdating = true
                    updateFailed = false
                    updateFeedback = null
                    scope.launch {
                        DownloaderEngine.updateYtDlp(context)
                            .onSuccess { status ->
                                ytdlpVersion = DownloaderEngine.getYtDlpVersion(context)
                                updateFailed = false
                                updateFeedback = when (status) {
                                    YoutubeDL.UpdateStatus.DONE ->
                                        context.getString(
                                            coreUiR.string.downloader_ytdlp_updated,
                                        )

                                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE, null ->
                                        context.getString(
                                            coreUiR.string.downloader_ytdlp_up_to_date,
                                        )
                                }
                            }
                            .onFailure { error ->
                                updateFailed = true
                                updateFeedback = error.message?.takeIf { it.isNotBlank() }
                                    ?: "Failed to update yt-dlp."
                            }
                        isUpdating = false
                    }
                },
                enabled = !isUpdating,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = Color.White,
                ),
            ) {
                if (isUpdating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(text = stringResource(id = coreUiR.string.downloader_updating_ytdlp))
                } else {
                    Icon(
                        imageVector = NextIcons.Update,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(id = coreUiR.string.downloader_update_ytdlp))
                }
            }

            updateFeedback?.let { feedback ->
                Text(
                    text = feedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (updateFailed) {
                        Color(0xFFFFB4BC)
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.padding(
                        horizontal = 8.dp,
                        vertical = 4.dp,
                    ),
                )
            }
        }
    }
}
