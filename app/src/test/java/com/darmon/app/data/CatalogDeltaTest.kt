package com.darmon.app.data

import com.darmon.app.data.local.model.CatalogManifest
import com.darmon.app.data.local.model.DeltaOperation
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CatalogDeltaTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val upsertLine = """
        {"op":"upsert","reason":"changed","id":"9e306a76-42a9-adfa-f593-1aa0e6c24a7a",
         "data":{"id":"9e306a76-42a9-adfa-f593-1aa0e6c24a7a","external_key":"abc123",
                 "name_tg":"Парасетамол 500 мг №20","name_ru":"Парацетамол 500 мг №20",
                 "search_name":"парасетамол 500 мг 20 парацетамол","active_ingredient_tg":"Парасетамол",
                 "active_ingredient_ru":"Парацетамол","dosage":"500 мг","dosage_form_tg":"ҳабҳо",
                 "dosage_form_ru":"таблетки","analog_group_id":"9c5393e7-1067-43b5-b024-02e47da34fdd",
                 "unit":"дона","is_prescription":false,"is_verified":true}}
    """.trimIndent()

    @Test
    fun `upsert из дельты разбирается и содержит оба языка`() {
        val op = json.decodeFromString<DeltaOperation>(upsertLine)
        assertEquals("upsert", op.op)
        assertEquals("Парасетамол 500 мг №20", op.data?.nameTg)
        assertEquals("Парацетамол 500 мг №20", op.data?.nameRu)
        assertEquals("ҳабҳо", op.data?.dosageFormTg)
        assertEquals("9c5393e7-1067-43b5-b024-02e47da34fdd", op.data?.analogGroupId)
    }

    @Test
    fun `delete приходит без данных`() {
        val op = json.decodeFromString<DeltaOperation>(
            """{"op":"delete","reason":"removed","id":"9e306a76-42a9-adfa-f593-1aa0e6c24a7a","data":{"id":"9e306a76-42a9-adfa-f593-1aa0e6c24a7a"}}"""
        )
        assertEquals("delete", op.op)
        assertEquals("9e306a76-42a9-adfa-f593-1aa0e6c24a7a", op.id)
    }

    @Test
    fun `upsert без таджикского названия не роняет разбор`() {
        // Битая запись: сервер забыл name_tg. Разбор не должен падать —
        // applyDelta такую строку пропустит и посчитает в журнале.
        val op = json.decodeFromString<DeltaOperation>(
            """{"op":"upsert","id":"x","data":{"id":"x","name_ru":"Только русское"}}"""
        )
        assertEquals("", op.data?.nameTg?.trim())
        assertEquals("Только русское", op.data?.nameRu)
    }

    @Test
    fun `неизвестные поля сервера не ломают старый APK`() {
        val futureLine = """{"op":"upsert","id":"x","new_field":"значение","data":{"id":"x","name_tg":"Тест","extra":42}}"""
        val op = json.decodeFromString<DeltaOperation>(futureLine)
        assertEquals("Тест", op.data?.nameTg)
    }

    @Test
    fun `манифест каталога разбирается`() {
        val manifest = json.decodeFromString<CatalogManifest>(
            """
            {"version":"2026.46","medicines_count":17,
             "snapshot":{"key":"catalog-2026.46.jsonl.gz","bytes":2797,"sha256":"abc","url":"/v1/catalog/file/x"},
             "delta":{"from_version":"2026.45","key":"delta.jsonl.gz","ops":3,"url":"/v1/catalog/file/y"}}
            """.trimIndent()
        )
        assertEquals("2026.46", manifest.version)
        assertEquals(17, manifest.medicinesCount)
        assertEquals("2026.45", manifest.delta?.fromVersion)
        assertEquals(3, manifest.delta?.ops)
        assertNull(manifest.sqlite)
    }
}
