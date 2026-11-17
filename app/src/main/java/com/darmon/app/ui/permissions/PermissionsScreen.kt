package com.darmon.app.ui.permissions

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenLight

/** Что требуется и для чего — показывается прямо в интерфейсе при первом запуске. */
private data class NeededPermission(
    val permission: String,
    val title: String,
    val reason: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
)

private fun neededPermissions(): List<NeededPermission> {
    val list = mutableListOf(
        NeededPermission(
            permission = Manifest.permission.CAMERA,
            title = "Камера",
            reason = "Сканер штрихкодов на кассе и в справочнике — мгновенное добавление товара",
            icon = Icons.Filled.CameraAlt,
        ),
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        list += NeededPermission(
            permission = Manifest.permission.POST_NOTIFICATIONS,
            title = "Уведомления",
            reason = "Сигналы о дефиците, нулевом остатке и истекающем сроке годности — даже в свёрнутой аптеке",
            icon = Icons.Filled.Notifications,
        )
        list += NeededPermission(
            permission = Manifest.permission.READ_MEDIA_IMAGES,
            title = "Фото и память устройства",
            reason = "Фотографии упаковок препаратов и накладные (кнопка «добавить фото»), чтение галереи",
            icon = Icons.Filled.PhotoLibrary,
        )
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        list += NeededPermission(
            permission = Manifest.permission.READ_EXTERNAL_STORAGE,
            title = "Память устройства",
            reason = "Фотографии упаковок препаратов и накладные (кнопка «добавить фото»), чтение галереи",
            icon = Icons.Filled.PhotoLibrary,
        )
    }
    return list
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == android.content.pm.PackageManager.PERMISSION_GRANTED

/**
 * Показывается при старте, если хотя бы одно нужное разрешение не выдано.
 *
 * Не блокирует работу: кнопка «Продолжить» доступна всегда. Пользователь просил —
 * «при старте пусть спросит»: пока разрешение не выдано, экран будет показываться
 * при каждом запуске. Как только всё выдано — экран больше не показывается.
 */
@Composable
fun PermissionsGate(onDone: () -> Unit) {
    val context = LocalContext.current
    val needed = remember { neededPermissions() }
    var granted by remember {
        mutableStateOf(needed.associate { it.permission to isGranted(context, it.permission) })
    }

    // Когда всё выдано (например, пользователь разрешил прямо сейчас) — сразу внутрь.
    LaunchedEffect(granted) {
        if (granted.values.all { it }) onDone()
    }

    var pendingPermission by remember { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { ok ->
        val perm = pendingPermission
        pendingPermission = null
        if (perm != null) {
            granted = granted + (perm to (ok || isGranted(context, perm)))
        }
    }

    if (granted.values.all { it }) return

    PermissionsScreen(
        needed = needed,
        granted = granted,
        onRequest = { permission ->
            pendingPermission = permission
            launcher.launch(permission)
        },
        onContinue = onDone,
    )
}

@Composable
private fun PermissionsScreen(
    needed: List<NeededPermission>,
    granted: Map<String, Boolean>,
    onRequest: (String) -> Unit,
    onContinue: () -> Unit,
) {
    val context = LocalContext.current
    val allGranted = granted.values.all { it }
    val grantedCount = granted.values.count { it }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(88.dp)
                    .clip(CircleShape)
                    .background(BrandGreenLight),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.CameraAlt,
                    contentDescription = null,
                    tint = BrandGreenDark,
                    modifier = Modifier.size(44.dp),
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Дорухоне нужны разрешения",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.ExtraBold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Это нужно для сканера штрихкодов, сигналов о дефиците и фото упаковок. " +
                    "Без них приложение работает, но эти функции будут недоступны.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(20.dp))

            needed.forEach { item ->
                val isOn = granted[item.permission] == true
                PermissionRow(
                    item = item,
                    granted = isOn,
                    onGrant = { onRequest(item.permission) },
                )
                Spacer(Modifier.height(10.dp))
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = "Выдано $grantedCount из ${needed.size}. Разрешения можно передумать в любой момент: настройки телефона → Приложения → Дорухона.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(18.dp))

            Button(
                onClick = onContinue,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(
                    text = if (allGranted) "Продолжить" else "Продолжить пока без них",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                )
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = { openAppSettings(context) }) {
                Text("Открыть настройки приложения")
            }
        }
    }
}

@Composable
private fun PermissionRow(
    item: NeededPermission,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surface,
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(if (granted) BrandGreenLight else MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = item.icon,
                    contentDescription = null,
                    tint = if (granted) BrandGreenDark else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(2.dp))
                Text(
                    item.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (granted) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = "Выдано",
                    tint = BrandGreen,
                    modifier = Modifier.size(28.dp),
                )
            } else {
                OutlinedButton(
                    onClick = onGrant,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Text("Разрешить", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
