package com.darmon.app.ui.pos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darmon.app.R
import com.darmon.app.core.shift.ShiftReport
import com.darmon.app.data.local.dao.ReturnsDao
import com.darmon.app.data.local.dao.SalesDao
import com.darmon.app.data.local.entity.ShiftEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * Состояние Z-отчёта.
 *
 * @param loading   идёт чтение из локальной базы
 * @param report    готовый отчёт (null — ещё не посчитан)
 * @param errorRes  ключ строки с ошибкой, если база не прочиталась
 * @param shiftOpen смена ещё открыта (значит, это X-отчёт, промежуточный)
 */
data class ShiftReportUiState(
    val loading: Boolean = false,
    val report: ShiftReport.Report? = null,
    /** Ключ строкового ресурса с ошибкой чтения (null — ошибки нет). */
    val errorRes: Int? = null,
    val shiftOpen: Boolean = false,
)

/**
 * Считает Z-отчёт по смене.
 *
 * Откуда данные: только локальная база Room — чеки (`sales`) и возвраты
 * (`sale_returns`) этой смены. Ничего с сервера не запрашивается: кассир
 * закрывает смену и без интернета, и отчёт должен совпасть с тем, что он
 * увидит завтра, когда сеть появится (сервер получает те же самые чеки).
 *
 * Запросы к базе — только чтение, через существующие DAO. Ни один метод здесь
 * не меняет состояние смены: закрытие делает `ShiftSyncRepository`, как и раньше.
 */
@HiltViewModel
class ShiftReportViewModel @Inject constructor(
    private val salesDao: SalesDao,
    private val returnsDao: ReturnsDao,
) : ViewModel() {

    private val _state = MutableStateFlow(ShiftReportUiState())
    val state: StateFlow<ShiftReportUiState> = _state.asStateFlow()

    /** Последняя смена — чтобы экран мог показать её время в отчёте. */
    private var lastShift: ShiftEntity? = null

    /**
     * Пересчитать отчёт.
     *
     * @param shift    смена кассира (открытая или только что закрытая)
     * @param cashierId сотрудник: нужен для старых чеков без shift_id
     */
    fun load(shift: ShiftEntity?, cashierId: String) {
        if (shift == null) {
            _state.value = ShiftReportUiState(loading = false, report = null, errorRes = null, shiftOpen = false)
            return
        }
        lastShift = shift
        _state.value = _state.value.copy(loading = true, errorRes = null, shiftOpen = shift.closedAt == null)
        viewModelScope.launch {
            runCatching {
                // 1) Чеки этой смены.
                var sales = salesDao.salesForShift(shift.id)
                // 2) Если чек создан старым APK без shift_id — добираем по кассиру
                //    с момента открытия смены. Дубли исключаем по id.
                if (sales.size < 1) {
                    val fallback = salesDao.salesForCashierSince(cashierId, shift.openedAt)
                    val known = sales.map { it.id }.toSet()
                    sales = sales + fallback.filterNot { it.id in known }
                }

                val returns = returnsDao.forShift(shift.id, cashierId, shift.openedAt)

                val report = ShiftReport.build(
                    sales = sales.map { ShiftReport.SaleLine(it.totalMinor, it.paymentMethod) },
                    returns = returns.map { ShiftReport.ReturnLine(it.totalMinor, it.paymentMethod) },
                    actualCashMinor = shift.closingCashActualMinor ?: 0L,
                    openingCashMinor = shift.openingCashMinor,
                )
                _state.value = _state.value.copy(loading = false, report = report, errorRes = null)
            }.onFailure { t ->
                // В интерфейсе — понятная строка из ресурсов; технический текст
                // исключения остаётся в логах (Timber), директору он не нужен.
                Timber.w(t, "Z-отчёт: не удалось прочитать смену")
                _state.value = _state.value.copy(
                    loading = false,
                    report = null,
                    errorRes = R.string.shift_report_error,
                )
            }
        }
    }

    /** Отчёт для открытой смены (X-отчёт): фактической кассы ещё нет — считаем по наличным. */
    fun preview(shift: ShiftEntity?, cashierId: String, actualCashMinor: Long) {
        load(shift, cashierId)
        val current = _state.value.report ?: return
        _state.value = _state.value.copy(
            report = current.copy(
                actualCashMinor = actualCashMinor,
                differenceMinor = actualCashMinor - current.expectedCashMinor,
            ),
        )
    }
}
