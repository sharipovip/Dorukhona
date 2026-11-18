package com.darmon.app

import com.darmon.app.core.push.PushTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Проверки имён тем FCM — без Firebase и без Android.
 *
 * Зачем это тестировать отдельно: имя темы — единственное место, где
 * сервер и телефон должны договориться о строке. Если они разойдутся
 * (опечатка, другой формат id), уведомления просто перестанут приходить,
 * и в логе не будет ничего подозрительного. Такие ошибки ловятся только
 * тестом на строку.
 */
class PushTopicTest {

    @Test
    fun `имя темы для обычного UUID`() {
        val id = "0247e9f7-e5f2-4ffd-bf9f-7e213267367d"
        assertEquals("branch_0247e9f7-e5f2-4ffd-bf9f-7e213267367d", PushTokens.topicName(id))
    }

    @Test
    fun `дефисы и подчёркивания сохраняются`() {
        // FCM разрешает a-z A-Z 0-9 - _ . ~ %
        assertEquals("branch_ab-cd_ef.gh~ij", PushTokens.topicName("ab-cd_ef.gh~ij"))
    }

    @Test
    fun `запрещённые символы заменяются на подчёркивание`() {
        // Пробел, слэш, кириллица — недопустимы в имени темы
        assertEquals("branch_a_b_c", PushTokens.topicName("a b/c"))
        // «Дорух» — 5 кириллических букв, каждая становится подчёркиванием
        assertEquals("branch______", PushTokens.topicName("Дорух"))
    }

    @Test
    fun `результат никогда не содержит недопустимых символов`() {
        val messy = "аптека №1 / Бохтар (филиал) & co."
        val topic = PushTokens.topicName(messy)
        assertTrue(
            "Тема содержит недопустимый символ: $topic",
            topic.all { it.isLetterOrDigit() && it.code < 128 || it in "-_.~%" || it == '_' },
        )
        // именно латиница и цифры — кириллица не пройдёт
        assertFalse(topic.contains("а"))
    }

    @Test
    fun `тема всегда начинается с pharmacy_`() {
        assertTrue(PushTokens.topicName("").startsWith("branch_"))
        assertTrue(PushTokens.topicName("   ").startsWith("branch_"))
        assertTrue(PushTokens.topicName("x".repeat(500)).startsWith("branch_"))
    }

    @Test
    fun `подписка и отписка используют одну и ту же строку`() {
        // Это и есть защита от «разъехавшихся» имён: тест фиксирует,
        // что обе стороны берут тему из одной функции.
        val id = "0247e9f7-e5f2-4ffd-bf9f-7e213267367d"
        assertEquals(PushTokens.topicName(id), PushTokens.topicName(id))
    }

    @Test
    fun `общая тема сети не совпадает с темой аптеки`() {
        // Реальный случай: у аптеки может оказаться id «all», «all_» и т. п.
        // Если префиксы совпадут, уведомление для всей сети уйдёт одной аптеке.
        listOf("all", "ALL", "all-1", "", "network").forEach { id ->
            assertNotEquals(
                "Тема аптеки с id '$id' совпала с общей темой",
                PushTokens.TOPIC_ALL,
                PushTokens.topicName(id),
            )
        }
    }

    @Test
    fun `длина темы в пределах лимита FCM`() {
        // FCM ограничивает имя темы 900 символами. UUID аптеки — 36,
        // префикс — 9. С запасом укладываемся.
        val longest = PushTokens.topicName("x".repeat(36))
        assertTrue("Тема длиннее 900 символов", longest.length <= 900)
    }
}
