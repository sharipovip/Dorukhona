package com.darmon.app.ui.components

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.darmon.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

private const val DESKTOP_FILE_NAME = "Dorukhona-Setup.exe"

// GitHub Release serves this asset as a generic binary. Using the same MIME
// type avoids Android DownloadManager treating the EXE as an unsupported
// document while it is being saved for transfer to Windows.
private const val DESKTOP_MIME_TYPE = "application/octet-stream"

/**
 * Android Releases may be newer than the desktop release. GitHub's generic
 * /releases/latest/download URL would therefore often resolve to an APK-only
 * release. Ask the Releases API for the newest stable release that actually
 * contains the stable Windows asset, then give DownloadManager its direct URL.
 */
private fun resolveLatestDesktopAsset(apiUrl: String): String {
    val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 10_000
        readTimeout = 15_000
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("User-Agent", "Dorukhona-Android")
    }
    try {
        val responseCode = connection.responseCode
        val stream = if (responseCode in 200..299) connection.inputStream else connection.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        check(responseCode in 200..299) { "GitHub Releases API returned HTTP $responseCode" }

        for (release in Json.parseToJsonElement(body).jsonArray) {
            val releaseObject = release.jsonObject
            if (releaseObject["draft"]?.jsonPrimitive?.booleanOrNull == true ||
                releaseObject["prerelease"]?.jsonPrimitive?.booleanOrNull == true
            ) {
                continue
            }
            val asset = releaseObject["assets"]?.jsonArray?.firstOrNull { item ->
                item.jsonObject["name"]?.jsonPrimitive?.content == DESKTOP_FILE_NAME
            } ?: continue
            val downloadUrl = asset.jsonObject["browser_download_url"]
                ?.jsonPrimitive
                ?.contentOrNull
                ?: continue
            if (downloadUrl.startsWith("https://github.com/sharipovip/Dorukhona/releases/download/")) {
                return downloadUrl
            }
        }
        error("No stable Windows release asset found")
    } finally {
        connection.disconnect()
    }
}

private enum class DesktopDownloadStatus {
    IDLE,
    RUNNING,
    COMPLETE,
    FAILED,
}

private data class DesktopDownloadState(
    val status: DesktopDownloadStatus = DesktopDownloadStatus.IDLE,
    val progress: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val uri: Uri? = null,
)

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "%.1f KB".format(java.util.Locale.US, kb)
    val mb = kb / 1024.0
    return "%.1f MB".format(java.util.Locale.US, mb)
}

private fun queryDownload(manager: DownloadManager, id: Long): DesktopDownloadState {
    val cursor = manager.query(DownloadManager.Query().setFilterById(id))
    cursor.use {
        if (!it.moveToFirst()) {
            return DesktopDownloadState(status = DesktopDownloadStatus.FAILED)
        }

        val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val downloaded = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
        val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
        val progress = if (total > 0L) {
            ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
        } else {
            0
        }

        return when (status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                val uri = manager.getUriForDownloadedFile(id)
                if (downloaded <= 0L || uri == null) {
                    DesktopDownloadState(
                        status = DesktopDownloadStatus.FAILED,
                        progress = progress,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                    )
                } else {
                    DesktopDownloadState(
                        status = DesktopDownloadStatus.COMPLETE,
                        progress = 100,
                        downloadedBytes = downloaded,
                        totalBytes = total,
                        uri = uri,
                    )
                }
            }
            DownloadManager.STATUS_FAILED -> DesktopDownloadState(
                status = DesktopDownloadStatus.FAILED,
                progress = progress,
                downloadedBytes = downloaded,
                totalBytes = total,
            )
            else -> DesktopDownloadState(
                status = DesktopDownloadStatus.RUNNING,
                progress = progress,
                downloadedBytes = downloaded,
                totalBytes = total,
            )
        }
    }
}

private fun enqueueDesktopDownload(
    context: Context,
    manager: DownloadManager,
    url: String,
): Long {
    require(url.startsWith("https://")) { "Desktop installer URL must use HTTPS" }
    // A failed DownloadManager request can leave a zero-byte placeholder. Remove
    // only our own previous installer before retrying, never other user files.
    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
        ?.resolve(DESKTOP_FILE_NAME)
        ?.takeIf { it.exists() }
        ?.delete()
    val request = DownloadManager.Request(Uri.parse(url))
        .setTitle(DESKTOP_FILE_NAME)
        .setDescription(context.getString(R.string.desktop_download_description))
        .setMimeType(DESKTOP_MIME_TYPE)
        .setVisibleInDownloadsUi(true)
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setAllowedOverMetered(true)
        .setAllowedOverRoaming(false)
        // App-specific external storage needs no storage permission and is still
        // visible to the user through the system download notification.
        .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, DESKTOP_FILE_NAME)
    return manager.enqueue(request)
}

/**
 * Direct Windows installer download with a visible system notification and an
 * in-app percentage. It intentionally does not open a browser or a GitHub
 * HTML page: the public GitHub Release asset is downloaded directly into the
 * app's Downloads folder.
 */
@Composable
fun DesktopDownloadCard(
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val releasesApiUrl = stringResource(R.string.desktop_releases_api_url)
    val manager = remember(context) {
        context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    }
    val scope = rememberCoroutineScope()
    var downloadId by rememberSaveable { mutableStateOf<Long?>(null) }
    var state by remember { mutableStateOf(DesktopDownloadState()) }

    val startDownload: () -> Unit = {
        downloadId = null
        state = DesktopDownloadState(status = DesktopDownloadStatus.RUNNING)
        scope.launch {
            runCatching {
                val resolvedUrl = withContext(Dispatchers.IO) {
                    resolveLatestDesktopAsset(releasesApiUrl)
                }
                enqueueDesktopDownload(context, manager, resolvedUrl)
            }.onSuccess { id ->
                downloadId = id
            }.onFailure {
                state = DesktopDownloadState(status = DesktopDownloadStatus.FAILED)
            }
        }
    }

    LaunchedEffect(downloadId) {
        val id = downloadId ?: return@LaunchedEffect
        while (isActive) {
            state = withContext(Dispatchers.IO) { queryDownload(manager, id) }
            if (state.status == DesktopDownloadStatus.COMPLETE ||
                state.status == DesktopDownloadStatus.FAILED
            ) {
                break
            }
            delay(500L)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Text(
                text = stringResource(R.string.desktop_download_title),
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.desktop_download_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                text = stringResource(R.string.desktop_download_details),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )

            when (state.status) {
                DesktopDownloadStatus.RUNNING -> {
                    LinearProgressIndicator(
                        progress = { state.progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = stringResource(
                            R.string.desktop_download_progress,
                            state.progress,
                            formatBytes(state.downloadedBytes),
                            if (state.totalBytes > 0L) formatBytes(state.totalBytes) else "?",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                }

                DesktopDownloadStatus.COMPLETE -> {
                    Text(
                        text = stringResource(R.string.desktop_download_done),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    OutlinedButton(
                        onClick = {
                            state.uri?.let { uri ->
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(uri, DESKTOP_MIME_TYPE)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                runCatching { context.startActivity(intent) }
                            }
                        },
                        enabled = state.uri != null,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.desktop_download_open))
                    }
                }

                DesktopDownloadStatus.FAILED -> {
                    Text(
                        text = stringResource(R.string.desktop_download_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(
                        onClick = startDownload,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.desktop_download_retry))
                    }
                }

                DesktopDownloadStatus.IDLE -> {
                    Button(
                        onClick = startDownload,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.desktop_download_action))
                    }
                }
            }

            if (state.status == DesktopDownloadStatus.IDLE) {
                Spacer(Modifier.height(1.dp))
            }
        }
    }
}
