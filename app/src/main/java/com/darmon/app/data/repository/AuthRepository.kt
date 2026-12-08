package com.darmon.app.data.repository

import androidx.room.withTransaction
import com.darmon.app.R
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.local.AppDatabase
import com.darmon.app.data.local.CatalogUpdater
import com.darmon.app.data.local.dao.CatalogDao
import com.darmon.app.data.local.dao.InventoryDao
import com.darmon.app.data.local.dao.PharmacyDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.dao.StaffDao
import com.darmon.app.data.local.entity.PharmacyEntity
import com.darmon.app.data.local.entity.StaffEntity
import com.darmon.app.data.remote.SupabaseApiException
import com.darmon.app.data.remote.SupabaseAuthResponse
import com.darmon.app.data.remote.SupabaseCloudApi
import com.darmon.app.data.remote.SyncApi
import com.darmon.app.data.remote.isExistingSignupWithoutSessionResponse
import com.darmon.app.data.sync.SyncScheduler
import com.darmon.app.core.push.PushTokens
import com.darmon.app.data.sync.SyncSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import timber.log.Timber
import java.security.MessageDigest
import java.util.UUID
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import com.darmon.app.core.AppStrings

class EmailConfirmationRequiredException(message: String) : IllegalStateException(message)

data class SessionInfo(
    val staff: StaffEntity?,
    val pharmacy: PharmacyEntity?,
    val pharmacies: List<PharmacyEntity> = emptyList(),
)

private data class PendingOrganizationRegistration(
    val email: String,
    val orgId: String,
    val pharmacyId: String,
    val staffId: String,
    val pharmacyName: String,
    val pharmacyAddress: String,
    val directorName: String,
    val termsVersion: String = "1.0",
    val privacyVersion: String = "1.1",
    val legalConsentAt: String = "",
)

@Singleton
class AuthRepository @Inject constructor(
    private val appDatabase: AppDatabase,
    private val staffDao: StaffDao,
    private val pharmacyDao: PharmacyDao,
    private val catalogDao: CatalogDao,
    private val inventoryDao: InventoryDao,
    private val salesDao: SalesDao,
    private val catalogUpdater: CatalogUpdater,
    private val supabaseApi: SupabaseCloudApi,
    private val syncApi: SyncApi,
    private val syncSettings: SyncSettings,
    private val syncScheduler: SyncScheduler,
    @ApplicationContext private val appContext: Context,
) {

    private val USERNAME_REGEX = Regex("^[a-z0-9._-]{3,32}$")
    private val termsVersion = "1.0"
    private val privacyVersion = "1.1"
    private val pendingRegistrationPrefs by lazy {
        appContext.getSharedPreferences("pending_org_registration", Context.MODE_PRIVATE)
    }

    private fun localizedContext(): Context =
        com.darmon.app.core.AppLocale.contextFor(appContext, com.darmon.app.core.AppLocale.current(appContext))

    /**
     * Понятный текст вместо технического.
     *
     * Зачем: раньше при обрыве сети или ответе сервера не в формате
     * пользователь видел строку вида
     * `java.net.UnknownHostException: Unable to resolve host ...` или
     * `IllegalStateException: HTTP 500`. Директор аптеки не может это
     * прочитать и не знает, что делать.
     *
     * Здесь мы оставляем в интерфейсе только то, что человек может
     * использовать: «нет интернета», «сервер не отвечает», «сессия истекла».
     * Подробности по-прежнему уходят в лог (Timber) — их видно в отчёте об
     * ошибке и в Crashlytics.
     *
     * Сообщения, которые уже сформированы нашими ресурсами
     * (`IllegalStateException` без технического текста и `AppStrings`),
     * возвращаются как есть — их переводить не нужно.
     */
    private fun humanAuthFailure(error: Throwable): Throwable {
        if (error is IllegalStateException) {
            // Наши собственные сообщения уже локализованы.
            return error
        }
        val downChain = generateSequence(error) { it.cause }.toList()
        val text = downChain.joinToString(" ") { it.message.orEmpty() }.lowercase()
        val messageRes = when {
            downChain.any { it is java.net.UnknownHostException } -> R.string.auth_error_offline
            downChain.any { it is java.net.SocketTimeoutException } -> R.string.auth_error_timeout
            downChain.any { it is javax.net.ssl.SSLException } -> R.string.auth_error_secure
            "timeout" in text -> R.string.auth_error_timeout
            "unable to resolve host" in text || "no address associated" in text ->
                R.string.auth_error_offline
            "401" in text || "jwt" in text -> R.string.auth_error_session
            "500" in text || "502" in text || "503" in text -> R.string.auth_error_server
            else -> R.string.auth_error_generic
        }
        Timber.w(error, "Техническая ошибка входа заменена понятным текстом")
        return IllegalStateException(localizedContext().getString(messageRes), error)
    }

    private fun findSupabaseError(error: Throwable): SupabaseApiException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<SupabaseApiException>()
            .firstOrNull()

    private suspend fun resendSignupConfirmationOrThrow(email: String) {
        runCatching {
            supabaseApi.resendSignupConfirmation(
                email = email,
                emailRedirectTo = "com.darmon.app://auth/confirm",
            )
        }.getOrElse { error ->
            Timber.w(error, "Не удалось повторно отправить письмо подтверждения")
            throw friendlyAuthFailure(error, R.string.auth_signup_email_failed)
        }
    }

    /**
     * Supabase/Ktor exceptions contain a URL and a JSON body. Such text is
     * useful in logs but unusable on a phone: it exposes transport details and
     * leaves the user with codes like `unexpected_failure`. Convert only known
     * Auth outcomes to localized, actionable messages.
     */
    private fun friendlyAuthFailure(error: Throwable, fallback: Int): IllegalStateException {
        val apiError = findSupabaseError(error)
        // Нет разобранного ответа Supabase → это транспорт: нет сети, таймаут,
        // DNS, TLS. Раньше в этом случае показывался текст fallback («аккаунт не
        // найден»), что человек понимал неправильно: аккаунт есть, сети нет.
        if (apiError == null) return humanAuthFailure(error) as IllegalStateException
        val code = apiError.errorCode.orEmpty().lowercase()
        val operation = apiError.operation.orEmpty()
        val messageRes = when {
            code == "invalid_credentials" || code == "invalid_grant" ->
                R.string.error_invalid_credentials
            code == "email_not_confirmed" || code == "email_not_verified" ->
                R.string.auth_email_not_confirmed
            code == "user_already_exists" || code == "email_exists" ->
                R.string.auth_email_already_registered
            operation == "password recovery" &&
                (code == "over_email_send_rate_limit" || code == "email_rate_limit_exceeded") ->
                R.string.auth_recovery_rate_limited
            operation == "password recovery" &&
                (code == "unexpected_failure" || (apiError?.statusCode ?: 0) >= 500) ->
                R.string.auth_recovery_email_failed
            operation == "signup confirmation" &&
                (code == "over_email_send_rate_limit" || code == "email_rate_limit_exceeded") ->
                R.string.auth_signup_rate_limited
            operation == "signup confirmation" &&
                (code == "unexpected_failure" || (apiError?.statusCode ?: 0) >= 500) ->
                R.string.auth_signup_email_failed
            else -> fallback
        }
        return IllegalStateException(localizedContext().getString(messageRes), error)
    }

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
        catalogUpdater.seedCatalogIfEmpty()
        var onlineFailure: Throwable? = null

        if (supabaseApi.isConfigured) {
            val onlineResult = runCatching {
                val auth = supabaseApi.signInWithPassword(cleanEmail, password)
                val token = auth.accessToken ?: error(AppStrings.get(R.string.auth_error_no_token))
                val userId = auth.user?.id ?: error(AppStrings.get(R.string.auth_error_no_user_id))
                val remoteStaff = supabaseApi.fetchMyStaffProfile(token, userId)
                val now = System.currentTimeMillis()

                if (remoteStaff != null) {
                    check(remoteStaff.isActive) { localizedContext().getString(R.string.auth_account_blocked) }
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
                    activateSession(entity, chosenPharmacyId, auth)
                    clearPendingRegistration(cleanEmail)
                    syncScheduler.syncNow()
                    return@runCatching entity
                } else {
                    // Подтверждённый e-mail возвращается сюда без профиля только для
                    // регистрации, которую ещё не успели завершить после подтверждения.
                    val pending = loadPendingRegistration(cleanEmail)
                    if (pending != null) {
                        completePendingRegistration(pending, auth, userId, password)
                    } else {
                        error(localizedContext().getString(R.string.auth_profile_missing))
                    }
                }
            }
            if (onlineResult.isSuccess) return onlineResult
            onlineFailure = onlineResult.exceptionOrNull()
            Timber.w(onlineFailure, "Онлайн-вход не удался, проверяем офлайн-кэш SQLite")
        }

        // Офлайн-проверка по локальной базе SQLite. Если кэш пуст, не скрываем
        // полезную ошибку Supabase общим сообщением «аккаунт не найден».
        val cached = staffDao.byEmail(cleanEmail)
            ?: throw (onlineFailure?.let {
                // Причина уже переведена на человеческий язык в friendlyAuthFailure
                // (в т.ч. «нет интернета» вместо «аккаунт не найден»).
                friendlyAuthFailure(it, R.string.auth_no_local_account)
            } ?: IllegalStateException(
                localizedContext().getString(R.string.auth_no_local_account),
            ))
        check(cached.isActive) { localizedContext().getString(R.string.auth_account_blocked) }
        val expectedHash = hashPassword(cleanEmail, password)
        check(cached.passwordHash == null || cached.passwordHash == expectedHash) {
            localizedContext().getString(R.string.auth_password_wrong)
        }

        val pharmId = cached.pharmacyId
            ?: pharmacyDao.getAll().firstOrNull()?.id
            ?: ensureDefaultPharmacy(cached.orgId).id
        activateSession(cached, pharmId, null)
        cached
    }

    /**
     * Регистрация новой аптеки (главный аккаунт Директора).
     * Реальный e-mail обязателен: он используется для подтверждения и
     * последующего восстановления доступа на другом устройстве.
     */
    suspend fun registerOrganization(
        pharmacyName: String,
        pharmacyAddress: String,
        directorName: String,
        email: String,
        password: String,
    ): Result<StaffEntity> = runCatching {
        val texts = localizedContext()
        check(password.length >= 8) { texts.getString(R.string.auth_password_too_short) }
        check(pharmacyName.isNotBlank()) { texts.getString(R.string.auth_pharmacy_name_required) }
        check(directorName.isNotBlank()) { texts.getString(R.string.error_fields_required) }
        check(supabaseApi.isConfigured) {
            texts.getString(R.string.auth_email_service_unavailable)
        }

        // Новый директор должен иметь настоящий облачный аккаунт: локальный
        // fallback и адреса @darmon.local не подходят для работы с нескольких
        // устройств и восстановления пароля.
        val suppliedEmail = email.trim().lowercase()
        check(suppliedEmail.isNotBlank()) {
            texts.getString(R.string.auth_email_required)
        }
        check(android.util.Patterns.EMAIL_ADDRESS.matcher(suppliedEmail).matches()) {
            texts.getString(R.string.auth_email_invalid)
        }
        val cleanEmail = suppliedEmail
        val now = System.currentTimeMillis()
        val legalConsentAt = java.time.Instant.now().toString()
        var userId = ""
        var sessionAuth: SupabaseAuthResponse? = null

        val orgId = UUID.randomUUID().toString()
        val pharmacyId = UUID.randomUUID().toString()
        val staffId = UUID.randomUUID().toString()
        val pendingRegistration = PendingOrganizationRegistration(
            email = cleanEmail,
            orgId = orgId,
            pharmacyId = pharmacyId,
            staffId = staffId,
            pharmacyName = pharmacyName.trim().ifBlank { "Дорухона №1" },
            pharmacyAddress = pharmacyAddress.trim(),
            directorName = directorName.trim(),
            termsVersion = termsVersion,
            privacyVersion = privacyVersion,
            legalConsentAt = legalConsentAt,
        )

        // Регистрация директора всегда облачная. Без access token ждём
        // подтверждение e-mail и завершаем bootstrap при следующем входе.
        val signUp = runCatching {
            supabaseApi.signUp(
                cleanEmail,
                password,
                directorName.trim(),
                emailRedirectTo = "com.darmon.app://auth/confirm",
                termsVersion = termsVersion,
                privacyVersion = privacyVersion,
                legalConsentAt = legalConsentAt,
            )
        }.getOrElse { error ->
            val apiError = findSupabaseError(error)
            val code = apiError?.errorCode.orEmpty().lowercase()
            if (code == "user_already_exists" || code == "email_exists") {
                // This also repairs an onboarding attempt made by an older APK:
                // Supabase may already contain the Auth user while that APK did
                // not persist the pharmacy form before showing an error.
                savePendingRegistration(pendingRegistration)
                resendSignupConfirmationOrThrow(cleanEmail)
                Timber.w("Для существующего неподтверждённого аккаунта повторно отправлено письмо подтверждения")
                throw EmailConfirmationRequiredException(
                    texts.getString(R.string.auth_signup_existing),
                )
            }
            Timber.w(error, "Регистрация в Supabase не удалась")
            throw friendlyAuthFailure(error, R.string.auth_signup_failed)
        }

        // При обязательном подтверждении e-mail Supabase может вернуть
        // успешный signup без session/access token и без объекта user. Это
        // нормальный pending-flow: user id понадобится только после входа
        // подтверждённого пользователя, поэтому не показываем ложное
        // «Корбар муайян нашуд» до проверки access token.
        val accessToken = signUp.accessToken
        if (accessToken.isNullOrBlank()) {
            savePendingRegistration(pendingRegistration)
            // A repeated signup for an existing user (especially an
            // unconfirmed one) can be deliberately returned as HTTP 200 with
            // an empty identities list. In that case Supabase does not send a
            // new message automatically;
            // explicitly use /resend. A new signup has one identity and already
            // received its initial confirmation message.
            if (isExistingSignupWithoutSessionResponse(signUp)) {
                resendSignupConfirmationOrThrow(cleanEmail)
                Timber.w("Повторная регистрация без access token: отправлено новое письмо подтверждения")
            } else {
                Timber.w("Регистрация создана без access token; ожидается подтверждение почты")
            }
            throw EmailConfirmationRequiredException(
                localizedContext().getString(R.string.auth_signup_pending),
            )
        }

        userId = signUp.user?.id
            ?: error(localizedContext().getString(R.string.auth_error_no_user_id))
        sessionAuth = signUp

        // Если bootstrap прервётся, pending-запись позволит завершить его
        // после обычного входа тем же e-mail и паролем.
        savePendingRegistration(pendingRegistration)
        runCatching {
            supabaseApi.bootstrapOrganization(
                accessToken = accessToken,
                orgId = orgId,
                orgName = pharmacyName.trim(),
                pharmacyId = pharmacyId,
                pharmacyName = pharmacyName.trim(),
                address = pharmacyAddress.trim(),
                directorName = directorName.trim(),
                termsVersion = termsVersion,
                privacyVersion = privacyVersion,
                legalConsentAt = legalConsentAt,
            )
        }.getOrElse { error ->
            Timber.e(error, "bootstrap_organization не сработала")
            val hint = localizedContext().getString(
                if (error.message?.contains("401") == true || error.message?.contains("403") == true) {
                    R.string.auth_register_complete_auth_error
                } else {
                    R.string.auth_register_complete_error
                },
            )
            throw IllegalStateException(hint, error)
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

        activateSession(director, pharmacyId, sessionAuth)
        clearPendingRegistration(cleanEmail)
        syncScheduler.syncNow()
        director
    }

    private fun savePendingRegistration(pending: PendingOrganizationRegistration) {
        pendingRegistrationPrefs.edit()
            .putString("email", pending.email)
            .putString("org_id", pending.orgId)
            .putString("pharmacy_id", pending.pharmacyId)
            .putString("staff_id", pending.staffId)
            .putString("pharmacy_name", pending.pharmacyName)
            .putString("pharmacy_address", pending.pharmacyAddress)
            .putString("director_name", pending.directorName)
            .putString("terms_version", pending.termsVersion)
            .putString("privacy_version", pending.privacyVersion)
            .putString("legal_consent_at", pending.legalConsentAt)
            .apply()
    }

    private fun loadPendingRegistration(email: String): PendingOrganizationRegistration? {
        val prefs = pendingRegistrationPrefs
        if (prefs.getString("email", null) != email) return null
        return PendingOrganizationRegistration(
            email = email,
            orgId = prefs.getString("org_id", null) ?: return null,
            pharmacyId = prefs.getString("pharmacy_id", null) ?: return null,
            staffId = prefs.getString("staff_id", null) ?: return null,
            pharmacyName = prefs.getString("pharmacy_name", null) ?: return null,
            pharmacyAddress = prefs.getString("pharmacy_address", "").orEmpty(),
            directorName = prefs.getString("director_name", "").orEmpty(),
            termsVersion = prefs.getString("terms_version", termsVersion) ?: termsVersion,
            privacyVersion = prefs.getString("privacy_version", privacyVersion) ?: privacyVersion,
            legalConsentAt = prefs.getString("legal_consent_at", "").orEmpty(),
        )
    }

    private fun clearPendingRegistration(email: String) {
        if (pendingRegistrationPrefs.getString("email", null) == email) {
            pendingRegistrationPrefs.edit().clear().apply()
        }
    }

    /**
     * Заканчивает регистрацию аптеки после подтверждения почты. Пароль в
     * SharedPreferences не записываем: он берётся только из текущего входа.
     */
    private suspend fun completePendingRegistration(
        pending: PendingOrganizationRegistration,
        auth: SupabaseAuthResponse,
        userId: String,
        password: String,
    ): StaffEntity {
        val accessToken = auth.accessToken ?: error(AppStrings.get(R.string.auth_error_no_token))
        val texts = localizedContext()
        runCatching {
            supabaseApi.bootstrapOrganization(
                accessToken = accessToken,
                orgId = pending.orgId,
                orgName = pending.pharmacyName,
                pharmacyId = pending.pharmacyId,
                pharmacyName = pending.pharmacyName,
                address = pending.pharmacyAddress,
                directorName = pending.directorName,
                termsVersion = pending.termsVersion,
                privacyVersion = pending.privacyVersion,
                legalConsentAt = pending.legalConsentAt,
            )
        }.getOrElse { error ->
            Timber.e(error, "Не удалось завершить ожидающую регистрацию")
            throw IllegalStateException(texts.getString(R.string.auth_register_complete_error), error)
        }

        val now = System.currentTimeMillis()
        val pharmacy = PharmacyEntity(
            id = pending.pharmacyId,
            orgId = pending.orgId,
            name = pending.pharmacyName,
            address = pending.pharmacyAddress.ifBlank { "Бохтар" },
            isActive = true,
            createdAt = now,
        )
        val staff = StaffEntity(
            id = pending.staffId,
            userId = userId,
            orgId = pending.orgId,
            pharmacyId = pending.pharmacyId,
            fullName = pending.directorName.ifBlank { texts.getString(R.string.role_director) },
            email = pending.email,
            role = PermissionMatrix.DIRECTOR,
            passwordHash = hashPassword(pending.email, password),
            isActive = true,
            createdAt = now,
        )
        appDatabase.withTransaction {
            pharmacyDao.upsert(pharmacy)
            staffDao.upsert(staff)
        }
        activateSession(staff, pharmacy.id, auth)
        clearPendingRegistration(pending.email)
        syncScheduler.syncNow()
        return staff
    }

    /** Сброс пароля по e-mail (штатный механизм Supabase Auth + Resend SMTP). */
    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        val precheck = email.trim().lowercase()
        val texts = localizedContext()
        check(!precheck.endsWith("@darmon.local")) {
            texts.getString(R.string.auth_email_unlinked)
        }
        check(precheck.contains("@")) { texts.getString(R.string.auth_email_required) }

        val cleanEmail = email.trim().lowercase()
        require(android.util.Patterns.EMAIL_ADDRESS.matcher(cleanEmail).matches()) {
            texts.getString(R.string.auth_email_invalid)
        }
        if (supabaseApi.isConfigured) {
            runCatching { supabaseApi.sendPasswordRecovery(cleanEmail) }
                .getOrElse { error ->
                    Timber.w(error, "Не удалось отправить письмо восстановления")
                    throw friendlyAuthFailure(error, R.string.auth_recovery_email_failed)
                }
        } else {
            error(texts.getString(R.string.auth_reset_unavailable))
        }
    }

    suspend fun updatePasswordFromRecovery(recoveryToken: String, newPassword: String): Result<Unit> = runCatching {
        require(newPassword.length >= 8) { localizedContext().getString(R.string.auth_password_too_short) }
        runCatching { supabaseApi.updatePassword(recoveryToken, newPassword) }
            .getOrElse { error ->
                Timber.w(error, "Не удалось сохранить новый пароль")
                throw friendlyAuthFailure(error, R.string.auth_recovery_update_failed)
            }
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
        val texts = localizedContext()
        val current = currentStaff() ?: error(texts.getString(R.string.auth_not_signed_in))
        check(current.role == PermissionMatrix.DIRECTOR) {
            texts.getString(R.string.auth_director_only)
        }
        check(pharmacyDao.getAll().any { it.id == pharmacyId && it.orgId == current.orgId && it.isActive }) {
            texts.getString(R.string.auth_pharmacy_name_required)
        }
        check(role in setOf("manager", "pharmacist", "cashier")) {
            texts.getString(R.string.auth_director_only)
        }
        val cleanUsername = username.trim().lowercase()
        require(USERNAME_REGEX.matches(cleanUsername)) { texts.getString(R.string.auth_staff_username_invalid) }
        val suppliedEmail = optionalEmail.trim().lowercase()
        if (suppliedEmail.isNotBlank()) {
            require(android.util.Patterns.EMAIL_ADDRESS.matcher(suppliedEmail).matches()) {
                texts.getString(R.string.auth_email_invalid)
            }
        }
        val cleanEmail = suppliedEmail.ifBlank { "$cleanUsername@darmon.local" }
        require(password.length >= 8) { texts.getString(R.string.auth_password_too_short) }

        val provisioned = if (syncApi.isConfigured) {
            runCatching {
                syncApi.createStaff(
                    fullName = fullName.trim(),
                    email = cleanEmail,
                    password = password,
                    role = role,
                    pharmacyId = pharmacyId,
                    phone = null,
                )
            }.getOrElse { error ->
                throw IllegalStateException(
                    texts.getString(R.string.auth_signup_failed),
                    error,
                )
            }
        } else {
            error(texts.getString(R.string.error_cloud_not_configured))
        }
        val remoteUserId = provisioned["user_id"]?.jsonPrimitive?.content
            ?: error(texts.getString(R.string.auth_error_no_user_id))
        val remoteStaffId = provisioned["staff_id"]?.jsonPrimitive?.content
            ?: error(texts.getString(R.string.auth_error_no_user_id))

        val now = System.currentTimeMillis()
        val staff = StaffEntity(
            id = remoteStaffId,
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
        // The Worker already committed the Auth user and staff profile. Keep the
        // local row keyed by the server staff id; enqueueing another staff_upsert
        // would be a redundant side effect and could never create the Auth user.
        staffDao.upsert(staff)
        staff
    }

    suspend fun setStaffActive(staffId: String, isActive: Boolean) {
        val texts = localizedContext()
        val current = currentStaff() ?: error(texts.getString(R.string.auth_not_signed_in))
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) {
            texts.getString(R.string.auth_director_only)
        }
        val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() }
            ?: error(texts.getString(R.string.error_delete_offline))
        check(supabaseApi.isConfigured) { texts.getString(R.string.error_cloud_not_configured) }
        supabaseApi.setStaffActive(token, staffId, isActive)
        staffDao.setActive(staffId, isActive)
    }

    /**
     * Удаление сотрудника вместе с его данными — навсегда.
     *
     * Решение владельца: не анонимизируем и не оставляем чеки, а удаляем всё:
     * чеки, позиции, возвраты, смены, движения склада и саму учётную запись.
     * Поэтому операция возможна только при живом интернете — иначе на сервере
     * останутся данные, а приложение будет думать, что их нет.
     *
     * Предупреждение пользователю (см. диалог): после удаления прошлые отчёты
     * за периоды, где сотрудник работал, станут меньше — его чеки исчезнут.
     */
    suspend fun deleteStaffMember(staffId: String): Result<Unit> = runCatching {
        val texts = localizedContext()
        val current = currentStaff() ?: error(texts.getString(R.string.auth_not_signed_in))
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) {
            texts.getString(R.string.auth_director_only)
        }
        check(staffId != current.id) { texts.getString(R.string.error_delete_self) }
        check(supabaseApi.isConfigured) { texts.getString(R.string.error_cloud_not_configured) }
        val token = syncSettings.accessTokenValue()
        check(!token.isNullOrBlank()) { texts.getString(R.string.error_delete_offline) }

        supabaseApi.deleteStaffMember(token, staffId)

        // Локальная чистка: на этом устройстве сотрудника и его чеков больше нет.
        salesDao.deleteItemsOfCashier(staffId)
        salesDao.deleteOfCashier(staffId)
        staffDao.deleteShiftsOf(staffId)
        staffDao.deleteById(staffId)
    }

    /**
     * Удаление своего аккаунта владельцем: вместе с аккаунтом уходит вся
     * организация — филиалы, склад, чеки, возвраты, сотрудники, файлы.
     *
     * @param orgName название организации, введённое вручную. Сервер сверяет
     *   его сам: случайным нажатием аккаунт не удалить.
     */
    suspend fun deleteMyAccount(orgName: String): Result<Unit> = runCatching {
        val texts = localizedContext()
        val current = currentStaff() ?: error(texts.getString(R.string.auth_not_signed_in))
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) {
            texts.getString(R.string.auth_director_only)
        }
        check(supabaseApi.isConfigured) { texts.getString(R.string.error_cloud_not_configured) }
        val token = syncSettings.accessTokenValue()
        check(!token.isNullOrBlank()) { texts.getString(R.string.error_delete_offline) }
        val typed = orgName.trim()
        require(typed.isNotBlank()) { texts.getString(R.string.error_delete_name_required) }

        supabaseApi.deleteMyAccount(token, typed)

        // 1) отписываем телефон от уведомлений удалённой аптеки,
        // 2) стираем сессию, 3) стираем рабочую базу целиком.
        PushTokens.unsubscribeFromAll(syncSettings.pharmacyIdValue())
        syncSettings.clearAll()
        withContext(Dispatchers.IO) { appDatabase.clearAllTables() }
    }

    /**
     * Название организации с сервера.
     *
     * Локально организации не хранятся (только филиалы), а для подтверждения
     * удаления аккаунта нужно именно название организации — его же сверяет
     * серверная функция. Нет сети → null, и диалог честно скажет, что нужен интернет.
     */
    suspend fun currentOrganizationName(): String? {
        val orgId = syncSettings.orgIdValue()?.takeIf { it.isNotBlank() } ?: return null
        val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() } ?: return null
        if (!supabaseApi.isConfigured) return null
        return runCatching { supabaseApi.fetchOrganization(token, orgId)?.name }.getOrNull()
    }

    suspend fun createBranch(name: String, address: String, phone: String): Result<PharmacyEntity> = runCatching {
        val texts = localizedContext()
        val current = currentStaff() ?: error(texts.getString(R.string.auth_not_signed_in))
        check(PermissionMatrix.canManageStaffAndBranches(current.role)) {
            texts.getString(R.string.auth_director_only)
        }
        check(supabaseApi.isConfigured) { texts.getString(R.string.error_cloud_not_configured) }
        val token = syncSettings.accessTokenValue()?.takeIf { it.isNotBlank() }
            ?: error(texts.getString(R.string.error_delete_offline))
        val remote = supabaseApi.createPharmacy(
            accessToken = token,
            orgId = current.orgId,
            name = name.trim(),
            address = address.trim().ifBlank { null },
            phone = phone.trim().ifBlank { null },
        )
        val branch = PharmacyEntity(
            id = remote.id,
            orgId = remote.orgId,
            name = remote.name,
            address = remote.address,
            phone = remote.phone,
            isActive = remote.isActive,
            createdAt = System.currentTimeMillis(),
        )
        pharmacyDao.upsert(branch)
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

    private suspend fun activateSession(staff: StaffEntity, pharmacyId: String, auth: SupabaseAuthResponse?) {
        // An online sign-in always replaces the token pair. During a genuine
        // offline sign-in, however, the cached password may be the last known
        // proof for the same staff member while a still-valid Supabase token is
        // already stored. Preserve that pair so the next sync can refresh/use
        // it. Never carry tokens across staff IDs: that would let an offline
        // account switch sync with the previous user's credentials.
        val preserveExistingTokens = auth == null && syncSettings.staffIdValue() == staff.id
        val existingAccessToken = if (preserveExistingTokens) syncSettings.accessTokenValue() else null
        val existingRefreshToken = if (preserveExistingTokens) syncSettings.refreshTokenValue() else null
        val existingExpiresAt = if (preserveExistingTokens) syncSettings.accessTokenExpiresAtValue() else 0L
        val expiresAt = auth?.expiresIn?.takeIf { it > 0L }?.let {
            System.currentTimeMillis() + it * 1000L
        } ?: existingExpiresAt
        syncSettings.setActiveSession(
            orgId = staff.orgId,
            staffId = staff.id,
            pharmacyId = pharmacyId,
            accessToken = auth?.accessToken ?: existingAccessToken,
            refreshToken = auth?.refreshToken ?: existingRefreshToken,
            expiresAt = expiresAt,
        )

        // Телефон подписывается на уведомления этой аптеки.
        // Если Firebase не настроен — PushTokens просто ничего не делает.
        PushTokens.subscribeTo(appContext, pharmacyId)
    }

    private fun hashPassword(email: String, password: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("dorukhona-salt:$email:$password").toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
