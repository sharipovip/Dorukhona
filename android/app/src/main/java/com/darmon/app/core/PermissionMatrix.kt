package com.darmon.app.core

/**
 * Единая матрица прав доступа по ролям (дублирует политики RLS в Supabase):
 *  - director   : полный доступ (аналитика, маржа, налоги, филиалы, сотрудники, склад, касса)
 *  - manager    : заведующий аптекой (склад, приёмка, списание, ревизия, закупки, касса)
 *  - pharmacist : фармацевт (касса, аналоги, смена, просмотр остатков без правки и финансов)
 *  - cashier    : кассир (касса, аналоги, смена, просмотр остатков без правки и финансов)
 */
object PermissionMatrix {
    const val DIRECTOR = "director"
    const val MANAGER = "manager"
    const val PHARMACIST = "pharmacist"
    const val CASHIER = "cashier"

    val allRoles = listOf(DIRECTOR, MANAGER, PHARMACIST, CASHIER)

    fun canSell(role: String?): Boolean =
        role in allRoles

    fun canManageInventory(role: String?): Boolean =
        role == DIRECTOR || role == MANAGER

    fun canViewDirectorDashboard(role: String?): Boolean =
        role == DIRECTOR

    fun canManageStaffAndBranches(role: String?): Boolean =
        role == DIRECTOR

    /**
     * Оформлять возврат покупателя.
     *
     * Кассиру доступно — иначе он не закроет смену честно (сейчас единственный
     * обходной путь — фиктивная продажа). Директору и заведующему тоже.
     * Фармацевту — да: он стоит у окна и принимает возврат.
     */
    fun canReturnGoods(role: String?): Boolean =
        role in allRoles
}
