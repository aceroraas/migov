package dev.raas.migov

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state
    val id = ui.identity
    val scope = rememberCoroutineScope()

    var relayText by remember(ui.data.relayUrl) { mutableStateOf(ui.data.relayUrl) }
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var confirmReset by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) {
            val pw = password
            scope.launch { repo.exportBackup(uri, pw) }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val pw = password
            scope.launch { repo.importBackup(uri, pw) }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.Default.Settings,
                t(lang, "Ajustes", "Ajustes"),
                t(lang, "Idioma, copia de seguridad y conexión.", "Idioma, backup e conexão.")
            )
        }
        item {
            SectionCard(title = t(lang, "Idioma", "Idioma")) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = lang == "es", onClick = { repo.setLanguage("es") }, label = { Text("Español") })
                    FilterChip(selected = lang == "pt", onClick = { repo.setLanguage("pt") }, label = { Text("Português (BR)") })
                }
            }
        }
        item {
            SectionCard(title = t(lang, "Este dispositivo", "Este aparelho")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(id?.name ?: "?", size = 44.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            "${id?.name ?: "—"} · ${roleName(lang, id?.role ?: "")}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (st != null) {
                            Text(st.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Spacer(Modifier.padding(top = 4.dp))
                InfoRow(t(lang, "País", "País"), st?.name ?: "—")
            }
        }
        item {
            SectionCard(title = t(lang, "Copia de seguridad", "Backup")) {
                Text(
                    t(lang, "Opcional. ZIP cifrado con tu contraseña (mín. 4 caracteres).", "Opcional. ZIP criptografado com sua senha (mín. 4 caracteres)."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.padding(top = 4.dp))
                Field(t(lang, "Contraseña", "Senha"), password, { password = it })
                ErrorLine(localError)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Button(onClick = {
                        localError = null
                        if (password.length < 4) localError = errorText(lang, "weak_password")
                        else exportLauncher.launch("migov-backup-${System.currentTimeMillis() / 1000}.zip")
                    }) { Text(t(lang, "Exportar", "Exportar")) }
                    OutlinedButton(onClick = {
                        localError = null
                        if (password.length < 4) localError = errorText(lang, "weak_password")
                        else importLauncher.launch(arrayOf("*/*"))
                    }) { Text(t(lang, "Restaurar", "Restaurar")) }
                }
                Text(
                    t(lang, "Restaurar reemplaza los datos de este dispositivo.", "Restaurar substitui os dados deste aparelho."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        item {
            SectionCard(title = t(lang, "Conexión", "Conexão")) {
                InfoRow(t(lang, "Estado", "Estado"), when (ui.relayStatus) {
                    RelayStatus.ONLINE -> t(lang, "En línea", "Online")
                    RelayStatus.OFFLINE -> t(lang, "Caído / sin respuesta", "Fora do ar / sem resposta")
                    RelayStatus.UNKNOWN -> t(lang, "Comprobando…", "Verificando…")
                })
                Field(t(lang, "URL del relay", "URL do relay"), relayText, { relayText = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        localError = null
                        repo.setRelayUrl(relayText)
                    }) { Text(t(lang, "Guardar", "Salvar")) }
                    OutlinedButton(onClick = { repo.refresh() }) { Text(t(lang, "Probar", "Testar")) }
                }
            }
        }
        item {
            Text(
                "MIGOV ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)
            )
        }
        item {
            SectionCard(title = t(lang, "Zona peligrosa", "Zona de perigo")) {
                OutlinedButton(onClick = { confirmReset = true }, modifier = Modifier.fillMaxWidth()) {
                    Text(t(lang, "Restablecer este dispositivo", "Redefinir este aparelho"))
                }
            }
        }
    }

    if (confirmReset) {
        ConfirmDialog(
            title = t(lang, "¿Restablecer este dispositivo?", "Redefinir este aparelho?"),
            message = t(lang, "Se borrarán los datos, las claves y la identidad locales. Si tienes una copia ZIP podrás restaurarla; si no, tendrás que pedir una nueva invitación.", "Os dados, as chaves e a identidade locais serão apagados. Se tiver um backup ZIP poderá restaurá-lo; se não, precisará pedir um novo convite."),
            lang = lang,
            onDismiss = { confirmReset = false },
            onConfirm = { repo.resetDevice() }
        )
    }
}
