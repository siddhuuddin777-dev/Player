package dev.anilbeesetti.nextplayer.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dev.anilbeesetti.nextplayer.MainActivity
import dev.anilbeesetti.nextplayer.core.common.Logger
import dev.anilbeesetti.nextplayer.core.ui.R as coreUiR
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class VideoDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    @Volatile
    private var activeProcessId: String? = null
    private val lastNotificationUpdateMs = AtomicLong(0L)

    private val notificationManager: NotificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_DOWNLOAD -> {
                val processId = intent.getStringExtra(EXTRA_PROCESS_ID) ?: activeProcessId
                if (processId != null) {
                    runCatching { YoutubeDL.getInstance().destroyProcessById(processId) }
                }
                activeJob?.cancel()
                DownloadStateHolder.update {
                    it.copy(
                        isActive = false,
                        isCanceled = true,
                        statusText = getString(coreUiR.string.downloader_status_canceled),
                    )
                }
                postCompletionNotification(
                    title = DownloadStateHolder.state.value.title.ifBlank {
                        getString(coreUiR.string.downloader_title)
                    },
                    text = getString(coreUiR.string.downloader_status_canceled),
                    isError = false,
                )
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }

            ACTION_START_DOWNLOAD -> {
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                if (url.isBlank()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (activeJob?.isActive == true) {
                    return START_NOT_STICKY
                }
                val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Video" }
                val formatSelector = intent.getStringExtra(EXTRA_FORMAT_SELECTOR)
                    .orEmpty()
                    .ifBlank { "bestvideo+bestaudio/best" }
                val qualityLabel = intent.getStringExtra(EXTRA_QUALITY_LABEL).orEmpty()
                val outputExt = intent.getStringExtra(EXTRA_OUTPUT_EXT).orEmpty().ifBlank { "mp4" }
                val isAudioOnly = intent.getBooleanExtra(
                    EXTRA_IS_AUDIO_ONLY,
                    false,
                )
                val isProgressive = intent.getBooleanExtra(
                    EXTRA_IS_PROGRESSIVE,
                    false,
                )
                val processId = UUID.randomUUID().toString()
                activeProcessId = processId

                DownloadStateHolder.update {
                    DownloadTaskState(
                        isActive = true,
                        title = title,
                        qualityLabel = qualityLabel,
                        statusText = getString(coreUiR.string.downloader_status_preparing),
                        processId = processId,
                    )
                }
                startForegroundSafe(
                    title = title,
                    text = getString(coreUiR.string.downloader_status_preparing),
                    progress = 0,
                    indeterminate = true,
                    processId = processId,
                )

                activeJob = serviceScope.launch {
                    runDownload(
                        url = url,
                        title = title,
                        formatSelector = formatSelector,
                        outputExt = outputExt,
                        isAudioOnly = isAudioOnly,
                        isProgressive = isProgressive,
                        processId = processId,
                    )
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        activeProcessId?.let { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
        activeJob?.cancel()
        DownloadStateHolder.update {
            it.copy(
                isActive = false,
                errorMessage = "Download stopped by system background time limit.",
                statusText = getString(coreUiR.string.downloader_status_failed),
            )
        }
        stopForegroundAndSelf()
    }

    override fun onDestroy() {
        activeProcessId?.let { runCatching { YoutubeDL.getInstance().destroyProcessById(it) } }
        serviceScope.cancel()
        super.onDestroy()
    }

    private suspend fun runDownload(
        url: String,
        title: String,
        formatSelector: String,
        outputExt: String,
        isAudioOnly: Boolean,
        isProgressive: Boolean,
        processId: String,
    ) {
        val workDir = File(
            getExternalFilesDir(null) ?: filesDir,
            "ytdlp_work/$processId",
        )
        try {
            DownloaderEngine.initialize(this).getOrThrow()
            workDir.mkdirs()

            val targetDir = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                val base = if (isAudioOnly) {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                } else {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                }
                File(
                    base,
                    PLAYER_FOLDER_NAME,
                ).apply { mkdirs() }
            } else {
                workDir
            }

            val request = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--newline")
                addOption("--restrict-filenames")
                addOption(
                    "-f",
                    formatSelector,
                )
                addOption(
                    "-o",
                    File(
                        targetDir,
                        "%(title).120B.%(ext)s",
                    ).absolutePath,
                )
                if (isAudioOnly) {
                    addOption("-x")
                    addOption(
                        "--audio-format",
                        outputExt,
                    )
                    if (outputExt.equals(
                            other = "mp3",
                            ignoreCase = true,
                        )
                    ) {
                        addOption(
                            "--audio-quality",
                            "0",
                        )
                    }
                } else if (!isProgressive) {
                    addOption(
                        "--merge-output-format",
                        "mp4",
                    )
                }
            }

            YoutubeDL.getInstance().execute(
                request = request,
                processId = processId,
                redirectErrorStream = false,
            ) { progress, etaInSeconds, line ->
                val speed = SPEED_REGEX.find(line)?.groupValues?.getOrNull(1).orEmpty()
                val etaFormatted = if (etaInSeconds >= 0L) formatEta(etaInSeconds) else ""
                val clampedProgress = progress
                    .takeIf { it >= 0f }
                    ?.toInt()
                    ?.coerceIn(
                        minimumValue = 0,
                        maximumValue = 100,
                    )
                val statusLabel = when {
                    line.contains(
                        other = "[Merger]",
                        ignoreCase = true,
                    ) ||
                        line.contains(
                            other = "[ExtractAudio]",
                            ignoreCase = true,
                        ) ||
                        line.contains(
                            other = "size=",
                            ignoreCase = true,
                        ) -> getString(coreUiR.string.downloader_status_processing)

                    else -> getString(coreUiR.string.downloader_status_downloading)
                }

                DownloadStateHolder.update { current ->
                    current.copy(
                        isActive = true,
                        progressPercent = clampedProgress ?: current.progressPercent,
                        speedText = speed.ifBlank { current.speedText },
                        etaText = etaFormatted.ifBlank { current.etaText },
                        statusText = statusLabel,
                    )
                }

                val now = System.currentTimeMillis()
                val prev = lastNotificationUpdateMs.get()
                if (now - prev >= NOTIFICATION_THROTTLE_MS) {
                    lastNotificationUpdateMs.set(now)
                    val state = DownloadStateHolder.state.value
                    val details = buildString {
                        append(state.progressPercent).append('%')
                        if (state.speedText.isNotBlank()) append(" • ").append(state.speedText)
                        if (state.etaText.isNotBlank()) append(" • ETA ").append(state.etaText)
                    }
                    notificationManager.notify(
                        PROGRESS_NOTIFICATION_ID,
                        buildProgressNotification(
                            title = title,
                            text = if (state.progressPercent > 0) details else statusLabel,
                            progress = state.progressPercent,
                            indeterminate = clampedProgress == null && state.progressPercent == 0,
                            processId = processId,
                        ),
                    )
                }
            }

            DownloadStateHolder.update {
                it.copy(
                    progressPercent = 100,
                    statusText = getString(coreUiR.string.downloader_status_saving),
                )
            }

            val outputFile = targetDir.listFiles()
                ?.filter {
                    it.isFile &&
                        !it.name.endsWith(".part") &&
                        !it.name.endsWith(".ytdl") &&
                        !it.name.endsWith(".temp")
                }
                ?.maxByOrNull { it.lastModified() }
                ?: error("Download finished, but no output file was found.")

            val savedLabel = if (isAudioOnly) {
                "${Environment.DIRECTORY_DOWNLOADS}/$PLAYER_FOLDER_NAME"
            } else {
                "${Environment.DIRECTORY_MOVIES}/$PLAYER_FOLDER_NAME"
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                publishToMediaStore(
                    sourceFile = outputFile,
                    isAudioOnly = isAudioOnly,
                )
            } else {
                val mimeType = guessMimeType(
                    fileName = outputFile.name,
                    isAudioOnly = isAudioOnly,
                )
                MediaScannerConnection.scanFile(
                    this,
                    arrayOf(outputFile.absolutePath),
                    arrayOf(mimeType),
                    null,
                )
            }

            DownloadStateHolder.update {
                it.copy(
                    isActive = false,
                    isCompleted = true,
                    progressPercent = 100,
                    savedLocation = "$savedLabel/${outputFile.name}",
                    statusText = getString(
                        coreUiR.string.downloader_saved_to,
                        savedLabel,
                    ),
                    errorMessage = null,
                )
            }
            postCompletionNotification(
                title = title,
                text = getString(
                    coreUiR.string.downloader_saved_to,
                    savedLabel,
                ),
                isError = false,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: YoutubeDL.CanceledException) {
            DownloadStateHolder.update {
                it.copy(
                    isActive = false,
                    isCanceled = true,
                    statusText = getString(coreUiR.string.downloader_status_canceled),
                )
            }
        } catch (error: Throwable) {
            val message = error.message
                ?.lineSequence()
                ?.map { it.trim() }
                ?.lastOrNull { it.isNotEmpty() }
                ?: "Unknown download error."
            Logger.logError(
                tag = TAG,
                message = "Download failed: $message",
            )
            DownloadStateHolder.update {
                it.copy(
                    isActive = false,
                    errorMessage = message,
                    statusText = getString(coreUiR.string.downloader_status_failed),
                )
            }
            postCompletionNotification(
                title = title,
                text = message,
                isError = true,
            )
        } finally {
            activeProcessId = null
            workDir.deleteRecursively()
            stopForegroundAndSelf()
        }
    }

    private fun publishToMediaStore(sourceFile: File, isAudioOnly: Boolean) {
        val mimeType = guessMimeType(
            fileName = sourceFile.name,
            isAudioOnly = isAudioOnly,
        )
        val relativePath = if (isAudioOnly) {
            "${Environment.DIRECTORY_DOWNLOADS}/$PLAYER_FOLDER_NAME"
        } else {
            "${Environment.DIRECTORY_MOVIES}/$PLAYER_FOLDER_NAME"
        }
        val collection = if (isAudioOnly) {
            MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(
                MediaStore.MediaColumns.DISPLAY_NAME,
                sourceFile.name,
            )
            put(
                MediaStore.MediaColumns.MIME_TYPE,
                mimeType,
            )
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                relativePath,
            )
            put(
                MediaStore.MediaColumns.IS_PENDING,
                1,
            )
        }
        val resolver = contentResolver
        val itemUri = resolver.insert(
            collection,
            values,
        ) ?: error("Could not create MediaStore entry for ${sourceFile.name}.")
        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                sourceFile.inputStream().use { input ->
                    input.copyTo(output)
                }
            } ?: error("Could not open MediaStore output stream.")
            values.clear()
            values.put(
                MediaStore.MediaColumns.IS_PENDING,
                0,
            )
            resolver.update(
                itemUri,
                values,
                null,
                null,
            )

            var scannedPath: String? = null
            resolver.query(
                itemUri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    scannedPath = cursor.getString(0)
                }
            }
            if (!scannedPath.isNullOrBlank()) {
                MediaScannerConnection.scanFile(
                    this,
                    arrayOf(scannedPath),
                    arrayOf(mimeType),
                    null,
                )
            }
        } catch (error: Throwable) {
            resolver.delete(
                itemUri,
                null,
                null,
            )
            throw error
        }
    }

    private fun guessMimeType(fileName: String, isAudioOnly: Boolean): String {
        val ext = fileName.substringAfterLast(
            delimiter = '.',
            missingDelimiterValue = "",
        ).lowercase()
        val guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        if (!guessed.isNullOrBlank()) return guessed
        return if (isAudioOnly) "audio/*" else "video/mp4"
    }

    private fun startForegroundSafe(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean,
        processId: String,
    ) {
        val notification = buildProgressNotification(
            title = title,
            text = text,
            progress = progress,
            indeterminate = indeterminate,
            processId = processId,
        )
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(
            this,
            PROGRESS_NOTIFICATION_ID,
            notification,
            serviceType,
        )
    }

    private fun buildProgressNotification(
        title: String,
        text: String,
        progress: Int,
        indeterminate: Boolean,
        processId: String,
    ) = NotificationCompat.Builder(
        this,
        CHANNEL_ID,
    )
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setProgress(
            100,
            progress,
            indeterminate,
        )
        .setContentIntent(openAppPendingIntent())
        .addAction(
            android.R.drawable.ic_menu_close_clear_cancel,
            getString(coreUiR.string.downloader_cancel),
            cancelPendingIntent(processId),
        )
        .build()

    private fun postCompletionNotification(title: String, text: String, isError: Boolean) {
        val notification = NotificationCompat.Builder(
            this,
            CHANNEL_ID,
        )
            .setSmallIcon(
                if (isError) {
                    android.R.drawable.stat_notify_error
                } else {
                    android.R.drawable.stat_sys_download_done
                },
            )
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .build()
        notificationManager.notify(
            RESULT_NOTIFICATION_ID,
            notification,
        )
    }

    private fun openAppPendingIntent(): PendingIntent {
        val launchIntent = Intent(
            this,
            MainActivity::class.java,
        ).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelPendingIntent(processId: String): PendingIntent {
        val cancelIntent = Intent(
            this,
            VideoDownloadService::class.java,
        ).apply {
            action = ACTION_CANCEL_DOWNLOAD
            putExtra(
                EXTRA_PROCESS_ID,
                processId,
            )
        }
        return PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(coreUiR.string.downloader_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(coreUiR.string.downloader_channel_description)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(
            this,
            ServiceCompat.STOP_FOREGROUND_REMOVE,
        )
        stopSelf()
    }

    private fun formatEta(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return if (hours > 0) {
            String.format(
                "%d:%02d:%02d",
                hours,
                minutes,
                secs,
            )
        } else {
            String.format(
                "%02d:%02d",
                minutes,
                secs,
            )
        }
    }

    companion object {
        private const val TAG = "VideoDownloadService"
        private const val CHANNEL_ID = "player_downloads"
        private const val PROGRESS_NOTIFICATION_ID = 4101
        private const val RESULT_NOTIFICATION_ID = 4102
        private const val PLAYER_FOLDER_NAME = "Player"
        private const val NOTIFICATION_THROTTLE_MS = 400L

        private val SPEED_REGEX = Regex("""at\s+([\d.]+[KMGTP]?i?B/s)""")

        const val ACTION_START_DOWNLOAD = "dev.anilbeesetti.nextplayer.action.START_DOWNLOAD"
        const val ACTION_CANCEL_DOWNLOAD = "dev.anilbeesetti.nextplayer.action.CANCEL_DOWNLOAD"
        private const val EXTRA_URL = "extra_url"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_FORMAT_SELECTOR = "extra_format_selector"
        private const val EXTRA_QUALITY_LABEL = "extra_quality_label"
        private const val EXTRA_OUTPUT_EXT = "extra_output_ext"
        private const val EXTRA_IS_AUDIO_ONLY = "extra_is_audio_only"
        private const val EXTRA_IS_PROGRESSIVE = "extra_is_progressive"
        private const val EXTRA_PROCESS_ID = "extra_process_id"

        fun start(context: Context, url: String, title: String, option: DownloadFormatOption) {
            val intent = Intent(
                context,
                VideoDownloadService::class.java,
            ).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(
                    EXTRA_URL,
                    url,
                )
                putExtra(
                    EXTRA_TITLE,
                    title,
                )
                putExtra(
                    EXTRA_FORMAT_SELECTOR,
                    option.formatSelector,
                )
                putExtra(
                    EXTRA_QUALITY_LABEL,
                    option.label,
                )
                putExtra(
                    EXTRA_OUTPUT_EXT,
                    option.outputExt,
                )
                putExtra(
                    EXTRA_IS_AUDIO_ONLY,
                    option.isAudioOnly,
                )
                putExtra(
                    EXTRA_IS_PROGRESSIVE,
                    option.isProgressive,
                )
            }
            ContextCompat.startForegroundService(
                context,
                intent,
            )
        }

        fun cancel(context: Context, processId: String?) {
            val intent = Intent(
                context,
                VideoDownloadService::class.java,
            ).apply {
                action = ACTION_CANCEL_DOWNLOAD
                putExtra(
                    EXTRA_PROCESS_ID,
                    processId,
                )
            }
            context.startService(intent)
        }
    }
}
