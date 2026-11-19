package com.darmon.app.ui.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.darmon.app.R
import com.darmon.app.core.AppLocale
import com.darmon.app.core.ReportExport
import com.darmon.app.data.local.model.Money
import com.darmon.app.ui.screens.DirectorUiState
import java.io.File

/**
 * Сохраняет отчёт в файл и открывает системное окно «Поделиться».
 *
 * Почему через FileProvider: с Android 7 нельзя отдавать файл из приватной
 * папки напрямую — приложение упадёт с FileUriExposedException. Провайдер
 * объявлен в AndroidManifest, путь описан в file_paths.xml.
 *
 * Файл ложится во временную папку кэша: после отправки в Telegram / на почту /
 * в диск он не нужен, а место не занимает.
 */
fun shareReportFile(
    context: Context,
    state: DirectorUiState,
    reportText: String,
    asExcel: Boolean,
    now: Long = System.currentTimeMillis(),
) {
    val reportTitle = context.getString(R.string.report_title_tax)
    val periodLabel = context.getString(
        when (state.period) {
            com.darmon.app.ui.screens.AnalyticsPeriod.TODAY -> R.string.director_period_today
            com.darmon.app.ui.screens.AnalyticsPeriod.DAYS_7 -> R.string.director_period_7d
            com.darmon.app.ui.screens.AnalyticsPeriod.DAYS_30 -> R.string.director_period_30d
            com.darmon.app.ui.screens.AnalyticsPeriod.ALL -> R.string.director_period_all
        },
    )
    val branchLabel = if (state.selectedBranchId == null) {
        context.getString(R.string.report_all_network, state.pharmacies.size)
    } else {
        state.pharmacies.firstOrNull { it.id == state.selectedBranchId }?.name
            ?: context.getString(R.string.report_branch)
    }
    val language = AppLocale.current(context)
    val report = ReportExport.Report(
        title = reportTitle,
        periodLabel = periodLabel,
        branchLabel = branchLabel,
        generatedAt = now,
        summary = ReportExport.summaryRows(
            context = context,
            checksCount = state.checksCount,
            revenueMinor = state.revenueMinor,
            cashMinor = state.cashMinor,
            cardMinor = state.cardMinor,
            qrMinor = state.qrMinor,
            costMinor = state.costMinor,
            profitMinor = state.profitMinor,
            marginPercent = state.marginPercent,
            avgCheckMinor = state.avgCheckMinor,
            stockPurchaseMinor = state.stockPurchaseMinor,
            stockRetailMinor = state.stockRetailMinor,
            deficitCount = state.deficitCount,
        ),
        topMedicines = state.topMedicines.map { stat ->
            ReportExport.Row(
                label = if (language == AppLocale.RUSSIAN) stat.nameRu?.takeIf { it.isNotBlank() } ?: stat.nameTg else stat.nameTg,
                values = listOf(
                    Money.qtyToUnits(stat.qtyMilli).stripTrailingZeros().toPlainString(),
                    Money.toAmount(stat.revenueMinor).stripTrailingZeros().toPlainString(),
                ),
            )
        },
        labelPeriod = context.getString(R.string.report_period),
        labelPharmacy = context.getString(R.string.report_pharmacy),
        labelCreated = context.getString(R.string.report_created),
        labelMetric = context.getString(R.string.report_metric),
        labelValue = context.getString(R.string.report_value),
        labelProduct = context.getString(R.string.report_product),
        labelQuantity = context.getString(R.string.report_quantity),
        labelRevenue = context.getString(R.string.report_revenue_tjs),
        sheetSummary = context.getString(R.string.report_sheet_summary),
        sheetProducts = context.getString(R.string.report_sheet_products),
    )

    val base = ReportExport.baseFileName(report)
    val content = if (asExcel) ReportExport.buildExcelXml(report) else ReportExport.buildCsv(report)
    val extension = if (asExcel) "xls" else "csv"
    val mime = if (asExcel) "application/vnd.ms-excel" else "text/csv"
    val name = "$base.$extension"

    // CSV с BOM: без него Excel покажет «ÐŸÐ°Ñ€Ð°Ñ†ÐµÑ‚Ð°Ð¼Ð¾Ð»» вместо кириллицы
    val bytes = if (asExcel) {
        content.toByteArray(Charsets.UTF_8)
    } else {
        byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + content.toByteArray(Charsets.UTF_8)
    }

    val dir = File(context.cacheDir, "reports").apply { mkdirs() }
    // Чистим старые выгрузки, чтобы кэш не рос бесконечно
    runCatching {
        dir.listFiles()?.filter { it.lastModified() < now - 3L * 24 * 60 * 60 * 1000 }?.forEach { it.delete() }
    }
    val file = File(dir, name).apply { writeBytes(bytes) }

    val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)

    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "$reportTitle — $periodLabel")
        putExtra(Intent.EXTRA_TEXT, reportText)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, context.getString(R.string.report_send)).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    })
}
