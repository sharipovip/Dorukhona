package com.darmon.app.ui.pos

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.darmon.app.R
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import java.util.concurrent.Executors

/**
 * Сканер штрихкодов: камера + ZXing.
 *
 * Почему ZXing, а не ML Kit:
 *   · работает полностью офлайн — никаких загрузок моделей;
 *   · весит около 500 КБ вместо ~30 МБ (ML Kit с встроенной моделью);
 *   · собирается без нативных зависимостей, поэтому и сборка, и установка
 *     проходят быстрее.
 *
 * Для аптеки этого достаточно: EAN-13, EAN-8, Code-128, QR — весь набор,
 * который встречается на упаковках лекарств.
 */
@Composable
fun BarcodeScannerDialog(
    onResult: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.large) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    text = stringResource(R.string.pos_scan),
                    style = MaterialTheme.typography.titleMedium,
                )
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .border(2.dp, MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    if (hasPermission) {
                        CameraPreview(onBarcode = onResult)
                    } else {
                        Text(
                            text = stringResource(R.string.pos_camera_permission),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                Text(
                    text = stringResource(R.string.pos_scanner_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.End),
                ) { Text(stringResource(R.string.action_cancel)) }
            }
        }
    }
}

@Composable
private fun CameraPreview(onBarcode: (String) -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val executor = remember { Executors.newSingleThreadExecutor() }
    var handled by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    AndroidView(
        modifier = Modifier.fillMaxWidth().height(320.dp),
        factory = { ctx ->
            val previewView = PreviewView(ctx).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            }

            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                runCatching {
                    val provider = providerFuture.get()

                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(previewView.surfaceProvider)
                    }

                    val analysis = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        // YUV_420_888 — формат, который ZXing понимает напрямую,
                        // без преобразования в Bitmap (это экономит память).
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                        .build()
                        .also { analyzer ->
                            analyzer.setAnalyzer(executor) { imageProxy ->
                                if (handled) {
                                    imageProxy.close()
                                    return@setAnalyzer
                                }
                                val code = decode(imageProxy)
                                imageProxy.close()
                                if (code != null) {
                                    handled = true
                                    previewView.post { onBarcode(code) }
                                }
                            }
                        }

                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        analysis,
                    )
                }
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        },
    )
}

/**
 * Кадр камеры → строка штрихкода.
 *
 * Возвращает null, если в кадре ничего не распознано — это обычное дело,
 * камера присылает 30 кадров в секунду, и код появляется не в каждом.
 */
private fun decode(imageProxy: ImageProxy): String? {
    return runCatching {
        val data = imageProxy.yuvToByteArray()
        val width = imageProxy.width
        val height = imageProxy.height

        val source = PlanarYUVLuminanceSource(
            data, width, height, 0, 0, width, height, false,
        )
        val bitmap = BinaryBitmap(HybridBinarizer(source))

        val reader = MultiFormatReader().apply {
            setHints(
                mapOf(
                    DecodeHintType.POSSIBLE_FORMATS to listOf(
                        BarcodeFormat.EAN_13,
                        BarcodeFormat.EAN_8,
                        BarcodeFormat.UPC_A,
                        BarcodeFormat.UPC_E,
                        BarcodeFormat.CODE_128,
                        BarcodeFormat.CODE_39,
                        BarcodeFormat.QR_CODE,
                        BarcodeFormat.DATA_MATRIX,
                        BarcodeFormat.ITF,
                    ),
                    DecodeHintType.TRY_HARDER to true,
                )
            )
        }
        reader.decode(bitmap).text
    }.getOrNull()
}

/**
 * Достаёт из кадра плоскость яркости (Y) ровно width×height байт.
 *
 * Тонкость, из-за которой сканеры «не видят» код:
 * камера может выравнивать строки буфера (rowStride больше ширины).
 * Если скопировать буфер целиком, картинка окажется перекошенной
 * и ZXing не распознает ничего, хотя в кадре штрихкод крупным планом.
 *
 * Поэтому копируем построчно, отбрасывая выравнивание.
 */
private fun ImageProxy.yuvToByteArray(): ByteArray {
    val plane = planes[0]
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val pixelStride = plane.pixelStride
    val w = width
    val h = height

    // Обычный случай: строки без выравнивания — копируем одним куском
    if (rowStride == w * pixelStride && pixelStride == 1) {
        val out = ByteArray(w * h)
        buffer.rewind()
        buffer.get(out, 0, minOf(out.size, buffer.remaining()))
        return out
    }

    // С выравниванием: берём по строке нужной длины
    val out = ByteArray(w * h)
    buffer.rewind()
    val row = ByteArray(rowStride)
    var written = 0
    for (y in 0 until h) {
        val available = minOf(rowStride, buffer.remaining())
        if (available <= 0) break
        buffer.get(row, 0, available)
        val copyLen = minOf(w, available)
        System.arraycopy(row, 0, out, written, copyLen)
        written += copyLen
    }
    return out
}
