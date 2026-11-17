package com.darmon.app.data.repository

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.darmon.app.data.local.dao.MedicinePhotoDao
import com.darmon.app.data.local.entity.MedicinePhotoEntity
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.sync.SyncSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Фото упаковки препарата — только для филиалов с правами на управление складом.
 *
 * Файл хранится в двух видах:
 *  1) локальная копия в `filesDir/medicine_photos/{medicineId}.jpg` (работает офлайн);
 *  2) объект в Supabase Storage `media/{org_id}/medicine-images/{medicine_id}.jpg`
 *     (публичная ссылка, видна всем филиалам организации; первый сегмент — org_id,
 *      как требует политика storage_org_id в миграции 0005).
 *
 * Если загрузка в сеть не удалась — строка в БД остаётся с `remoteUrl == null`,
 * а [syncPendingPhotos] догружает её при следующей синхронизации.
 */
@Singleton
class MedicinePhotoRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val medicinePhotoDao: MedicinePhotoDao,
    private val supabase: SupabaseCloudApi,
    private val syncSettings: SyncSettings,
) {

    fun observe(medicineId: String): Flow<MedicinePhotoEntity?> =
        medicinePhotoDao.observe(medicineId)

    /** Локальный файл, если он есть (полное качество не нужно — уже сжат). */
    fun localFile(medicineId: String): File? =
        File(context.filesDir, "medicine_photos/$medicineId.jpg").takeIf { it.exists() && it.length() > 0 }

    /**
     * Сохраняет фото из content:// ссылки: декодирует, ужимает до 1280 px по большей стороне,
     * пишет на диск и пытается выложить в Storage. Локальная копия остаётся в любом случае.
     */
    suspend fun saveFromUri(medicineId: String, source: Uri): Result<Unit> = runCatching {
        val bytes = context.contentResolver.openInputStream(source)?.use { it.readBytes() }
            ?: error("Не удалось открыть выбранный файл")
        saveBytes(medicineId, bytes)
    }.onFailure { Timber.w(it, "Не удалось сохранить фото препарата") }

    /** Как [saveFromUri], но из уже готового файла (снимок камерой); исходный файл удаляется. */
    suspend fun saveFromFile(medicineId: String, source: File): Result<Unit> = runCatching {
        val bytes = source.readBytes()
        saveBytes(medicineId, bytes)
        source.delete()
        Unit
    }.onFailure { Timber.w(it, "Не удалось сохранить фото препарата") }

    private suspend fun saveBytes(medicineId: String, bytes: ByteArray) {
        val bitmap = decodeScaled(bytes, maxDim = 1280)
            ?: error("Файл не похож на изображение")

        val dir = File(context.filesDir, "medicine_photos").apply { mkdirs() }
        val file = File(dir, "$medicineId.jpg")
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 82, out)
        }
        bitmap.recycle()

        val now = System.currentTimeMillis()
        medicinePhotoDao.upsert(
            MedicinePhotoEntity(medicineId = medicineId, localPath = file.absolutePath, remoteUrl = null, updatedAt = now),
        )
        upload(medicineId, file)
    }

    /**
     * Гарантирует наличие локального файла для показа: если его нет, но есть ссылка
     * в Storage — скачивает (нужно на новом филиале после первой синхронизации).
     */
    suspend fun ensureLocalFile(medicineId: String): File? {
        localFile(medicineId)?.let { return it }
        val remote = medicinePhotoDao.get(medicineId)?.remoteUrl ?: return null
        return runCatching {
            val dir = File(context.filesDir, "medicine_photos").apply { mkdirs() }
            val file = File(dir, "$medicineId.jpg")
            val conn = (URL(remote).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                instanceFollowRedirects = true
            }
            conn.inputStream.use { input -> FileOutputStream(file).use { input.copyTo(it) } }
            conn.disconnect()
            medicinePhotoDao.get(medicineId)?.let {
                medicinePhotoDao.upsert(it.copy(localPath = file.absolutePath, updatedAt = System.currentTimeMillis()))
            }
            file
        }.getOrElse {
            Timber.w(it, "Фото препарата не скачалось")
            null
        }
    }

    suspend fun delete(medicineId: String) {
        medicinePhotoDao.delete(medicineId)
        localFile(medicineId)?.delete()
        // Объект в Storage не удаляем: ссылку могли закэшировать другие филиалы,
        // а старые объекты дёшевы. Перезапись идёт через тот же путь (x-upsert).
    }

    /** Догружает в Storage фото, сохранённые офлайн (remoteUrl == null). */
    suspend fun syncPendingPhotos() {
        val pending = medicinePhotoDao.pendingSync()
        for (photo in pending) {
            val path = photo.localPath ?: continue
            val file = File(path)
            if (!file.exists()) continue
            runCatching { upload(photo.medicineId, file) }
                .onFailure { Timber.w(it, "Фото ${photo.medicineId} пока не выгрузилось") }
        }
    }

    private suspend fun upload(medicineId: String, file: File) {
        val token = syncSettings.accessTokenValue()
        val orgId = syncSettings.orgIdValue()
        if (token.isNullOrBlank() || orgId.isNullOrBlank() || !supabase.isConfigured) {
            // Офлайн или автономный режим — фото останется локальным до следующей синхронизации.
            return
        }
        // Политика storage.objects: первый сегмент пути = org_id (public.storage_org_id).
        val path = "$orgId/medicine-images/$medicineId.jpg"
        val url = supabase.uploadToStorage(
            accessToken = token,
            bucket = "media",
            path = path,
            bytes = file.readBytes(),
            mimeType = "image/jpeg",
        )
        val current = medicinePhotoDao.get(medicineId)
        medicinePhotoDao.upsert(
            MedicinePhotoEntity(
                medicineId = medicineId,
                localPath = file.absolutePath,
                remoteUrl = url,
                // не отматываем время назад, если кто-то успел обновить фото локально
                updatedAt = maxOf(current?.updatedAt ?: 0L, System.currentTimeMillis()),
            ),
        )
    }

    private fun decodeScaled(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDim) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val largest = maxOf(decoded.width, decoded.height)
        if (largest <= maxDim) return decoded
        val scale = maxDim.toFloat() / largest.toFloat()
        val scaled = Bitmap.createScaledBitmap(
            decoded,
            (decoded.width * scale).toInt().coerceAtLeast(1),
            (decoded.height * scale).toInt().coerceAtLeast(1),
            true,
        )
        if (scaled != decoded) decoded.recycle()
        return scaled
    }
}
