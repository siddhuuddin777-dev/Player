package dev.anilbeesetti.nextplayer.downloader

import android.Manifest
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.anilbeesetti.nextplayer.core.ui.R as coreUiR
import dev.anilbeesetti.nextplayer.core.ui.designsystem.NextIcons
import kotlinx.coroutines.launch

@Composable
fun DownloaderSheet(onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val downloadState by DownloadStateHolder.state.collectAsStateWithLifecycle()

    var urlInput by rememberSaveable { mutableStateOf("") }
    var isFetching by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var metadata by remember { mutableStateOf<VideoMetadata?>(null) }
    var selectedOptionId by remember { mutableStateOf<String?>(null) }
    var pendingStartOption by remember { mutableStateOf<DownloadFormatOption?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) {
        val option = pendingStartOption
        val info = metadata
        pendingStartOption = null
        if (option != null && info != null) {
            VideoDownloadService.start(
                context = context,
                url = info.sourceUrl,
                title = info.title,
                option = option,
            )
        }
    }

    fun startDownload(option: DownloadFormatOption) {
        val info = metadata ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartOption = option
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            VideoDownloadService.start(
                context = context,
                url = info.sourceUrl,
                title = info.title,
                option = option,
            )
        }
    }

    fun fetchUrl() {
        val trimmed = urlInput.trim()
        if (!DownloaderEngine.isValidUrl(trimmed)) {
            fetchError = context.getString(coreUiR.string.downloader_invalid_url)
            metadata = null
            selectedOptionId = null
            return
        }
        isFetching = true
        fetchError = null
        metadata = null
        selectedOptionId = null
        scope.launch {
            DownloaderEngine.fetchFormats(
                context = context,
                rawUrl = trimmed,
            ).onSuccess { result ->
                metadata = result
                selectedOptionId = result.options.firstOrNull()?.id
                if (result.options.isEmpty()) {
                    fetchError = context.getString(coreUiR.string.downloader_no_formats)
                }
            }.onFailure { error ->
                fetchError = error.message?.takeIf { it.isNotBlank() }
                    ?: context.getString(coreUiR.string.downloader_status_failed)
            }
            isFetching = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(
                topStart = 28.dp,
                topEnd = 28.dp,
            ),
            color = Color(0xEB050505),
            border = BorderStroke(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.12f),
            ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = 20.dp,
                        vertical = 16.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = NextIcons.Download,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Text(
                            text = stringResource(coreUiR.string.downloader_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = NextIcons.Close,
                            contentDescription = stringResource(coreUiR.string.close),
                            tint = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }

                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        urlInput = it
                        fetchError = null
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(text = stringResource(coreUiR.string.downloader_url_label)) },
                    placeholder = {
                        Text(
                            text = stringResource(coreUiR.string.downloader_url_hint),
                        )
                    },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (urlInput.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        urlInput = ""
                                        fetchError = null
                                        metadata = null
                                        selectedOptionId = null
                                    },
                                ) {
                                    Icon(
                                        imageVector = NextIcons.Close,
                                        contentDescription = stringResource(
                                            coreUiR.string.downloader_clear,
                                        ),
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = {
                                    val pasted = readClipboardText(context)
                                    if (!pasted.isNullOrBlank()) {
                                        urlInput = pasted.trim()
                                        fetchError = null
                                    }
                                },
                                contentPadding = PaddingValues(
                                    horizontal = 10.dp,
                                    vertical = 4.dp,
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                                ),
                                modifier = Modifier.padding(end = 6.dp),
                            ) {
                                Text(
                                    text = stringResource(coreUiR.string.downloader_paste),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = Color.White.copy(alpha = 0.2f),
                        focusedLabelColor = MaterialTheme.colorScheme.primary,
                        cursorColor = MaterialTheme.colorScheme.primary,
                    ),
                    shape = RoundedCornerShape(14.dp),
                )

                Button(
                    onClick = ::fetchUrl,
                    enabled = !isFetching && urlInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White,
                    ),
                ) {
                    if (isFetching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = Color.White,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(text = stringResource(coreUiR.string.downloader_fetching))
                    } else {
                        Text(
                            text = stringResource(coreUiR.string.downloader_fetch_formats),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                fetchError?.let { message ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        ),
                    ) {
                        Text(
                            text = message,
                            color = Color(0xFFFFB4BC),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                val showProgressCard = downloadState.isActive ||
                    downloadState.isCompleted ||
                    downloadState.errorMessage != null ||
                    downloadState.isCanceled
                if (showProgressCard) {
                    DownloadProgressCard(
                        state = downloadState,
                        onCancel = {
                            VideoDownloadService.cancel(
                                context = context,
                                processId = downloadState.processId,
                            )
                        },
                    )
                }

                metadata?.let { info ->
                    VideoMetadataHeader(metadata = info)
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(
                            items = info.options,
                            key = { it.id },
                        ) { option ->
                            FormatOptionRow(
                                option = option,
                                selected = option.id == selectedOptionId,
                                onClick = { selectedOptionId = option.id },
                            )
                        }
                    }

                    val chosenOption = info.options.firstOrNull { it.id == selectedOptionId }
                    Button(
                        onClick = { chosenOption?.let(::startDownload) },
                        enabled = chosenOption != null && !downloadState.isActive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White,
                        ),
                    ) {
                        Icon(
                            imageVector = NextIcons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        val downloadLabel = stringResource(
                            coreUiR.string.downloader_start_download,
                        )
                        Text(
                            text = chosenOption?.let {
                                "$downloadLabel • ${it.label}"
                            } ?: downloadLabel,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoMetadataHeader(metadata: VideoMetadata) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E0E0E),
        border = BorderStroke(
            1.dp,
            Color.White.copy(alpha = 0.08f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(96.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF1A1A1A)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = NextIcons.Video,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.3f),
                )
                if (!metadata.thumbnailUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = metadata.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = metadata.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val formattedDuration = DownloaderEngine
                    .formatDuration(metadata.durationSeconds)
                    .takeIf { it.isNotBlank() }
                val subtitle = listOfNotNull(
                    metadata.uploader,
                    formattedDuration,
                ).joinToString(" • ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatOptionRow(option: DownloadFormatOption, selected: Boolean, onClick: () -> Unit) {
    val sizeText = DownloaderEngine.formatBytes(option.estimatedBytes)
        ?: stringResource(coreUiR.string.downloader_size_unknown)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        } else {
            Color(0xFF0E0E0E)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                Color.White.copy(alpha = 0.08f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = 14.dp,
                    vertical = 12.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.primary else Color.White,
                )
                Text(
                    text = option.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }
            Text(
                text = sizeText,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.White.copy(alpha = 0.8f)
                },
            )
        }
    }
}

@Composable
private fun DownloadProgressCard(state: DownloadTaskState, onCancel: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E0E0E),
        border = BorderStroke(
            1.dp,
            if (state.errorMessage != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            } else {
                Color.White.copy(alpha = 0.1f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = state.title.ifBlank { stringResource(coreUiR.string.downloader_title) },
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (state.isActive) {
                    OutlinedButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(
                            horizontal = 10.dp,
                            vertical = 2.dp,
                        ),
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
                        ),
                    ) {
                        Text(
                            text = stringResource(coreUiR.string.downloader_cancel),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            if (state.isActive) {
                LinearProgressIndicator(
                    progress = {
                        (state.progressPercent / 100f).coerceIn(
                            minimumValue = 0f,
                            maximumValue = 1f,
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = Color.White.copy(alpha = 0.16f),
                )
            }
            val meta = buildString {
                if (state.errorMessage != null) {
                    append(state.errorMessage)
                } else {
                    append(state.statusText)
                    if (state.isActive) {
                        append(" • ${state.progressPercent}%")
                        if (state.speedText.isNotBlank()) append(" • ${state.speedText}")
                        if (state.etaText.isNotBlank()) append(" • ETA ${state.etaText}")
                    }
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall,
                color = if (state.errorMessage != null) {
                    Color(0xFFFFB4BC)
                } else {
                    Color.White.copy(alpha = 0.72f)
                },
            )
        }
    }
}

private fun readClipboardText(context: Context): String? {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        ?: return null
    if (!clipboard.hasPrimaryClip()) return null
    val description = clipboard.primaryClipDescription ?: return null
    if (!description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) &&
        !description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML)
    ) {
        return null
    }
    return clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
}
