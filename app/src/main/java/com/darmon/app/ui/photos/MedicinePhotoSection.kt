package com.darmon.app.ui.photos

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.darmon.app.R
import com.darmon.app.ui.theme.BrandGreenDark
import java.io.File

/**
 * Блок «Фото упаковки» в карточке препарата.
 *
 * Показывает локальное фото (офлайн) либо публичную ссылку из Storage.
 * Снять/выбрать фото может только тот, у кого есть права управления складом
 * (директор, заведующий). Кассир и фармацевт видят фото, но не меняют его.
 */
@Composable
fun MedicinePhotoSection(
    medicineId: String,
    canManage: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val viewModel: MedicinePhotoViewModel = hiltViewModel()
    val photo by remember(medicineId) { viewModel.observe(medicineId) }
        .collectAsStateWithLifecycle(initialValue = null)
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()

    var showChooser by remember { mutableStateOf(false) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    // если фото есть в сети, но нет локально — докачиваем в фоне для офлайн-показа
    LaunchedEffect(photo?.remoteUrl, photo?.localPath) {
        if (photo?.remoteUrl != null && photo?.localPath == null) {
            viewModel.cacheRemoteIfNeeded(medicineId)
        }
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val file = pendingCameraFile
        pendingCameraFile = null
        if (success && file != null) {
            // TakePicture уже записал снимок в файл — прогоняем его через сжатие/загрузку
            viewModel.uploadFile(medicineId, file)
        } else {
            file?.delete()
        }
    }
    val pickFromGalleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri != null) viewModel.upload(medicineId, uri)
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.photo_title),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val local = photo?.localPath?.let { File(it) }?.takeIf { it.exists() }
        val model: Any? = local ?: photo?.remoteUrl

        if (model != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                AsyncImage(
                    model = model,
                    contentDescription = stringResource(R.string.photo_title),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(12.dp)),
                )
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(36.dp), color = BrandGreenDark)
                }
            }
        }

        if (canManage) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = { showChooser = true },
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Icon(
                        imageVector = if (model == null) Icons.Filled.AddAPhoto else Icons.Filled.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (model == null) R.string.photo_add else R.string.photo_change),
                        maxLines = 1,
                    )
                }
                if (model != null) {
                    IconButton(onClick = { viewModel.delete(medicineId) }, enabled = !busy) {
                        Icon(Icons.Filled.Delete, contentDescription = stringResource(R.string.photo_delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }

        val shownMessage = message
        if (shownMessage != null) {
            val text = when (shownMessage) {
                "offline" -> stringResource(R.string.photo_offline_saved)
                else -> stringResource(R.string.photo_failed)
            }
            LaunchedEffect(shownMessage) {
                delay(4_000)
                viewModel.clearMessage()
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = if (shownMessage == "offline") BrandGreenDark else MaterialTheme.colorScheme.error,
            )
        }
    }

    if (showChooser) {
        AlertDialog(
            onDismissRequest = { showChooser = false },
            title = { Text(stringResource(R.string.photo_title)) },
            text = { Text(stringResource(R.string.photo_add)) },
            confirmButton = {
                TextButton(onClick = {
                    showChooser = false
                    // снимок камерой: временный файл в cache/photos (FileProvider даёт камере доступ)
                    val dir = File(context.cacheDir, "photos").apply { mkdirs() }
                    val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
                    pendingCameraFile = file
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file,
                    )
                    takePictureLauncher.launch(uri)
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.photo_take))
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showChooser = false
                    pickFromGalleryLauncher.launch("image/*")
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.photo_choose))
                    }
                }
            },
        )
    }
}
