package com.dorukhona.app.data.mock

import com.dorukhona.app.domain.InventoryEntity
import com.dorukhona.app.domain.MedicineEntity
import com.dorukhona.app.domain.PharmacyEntity
import com.dorukhona.app.domain.SaleEntity
import com.dorukhona.app.domain.SaleItemEntity
import com.dorukhona.app.domain.StaffEntity

/**
 * Demo data. In production this is replaced by Supabase + weekly script.
 * All demo passwords are 1234.
 */
object MockData {

    fun pharmacies(): List<PharmacyEntity> = listOf(
        PharmacyEntity(1, "Dorukhona №1", "Душанбе, ул. Рудаки 10", "director"),
        PharmacyEntity(2, "Dorukhona №2", "Худжанд, пр. Исмоили Сомони 5", "director"),
        PharmacyEntity(3, "Dorukhona №3", "Истаравшан, ул. Ленина 12", "director")
    )

    fun staff(): List<StaffEntity> = listOf(
        StaffEntity(1, "director", "1234", "Азиз Рахимов", "DIRECTOR", 1, true),
        StaffEntity(2, "head", "1234", "Малика Саидова", "HEAD", 1, true),
        StaffEntity(3, "cashier", "1234", "Тимур Каримов", "CASHIER", 1, true),
        StaffEntity(4, "cashier2", "1234", "Нигора Азимова", "CASHIER", 1, true)
    )

    private fun m(
        id: Int, nameTg: String, nameRu: String, activeTg: String, activeRu: String,
        barcode: String, group: String, descTg: String, descRu: String
    ) = MedicineEntity(id, nameTg, nameRu, activeTg, activeRu, barcode, group, descTg, descRu, 0L)

    fun medicines(): List<MedicineEntity> = listOf(
        m(1, "Парацетамол 500мг", "Парацетамол 500мг", "Парацетамол", "Парацетамол", "4600000000011", "paracetamol", "Жаропонижающее, обезболивающее", "Жаропонижающее, обезболивающее"),
        m(2, "Панадол 500мг", "Панадол 500мг", "Парацетамол", "Парацетамол", "4600000000028", "paracetamol", "Аналог парацетамола", "Аналог парацетамола"),
        m(3, "Эффералган 500мг", "Эффералган 500мг", "Парацетамол", "Парацетамол", "4600000000035", "paracetamol", "Аналог парацетамола", "Аналог парацетамола"),
        m(4, "Ибупрофен 400мг", "Ибупрофен 400мг", "Ибупрофен", "Ибупрофен", "4600000000042", "ibuprofen", "Противовоспалительное", "Противовоспалительное"),
        m(5, "Нурофен 400мг", "Нурофен 400мг", "Ибупрофен", "Ибупрофен", "4600000000059", "ibuprofen", "Аналог ибупрофена", "Аналог ибупрофена"),
        m(6, "Аспирин 100мг", "Аспирин 100мг", "Ацетилсалициловая кислота", "Ацетилсалициловая кислота", "4600000000066", "aspirin", "Антиагрегант", "Антиагрегант"),
        m(7, "Амоксициллин 500мг", "Амоксициллин 500мг", "Амоксициллин", "Амоксициллин", "4600000000073", "amoxicillin", "Антибиотик", "Антибиотик"),
        m(8, "Флемоксин 500мг", "Флемоксин 500мг", "Амоксициллин", "Амоксициллин", "4600000000080", "amoxicillin", "Аналог амоксициллина", "Аналог амоксициллина"),
        m(9, "Азитромицин 250мг", "Азитромицин 250мг", "Азитромицин", "Азитромицин", "4600000000097", "azithromycin", "Антибиотик", "Антибиотик"),
        m(10, "Цетиризин 10мг", "Цетиризин 10мг", "Цетиризин", "Цетиризин", "4600000000103", "cetirizine", "От аллергии", "От аллергии"),
        m(11, "Зиртек 10мг", "Зиртек 10мг", "Цетиризин", "Цетиризин", "4600000000110", "cetirizine", "Аналог цетиризина", "Аналог цетиризина"),
        m(12, "Лоратадин 10мг", "Лоратадин 10мг", "Лоратадин", "Лоратадин", "4600000000127", "loratadine", "От аллергии", "От аллергии"),
        m(13, "Омепразол 20мг", "Омепразол 20мг", "Омепразол", "Омепразол", "4600000000134", "omeprazole", "Для желудка", "Для желудка"),
        m(14, "Метформин 500мг", "Метформин 500мг", "Метформин", "Метформин", "4600000000141", "metformin", "От диабета", "От диабета"),
        m(15, "Амлодипин 5мг", "Амлодипин 5мг", "Амлодипин", "Амлодипин", "4600000000158", "amlodipine", "От давления", "От давления"),
        m(16, "Лозартан 50мг", "Лозартан 50мг", "Лозартан", "Лозартан", "4600000000165", "losartan", "От давления", "От давления"),
        m(17, "Аторвастатин 20мг", "Аторвастатин 20мг", "Аторвастатин", "Аторвастатин", "4600000000172", "atorvastatin", "От холестерина", "От холестерина"),
        m(18, "Сальбутамол ингалятор", "Сальбутамол ингалятор", "Сальбутамол", "Сальбутамол", "4600000000189", "salbutamol", "От астмы", "От астмы"),
        m(19, "Амброксол 30мг", "Амброксол 30мг", "Амброксол", "Амброксол", "4600000000196", "ambroxol", "От кашля", "От кашля"),
        m(20, "Фурацилин 20мг", "Фурацилин 20мг", "Нитрофурал", "Нитрофурал", "4600000000202", "furacilin", "Антисептик", "Антисептик"),
        m(21, "Хлоргексидин 0.05%", "Хлоргексидин 0.05%", "Хлоргексидин", "Хлоргексидин", "4600000000219", "chlorhexidine", "Антисептик", "Антисептик"),
        m(22, "Витамин C 100мг", "Витамин C 100мг", "Аскорбиновая кислота", "Аскорбиновая кислота", "4600000000226", "vitc", "Витамин", "Витамин"),
        m(23, "Витамин D3 1000МЕ", "Витамин D3 1000МЕ", "Холекальциферол", "Холекальциферол", "4600000000233", "vitd", "Витамин", "Витамин"),
        m(24, "Но-шпа 40мг", "Но-шпа 40мг", "Дротаверин", "Дротаверин", "4600000000240", "drotaverine", "Спазмолитик", "Спазмолитик"),
        m(25, "Корвалол 25мл", "Корвалол 25мл", "Фенобарбитал", "Фенобарбитал", "4600000000257", "corvalol", "Успокоительное", "Успокоительное"),
        m(26, "Магний B6", "Магний B6", "Магния цитрат", "Магния цитрат", "4600000000264", "magnesium", "Витамин/минерал", "Витамин/минерал")
    )

    private data class InvRow(val id: Int, val qty: Int, val min: Int, val purchase: Double, val retail: Double)

    fun inventory(pharmacyId: Int): List<InventoryEntity> {
        // id, qty, min, purchase, retail
        val rows = listOf(
            InvRow(1, 0, 20, 8.0, 12.0),   // Paracetamol OUT OF STOCK -> analogs will show
            InvRow(2, 45, 10, 9.0, 14.0),
            InvRow(3, 30, 10, 10.0, 15.0),
            InvRow(4, 8, 15, 15.0, 22.0),  // low stock
            InvRow(5, 60, 10, 18.0, 26.0),
            InvRow(6, 120, 20, 3.0, 5.0),
            InvRow(7, 25, 10, 28.0, 40.0),
            InvRow(8, 18, 10, 30.0, 42.0),
            InvRow(9, 12, 8, 35.0, 50.0),
            InvRow(10, 80, 15, 6.0, 10.0),
            InvRow(11, 40, 10, 20.0, 30.0),
            InvRow(12, 55, 10, 5.0, 9.0),
            InvRow(13, 35, 10, 12.0, 18.0),
            InvRow(14, 90, 20, 10.0, 16.0),
            InvRow(15, 70, 15, 14.0, 20.0),
            InvRow(16, 5, 12, 16.0, 24.0), // low
            InvRow(17, 44, 10, 22.0, 32.0),
            InvRow(18, 15, 5, 25.0, 38.0),
            InvRow(19, 3, 10, 8.0, 13.0),  // low
            InvRow(20, 100, 20, 2.0, 4.0),
            InvRow(21, 85, 15, 4.0, 7.0),
            InvRow(22, 200, 30, 3.0, 6.0),
            InvRow(23, 65, 15, 18.0, 28.0),
            InvRow(24, 50, 10, 12.0, 18.0),
            InvRow(25, 28, 8, 9.0, 14.0),
            InvRow(26, 42, 10, 20.0, 30.0)
        )
        val expiries = listOf(
            "2027-06-30", "2026-12-31", "2027-03-31", "2026-12-15", "2027-01-31", "2028-01-31",
            "2027-08-31", "2027-08-31", "2027-05-31", "2027-11-30", "2027-11-30", "2027-10-31",
            "2027-09-30", "2028-02-29", "2027-07-31", "2026-11-30", "2027-12-31", "2027-04-30",
            "2026-12-31", "2028-03-31", "2028-03-31", "2027-06-30", "2027-06-30", "2027-09-30",
            "2027-08-31", "2027-10-31"
        )
        return rows.mapIndexed { i, r ->
            InventoryEntity(pharmacyId, r.id, r.qty, r.min, r.purchase, r.retail, expiries[i], 0L)
        }
    }

    fun sales(): List<SaleEntity> {
        val now = System.currentTimeMillis()
        val hour = 3600_000L
        return listOf(
            SaleEntity(1, 1, 3, 52.0, now - 2 * hour, "SYNCED"),
            SaleEntity(2, 1, 3, 28.0, now - 5 * hour, "SYNCED"),
            SaleEntity(3, 1, 4, 74.0, now - 26 * hour, "SYNCED"),
            SaleEntity(4, 1, 3, 40.0, now - 30 * hour, "PENDING"),
            SaleEntity(5, 1, 4, 96.0, now - 50 * hour, "SYNCED"),
            SaleEntity(6, 1, 3, 18.0, now - 74 * hour, "SYNCED")
        )
    }

    fun saleItems(): List<SaleItemEntity> = listOf(
        SaleItemEntity(0, 1, 6, 2, 5.0),
        SaleItemEntity(0, 1, 10, 1, 10.0),
        SaleItemEntity(0, 1, 22, 2, 6.0),
        SaleItemEntity(0, 2, 13, 1, 18.0),
        SaleItemEntity(0, 2, 12, 1, 9.0),
        SaleItemEntity(0, 3, 5, 2, 26.0),
        SaleItemEntity(0, 3, 20, 3, 4.0),
        SaleItemEntity(0, 4, 21, 2, 7.0),
        SaleItemEntity(0, 4, 25, 1, 14.0),
        SaleItemEntity(0, 5, 7, 1, 40.0),
        SaleItemEntity(0, 5, 14, 2, 16.0),
        SaleItemEntity(0, 6, 24, 1, 18.0)
    )
}
