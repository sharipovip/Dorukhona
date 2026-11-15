package com.darmon.app.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.darmon.app.ui.screens.DirectorScreen
import com.darmon.app.ui.screens.InventoryScreen
import com.darmon.app.ui.screens.LoginScreen
import com.darmon.app.ui.pos.PosScreen

object Routes {
    const val LOGIN = "login"
    const val POS = "pos"
    const val INVENTORY = "inventory"
    const val DIRECTOR = "director"
}

@Composable
fun DarmonNavHost(startDestination: String = Routes.LOGIN) {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = startDestination) {
        composable(Routes.LOGIN) {
            LoginScreen(
                onLoggedIn = { role ->
                    val target = when (role) {
                        "cashier", "manager" -> Routes.POS
                        "director" -> Routes.DIRECTOR
                        else -> Routes.POS
                    }
                    navController.navigate(target) {
                        popUpTo(Routes.LOGIN) { inclusive = true }
                    }
                }
            )
        }
        composable(Routes.POS) {
            PosScreen(
                onOpenInventory = { navController.navigate(Routes.INVENTORY) },
                onSignOut = {
                    navController.navigate(Routes.LOGIN) { popUpTo(0) }
                },
            )
        }
        composable(Routes.INVENTORY) {
            InventoryScreen(onBack = { navController.popBackStack() })
        }
        composable(Routes.DIRECTOR) {
            DirectorScreen(
                onOpenPos = { navController.navigate(Routes.POS) },
                onSignOut = { navController.navigate(Routes.LOGIN) { popUpTo(0) } },
            )
        }
    }
}
