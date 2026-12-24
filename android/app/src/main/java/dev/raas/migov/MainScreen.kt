package dev.raas.migov

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

data class TabSpec(val id: String, val label: String, val icon: ImageVector)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val me = st.members.firstOrNull { it.deviceId == ui.identity?.deviceId }
    val role = me?.role ?: ui.identity?.role ?: Roles.OBSERVER

    val tabs = buildList {
        add(TabSpec("home", t(lang, "Inicio", "Início"), Icons.Default.Home))
        add(TabSpec("jobs", t(lang, "Trabajos", "Trabalhos"), Icons.Default.Build))
        add(TabSpec("fines", t(lang, "Multas", "Multas"), Icons.Default.Warning))
        add(TabSpec("payments", t(lang, "Pagos", "Pagamentos"), Icons.AutoMirrored.Filled.Send))
        add(TabSpec("transfers", t(lang, "Transferir", "Transferir"), Icons.Default.SwapHoriz))
        if (role == Roles.BANK) add(TabSpec("bank", t(lang, "Banco", "Banco"), Icons.Default.AccountBalance))
        if (role == Roles.GOVERNMENT) add(TabSpec("gov", t(lang, "Gobierno", "Governo"), Icons.Default.AccountBalanceWallet))
        add(TabSpec("members", t(lang, "Miembros", "Membros"), Icons.Default.Groups))
        add(TabSpec("ledger", t(lang, "Historial", "Histórico"), Icons.AutoMirrored.Filled.List))
        add(TabSpec("settings", t(lang, "Ajustes", "Ajustes"), Icons.Default.Settings))
    }
    var selectedId by rememberSaveable { mutableStateOf("home") }
    LaunchedEffect(role) {
        if (tabs.none { it.id == selectedId }) selectedId = "home"
    }
    val selectedIndex = tabs.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)

    LaunchedEffect(ui.flash, ui.flashOk) {
        if (ui.flash != null && ui.flashOk) {
            delay(3500)
            repo.clearFlash()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BrandMark(size = 34.dp)
                        androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                        Column {
                            Text(
                                st.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                roleName(lang, role),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                actions = {}
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (ui.syncing) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
            if (ui.relayStatus == RelayStatus.OFFLINE) OfflineBanner(lang)
            if (ui.flash != null) FlashBanner(ui.flash, ui.flashOk, lang) { repo.clearFlash() }
            if (ui.lastError != null && ui.lastError != "server_down" && ui.flash == null) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        errorText(lang, ui.lastError),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
            ScrollableTabRow(
                selectedTabIndex = selectedIndex,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                edgePadding = 8.dp
            ) {
                tabs.forEachIndexed { index, tab ->
                    val selected = index == selectedIndex
                    Tab(
                        selected = selected,
                        onClick = { selectedId = tab.id },
                        selectedContentColor = MaterialTheme.colorScheme.primary,
                        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        icon = { Icon(tab.icon, contentDescription = null, modifier = Modifier.size(20.dp)) },
                        text = {
                            Text(
                                tab.label,
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (selectedId) {
                    "home" -> HomeScreen(ui, lang)
                    "jobs" -> JobsScreen(ui, repo, lang)
                    "fines" -> FinesScreen(ui, repo, lang)
                    "payments" -> PaymentsScreen(ui, repo, lang)
                    "transfers" -> TransfersScreen(ui, repo, lang)
                    "bank" -> BankScreen(ui, repo, lang)
                    "gov" -> GovernmentScreen(ui, repo, lang)
                    "members" -> MembersScreen(ui, repo, lang)
                    "ledger" -> LedgerScreen(ui, lang)
                    "settings" -> SettingsScreen(ui, repo, lang)
                    else -> HomeScreen(ui, lang)
                }
            }
        }
    }
}
