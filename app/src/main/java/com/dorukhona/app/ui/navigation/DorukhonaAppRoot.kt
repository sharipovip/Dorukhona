package com.dorukhona.app.ui.navigation

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.dorukhona.app.data.repository.AppRepository
import com.dorukhona.app.domain.UserRole
import com.dorukhona.app.ui.components.tr
import com.dorukhona.app.ui.screens.auth.ForgotPasswordScreen
import com.dorukhona.app.ui.screens.auth.LoginScreen
import com.dorukhona.app.ui.screens.auth.RegisterPharmacyScreen
import com.dorukhona.app.ui.screens.auth.SplashScreen
import com.dorukhona.app.ui.screens.director.DashboardScreen
import com.dorukhona.app.ui.screens.director.PharmaciesScreen
import com.dorukhona.app.ui.screens.director.PricesScreen
import com.dorukhona.app.ui.screens.director.ReportsScreen
import com.dorukhona.app.ui.screens.director.StaffScreen
import com.dorukhona.app.ui.screens.pos.CheckoutScreen
import com.dorukhona.app.ui.screens.pos.MedicineDetailScreen
import com.dorukhona.app.ui.screens.pos.PosScreen
import com.dorukhona.app.ui.screens.pos.ReceiptScreen
import com.dorukhona.app.ui.screens.pos.ScannerScreen
import com.dorukhona.app.ui.screens.system.NotificationsScreen
import com.dorukhona.app.ui.screens.system.SalesHistoryScreen
import com.dorukhona.app.ui.screens.system.SettingsScreen
import com.dorukhona.app.ui.screens.system.SyncScreen
import com.dorukhona.app.ui.screens.system.UpdateDbScreen
import com.dorukhona.app.ui.screens.warehouse.ExpiryScreen
import com.dorukhona.app.ui.screens.warehouse.LowStockScreen
import com.dorukhona.app.ui.screens.warehouse.PurchaseListScreen
import com.dorukhona.app.ui.screens.warehouse.ReceivingScreen
import com.dorukhona.app.ui.screens.warehouse.RevisionScreen
import com.dorukhona.app.ui.screens.warehouse.StockScreen
import com.dorukhona.app.ui.screens.warehouse.WarehouseScreen
import com.dorukhona.app.ui.screens.warehouse.WriteOffScreen
import com.dorukhona.app.ui.viewmodel.AppViewModel

object Routes {
    const val SPLASH = "splash"
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val FORGOT = "forgot"

    const val TAB_POS = "tab_pos"
    const val TAB_WAREHOUSE = "tab_warehouse"
    const val TAB_HISTORY = "tab_history"
    const val TAB_DIRECTOR = "tab_director"
    const val TAB_SETTINGS = "tab_settings"

    const val MEDICINE_DETAIL = "medicine_detail/{id}"
    const val SCANNER = "scanner"
    const val CHECKOUT = "checkout"
    const val RECEIPT = "receipt"

    const val STOCK = "stock"
    const val RECEIVING = "receiving"
    const val WRITE_OFF = "write_off"
    const val REVISION = "revision"
    const val LOW_STOCK = "low_stock"
    const val EXPIRY = "expiry"
    const val PURCHASE = "purchase"

    const val REPORTS = "reports"
    const val STAFF = "staff"
    const val PRICES = "prices"
    const val PHARMACIES = "pharmacies"

    const val SYNC = "sync"
    const val NOTIFICATIONS = "notifications"
    const val UPDATE_DB = "update_db"
}

private val TAB_ROUTES = setOf(Routes.TAB_POS, Routes.TAB_WAREHOUSE, Routes.TAB_HISTORY, Routes.TAB_DIRECTOR, Routes.TAB_SETTINGS)

@Composable
fun DorukhonaAppRoot(repository: AppRepository) {
    val vm: AppViewModel = viewModel(factory = AppViewModel.factory(repository))
    LaunchedEffect(Unit) { vm.init() }

    val nav = rememberNavController()
    val lang = vm.language
    val backStack by nav.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route

    val showBottomBar = currentRoute in TAB_ROUTES

    Scaffold(
        bottomBar = {
            if (showBottomBar) {
                NavigationBar {
                    NavigationBarItem(
                        selected = currentRoute == Routes.TAB_POS,
                        onClick = { nav.navigate(Routes.TAB_POS) { popUpTo(Routes.TAB_POS) { saveState = true }; launchSingleTop = true; restoreState = true } },
                        icon = { Icon(Icons.Default.ShoppingCart, contentDescription = null) },
                        label = { Text(tr(lang, "cashier")) }
                    )
                    if (vm.canSeeWarehouse) {
                        NavigationBarItem(
                            selected = currentRoute == Routes.TAB_WAREHOUSE,
                            onClick = { nav.navigate(Routes.TAB_WAREHOUSE) { popUpTo(Routes.TAB_POS) { saveState = true }; launchSingleTop = true; restoreState = true } },
                            icon = { Icon(Icons.Default.Inventory2, contentDescription = null) },
                            label = { Text(tr(lang, "warehouse")) }
                        )
                    }
                    NavigationBarItem(
                        selected = currentRoute == Routes.TAB_HISTORY,
                        onClick = { nav.navigate(Routes.TAB_HISTORY) { popUpTo(Routes.TAB_POS) { saveState = true }; launchSingleTop = true; restoreState = true } },
                        icon = { Icon(Icons.Default.ReceiptLong, contentDescription = null) },
                        label = { Text(tr(lang, "history")) }
                    )
                    if (vm.canSeeDirector) {
                        NavigationBarItem(
                            selected = currentRoute == Routes.TAB_DIRECTOR,
                            onClick = { nav.navigate(Routes.TAB_DIRECTOR) { popUpTo(Routes.TAB_POS) { saveState = true }; launchSingleTop = true; restoreState = true } },
                            icon = { Icon(Icons.Default.Stars, contentDescription = null) },
                            label = { Text(tr(lang, "director")) }
                        )
                    }
                    NavigationBarItem(
                        selected = currentRoute == Routes.TAB_SETTINGS,
                        onClick = { nav.navigate(Routes.TAB_SETTINGS) { popUpTo(Routes.TAB_POS) { saveState = true }; launchSingleTop = true; restoreState = true } },
                        icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                        label = { Text(tr(lang, "settings")) }
                    )
                }
            }
        }
    ) { padding ->
        NavHost(
            navController = nav,
            startDestination = Routes.SPLASH,
            modifier = Modifier.padding(padding)
        ) {
            composable(Routes.SPLASH) {
                SplashScreen(vm, onFinished = { nav.navigate(Routes.LOGIN) { popUpTo(Routes.SPLASH) { inclusive = true } } })
            }
            composable(Routes.LOGIN) {
                LoginScreen(vm, onLoggedIn = {
                    nav.navigate(Routes.TAB_POS) { popUpTo(Routes.LOGIN) { inclusive = true } }
                }, onForgot = { nav.navigate(Routes.FORGOT) }, onRegister = { nav.navigate(Routes.REGISTER) })
            }
            composable(Routes.REGISTER) { RegisterPharmacyScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.FORGOT) { ForgotPasswordScreen(vm, onBack = { nav.popBackStack() }) }

            // ---- POS / Касса ----
            composable(Routes.TAB_POS) {
                PosScreen(
                    vm,
                    onScan = { nav.navigate(Routes.SCANNER) },
                    onMedicineClick = { id -> nav.navigate("medicine_detail/$id") },
                    onCheckout = { nav.navigate(Routes.CHECKOUT) }
                )
            }
            composable(Routes.MEDICINE_DETAIL, arguments = listOf(navArgument("id") { type = NavType.IntType })) { backStack ->
                val id = backStack.arguments?.getInt("id") ?: 1
                MedicineDetailScreen(vm, id, onBack = { nav.popBackStack() }, onAddToCart = {
                    nav.navigate(Routes.TAB_POS) { popUpTo(Routes.TAB_POS) { inclusive = false } }
                })
            }
            composable(Routes.SCANNER) {
                ScannerScreen(vm, onBack = { nav.popBackStack() }, onFound = { id ->
                    nav.navigate("medicine_detail/$id") { popUpTo(Routes.SCANNER) { inclusive = true } }
                })
            }
            composable(Routes.CHECKOUT) {
                CheckoutScreen(vm, onBack = { nav.popBackStack() }, onPaid = {
                    nav.navigate(Routes.RECEIPT) { popUpTo(Routes.CHECKOUT) { inclusive = true } }
                })
            }
            composable(Routes.RECEIPT) {
                ReceiptScreen(vm, onNewSale = {
                    nav.navigate(Routes.TAB_POS) { popUpTo(Routes.TAB_POS) { inclusive = true } }
                })
            }

            // ---- Склад ----
            composable(Routes.TAB_WAREHOUSE) {
                WarehouseScreen(vm, onOpen = { route -> nav.navigate(route) })
            }
            composable(Routes.STOCK) { StockScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.RECEIVING) { ReceivingScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.WRITE_OFF) { WriteOffScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.REVISION) { RevisionScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.LOW_STOCK) { LowStockScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.EXPIRY) { ExpiryScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.PURCHASE) { PurchaseListScreen(vm, onBack = { nav.popBackStack() }) }

            // ---- Продажи ----
            composable(Routes.TAB_HISTORY) { SalesHistoryScreen(vm) }

            // ---- Директор ----
            composable(Routes.TAB_DIRECTOR) {
                DashboardScreen(
                    vm,
                    onReports = { nav.navigate(Routes.REPORTS) },
                    onStaff = { nav.navigate(Routes.STAFF) },
                    onPrices = { nav.navigate(Routes.PRICES) },
                    onPharmacies = { nav.navigate(Routes.PHARMACIES) }
                )
            }
            composable(Routes.REPORTS) { ReportsScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.STAFF) { StaffScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.PRICES) { PricesScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.PHARMACIES) { PharmaciesScreen(vm, onBack = { nav.popBackStack() }) }

            // ---- Система ----
            composable(Routes.TAB_SETTINGS) {
                SettingsScreen(vm,
                    onLogout = {
                        vm.logout()
                        nav.navigate(Routes.LOGIN) { popUpTo(Routes.TAB_POS) { inclusive = true } }
                    },
                    onSync = { nav.navigate(Routes.SYNC) },
                    onNotifications = { nav.navigate(Routes.NOTIFICATIONS) },
                    onUpdateDb = { nav.navigate(Routes.UPDATE_DB) }
                )
            }
            composable(Routes.SYNC) { SyncScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.NOTIFICATIONS) { NotificationsScreen(vm, onBack = { nav.popBackStack() }) }
            composable(Routes.UPDATE_DB) { UpdateDbScreen(vm, onBack = { nav.popBackStack() }) }
        }
    }
}
