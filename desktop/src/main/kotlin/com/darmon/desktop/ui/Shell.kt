package com.darmon.desktop.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.darmon.desktop.AppState
import com.darmon.desktop.DataSource
import com.darmon.desktop.Stage
import com.darmon.desktop.Tab

/** Корневой экран: вход → рабочая часть. Сервер задаётся сборкой, не UI. */
@Composable
fun RootScreen(state: AppState) {
    when (state.stage) {
        Stage.LOGIN -> LoginScreen(state)
        Stage.READY -> MainShell(state)
    }
}

@Composable
private fun MainShell(state: AppState) {
    val session = state.session ?: return

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxWidth < 1080.dp

        Column(Modifier.fillMaxSize()) {
            // ---------- верхняя полоса ----------
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = if (compact) 14.dp else 22.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(8.dp)
                        .height(34.dp)
                        .background(
                            Brush.verticalGradient(listOf(BrandGreen, AccentBlue)),
                            MaterialTheme.shapes.small,
                        ),
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.width(if (compact) 180.dp else 238.dp)) {
                    Text(
                        "ДОРУХОНА",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        session.org.ifBlank { Texts.t(state.lang, "app.org_fallback") },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                if (session.pharmacies.size > 1) {
                    Text(
                        Texts.t(state.lang, "app.branch") + if (compact) "" else ":",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        session.pharmacies.take(if (compact) 2 else 4).forEach { pharmacy ->
                            val selected = pharmacy.id == state.pharmacyId
                            TextButton(onClick = { state.selectPharmacy(pharmacy.id) }) {
                                Text(
                                    pharmacy.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.weight(1f))

                AnimatedVisibility(
                    visible = state.gatewayNote != null && !compact,
                    enter = fadeIn(),
                    exit = fadeOut(),
                ) {
                    Text(
                        state.gatewayNote.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentAmber,
                        maxLines = 1,
                    )
                }
                if (state.busy) {
                    Spacer(Modifier.width(10.dp))
                    CircularProgressIndicator(
                        modifier = Modifier.width(17.dp).height(17.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (!compact) {
                    Spacer(Modifier.width(12.dp))
                    Badge(
                        text = if (state.dataSource == DataSource.CLOUDFLARE) "Cloudflare · cache" else "Supabase · direct",
                        background = if (state.dataSource == DataSource.CLOUDFLARE) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        foreground = if (state.dataSource == DataSource.CLOUDFLARE) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${state.sinceLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { state.refresh() }, enabled = !state.busy) {
                    Icon(
                        Icons.Filled.Refresh,
                        contentDescription = Texts.t(state.lang, "app.refresh"),
                    )
                }
                // Язык ТҶ/РУ — компактной кнопкой в шапке, как в мобильной версии.
                TextButton(onClick = state::toggleLanguage) {
                    Text(
                        state.lang.shortLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = state::toggleTheme) {
                    Icon(
                        imageVector = if (state.themeMode == ThemeMode.DARK) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                        contentDescription = if (state.themeMode == ThemeMode.DARK) {
                            Texts.t(state.lang, "app.theme_light")
                        } else {
                            Texts.t(state.lang, "app.theme_dark")
                        },
                    )
                }
                Spacer(Modifier.width(6.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        session.staff.fullName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        state.roleTitle(session.staff.role),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))

            Row(Modifier.fillMaxSize()) {
                // ---------- левое меню ----------
                Column(
                    modifier = Modifier
                        .width(if (compact) 156.dp else 204.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(vertical = 14.dp, horizontal = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        Texts.t(state.lang, "app.sections"),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Bold,
                    )
                    Tab.entries.forEach { tab ->
                        NavItem(
                            title = state.tabTitle(tab),
                            selected = state.tab == tab,
                            onClick = { state.tab = tab },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (!compact) {
                        Text(
                            Texts.t(state.lang, "app.shortcuts_hint"),
                            modifier = Modifier.padding(horizontal = 12.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { state.signOut() },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            Texts.t(state.lang, "app.sign_out"),
                            style = MaterialTheme.typography.labelMedium,
                            color = AccentRed,
                        )
                    }
                }

                VerticalDivider(
                    modifier = Modifier.fillMaxHeight().width(1.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                )

                // ---------- содержимое ----------
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(if (compact) 10.dp else 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    state.error?.let { ErrorBanner(it) }
                    state.message?.let { SuccessBanner(it) }

                    AnimatedContent(
                        targetState = state.tab,
                        modifier = Modifier.fillMaxSize(),
                        transitionSpec = {
                            (fadeIn() + slideInHorizontally { it / 12 }) togetherWith
                                (fadeOut() + slideOutHorizontally { -it / 12 })
                        },
                        label = "desktop-tab-transition",
                    ) { selectedTab ->
                        when (selectedTab) {
                            Tab.DASHBOARD -> DashboardScreen(state)
                            Tab.SALES -> if (state.showShiftReports) {
                                // Отчёты по сменам — отдельный подэкран «Продаж»,
                                // чтобы не загромождать основной список чеков.
                                androidx.compose.foundation.layout.Column {
                                    androidx.compose.material3.TextButton(
                                        onClick = { state.closeShiftTab() },
                                    ) {
                                        androidx.compose.material3.Text(
                                            "← " + Texts.t(state.lang, "sales.title"),
                                        )
                                    }
                                    ShiftReportScreen(state)
                                }
                            } else {
                                SalesScreen(state)
                            }
                            Tab.STOCK -> StockScreen(state)
                            Tab.STAFF -> StaffScreen(state)
                            Tab.SETTINGS -> SettingsScreen(state)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavItem(title: String, selected: Boolean, onClick: () -> Unit) {
    val background by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        label = "nav-background",
    )
    val foreground by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
        else MaterialTheme.colorScheme.onSurface,
        label = "nav-foreground",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(background, MaterialTheme.shapes.medium),
        contentAlignment = Alignment.CenterStart,
    ) {
        TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(
                title,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                color = foreground,
            )
        }
    }
}

/** Должность по коду роли. Язык берётся из состояния приложения. */
fun roleTitle(lang: Lang, role: String): String = Texts.role(lang, role)

/** Совместимость: старые вызовы без языка показывают таджикский. */
fun roleTitle(role: String): String = Texts.role(Lang.TG, role)
