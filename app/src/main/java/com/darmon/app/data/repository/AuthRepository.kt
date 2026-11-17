package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.dao.SyncQueueDao
import com.darmon.app.data.local.entity.InventoryBatchEntity
import com.darmon.app.data.local.entity.InventoryEntity
import com.darmon.app.data.local.entity.LowStockAlertEntity
import com.darmon.app.data.local.entity.PharmacyEntity
import com.darmon.app.data.local.entity.SaleEntity
import com.darmon.app.data.local.entity.SaleItemEntity
import com.darmon.app.data.local.entity.StaffEntity
import com.darmon.app.data.local.entity.SyncQueueEntity
import com.darmon.app.data.local.entity.SyncStatus
import com.darmon.app.data.local.model.Money
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.core.push.PushTokens
import com.darmon.app.data.sync.SyncSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import timber.log.Timber
import java.security.MessageDigest
import java.util.UUID
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class SessionInfo(
    val staff: StaffEntity?,
    val pharmacy: PharmacyEntity?,
    val pharmacies: List<PharmacyEntity> = emptyList(),
)

@Singleton
class AuthRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val staffDao: StaffDao,
    private val pharmacyDao: PharmacyDao,
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
    private val salesDao: SalesDao,
    private val syncQueueDao: SyncQueueDao,
    private val catalogUpdater: CatalogUpdater,
    private val supabaseApi: SupabaseCloudApi,
    private val syncSettings: SyncSettings,
    private val syncScheduler: SyncScheduler,
    @ApplicationContext private val appContext: Context,
) {

    private val USERNAME_REGEX = Regex("^[a-z0-9._-]{3,32}$")

    val sessionFlow: Flow<SessionInfo> = combine(
        syncSettings.staffId,
        syncSettings.pharmacyId,
        staffDao.observeAll(),
        pharmacyDao.observeAll(),
    ) { staffId, pharmacyId, allStaff, allPharmacies ->
        val activeStaff = allStaff.firstOrNull { it.id == staffId && it.isActive }
        val activePharmacy = allPharmacies.firstOrNull { it.id == pharmacyId }
            ?: allPharmacies.firstOrNull { it.id == activeStaff?.pharmacyId }
            ?: allPharmacies.firstOrNull()
        SessionInfo(
            staff = activeStaff,
            pharmacy = activePharmacy,
            pharmacies = allPharmacies,
        )
    }

    /**
     * Текущая сессия одним запросом — для мест, где нужна не подписка на
     * изменения, а разовое значение (например, оформление возврата).
     *
     * Возвращает null, если не выбран ни сотрудник, ни аптека.
     */
    suspend fun currentSession(): SessionInfo? {
        val staffId = syncSettings.staffIdValue()
        val pharmacyId = syncSettings.pharmacyIdValue()
        val allStaff = staffDao.getAll()
        val allPharmacies = pharmacyDao.getAll()
        val activeStaff = allStaff.firstOrNull { it.id == staffId && it.isActive }
        val activePharmacy = allPharmacies.firstOrNull { it.id == pharmacyId }
            ?: allPharmacies.firstOrNull { it.id == activeStaff?.pharmacyId }
            ?: allPharmacies.firstOrNull()
        if (activeStaff == null && activePharmacy == null) return null
        return SessionInfo(
            staff = activeStaff,
            pharmacy = activePharmacy,
            pharmacies = allPharmacies,
        )
    }

    suspend fun currentStaff(): StaffEntity? {
        val id = syncSettings.staffIdValue()
        return if (!id.isNullOrBlank()) {
            staffDao.byId(id)?.takeIf { it.isActive }
        } else {
            staffDao.current()
        }
    }

    /**
     * Вход по e-mail и паролю:
     * 1) Если есть интернет и настроен Supabase — проверяем через Supabase Auth,
     *    подтягиваем профиль и филиалы и кэшируем учётные данные локально.
     * 2) Если интернета нет — проверяем локальный хэш пароля в SQLite (Offline-First).
     */
    suspend fun signIn(identifier: String, password: String): Result<StaffEntity> = runCatching {
        val cleanIdentifier = identifier.trim().lowercase()
        // Логин без email — внутренний «синтетический» адрес только для Supabase Auth:
        // почта НЕ нужна и никуда не отправляется. Введённый текст с «@» считаем e-mail как раньше.
        val cleanEmail = if (cleanIdentifier.contains("@")) cleanIdentifier else "$cleanIdentifier@darmon.local"
        catalogUpdater.seedDemoCatalogIfEmpty()

        if (supabaseApi.isConfigured) {
            val onlineResult = runCatching {
                val auth = supabaseApi.signInWithPassword(cleanEmail, password)
                val token = auth.accessToken ?: error("Токен не получен")
                val userId = auth.user?.id ?: error("ID пользователя не получен")
                val remoteStaff = supabaseApi.fetchMyStaffProfile(token, userId)
                val now = System.currentTimeMillis()

                if (remoteStaff != null) {
                    check(remoteStaff.isActive) { "Аккаунт заблокирован директором" }
                    val remotePharmacies = runCatching {
                        supabaseApi.fetchPharmacies(token, remoteStaff.orgId)
                    }.getOrDefault(emptyList())

                    val localPharmacies = if (remotePharmacies.isNotEmpty()) {
                        remotePharmacies.map {
                            PharmacyEntity(
                                id = it.id,
                                orgId = it.orgId,
                                name = it.name,
                                address = it.address,
                                phone = it.phone,
                                isActive = it.isActive,
                                createdAt = now,
                            )
                        }
                    } else {
                        val fallbackId = remoteStaff.pharmacyId ?: UUID.randomUUID().toString()
                        listOf(
                            PharmacyEntity(
                                id = fallbackId,
                                orgId = remoteStaff.orgId,
                                name = "Дорухона №1",
                                address = "Душанбе / Бохтар",
                                createdAt = now,
                            )
                        )
                    }
                    pharmacyDao.upsertAll(localPharmacies)

                    val chosenPharmacyId = remoteStaff.pharmacyId ?: localPharmacies.first().id
                    val entity = StaffEntity(
                        id = remoteStaff.id,
                        userId = remoteStaff.userId,
                        orgId = remoteStaff.orgId,
                        pharmacyId = chosenPharmacyId,
                        fullName = remoteStaff.fullName,
                        email = cleanEmail,
                        role = remoteStaff.role,
                        passwordHash = hashPassword(cleanEmail, password),
                        isActive = remoteStaff.isActive,
                        createdAt = now,
                    )
                    staffDao.upsert(entity)
                    activateSession(entity, chosenPharmacyId, token)
                    syncScheduler.syncNow()
                    return@runCatching entity
                } else {
                    // Пользователь есть в Supabase Auth, но профиля в staff_profiles нет.
                    //
                    // Раньше приложение молча создавало локального директора с НОВЫМИ
                    // случайными org_id/pharmacy_id. В итоге на телефоне появлялась
                    // вторая, несуществующая в облаке организация, и данные расходились
                    // с базой. Теперь это явная ошибка с понятным текстом: лечится
                    // запуском СОЗДАТЬ_ДИРЕКТОРА.sql в Supabase (30 секунд).
                    error(
                        "Пользователь в Supabase есть, но профиль сотрудника не создан.\n" +
                        "Откройте Supabase → SQL Editor → выполните СОЗДАТЬ_ДИРЕКТОРА.sql\n" +
                        "(в первой строке — ваша почта).\n" +
                        "Либо откройте «Справочник без регистрации» на экране входа."
                    )
                }
            }
            if (onlineResult.isSuccess) return onlineResult
            Timber.w(onlineResult.exceptionOrNull(), "Онлайн-вход не удался, проверяем офлайн-кэш SQLite")
        }

        // Офлайн-проверка по локальной базе SQLite
        val cached = staffDao.byEmail(cleanEmail)
            ?: error("Аккаунт не найден в локальном кэше. Создайте аптеку или подключитесь к сети для первого входа.")
        check(cached.isActive) { "Аккаунт сотрудника заблокирован" }
        val expectedHash = hashPassword(cleanEmail, password)
        check(cached.passwordHash == null || cached.passwordHash == expectedHash) {
            "Неверный пароль"
        }

        val pharmId = cached.pharmacyId
            ?: pharmacyDao.getAll().firstOrNull()?.id
            ?: ensureDefaultPharmacy(cached.orgId).id
        activateSession(cached, pharmId, null)
        cached
    }

    /**
     * Регистрация новой аптеки (главный аккаунт Директора).
     * Логин обязателен; e-mail — НЕТ (он нужен только для восстановления пароля,
     * и тогда его просим явно). Если e-mail не указан, Supabase создаётся на
     * синтетический адрес login@darmon.local — письма ему не уходят никогда.
     */
    suspend fun registerOrganization(
        pharmacyName: String,
        pharmacyAddress: String,
        directorName: String,
        username: String,
        password: String,
        optionalEmail: String,
        seedSampleStock: Boolean,
    ): Result<StaffEntity> = runCatching {
        val cleanUsername = username.trim().lowercase()
        check(USERNAME_REGEX.matches(cleanUsername)) {
            "Логин: 3–32 символа — латиница, цифры, точка, дефис, подчёркивание"
        }
        check(password.length >= 8) { "Пароль — минимум 8 символов" }
        check(pharmacyName.isNotBlank()) { "Укажите название аптеки" }
        catalogUpdater.seedDemoCatalogIfEmpty()

        val cleanEmail = optionalEmail.trim().lowercase().ifBlank { "$cleanUsername@darmon.local" }
        val now = System.currentTimeMillis()
        var userId = UUID.randomUUID().toString()
        var token: String? = null

        val orgId = UUID.randomUUID().toString()
        val pharmacyId = UUID.randomUUID().toString()
        val staffId = UUID.randomUUID().toString()

        // Облако — ПЕРВЫМ. Если оно недоступно, локальную организацию не создаём:
        // раньше приложение делало её только в SQLite, а в облако не отправляло,
        // и директор после переустановки терял всё.
        if (supabaseApi.isConfigured) {
            val signUp = runCatching {
                supabaseApi.signUp(cleanEmail, password, directorName.trim())
            }.getOrElse { e ->
                Timber.w(e, "Регистрация в Supabase не удалась")
                val reason = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                throw IllegalStateException(
                    "Регистрация не выполнена.\n" +
                        "Причина: $reason\n\n" +
                        (if (supabaseApi.isConfigured) "Ключи сервера: подключены. ﹣ Проверьте интернет и откройте регистрацию ещё раз."
                         else "Ключи сервера НЕ подключены. Обратитесь к разработчику или администратору сборки.") +
                        "\n\nСправочник лекарств доступен без регистрации — кнопка «Открыть без регистрации».",
                    e,
                )
            }

            signUp.user?.id?.let { userId = it }
            token = signUp.accessToken
            val accessToken = token

            if (accessToken.isNullOrBlank()) {
                // Supabase не выдал токен — обычно потому, что в проекте включено
                // подтверждение почты. Без токена создать организацию нельзя.
                throw IllegalStateException(
                    "Аккаунт создан, но вход не выполнен.\n\n" +
                        "Скорее всего в Supabase включено подтверждение e-mail:\n" +
                        "Authentication → Providers → Email → выключите «Confirm email»\n" +
                        "либо подтвердите письмо и войдите обычным способом.",
                )
            }

            // Организация + филиал + профиль директора одной транзакцией на сервере
            runCatching {
                supabaseApi.bootstrapOrganization(
                    accessToken = accessToken,
                    orgId = orgId,
                    orgName = pharmacyName.trim().ifBlank { "Дорухона №1" },
                    pharmacyId = pharmacyId,
                    pharmacyName = pharmacyName.trim().ifBlank { "Дорухона №1" },
                    address = pharmacyAddress.trim(),
                    directorName = directorName.trim(),
                )
            }.getOrElse { e ->
                Timber.e(e, "bootstrap_organization не сработала")
                val hint = when {
                    e.message?.contains("404") == true ->
                        "На сервере нет функции регистрации.\n" +
                            "Откройте Supabase → SQL Editor и выполните файл " +
                            "РАСШИРЕНИЕ_РЕГИСТРАЦИИ.sql (это 10 секунд)."
                    e.message?.contains("401") == true || e.message?.contains("403") == true ->
                        "Сервер не принял токен. Выйдите и войдите заново."
                    else -> "Не удалось создать аптеку на сервере: ${e.message}"
                }
                throw IllegalStateException(hint, e)
            }
        }

        val pharmacy = PharmacyEntity(
            id = pharmacyId,
            orgId = orgId,
            name = pharmacyName.trim().ifBlank { "Дорухона №1" },
            address = pharmacyAddress.trim().ifBlank { "Бохтар" },
            isActive = true,
            createdAt = now,
        )
        val director = StaffEntity(
            id = staffId,
            userId = userId,
            orgId = orgId,
            pharmacyId = pharmacyId,
            fullName = directorName.trim().ifBlank { "Директор" },
            email = cleanEmail,
            role = PermissionMatrix.DIRECTOR,
            passwordHash = hashPassword(cleanEmail, password),
            isActive = true,
            createdAt = now,
        )

        // Локальный кэш. В облако уже ушло выше — очередь register_org больше
        // не нужна: она всё равно не обрабатывалась и просто копилась в базе.
        appDatabase.withTransaction {
            pharmacyDao.upsert(pharmacy)
            staffDao.upsert(director)
        }

        if (seedSampleStock) {
            seedRichInventoryIfEmpty(pharmacyId)
        }

        activateSession(director, pharmacyId, token)
        syncScheduler.syncNow()
        director
    }

    /**
     * Демо-вход в 1 нажатие (Директор / Заведующий / Кассир) с полным набором
     * реалистичных остатков, аналогов, дефицита, сроков годности и чеков.
     */
    suspend fun signInDemo(role: String): Result<StaffEntity> = runCatching {
        catalogUpdater.seedDemoCatalogIfEmpty()
        val now = System.currentTimeMillis()
        val orgId = "00000000-0000-0000-0000-0000000000a1"
        val pharm1Id = "00000000-0000-0000-0000-0000000000b1"
        val pharm2Id = "00000000-0000-0000-0000-0000000000b2"

        val branches = listOf(
            PharmacyEntity(
                id = pharm1Id,
                orgId = orgId,
                name = "Дорухона №1 (Марказӣ)",
                address = "ш. Бохтар, кӯч. Борбад 14",
                phone = "+992 900 10 20 30",
                isActive = true,
                createdAt = now - 86_400_000L * 30,
            ),
            PharmacyEntity(
                id = pharm2Id,
                orgId = orgId,
                name = "Дорухона №2 (Шоҳроҳ)",
                address = "ш. Душанбе, х. Рӯдакӣ 85",
                phone = "+992 900 40 50 60",
                isActive = true,
                createdAt = now - 86_400_000L * 15,
            ),
        )
        pharmacyDao.upsertAll(branches)

        val demoStaff = listOf(
            StaffEntity(
                id = "00000000-0000-0000-0000-0000000000c1",
                userId = "demo-director",
                orgId = orgId,
                pharmacyId = pharm1Id,
                fullName = "Шарипов Фирдавс (Директор)",
                email = "director@dorukhona.tj",
                role = PermissionMatrix.DIRECTOR,
                passwordHash = hashPassword("director@dorukhona.tj", "12345678"),
                isActive = true,
                createdAt = now - 86_400_000L * 30,
            ),
            StaffEntity(
                id = "00000000-0000-0000-0000-0000000000c2",
                userId = "demo-manager",
                orgId = orgId,
                pharmacyId = pharm1Id,
                fullName = "Раҳимова Мадина (Мудир)",
                email = "manager@dorukhona.tj",
                role = PermissionMatrix.MANAGER,
                passwordHash = hashPassword("manager@dorukhona.tj", "12345678"),
                isActive = true,
                createdAt = now - 86_400_000L * 25,
            ),
            StaffEntity(
                id = "00000000-0000-0000-0000-0000000000c3",
                userId = "demo-cashier",
                orgId = orgId,
                pharmacyId = pharm1Id,
                fullName = "Каримов Далер (Дорусоз-кассир)",
                email = "cashier@dorukhona.tj",
                role = PermissionMatrix.CASHIER,
                passwordHash = hashPassword("cashier@dorukhona.tj", "12345678"),
                isActive = true,
                createdAt = now - 86_400_000L * 20,
            ),
        )
        staffDao.upsertAll(demoStaff)

        seedRichInventoryIfEmpty(pharm1Id)
        seedRichInventoryIfEmpty(pharm2Id)
        seedSampleSalesIfEmpty(pharm1Id, demoStaff.last().id)

        val chosen = demoStaff.firstOrNull { it.role == role } ?: demoStaff.first()
        activateSession(chosen, pharm1Id, null)
        chosen
    }

    /** Сброс пароля по e-mail (штатный механизм Supabase Auth + Resend SMTP). */
    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        val precheck = email.trim().lowercase()
        check(!precheck.endsWith("@darmon.local")) {
            "К этой учётной записи не привязана почта. Обратитесь к директору."
        }
        check(precheck.contains("@")) { "Укажите e-mail, привязанный к аккаунту" }

        val cleanEmail = email.trim().lowercase()
        require(cleanEmail.contains("@")) { "Введите корректный e-mail" }
        if (supabaseApi.isConfigured) {
            supabaseApi.sendPasswordRecovery(cleanEmail)
        } else {
            error("Для отправки письма укажите SUPABASE_URL и SUPABASE_ANON_KEY")
        }
    }

    suspend fun updatePasswordFromRecovery(recoveryToken: String, newPassword: String): Result<Unit> = runCatching {
        require(newPassword.length >= 8) { "Пароль не короче 8 символов" }
        supabaseApi.updatePassword(recoveryToken, newPassword)
    }

    /** Создание аккаунта сотрудника директором внутри своей аптеки. */
    suspend fun createStaffMember(
        fullName: String,
        username: String,
        optionalEmail: String,
        password: String,
        role: String,
        pharmacyId: String,
    ): Result<StaffEntity> = runCatching {
        val current = currentStaff() ?: error("Не авторизован")
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) { "Доступно только директору" }
        val cleanUsername = username.trim().lowercase()
        require(USERNAME_REGEX.matches(cleanUsername)) { "Логин: 3–32 символа — латиница, цифры, точка, дефис" }
        val cleanEmail = optionalEmail.trim().lowercase().ifBlank { "$cleanUsername@darmon.local" }
        require(password.length >= 8) { "Пароль не короче 8 символов" }

        var remoteUserId = UUID.randomUUID().toString()
        if (supabaseApi.isConfigured) {
            runCatching {
                val signedUp = supabaseApi.signUp(cleanEmail, password, fullName.trim())
                signedUp.user?.id?.let { remoteUserId = it }
            }.onFailure { Timber.w(it, "Сотрудник сохранён локально, синхронизируется позже") }
        }

        val now = System.currentTimeMillis()
        val staff = StaffEntity(
            id = UUID.randomUUID().toString(),
            userId = remoteUserId,
            orgId = current.orgId,
            pharmacyId = pharmacyId,
            fullName = fullName.trim(),
            email = cleanEmail,
            role = role,
            passwordHash = hashPassword(cleanEmail, password),
            isActive = true,
            createdAt = now,
        )
        staffDao.upsert(staff)
        syncQueueDao.enqueue(
            SyncQueueEntity(
                clientUuid = UUID.randomUUID().toString(),
                type = "staff_upsert",
                payloadJson = buildJsonObject {
                    put("id", staff.id)
                    put("user_id", staff.userId)
                    put("org_id", staff.orgId)
                    put("pharmacy_id", pharmacyId)
                    put("full_name", staff.fullName)
                    put("email", cleanEmail)
                    put("role", role)
                }.toString(),
                createdAt = now,
                occurredAt = now,
                status = SyncStatus.PENDING,
            )
        )
        syncScheduler.syncNow()
        staff
    }

    suspend fun setStaffActive(staffId: String, isActive: Boolean) {
        staffDao.setActive(staffId, isActive)
    }

    suspend fun createBranch(name: String, address: String, phone: String): Result<PharmacyEntity> = runCatching {
        val current = currentStaff() ?: error("Не авторизован")
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) { "Доступно только директору" }
        val now = System.currentTimeMillis()
        val branch = PharmacyEntity(
            id = UUID.randomUUID().toString(),
            orgId = current.orgId,
            name = name.trim(),
            address = address.trim().ifBlank { null },
            phone = phone.trim().ifBlank { null },
            isActive = true,
            createdAt = now,
        )
        pharmacyDao.upsert(branch)
        seedRichInventoryIfEmpty(branch.id)
        branch
    }

    suspend fun switchActivePharmacy(pharmacyId: String) {
        syncSettings.setPharmacy(pharmacyId)
    }

    suspend fun signOut() {
        // Сначала отписываемся: иначе на телефон бывшего сотрудника
        // продолжат приходить уведомления аптеки, где он больше не работает.
        PushTokens.unsubscribeFromAll(syncSettings.pharmacyIdValue())
        syncSettings.clearSession()
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun ensureDefaultPharmacy(orgId: String): PharmacyEntity {
        val existing = pharmacyDao.getAll().firstOrNull()
        if (existing != null) return existing
        val created = PharmacyEntity(
            id = UUID.randomUUID().toString(),
            orgId = orgId,
            name = "Дорухона №1",
            address = "Бохтар",
            isActive = true,
            createdAt = System.currentTimeMillis(),
        )
        pharmacyDao.upsert(created)
        return created
    }

    private suspend fun activateSession(staff: StaffEntity, pharmacyId: String, token: String?) {
        syncSettings.setOrg(staff.orgId)
        syncSettings.setStaff(staff.id)
        syncSettings.setPharmacy(pharmacyId)
        syncSettings.setAccessToken(token)

        // Телефон подписывается на уведомления этой аптеки.
        // Если Firebase не настроен — PushTokens просто ничего не делает.
        PushTokens.subscribeTo(appContext, pharmacyId)
    }

    /**
     * Заполняет склад продуманными данными по всем препаратам каталога:
     *  - часть препаратов с остатком 0 (например, Парацетамол 500, Амоксициллин, Но-шпа),
     *    при этом их аналоги (Панадол, Флемоксин, Дротаверин) ЕСТЬ на полке — умный подбор
     *    аналогов виден с первой секунды!
     *  - часть препаратов в дефиците (остаток <= min_threshold) — для проверки автозаказа!
     *  - часть препаратов с истекающим сроком (через 18–40 дней) — для контроля FEFO!
     */
    suspend fun seedRichInventoryIfEmpty(pharmacyId: String) {
        if (inventoryDao.countForPharmacy(pharmacyId) > 0) return
        val medicines = catalogDao.browseAll(limit = 100)
        if (medicines.isEmpty()) return

        val now = System.currentTimeMillis()
        val dayMs = 86_400_000L

        // Намеренно обнуляем 4 ходовых препарата, у которых есть точные аналоги в каталоге
        val outOfStockNames = setOf(
            "Парасетамол 500 мг №20",
            "Амокситсиллин 500 мг №20",
            "Ношпа 40 мг №6",
            "Омепразол 20 мг №30",
        )
        val lowStockNames = setOf(
            "Ибупрофен 400 мг №20",
            "Азитромитсин 500 мг №3",
            "Лоратадин 10 мг №10",
        )

        val invList = mutableListOf<InventoryEntity>()
        val batches = mutableListOf<InventoryBatchEntity>()
        val alerts = mutableListOf<LowStockAlertEntity>()

        medicines.forEachIndexed { idx, med ->
            val qtyUnits = when {
                med.nameTg in outOfStockNames -> 0L
                med.nameTg in lowStockNames -> 4L
                else -> 25L + (idx * 7L) % 60L
            }
            val thresholdUnits = 10L
            val retailSomoni = 8L + (idx * 5L) % 42L
            val purchaseSomoni = (retailSomoni * 68L) / 100L
            val daysLeft = when {
                idx % 6 == 1 -> 22L      // скоро истекает
                idx % 8 == 3 -> 45L      // внимание: меньше 60 дней
                else -> 240L + (idx * 30L)
            }
            val expiryMillis = now + daysLeft * dayMs

            val qtyMilli = qtyUnits * 1_000L
            val thresholdMilli = thresholdUnits * 1_000L
            val purchaseMinor = purchaseSomoni * 100L
            val retailMinor = retailSomoni * 100L

            invList += InventoryEntity(
                id = UUID.nameUUIDFromBytes("inv:$pharmacyId:${med.id}".toByteArray()).toString(),
                pharmacyId = pharmacyId,
                medicineId = med.id,
                quantityMilli = qtyMilli,
                reservedMilli = 0,
                minThresholdMilli = thresholdMilli,
                purchasePriceMinor = purchaseMinor,
                retailPriceMinor = retailMinor,
                nearestExpiry = expiryMillis,
                isActive = true,
                version = 1,
                updatedAt = now,
            )

            if (qtyMilli > 0) {
                batches += InventoryBatchEntity(
                    id = UUID.nameUUIDFromBytes("batch:$pharmacyId:${med.id}".toByteArray()).toString(),
                    pharmacyId = pharmacyId,
                    medicineId = med.id,
                    batchNumber = "B-${2026}-${100 + idx}",
                    expiryDate = expiryMillis,
                    quantityMilli = qtyMilli,
                    purchasePriceMinor = purchaseMinor,
                    retailPriceMinor = retailMinor,
                )
            }

            if (qtyMilli <= thresholdMilli) {
                alerts += LowStockAlertEntity(
                    id = UUID.nameUUIDFromBytes("alert:$pharmacyId:${med.id}".toByteArray()).toString(),
                    pharmacyId = pharmacyId,
                    medicineId = med.id,
                    alertType = if (qtyMilli == 0L) "out_of_stock" else "low_stock",
                    quantityMilli = qtyMilli,
                    thresholdMilli = thresholdMilli,
                    isResolved = false,
                    createdAt = now,
                )
            }
        }

        appDatabase.withTransaction {
            inventoryDao.upsertAll(invList)
            if (batches.isNotEmpty()) inventoryDao.upsertBatches(batches)
            alerts.forEach { inventoryDao.upsertAlert(it) }
        }
    }

    private suspend fun seedSampleSalesIfEmpty(pharmacyId: String, cashierId: String) {
        if (salesDao.totalCount() > 0) return
        val medicines = catalogDao.browseAll(limit = 12)
        if (medicines.size < 4) return

        val now = System.currentTimeMillis()
        val hourMs = 3_600_000L
        val methods = listOf("cash", "card", "qr", "cash", "card")

        appDatabase.withTransaction {
            methods.forEachIndexed { idx, method ->
                val medA = medicines[(idx * 2) % medicines.size]
                val medB = medicines[(idx * 2 + 1) % medicines.size]
                val invA = inventoryDao.get(pharmacyId, medA.id)
                val invB = inventoryDao.get(pharmacyId, medB.id)
                val priceA = invA?.retailPriceMinor ?: 1500L
                val costA = invA?.purchasePriceMinor ?: 1000L
                val priceB = invB?.retailPriceMinor ?: 2400L
                val costB = invB?.purchasePriceMinor ?: 1600L

                val qtyA = 2_000L
                val qtyB = 1_000L
                val totalA = Money.lineTotal(priceA, qtyA)
                val totalB = Money.lineTotal(priceB, qtyB)
                val total = totalA + totalB
                val saleId = UUID.randomUUID().toString()
                val occurredAt = now - idx * 3 * hourMs

                salesDao.upsertSale(
                    SaleEntity(
                        id = saleId,
                        clientUuid = UUID.randomUUID().toString(),
                        pharmacyId = pharmacyId,
                        cashierId = cashierId,
                        receiptNo = "10${idx + 1}-DEMO",
                        subtotalMinor = total,
                        discountMinor = 0,
                        totalMinor = total,
                        paymentMethod = method,
                        occurredAt = occurredAt,
                        syncStatus = SyncStatus.DONE,
                    )
                )
                salesDao.upsertItems(
                    listOf(
                        SaleItemEntity(
                            id = UUID.randomUUID().toString(),
                            saleId = saleId,
                            medicineId = medA.id,
                            medicineNameTg = medA.nameTg,
                            quantityMilli = qtyA,
                            priceMinor = priceA,
                            purchasePriceMinor = costA,
                            totalMinor = totalA,
                        ),
                        SaleItemEntity(
                            id = UUID.randomUUID().toString(),
                            saleId = saleId,
                            medicineId = medB.id,
                            medicineNameTg = medB.nameTg,
                            quantityMilli = qtyB,
                            priceMinor = priceB,
                            purchasePriceMinor = costB,
                            totalMinor = totalB,
                        ),
                    )
                )
            }
        }
    }

    private fun hashPassword(email: String, password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("dorukhona-salt:$email:$password").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
