package com.darmon.app.core.payments

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Бонкҳое, ки пардохти QR-ро дастгирӣ мекунанд.
 *
 * Дар Тоҷикистон як QR-коди ягона ҷорӣ шудааст (қарори Ҳукумати ҶТ аз
 * 30.11.2018, №565 ва қарори баъдӣ дар бораи QR-коди ягона): ҳар нуқтаи
 * савдо QR-и худро нишон медиҳад, мизоҷ онро бо барномаи бонкии худ
 * (DC Next, Амонат Мобайл ва дигарон) месконад ва маблағро худаш ворид
 * мекунад. Барои ҳамин барнома матни QR-ро аз бонк мегирад ва танҳо онро
 * нишон медиҳад — маблағро аз номи мизоҷ намефиристад.
 */
enum class QrBank(val id: String) {
    DUSHANBE_CITY("dc_next"),
    AMONATBONK("amonat_mobile"),
    OTHER("other");

    companion object {
        fun from(id: String?): QrBank =
            values().firstOrNull { it.id == id } ?: DUSHANBE_CITY
    }
}

/**
 * Танзимоти пардохти QR.
 *
 * @param payload     матн ё URL-и QR-код, ки бонк додааст (масалан рамзи
 *                    мерчант ё пайванди «QR-коди ягона»). Ин матн бе тағйир
 *                    дар QR навишта мешавад.
 * @param merchantName номи дорухона — барои нишон додан дар экран ва чек.
 * @param askClientPhone аз мизоҷ рақами телефон пурсида шавад ё не.
 */
data class QrPaymentConfig(
    val bank: QrBank = QrBank.DUSHANBE_CITY,
    val merchantName: String = "",
    val payload: String = "",
    val askClientPhone: Boolean = true,
) {
    /** Танзим карда шудааст — метавон QR нишон дод. */
    val isReady: Boolean get() = payload.isNotBlank()

    /**
     * Матне, ки дар QR навишта мешавад.
     *
     * Матни бонкро тағйир намедиҳем: барномаҳои бонкӣ танҳо QR-и худро
     * мешиносанд. Рақами мизоҷ ба QR илова намешавад — он дар чек ва дар
     * сабти фурӯш нигоҳ дошта мешавад.
     */
    fun qrText(): String = payload.trim()

    /** Сатри чек барои фурӯши QR: «QR · Душанбе Сити · 992XXXXXXXXX». */
    fun reference(clientPhone: String?): String {
        val parts = mutableListOf("QR", QrPaymentSettings.bankTitle(bank))
        val phone = clientPhone?.trim().orEmpty()
        if (phone.isNotEmpty()) parts += phone
        return parts.joinToString(" · ")
    }
}

/**
 * Хотираи танзимоти QR дар дастгоҳ.
 *
 * Чаро дар дастгоҳ, на дар сервер: QR-и мерчант — маълумоти тиҷоратии
 * дорухона, ба сервер фиристодани он лозим нест. Телефони мизоҷ низ
 * танҳо дар дастгоҳ мемонад (ба сервер синхронӣ намешавад) — ин ҳам
 * барои махфияти мизоҷ беҳтар аст.
 */
@Singleton
class QrPaymentSettings @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(): QrPaymentConfig = QrPaymentConfig(
        bank = QrBank.from(prefs.getString(KEY_BANK, null)),
        merchantName = prefs.getString(KEY_MERCHANT, null).orEmpty(),
        payload = prefs.getString(KEY_PAYLOAD, null).orEmpty(),
        askClientPhone = prefs.getBoolean(KEY_ASK_PHONE, true),
    )

    fun save(config: QrPaymentConfig) {
        prefs.edit()
            .putString(KEY_BANK, config.bank.id)
            .putString(KEY_MERCHANT, config.merchantName.trim())
            .putString(KEY_PAYLOAD, config.payload.trim())
            .putBoolean(KEY_ASK_PHONE, config.askClientPhone)
            .apply()
    }

    companion object {
        private const val PREFS = "dorukhona_qr_payment"
        private const val KEY_BANK = "bank"
        private const val KEY_MERCHANT = "merchant_name"
        private const val KEY_PAYLOAD = "payload"
        private const val KEY_ASK_PHONE = "ask_client_phone"

        /** Номи бонк барои нишон додан — забони интерфейс тавассути замима. */
        fun bankTitle(bank: QrBank): String = when (bank) {
            QrBank.DUSHANBE_CITY -> "Душанбе Сити"
            QrBank.AMONATBONK -> "Амонатбонк"
            QrBank.OTHER -> "Бонк"
        }

        /**
         * Санҷиши оддии рақами телефон: рақамҳо, фосила, «+», «-».
         * Таркиби дақиқ талаб намешавад — мақсад навиштани рақами хато нест.
         */
        fun isPhoneLooksValid(phone: String): Boolean {
            val digits = phone.count { it.isDigit() }
            val allowed = phone.all { it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' }
            return allowed && digits in 7..15
        }
    }
}
