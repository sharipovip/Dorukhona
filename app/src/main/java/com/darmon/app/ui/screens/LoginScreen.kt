package com.darmon.app.ui.screens

import androidx.compose.foundation.layout.imePadding

import com.darmon.app.ui.components.keyboardAwareField

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.LocalPharmacy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.darmon.app.BuildConfig
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.EmailConfirmationRequiredException
import com.darmon.app.ui.components.DesktopDownloadCard
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenDark
import com.darmon.app.ui.theme.BrandGreenVibrant
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val loading: Boolean = false,
    val error: String? = null,
    val infoMessage: String? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun signIn(email: String, password: String, onSuccess: (String) -> Unit) {
        _state.update { it.copy(loading = true, error = null, infoMessage = null) }
        viewModelScope.launch {
            authRepository.signIn(email, password)
                .onSuccess { staff ->
                    _state.update { it.copy(loading = false) }
                    onSuccess(staff.role)
                }
                .onFailure { err ->
                    _state.update { it.copy(loading = false, error = err.message) }
                }
        }
    }

    fun registerOrg(
        pharmacyName: String,
        address: String,
        directorName: String,
        email: String,
        password: String,
        onSuccess: (String) -> Unit,
    ) {
        _state.update { it.copy(loading = true, error = null, infoMessage = null) }
        viewModelScope.launch {
            authRepository.registerOrganization(
                pharmacyName = pharmacyName,
                pharmacyAddress = address,
                directorName = directorName,
                email = email,
                password = password,
            ).onSuccess { staff ->
                _state.update { it.copy(loading = false) }
                onSuccess(staff.role)
            }.onFailure { err ->
                if (err is EmailConfirmationRequiredException) {
                    _state.update { it.copy(loading = false, error = null, infoMessage = err.message) }
                } else {
                    _state.update { it.copy(loading = false, error = err.message) }
                }
            }
        }
    }

    fun sendReset(email: String, sentTemplate: String) {
        _state.update { it.copy(loading = true, error = null, infoMessage = null) }
        viewModelScope.launch {
            authRepository.sendPasswordReset(email)
                .onSuccess {
                    _state.update { it.copy(loading = false, infoMessage = sentTemplate) }
                }
                .onFailure { err ->
                    _state.update { it.copy(loading = false, error = err.message) }
                }
        }
    }

    fun clearError() = _state.update { it.copy(error = null, infoMessage = null) }
}

@Composable
fun LoginScreen(
    onLoggedIn: (role: String) -> Unit,
    onOpenReference: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentLang by AppLocale.localeFlow.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
    var loginOrEmail by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    // Поля регистрации новой аптеки
    var pharmacyName by remember { mutableStateOf("") }
    var pharmacyAddress by remember { mutableStateOf("") }
    var directorName by remember { mutableStateOf("") }
    var legalAccepted by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var resetEmail by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val pharmacyNameFocus = remember { FocusRequester() }
    val pharmacyAddressFocus = remember { FocusRequester() }
    val directorNameFocus = remember { FocusRequester() }
    val loginFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    val privacyUrl = stringResource(R.string.legal_privacy_url)
    val termsUrl = stringResource(R.string.legal_terms_url)
    val emailRequiredText = stringResource(R.string.auth_email_required)
    val emailInvalidText = stringResource(R.string.auth_email_invalid)
    val legalRequiredText = stringResource(R.string.auth_legal_required)

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            localError = it.message ?: "Не удалось открыть ссылку"
        }
    }

    val loginRequiredText = stringResource(R.string.error_login_required)
    val passwordErrorText = stringResource(R.string.error_password_short)
    val fieldsErrorText = stringResource(R.string.error_fields_required)

    fun submit() {
        keyboardController?.hide()
        val emailOk = android.util.Patterns.EMAIL_ADDRESS.matcher(loginOrEmail.trim()).matches()
        when {
            selectedTab == 1 && loginOrEmail.isBlank() -> {
                localError = emailRequiredText
                loginFocus.requestFocus()
            }
            loginOrEmail.isBlank() -> {
                localError = loginRequiredText
                loginFocus.requestFocus()
            }
            password.length < 8 -> {
                localError = passwordErrorText
                passwordFocus.requestFocus()
            }
            selectedTab == 1 && pharmacyName.isBlank() -> {
                localError = fieldsErrorText
                pharmacyNameFocus.requestFocus()
            }
            selectedTab == 1 && directorName.isBlank() -> {
                localError = fieldsErrorText
                directorNameFocus.requestFocus()
            }
            selectedTab == 1 && !emailOk -> {
                localError = emailInvalidText
                loginFocus.requestFocus()
            }
            selectedTab == 1 && !legalAccepted -> localError = legalRequiredText
            selectedTab == 0 -> viewModel.signIn(loginOrEmail, password, onLoggedIn)
            else -> viewModel.registerOrg(
                pharmacyName = pharmacyName,
                address = pharmacyAddress,
                directorName = directorName,
                email = loginOrEmail.trim().lowercase(),
                password = password,
                onSuccess = onLoggedIn,
            )
        }
    }

    if (showResetDialog) {
        val sentMsg = stringResource(R.string.reset_sent, resetEmail.trim())
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.action_forgot_password)) },
            text = {
                Column(
                    modifier = Modifier.imePadding().verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = stringResource(R.string.reset_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.forgot_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = resetEmail,
                        onValueChange = { resetEmail = it.trim() },
                        label = { Text(stringResource(R.string.field_email)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = {
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        }),
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showResetDialog = false
                    viewModel.sendReset(resetEmail, sentMsg)
                }) { Text(stringResource(R.string.action_send_reset)) }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .verticalScroll(rememberScrollState()),
    ) {
        // Изумрудный фирменный заголовок
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(BrandGreenDark, BrandGreen, BrandGreenVibrant)
                    )
                )
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 24.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Surface(
                        onClick = { AppLocale.toggle(context) },
                        shape = RoundedCornerShape(20.dp),
                        color = Color.White.copy(alpha = 0.18f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.Language,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (currentLang == AppLocale.TAJIK) {
                                    stringResource(R.string.lang_short_tg) + " · " + stringResource(R.string.lang_tg)
                                } else {
                                    stringResource(R.string.lang_short_ru) + " · " + stringResource(R.string.lang_ru)
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }

                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.18f),
                    modifier = Modifier.size(68.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.LocalPharmacy,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(36.dp),
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.app_tagline),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.86f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color.White.copy(alpha = 0.15f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF6EE7B7),
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.offline_ready_badge),
                            color = Color.White,
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        // Карточка входа / регистрации новой аптеки
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .align(Alignment.CenterHorizontally)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        ) {
            Column(Modifier.padding(18.dp)) {
                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.clip(RoundedCornerShape(12.dp)),
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = {
                            selectedTab = 0
                            localError = null
                            viewModel.clearError()
                        },
                        text = { Text(stringResource(R.string.tab_sign_in), fontWeight = FontWeight.SemiBold) },
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = {
                            selectedTab = 1
                            localError = null
                            viewModel.clearError()
                        },
                        text = { Text(stringResource(R.string.tab_register_org), fontWeight = FontWeight.SemiBold) },
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.auth_registration_closed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (selectedTab == 1) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.auth_registration_online_required),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                Spacer(Modifier.height(16.dp))

                if (selectedTab == 1) {
                    OutlinedTextField(
                        value = pharmacyName,
                        onValueChange = { pharmacyName = it; localError = null },
                        label = { Text(stringResource(R.string.field_pharmacy_name)) },
                        leadingIcon = { Icon(Icons.Filled.Storefront, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { pharmacyAddressFocus.requestFocus() }),
                        modifier = Modifier.fillMaxWidth().keyboardAwareField().focusRequester(pharmacyNameFocus),
                    )
                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = pharmacyAddress,
                        onValueChange = { pharmacyAddress = it; localError = null },
                        label = { Text(stringResource(R.string.field_pharmacy_address)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { directorNameFocus.requestFocus() }),
                        modifier = Modifier.fillMaxWidth().keyboardAwareField().focusRequester(pharmacyAddressFocus),
                    )
                    Spacer(Modifier.height(10.dp))

                    OutlinedTextField(
                        value = directorName,
                        onValueChange = { directorName = it; localError = null },
                        label = { Text(stringResource(R.string.field_full_name)) },
                        leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { loginFocus.requestFocus() }),
                        modifier = Modifier.fillMaxWidth().keyboardAwareField().focusRequester(directorNameFocus),
                    )
                    Spacer(Modifier.height(10.dp))
                }

                OutlinedTextField(
                    value = loginOrEmail,
                    onValueChange = { loginOrEmail = it.trim(); localError = null; viewModel.clearError() },
                    label = {
                        Text(
                            stringResource(
                                if (selectedTab == 0) R.string.field_login_or_email else R.string.field_email
                            )
                        )
                    },
                    leadingIcon = { Icon(Icons.Filled.Badge, contentDescription = null) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (selectedTab == 1) KeyboardType.Email else KeyboardType.Text,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { passwordFocus.requestFocus() }),
                    modifier = Modifier.fillMaxWidth().keyboardAwareField().focusRequester(loginFocus),
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; localError = null; viewModel.clearError() },
                    label = { Text(stringResource(R.string.field_password)) },
                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null,
                            )
                        }
                    },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        submit()
                    }),
                    modifier = Modifier.fillMaxWidth().keyboardAwareField().focusRequester(passwordFocus),
                )

                if (selectedTab == 1) {
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = legalAccepted,
                            onCheckedChange = {
                                legalAccepted = it
                                localError = null
                            },
                        )
                        Text(
                            text = stringResource(R.string.auth_legal_consent),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        TextButton(
                            onClick = { openExternalUrl(termsUrl) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.legal_terms_title), textAlign = TextAlign.Center)
                        }
                        TextButton(
                            onClick = { openExternalUrl(privacyUrl) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.legal_privacy_title), textAlign = TextAlign.Center)
                        }
                    }
                }

                val shownError = localError ?: state.error
                if (!shownError.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = shownError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                if (!state.infoMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = state.infoMessage!!,
                        color = BrandGreen,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }

                Spacer(Modifier.height(16.dp))

                Button(
                    onClick = ::submit,
                    enabled = !state.loading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (state.loading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    } else {
                        Text(
                            text = if (selectedTab == 0) {
                                stringResource(R.string.action_login)
                            } else {
                                stringResource(R.string.action_register)
                            },
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (selectedTab == 0) {
                    TextButton(
                        onClick = {
                            resetEmail = loginOrEmail
                            showResetDialog = true
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text(stringResource(R.string.action_forgot_password))
                    }
                }
            }
        }

        // Универсальный режим: полный справочник лекарств без регистрации
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenReference() },
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = BrandGreenVibrant),
                elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .background(Color.White.copy(alpha = 0.18f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LocalPharmacy,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.button_open_reference),
                            color = Color.White,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(R.string.reference_subtitle),
                            color = Color.White.copy(alpha = 0.92f),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = Color.White,
                    )
                }
            }

            Spacer(Modifier.height(8.dp))
            DesktopDownloadCard()

            Spacer(Modifier.height(18.dp))
            Text(
                text = stringResource(R.string.app_credit, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
