package com.darmon.app.ui.photos

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.data.repository.MedicinePhotoRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Единый источник правды для фото упаковки в карточках препарата
 * (рассрочка/справочник/касса). Offline-first: файл лежит локально,
 * в Storage выгружается при первой возможности.
 */
@HiltViewModel
class MedicinePhotoViewModel @Inject constructor(
    private val repository: MedicinePhotoRepository,
) : ViewModel() {

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** null — сообщений нет; непустая строка — показать снекбар/текст. */
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun observe(medicineId: String) = repository.observe(medicineId)

    fun localFile(medicineId: String) = repository.localFile(medicineId)

    fun cacheRemoteIfNeeded(medicineId: String) {
        viewModelScope.launch { repository.ensureLocalFile(medicineId) }
    }

    fun upload(medicineId: String, uri: Uri) = runUpload(medicineId) {
        repository.saveFromUri(medicineId, uri)
    }

    fun uploadFile(medicineId: String, file: java.io.File) = runUpload(medicineId) {
        repository.saveFromFile(medicineId, file)
    }

    private fun runUpload(medicineId: String, block: suspend () -> Result<Unit>) {
        viewModelScope.launch {
            _busy.value = true
            val result = block()
            result.onSuccess {
                // если сеть не дала выгрузить — остаёмся на локальной копии, сообщаем честно
                val photo = repository.observe(medicineId).first()
                _message.value = if (photo?.remoteUrl != null) null else "offline"
            }.onFailure {
                _message.value = "failed"
            }
            _busy.value = false
        }
    }

    fun delete(medicineId: String) {
        viewModelScope.launch {
            _busy.value = true
            repository.delete(medicineId)
            _busy.value = false
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
