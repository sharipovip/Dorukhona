package com.darmon.app.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.data.repository.AuthRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Удаление аккаунта владельцем.
 *
 * Удаление необратимо и делается только на сервере (bn_account_delete),
 * поэтому:
 *   * кнопка работает только при наличии интернета — иначе человек решит,
 *     что «удалось», а данные останутся;
 *   * для подтверждения нужно ввести название организации: сервер сверяет
 *     его сам, приложение только подсказывает.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    data class UiState(
        /** Название организации — подсказка в диалоге. null = ещё не загружено. */
        val orgName: String? = null,
        val isLoadingOrg: Boolean = false,
        val isDeleting: Boolean = false,
        val error: String? = null,
        val deleted: Boolean = false,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private fun text(id: Int, vararg args: Any): String =
        AppLocale.contextFor(appContext, AppLocale.current(appContext)).getString(id, *args)

    /** Подгружаем название организации для подсказки в диалоге. */
    fun loadOrgName() {
        if (_state.value.orgName != null || _state.value.isLoadingOrg) return
        _state.update { it.copy(isLoadingOrg = true) }
        viewModelScope.launch {
            val name = authRepository.currentOrganizationName()
            _state.update { it.copy(orgName = name, isLoadingOrg = false) }
        }
    }

    fun deleteAccount(orgName: String) {
        if (_state.value.isDeleting) return
        _state.update { it.copy(isDeleting = true, error = null) }
        viewModelScope.launch {
            authRepository.deleteMyAccount(orgName)
                .onSuccess { _state.update { it.copy(isDeleting = false, deleted = true) } }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            isDeleting = false,
                            error = text(R.string.error_with_details, error.message.orEmpty()),
                        )
                    }
                }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }
}
