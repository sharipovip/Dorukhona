package com.darmon.app.ui.navigation

import com.darmon.app.ui.components.keyboardAwareField

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PointOfSale
import androidx.compose.material.icons.filled.KeyboardReturn
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.darmon.app.R
import com.darmon.app.core.PermissionMatrix
import com.darmon.app.data.repository.AuthRepository
import com.darmon.app.data.repository.SessionInfo
import com.darmon.app.ui.dictionary.DictionaryScreen
import com.darmon.app.ui.pos.PosScreen
import com.darmon.app.ui.screens.DirectorScreen
import com.darmon.app.ui.screens.ExpenseScreen
import com.darmon.app.ui.screens.LoyaltyPolicyScreen
import com.darmon.app.ui.screens.InventoryScreen
import com.darmon.app.ui.screens.LoginScreen
import com.darmon.app.ui.reference.ReferenceScreen
import com.darmon.app.ui.screens.ReceiptsScreen
import com.darmon.app.ui.screens.ReturnsScreen
import com.darmon.app.ui.screens.SettingsScreen
import com.darmon.app.ui.theme.BrandGreen
import com.darmon.app.ui.theme.BrandGreenLight
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

object Routes {
    const val LOGIN = "login"
    const val POS = "pos"
    const val INVENTORY = "inventory"
    const val RECEIPTS = "receipts"
    const val RETURNS = "returns"
    const val DIRECTOR = "director"
    const val EXPENSES = "expenses"
    const val LOYALTY_SETTINGS = "loyalty_settings"
    const val REFERENCE = "reference"
    const val DICTIONARY = "dictionary"
    const val SETTINGS = "settings"
}

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val icon: ImageVector,
)

@HiltViewModel
class SessionViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    val session: StateFlow<SessionInfo?> = authRepository.sessionFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun signOut(onDone: () -> Unit) {
        viewModelScope.launch {
            authRepository.signOut()
            onDone()
        }
    }

    fun updateRecoveryPassword(token: String, newPassword: String, onDone: (Result<Unit>) -> Unit) {
        viewModelScope.launch {
            onDone(authRepository.updatePasswordFromRecovery(token, newPassword))
        }
    }
}

@Composable
fun DarmonNavHost(
    startDestination: String = Routes.LOGIN,
    recoveryAccessToken: String? = null,
    onRecoveryHandled: () -> Unit = {},
    openInventoryOnStart: Boolean = false,
    sessionViewModel: SessionViewModel = hiltViewModel(),
) {
    val navController = rememberNavController()
    val session by sessionViewModel.session.collectAsStateWithLifecycle()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val activeRole = session?.staff?.role
    val isLoggedIn = session?.staff != null
    val focusManager = LocalFocusManager.current

    // Автоматический вход, если сессия уже сохранена на устройстве
    LaunchedEffect(isLoggedIn, activeRole) {
        if (isLoggedIn && currentRoute == Routes.LOGIN) {
            val target = when {
                openInventoryOnStart -> Routes.INVENTORY
                PermissionMatrix.canViewDirectorDashboard(activeRole) -> Routes.DIRECTOR
                else -> Routes.POS
            }
            navController.navigate(target) {
                popUpTo(Routes.LOGIN) { inclusive = true }
            }
        }
    }

    // Диалог смены пароля при переходе по ссылке восстановления из письма
    if (!recoveryAccessToken.isNullOrBlank()) {
        var newPass by remember { mutableStateOf("") }
        var statusMsg by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = onRecoveryHandled,
            title = { Text(stringResource(R.string.action_forgot_password)) },
            text = {
                Column(
                    modifier = Modifier.imePadding().verticalScroll(rememberScrollState()),
                ) {
                    OutlinedTextField(
                        value = newPass,
                        onValueChange = { newPass = it; statusMsg = null },
                        label = { Text(stringResource(R.string.field_password)) },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().keyboardAwareField(),
                    )
                    if (statusMsg != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(statusMsg!!, color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    sessionViewModel.updateRecoveryPassword(recoveryAccessToken, newPass) { res ->
                        res.onSuccess { onRecoveryHandled() }
                            .onFailure { statusMsg = it.message }
                    }
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = onRecoveryHandled) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    val tabs = remember(activeRole) {
        buildList {
            if (PermissionMatrix.canViewDirectorDashboard(activeRole)) {
                add(NavTab(Routes.DIRECTOR, R.string.nav_director, Icons.Filled.Analytics))
            }
            add(NavTab(Routes.POS, R.string.nav_pos, Icons.Filled.PointOfSale))
            add(NavTab(Routes.INVENTORY, R.string.nav_inventory, Icons.Filled.Inventory2))
            add(NavTab(Routes.RECEIPTS, R.string.nav_receipts, Icons.Filled.ReceiptLong))
            if (PermissionMatrix.canReturnGoods(activeRole)) {
                add(NavTab(Routes.RETURNS, R.string.nav_returns, Icons.Filled.KeyboardReturn))
            }
            add(NavTab(Routes.SETTINGS, R.string.nav_settings, Icons.Filled.Settings))
        }
    }

    val showBottomBar = isLoggedIn && currentRoute != null && currentRoute != Routes.LOGIN
    val useNavigationRail = LocalConfiguration.current.screenWidthDp >= 600

    Scaffold(
        bottomBar = {
            if (showBottomBar && !useNavigationRail) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            // Более крупные значки и комфортная зона касания.
                            .height(74.dp),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEach { tab ->
                            val selected = currentRoute == tab.route
                            val iconScale by animateFloatAsState(
                                targetValue = if (selected) 1.08f else 1f,
                                animationSpec = tween(180), label = "navigationIconScale",
                            )
                            val itemColor by animateColorAsState(
                                targetValue = if (selected) BrandGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(180), label = "navigationIconColor",
                            )
                            val indicatorColor by animateColorAsState(
                                targetValue = if (selected) BrandGreenLight else MaterialTheme.colorScheme.surface,
                                animationSpec = tween(180), label = "navigationIndicatorColor",
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .selectable(selected = selected, role = Role.Tab) {
                                        if (!selected) {
                                            navController.navigate(tab.route) {
                                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                                launchSingleTop = true
                                                restoreState = true
                                            }
                                        }
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(indicatorColor)
                                        .padding(horizontal = 9.dp, vertical = 3.dp),
                                ) {
                                    Icon(
                                        tab.icon,
                                        contentDescription = null, // Название уже озвучивается текстом вкладки.
                                        modifier = Modifier.size(32.dp).scale(iconScale),
                                        tint = itemColor,
                                    )
                                }
                                Text(
                                    text = stringResource(tab.labelRes),
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) BrandGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { innerPadding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (showBottomBar && useNavigationRail) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 3.dp,
                    modifier = Modifier
                        .fillMaxHeight()
                        .navigationBarsPadding(),
                ) {
                    NavigationRail(containerColor = MaterialTheme.colorScheme.surface) {
                        tabs.forEach { tab ->
                            NavigationRailItem(
                                selected = currentRoute == tab.route,
                                onClick = {
                                    if (currentRoute != tab.route) {
                                        navController.navigate(tab.route) {
                                            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = { Icon(tab.icon, contentDescription = null) },
                                label = { Text(stringResource(tab.labelRes), maxLines = 1) },
                            )
                        }
                    }
                }
            }

            NavHost(
                navController = navController,
                startDestination = startDestination,
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
            // Плавный переход между разделами: короткий сдвиг + проявление.
            // 180-220 мс — достаточно, чтобы ощущалось живо, и не тормозит работу.
            enterTransition = {
                fadeIn(animationSpec = tween(durationMillis = 180)) +
                    slideInHorizontally(
                        animationSpec = tween(durationMillis = 200),
                        initialOffsetX = { full -> full / 24 },
                    )
            },
            exitTransition = {
                fadeOut(animationSpec = tween(durationMillis = 140))
            },
            popEnterTransition = {
                fadeIn(animationSpec = tween(durationMillis = 180))
            },
            popExitTransition = {
                fadeOut(animationSpec = tween(durationMillis = 140)) +
                    slideOutHorizontally(
                        animationSpec = tween(durationMillis = 180),
                        targetOffsetX = { full -> full / 24 },
                    )
            },
        ) {
            composable(Routes.LOGIN) {
                LoginScreen(
                    onOpenReference = { navController.navigate(Routes.REFERENCE) },
                    onLoggedIn = { role ->
                        val target = if (PermissionMatrix.canViewDirectorDashboard(role)) {
                            Routes.DIRECTOR
                        } else {
                            Routes.POS
                        }
                        navController.navigate(target) {
                            popUpTo(Routes.LOGIN) { inclusive = true }
                        }
                    }
                )
            }
            composable(Routes.REFERENCE) {
                ReferenceScreen(
                    onBack = {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.LOGIN) { popUpTo(0) }
                        }
                    },
                    onOpenDictionary = { navController.navigate(Routes.DICTIONARY) },
                )
            }
            composable(Routes.DICTIONARY) {
                DictionaryScreen(
                    onBack = {
                        if (!navController.popBackStack()) {
                            navController.navigate(Routes.REFERENCE) { popUpTo(0) }
                        }
                    },
                )
            }
            composable(Routes.POS) {
                PosScreen()
            }
            composable(Routes.INVENTORY) {
                InventoryScreen()
            }
            composable(Routes.RETURNS) {
                ReturnsScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.RECEIPTS) {
                ReceiptsScreen(pharmacyName = session?.pharmacy?.name)
            }
            composable(Routes.DIRECTOR) {
                DirectorScreen(
                    onOpenPos = { navController.navigate(Routes.POS) },
                    onOpenExpenses = { navController.navigate(Routes.EXPENSES) },
                    onOpenLoyaltySettings = { navController.navigate(Routes.LOYALTY_SETTINGS) },
                )
            }
            composable(Routes.LOYALTY_SETTINGS) {
                LoyaltyPolicyScreen(session = session, onBack = { navController.popBackStack() })
            }
            composable(Routes.EXPENSES) {
                ExpenseScreen(onBack = { navController.popBackStack() })
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    session = session,
                    onSignOut = {
                        sessionViewModel.signOut {
                            navController.navigate(Routes.LOGIN) { popUpTo(0) }
                        }
                    },
                )
            }
        }
        }
    }
}
