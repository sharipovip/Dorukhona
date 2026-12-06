package com.darmon.app.data.local

import android.content.Context
import androidx.room.withTransaction
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.entity.AnalogGroupEntity
import com.darmon.app.data.local.entity.CatalogMetaEntity
import com.darmon.app.data.local.entity.MedicineEntity
import com.darmon.app.data.local.entity.TranslationTermEntity
import com.darmon.app.data.local.model.DeltaOperation
import com.darmon.app.data.local.model.MedicineJson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Загрузка каталога: полный снапшот при первом входе, дальше — только дельты.
 *
 * Гарантии:
 *  * проверка sha256 ПЕРЕД применением (битый файл не испортит каталог);
 *  * всё применяется одной транзакцией: либо новая версия целиком, либо старая;
 *  * DTO с неизвестными полями не падает (ignoreUnknownKeys = true),
 *    поэтому старый APK переживёт добавление новых колонок на сервере.
 */
@Singleton
class CatalogUpdater @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalogDatabase: CatalogDatabase,
    private val catalogDao: CatalogDao,
    private val json: Json,
) {

    suspend fun currentVersion(): String? = catalogDao.meta(CatalogDatabase.META_VERSION)

    /**
     * Первый запуск без сервера: кладём в базу стартовый справочник из APK
     * (607 позиций: 356 строк национального перечня Минздрава РТ 2024,
     * 114 из списка ВОЗ и 137 ходовых препаратов аптек, собранных вручную;
     * тот же пайплайн tools/catalog, версия 2026.52).
     * Вместе с лекарствами сидим группы аналогов
     * и проверенные термины, чтобы «аналоги» работали сразу, до сети.
     *
     * Зачем: человек установил APK — и сразу может пользоваться кассой, поиском
     * и аналогами, не дожидаясь шлюза. Как только появится настоящий каталог,
     * он заменит стартовую версию целиком (версия «seed» ≠ версия снапшота).
     */
    suspend fun seedCatalogIfEmpty(): Boolean {
        // Раньше условие было «каталог пуст». Из-за этого после обновления
        // APK старый справочник (469 позиций) оставался навсегда: новые
        // препараты до телефона не доходили. Теперь обновляем, если в базе
        // лежит ПРЕЖНИЙ сев (версия начинается на «seed») или версии нет.
        // Снапшот с сервера (версия вида 2026.52) не трогаем.
        val current = currentVersion()
        val hasCatalog = catalogDao.count() > 0
        val isOurs = current == null || current.startsWith(SEED_PREFIX)
        if (hasCatalog && (!isOurs || current == SEED_VERSION)) return false

        // ВАЖНО: Gradle при упаковке автоматически распаковывает файлы *.gz —
        // в APK исходный «catalog-seed.jsonl.gz» лежит как «catalog-seed.jsonl».
        // Поэтому пробуем оба имени: так сборка не сломается, даже если
        // сжатие когда-нибудь отключат.
        val bytes = runCatching {
            val name = SEED_ASSET_CANDIDATES.firstOrNull { candidate ->
                runCatching { context.assets.open(candidate).close(); true }.getOrDefault(false)
            } ?: SEED_ASSET
            context.assets.open(name).use { it.readBytes() }
        }.getOrElse {
            Timber.w(it, "Стартовый каталог в APK не найден")
            return false
        }
        return applySnapshot(bytes.inputStream(), SEED_VERSION, null)
            .onFailure { Timber.w(it, "Стартовый каталог не загружен") }
            .onSuccess { seedAuxAssets() }
            .isSuccess
    }

    /** Применить полный снапшот (JSONL.gz), сохраняя пользовательские препараты. */
    suspend fun applySnapshot(
        input: InputStream,
        version: String,
        expectedSha256: String? = null,
    ): Result<Int> = runCatching {
        val bytes = input.readBytes()
        verify(bytes, expectedSha256)

        var applied = 0
        catalogDatabase.withTransaction {
            // Global catalog refreshes must not erase organization-owned
            // medicines created offline. They are marked by external_key=custom-…
            // and have their own sync outbox operation.
            catalogDao.clearPublishedMedicines()
            val buffer = ArrayList<MedicineEntity>(500)
            readLines(bytes) { line ->
                // В снапшоте каждая строка — сам препарат (без обёртки op/data).
                buffer.add(json.decodeFromString<MedicineJson>(line).toEntity())
                if (buffer.size >= 500) {
                    catalogDao.upsertMedicines(buffer.toList())
                    applied += buffer.size
                    buffer.clear()
                }
            }
            if (buffer.isNotEmpty()) {
                catalogDao.upsertMedicines(buffer)
                applied += buffer.size
            }
            writeMeta(version, expectedSha256)
        }
        Timber.i("Каталог: снапшот %s применён, позиций %d", version, applied)
        applied
    }

    /** Применить недельную дельту (JSONL.gz с операциями upsert/delete). */
    suspend fun applyDelta(
        input: InputStream,
        version: String,
        expectedSha256: String? = null,
    ): Result<Int> = runCatching {
        val bytes = input.readBytes()
        verify(bytes, expectedSha256)

        var changed = 0
        var skipped = 0
        catalogDatabase.withTransaction {
            val upserts = ArrayList<MedicineEntity>(200)
            val deletes = ArrayList<String>(50)

            readLines(bytes) { line ->
                val op = json.decodeFromString<DeltaOperation>(line)
                when (op.op) {
                    // delete приходит без полезных данных — только id
                    "delete" -> deletes.add(op.id)
                    // upsert без таджикского названия — битая запись, пропускаем,
                    // чтобы одна ошибка не роняла всю дельту
                    else -> {
                        val data = op.data
                        if (data == null || data.nameTg.isBlank()) skipped++ else upserts.add(data.toEntity())
                    }
                }
                if (upserts.size >= 200) {
                    catalogDao.upsertMedicines(upserts.toList()); changed += upserts.size; upserts.clear()
                }
                if (deletes.size >= 50) {
                    catalogDao.deletePublishedMedicines(deletes.toList()); changed += deletes.size; deletes.clear()
                }
            }
            if (upserts.isNotEmpty()) { catalogDao.upsertMedicines(upserts); changed += upserts.size }
            if (deletes.isNotEmpty()) { catalogDao.deletePublishedMedicines(deletes); changed += deletes.size }

            writeMeta(version, expectedSha256)
        }
        if (skipped > 0) {
            Timber.w("Каталог: дельта %s — пропущено битых записей: %d", version, skipped)
        }
        Timber.i("Каталог: дельта к %s применена, изменений %d", version, changed)
        changed
    }

    /** Нужен ли полный снапшот вместо дельты. */
    fun requiresFullSnapshot(currentVersion: String?, manifestDeltaFrom: String?): Boolean =
        currentVersion == null || manifestDeltaFrom == null || currentVersion != manifestDeltaFrom

    // ------------------------------------------------------------------ utils
    private suspend fun writeMeta(version: String, sha256: String?) {
        catalogDao.putMeta(CatalogMetaEntity(CatalogDatabase.META_VERSION, version))
        catalogDao.putMeta(
            CatalogMetaEntity(CatalogDatabase.META_BUILT_AT, System.currentTimeMillis().toString())
        )
        if (sha256 != null) {
            catalogDao.putMeta(CatalogMetaEntity(CatalogDatabase.META_CHECKSUM, sha256))
        }
    }

    private fun verify(bytes: ByteArray, expected: String?) {
        if (expected.isNullOrBlank()) return
        val actual = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        check(actual.equals(expected, ignoreCase = true)) {
            "Контрольная сумма каталога не совпала: ожидалось $expected, получено $actual"
        }
    }

    // APK packaging может распаковать *.gz — поэтому смотрим на магические байты,
    // а не на имя файла: 1F 8B = gzip, иначе обычный текст.
    private inline fun readLines(bytes: ByteArray, onLine: (String) -> Unit) {
        val isGzip = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        val stream = if (isGzip) {
            GZIPInputStream(bytes.inputStream()).bufferedReader(Charsets.UTF_8)
        } else {
            bytes.inputStream().bufferedReader(Charsets.UTF_8)
        }
        stream.useLines { seq ->
            seq.forEach { line -> if (line.isNotBlank()) onLine(line) }
        }
    }

    /**
     * Аналоги и проверенные термины грузим тем же сидом.
     * Лучшее усилие: нет файла — просто пропускаем, лекарства уже в базе.
     */
    private suspend fun seedAuxAssets() {
        val groups = readJsonlGz(SEED_GROUPS) { line ->
            val g = json.decodeFromString<AnalogGroupJson>(line)
            if (g.id.isBlank() || g.nameTg.isBlank()) {
                null
            } else {
                AnalogGroupEntity(
                    id = g.id,
                    nameTg = g.nameTg,
                    nameRu = g.nameRu,
                    nameEn = g.nameEn,
                    atcCode = g.atcCode,
                )
            }
        }
        if (groups.isNotEmpty()) {
            catalogDao.upsertGroups(groups)
            Timber.i("Каталог: сиды групп аналогов: %d", groups.size)
        }
        val terms = readJsonlGz(SEED_TERMS) { line ->
            val t = json.decodeFromString<TranslationTermJson>(line)
            if (t.id.isBlank() || t.termTg.isBlank() || t.domain.isBlank()) {
                null
            } else {
                TranslationTermEntity(id = t.id, domain = t.domain, termRu = t.termRu, termTg = t.termTg)
            }
        }
        if (terms.isNotEmpty()) {
            catalogDao.upsertTerms(terms)
            Timber.i("Каталог: сиды терминов: %d", terms.size)
        }
    }

    // Ищем и .gz, и распакованный вариант — APK packaging может распаковать *.gz.
    private inline fun <T> readJsonlGz(assetGz: String, map: (String) -> T?): List<T> {
        for (name in listOf(assetGz, assetGz.removeSuffix(".gz"))) {
            val bytes = runCatching { context.assets.open(name).use { it.readBytes() } }.getOrNull()
                ?: continue
            val out = ArrayList<T>()
            return runCatching {
                readLines(bytes) { line -> map(line)?.let(out::add) }
                out
            }.getOrElse {
                Timber.w(it, "Стартовый файл %s не разобран", name)
                emptyList()
            }
        }
        Timber.w("Стартовый файл не найден: %s", assetGz)
        return emptyList()
    }

    private companion object {
        const val SEED_ASSET = "catalog-seed.jsonl.gz"
        const val SEED_GROUPS = "catalog-seed-groups.jsonl.gz"
        const val SEED_TERMS = "catalog-seed-terms.jsonl.gz"

        /** Порядок поиска: сначала как есть, потом распакованный Gradle-ом. */
        val SEED_ASSET_CANDIDATES = listOf("catalog-seed.jsonl.gz", "catalog-seed.jsonl")
        /** Версия сева в APK. Меняется при каждом обновлении справочника. */
        const val SEED_VERSION = "seed-2026.53"
        /** Все «сеяные» версии начинаются так — по этому признаку их и меняем. */
        const val SEED_PREFIX = "seed"
    }
}

@Serializable
private data class AnalogGroupJson(
    val id: String = "",
    @SerialName("name_tg") val nameTg: String = "",
    @SerialName("name_ru") val nameRu: String? = null,
    @SerialName("name_en") val nameEn: String? = null,
    @SerialName("atc_code") val atcCode: String? = null,
)

@Serializable
private data class TranslationTermJson(
    val id: String = "",
    val domain: String = "",
    @SerialName("term_ru") val termRu: String? = null,
    @SerialName("term_tg") val termTg: String = "",
)

private fun MedicineJson.toEntity() = MedicineEntity(
    id = id,
    externalKey = externalKey,
    nameTg = nameTg,
    nameRu = nameRu,
    nameEn = nameEn,
    searchName = searchName,
    activeIngredientTg = activeIngredientTg,
    activeIngredientRu = activeIngredientRu,
    dosage = dosage,
    dosageFormTg = dosageFormTg,
    dosageFormRu = dosageFormRu,
    descriptionTg = descriptionTg,
    descriptionRu = descriptionRu,
    manufacturer = manufacturer,
    country = country,
    barcode = barcode,
    registryNumber = registryNumber,
    analogGroupId = analogGroupId,
    unit = unit,
    isPrescription = isPrescription,
    isVerified = isVerified,
    imageUrl = imageUrl,
    categoryKey = categoryKey,
    isOtc = isOtc,
    doseMg = doseMg,
)
