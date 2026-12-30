package dev.anilbeesetti.nextplayer.downloader

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat
import com.yausername.youtubedl_android.mapper.VideoInfo
import dev.anilbeesetti.nextplayer.core.common.Logger
import java.io.File
import kotlin.math.roundToLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class DownloadFormatOption(
    val id: String,
    val label: String,
    val detail: String,
    val formatSelector: String,
    val outputExt: String,
    val isAudioOnly: Boolean,
    val estimatedBytes: Long,
    val isProgressive: Boolean = false,
)

data class VideoMetadata(
    val sourceUrl: String,
    val title: String,
    val uploader: String?,
    val durationSeconds: Int,
    val thumbnailUrl: String?,
    val options: List<DownloadFormatOption>,
)

sealed interface EngineStatus {
    data object Idle : EngineStatus
    data object Initializing : EngineStatus
    data object Ready : EngineStatus
    data class Failed(val message: String) : EngineStatus
}

object DownloaderEngine {
    private const val TAG = "DownloaderEngine"
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    private val mutableStatus = MutableStateFlow<EngineStatus>(EngineStatus.Idle)
    val status: StateFlow<EngineStatus> = mutableStatus.asStateFlow()

    suspend fun initialize(context: Context): Result<Unit> = withContext(Dispatchers.IO) {
        if (initialized) return@withContext Result.success(Unit)
        initMutex.withLock {
            if (initialized) return@withLock Result.success(Unit)
            mutableStatus.value = EngineStatus.Initializing
            val appContext = context.applicationContext
            var ytdlpError: Throwable? = null
            var ffmpegError: Throwable? = null
            try {
                YoutubeDL.getInstance().init(appContext)
            } catch (error: Throwable) {
                ytdlpError = error
                Logger.logError(
                    tag = TAG,
                    message = "YoutubeDL init failed: ${error.message}",
                )
            }
            if (ytdlpError == null) {
                try {
                    FFmpeg.getInstance().init(appContext)
                    ensureLibcxxSharedInFfmpegLibDir(appContext)
                } catch (error: Throwable) {
                    ffmpegError = error
                    Logger.logError(
                        tag = TAG,
                        message = "FFmpeg init failed: ${error.message}",
                    )
                }
            }
            if (ytdlpError != null) {
                val message = ytdlpError.message?.takeIf { it.isNotBlank() }
                    ?: "Failed to initialize yt-dlp engine."
                mutableStatus.value = EngineStatus.Failed(message)
                Result.failure(ytdlpError)
            } else {
                initialized = true
                if (ffmpegError != null) {
                    Logger.logError(
                        tag = TAG,
                        message = "FFmpeg unavailable; progressive only: ${ffmpegError.message}",
                    )
                }
                mutableStatus.value = EngineStatus.Ready
                Result.success(Unit)
            }
        }
    }

    /**
     * Workaround for youtubedl-android ffmpeg 0.18.1 omitting libc++_shared.so
     * needed by librubberband.so (https://github.com/yausername/youtubedl-android/issues/369).
     */
    private fun ensureLibcxxSharedInFfmpegLibDir(appContext: Context) {
        val bundled = File(
            appContext.applicationInfo.nativeLibraryDir,
            "libc++_shared.so",
        )
        if (!bundled.exists()) return
        val ffmpegLibDir = File(
            appContext.noBackupFilesDir,
            "youtubedl-android/packages/ffmpeg/usr/lib",
        )
        if (!ffmpegLibDir.exists()) return
        val target = File(
            ffmpegLibDir,
            "libc++_shared.so",
        )
        if (!target.exists() || target.length() != bundled.length()) {
            bundled.copyTo(
                target = target,
                overwrite = true,
            )
        }
    }

    suspend fun fetchFormats(context: Context, rawUrl: String): Result<VideoMetadata> =
        withContext(Dispatchers.IO) {
            val url = rawUrl.trim()
            if (!isValidUrl(url)) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter a valid http:// or https:// URL."),
                )
            }
            initialize(context).getOrElse { error ->
                return@withContext Result.failure(
                    IllegalStateException(
                        error.message ?: "Downloader engine failed to initialize.",
                        error,
                    ),
                )
            }
            runCatching {
                val request = YoutubeDLRequest(url)
                request.addOption("--no-playlist")
                request.addOption("--no-warnings")
                val info = YoutubeDL.getInstance().getInfo(request)
                buildMetadata(
                    sourceUrl = url,
                    info = info,
                )
            }.recoverCatching { error ->
                val detail = error.message
                    ?.lineSequence()
                    ?.map { it.trim() }
                    ?.lastOrNull { it.isNotEmpty() }
                    ?: "Unable to fetch video info for this link."
                Logger.logError(
                    tag = TAG,
                    message = "fetchFormats failed for $url: $detail",
                )
                throw IllegalStateException(
                    detail,
                    error,
                )
            }
        }

    suspend fun updateYtDlp(context: Context): Result<YoutubeDL.UpdateStatus?> =
        withContext(Dispatchers.IO) {
            initialize(context).getOrElse { error ->
                return@withContext Result.failure(
                    IllegalStateException(
                        error.message ?: "Downloader engine failed to initialize.",
                        error,
                    ),
                )
            }
            runCatching {
                YoutubeDL.getInstance().updateYoutubeDL(
                    context.applicationContext,
                    YoutubeDL.UpdateChannel.STABLE,
                )
            }.onFailure { error ->
                Logger.logError(
                    tag = TAG,
                    message = "updateYoutubeDL failed: ${error.message}",
                )
            }
        }

    suspend fun getYtDlpVersion(context: Context): String? = withContext(Dispatchers.IO) {
        runCatching {
            val appContext = context.applicationContext
            YoutubeDL.getInstance().versionName(appContext)
                ?: YoutubeDL.getInstance().version(appContext)
        }.getOrNull()
    }

    fun isValidUrl(url: String): Boolean {
        val trimmed = url.trim()
        return trimmed.startsWith(
            prefix = "https://",
            ignoreCase = true,
        ) ||
            trimmed.startsWith(
                prefix = "http://",
                ignoreCase = true,
            )
    }

    private fun buildMetadata(sourceUrl: String, info: VideoInfo): VideoMetadata {
        val formats = info.formats.orEmpty()
        val durationSec = info.duration.coerceAtLeast(0)
        val bestAudio = formats
            .filter { format ->
                val hasAudio = !format.acodec.isNullOrBlank() && format.acodec != "none"
                val noVideo = format.vcodec.isNullOrBlank() || format.vcodec == "none"
                hasAudio && noVideo
            }
            .maxByOrNull { it.abr.takeIf { abr -> abr > 0 } ?: it.tbr }
        val bestAudioBytes = estimateFormatBytes(
            format = bestAudio,
            durationSec = durationSec,
        )

        val options = mutableListOf<DownloadFormatOption>()
        val targetTiers = listOf(
            2160 to "4K (2160p)",
            1440 to "1440p",
            1080 to "1080p",
            720 to "720p",
            480 to "480p",
            360 to "360p",
        )

        val maxAvailableHeight = formats
            .filter { !it.vcodec.isNullOrBlank() && it.vcodec != "none" && it.height > 0 }
            .maxOfOrNull { it.height }
            ?: info.height

        for ((targetHeight, tierLabel) in targetTiers) {
            val tierCandidates = formats.filter {
                !it.vcodec.isNullOrBlank() &&
                    it.vcodec != "none" &&
                    it.height in (targetHeight - 60)..(targetHeight + 60)
            }
            val progressive = tierCandidates
                .filter { !it.acodec.isNullOrBlank() && it.acodec != "none" }
                .maxByOrNull { scoreVideoFormat(it) }
            val adaptiveVideo = tierCandidates
                .filter { it.acodec.isNullOrBlank() || it.acodec == "none" }
                .maxByOrNull { scoreVideoFormat(it) }

            val chosen = adaptiveVideo ?: progressive
            if (chosen == null && maxAvailableHeight > 0) continue
            if (chosen == null) continue

            val useProgressiveOnly = adaptiveVideo == null && progressive != null
            val estBytes = if (useProgressiveOnly) {
                estimateFormatBytes(
                    format = chosen,
                    durationSec = durationSec,
                )
            } else {
                val videoBytes = estimateFormatBytes(
                    format = chosen,
                    durationSec = durationSec,
                )
                if (videoBytes > 0L) videoBytes + bestAudioBytes else 0L
            }
            val selector = if (useProgressiveOnly && !chosen.formatId.isNullOrBlank()) {
                chosen.formatId!!
            } else {
                "bestvideo[height<=$targetHeight]+bestaudio/best[height<=$targetHeight]/best"
            }
            val extLabel = if (useProgressiveOnly) {
                (chosen.ext ?: "mp4").uppercase()
            } else {
                "MP4"
            }
            val fpsSuffix = if (chosen.fps >= 48) " • ${chosen.fps}fps" else ""
            options += DownloadFormatOption(
                id = "video_$targetHeight",
                label = tierLabel,
                detail = "$extLabel$fpsSuffix",
                formatSelector = selector,
                outputExt = if (useProgressiveOnly) (chosen.ext ?: "mp4") else "mp4",
                isAudioOnly = false,
                estimatedBytes = estBytes,
                isProgressive = useProgressiveOnly,
            )
        }

        if (options.isEmpty()) {
            val fallbackBytes = info.fileSize
                .takeIf { it > 0L }
                ?: info.fileSizeApproximate.takeIf { it > 0L }
                ?: 0L
            options += DownloadFormatOption(
                id = "video_best",
                label = "Best available quality",
                detail = (info.ext ?: "mp4").uppercase(),
                formatSelector = "bestvideo+bestaudio/best",
                outputExt = "mp4",
                isAudioOnly = false,
                estimatedBytes = fallbackBytes,
            )
        }

        options += DownloadFormatOption(
            id = "audio_mp3",
            label = "Audio • MP3",
            detail = "Extracted audio (MP3)",
            formatSelector = "bestaudio/best",
            outputExt = "mp3",
            isAudioOnly = true,
            estimatedBytes = bestAudioBytes,
        )
        val m4aFormat = formats
            .filter {
                val noVideo = it.vcodec.isNullOrBlank() || it.vcodec == "none"
                noVideo && it.ext.equals(
                    other = "m4a",
                    ignoreCase = true,
                )
            }
            .maxByOrNull { it.abr.takeIf { abr -> abr > 0 } ?: it.tbr }
        val m4aBytes = estimateFormatBytes(
            format = m4aFormat ?: bestAudio,
            durationSec = durationSec,
        )
        options += DownloadFormatOption(
            id = "audio_m4a",
            label = "Audio • M4A",
            detail = "Best audio (M4A)",
            formatSelector = "bestaudio[ext=m4a]/bestaudio/best",
            outputExt = "m4a",
            isAudioOnly = true,
            estimatedBytes = m4aBytes,
        )

        return VideoMetadata(
            sourceUrl = sourceUrl,
            title = info.title?.takeIf { it.isNotBlank() } ?: "Video",
            uploader = info.uploader?.takeIf { it.isNotBlank() },
            durationSeconds = durationSec,
            thumbnailUrl = info.thumbnail?.takeIf { it.isNotBlank() },
            options = options,
        )
    }

    private fun scoreVideoFormat(format: VideoFormat): Long {
        val extBonus = when (format.ext?.lowercase()) {
            "mp4" -> 10_000L
            "webm" -> 5_000L
            else -> 0L
        }
        return extBonus + format.height * 10L + format.fps + format.tbr
    }

    private fun estimateFormatBytes(format: VideoFormat?, durationSec: Int): Long {
        if (format == null) return 0L
        if (format.fileSize > 0L) return format.fileSize
        if (format.fileSizeApproximate > 0L) return format.fileSizeApproximate
        val kbps = format.tbr.takeIf { it > 0 } ?: format.abr.takeIf { it > 0 } ?: 0
        if (kbps > 0 && durationSec > 0) {
            return (kbps * 1_000.0 / 8.0 * durationSec).roundToLong()
        }
        return 0L
    }

    fun formatBytes(bytes: Long): String? {
        if (bytes <= 0L) return null
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(
                "%.2f GB",
                bytes / gb,
            )

            bytes >= mb -> String.format(
                "%.1f MB",
                bytes / mb,
            )

            bytes >= kb -> String.format(
                "%.0f KB",
                bytes / kb,
            )

            else -> "$bytes B"
        }
    }

    fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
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
                "%d:%02d",
                minutes,
                secs,
            )
        }
    }
}
