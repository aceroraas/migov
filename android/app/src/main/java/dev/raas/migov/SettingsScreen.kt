package dev.raas.migov

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject

private enum class SettingsSection(val id: String, val icon: ImageVector) {
    LANGUAGE("language", Icons.Default.Language),
    DEVICE("device", Icons.Default.PhoneAndroid),
    APPROVAL("approval", Icons.Default.Security),
    SYNC("sync", Icons.Default.Sync),
    GUIDES("guides", Icons.Default.MenuBook),
    BACKUP("backup", Icons.Default.Backup),
    CONNECTION("connection", Icons.Default.Wifi),
    UPDATES("updates", Icons.Default.SystemUpdate),
    DANGER("danger", Icons.Default.DeleteForever)
}

@Composable
fun SettingsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state
    val id = ui.identity
    val meRole = st?.members?.firstOrNull { it.deviceId == id?.deviceId && it.active }?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(meRole, "settings")) return

    val allowedSections = remember(meRole) {
        when (meRole) {
            // Minors cannot approve changes, manage backup/relay or reset this device.
            Roles.MINOR -> listOf(SettingsSection.LANGUAGE, SettingsSection.DEVICE, SettingsSection.GUIDES)
            else -> SettingsSection.values().toList()
        }
    }
    var sectionId by remember { mutableStateOf<String?>(null) }
    val section = allowedSections.firstOrNull { it.id == sectionId }
    BackHandler(enabled = section != null) { sectionId = null }

    if (section == null) {
        SettingsHub(
            ui = ui,
            lang = lang,
            role = meRole,
            allowedSections = allowedSections,
            onOpen = { sectionId = it.id }
        )
        return
    }

    val onBack = { sectionId = null }
    when (section) {
        SettingsSection.LANGUAGE -> SettingsLanguageScreen(lang, repo, onBack)
        SettingsSection.DEVICE -> SettingsDeviceScreen(ui, repo, lang, role = meRole, onBack = onBack)
        SettingsSection.APPROVAL -> SettingsApprovalScreen(ui, repo, lang, onBack)
        SettingsSection.SYNC -> SettingsSyncScreen(ui, repo, lang, role = meRole, onBack = onBack)
        SettingsSection.GUIDES -> SettingsGuidesScreen(repo, lang, onBack)
        SettingsSection.BACKUP -> SettingsBackupScreen(repo, lang, onBack)
        SettingsSection.CONNECTION -> SettingsConnectionScreen(ui, repo, lang, onBack)
        SettingsSection.UPDATES -> SettingsUpdatesScreen(ui, repo, lang, role = meRole, onBack = onBack)
        SettingsSection.DANGER -> SettingsDangerScreen(ui, repo, lang, onBack)
    }
}

@Composable
private fun SettingsMenuLabel(lang: String, text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp, start = 4.dp)
    )
}

@Composable
private fun SettingsHub(
    ui: UiState,
    lang: String,
    role: String,
    allowedSections: List<SettingsSection>,
    onOpen: (SettingsSection) -> Unit
) {
    fun allows(section: SettingsSection) = section in allowedSections
    val st = ui.state
    val id = ui.identity
    val bankMember = st?.members?.firstOrNull { it.role == Roles.BANK && it.active }
    val relayLabel = when (ui.relayStatus) {
        RelayStatus.ONLINE -> t(lang, "En línea", "Online")
        RelayStatus.OFFLINE -> t(lang, "Servidor caído", "Servidor fora do ar")
        RelayStatus.UNKNOWN -> t(lang, "Comprobando…", "Verificando…")
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            ModuleHeader(
                Icons.Default.Settings,
                t(lang, "Ajustes", "Ajustes"),
                t(lang, "Tu perfil, seguridad, datos y conexión.", "Seu perfil, segurança, dados e conexão.")
            )
        }
        item {
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(id?.name ?: "?", size = 48.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            id?.name ?: "—",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            listOfNotNull(
                                st?.name,
                                roleName(lang, role),
                                if (Roles.isReadOnly(role)) t(lang, "solo lectura", "somente leitura") else null
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        relayLabel,
                        if (ui.relayStatus == RelayStatus.ONLINE) Tone.SUCCESS else if (ui.relayStatus == RelayStatus.OFFLINE) Tone.DANGER else Tone.NEUTRAL
                    )
                }
            }
        }

        item { SettingsMenuLabel(lang, t(lang, "Cuenta y seguridad", "Conta e segurança")) }
        if (allows(SettingsSection.DEVICE)) item {
            ActionRow(
                icon = SettingsSection.DEVICE.icon,
                title = t(lang, "Este dispositivo", "Este aparelho"),
                subtitle = if (role == Roles.MINOR) {
                    t(lang, "Tu foto, perfil y recuperación", "Sua foto, perfil e recuperação")
                } else {
                    roleName(lang, role) + " · " + t(lang, "rol, permisos y recuperación", "papel, permissões e recuperação")
                },
                onClick = { onOpen(SettingsSection.DEVICE) }
            )
        }
        if (allows(SettingsSection.APPROVAL)) item {
            ActionRow(
                icon = SettingsSection.APPROVAL.icon,
                title = t(lang, "Aprobación de cambios", "Aprovação de mudanças"),
                subtitle = approvalModeSummary(lang, ui.data.approvalMode),
                onClick = { onOpen(SettingsSection.APPROVAL) }
            )
        }
        if (allows(SettingsSection.SYNC) && role == Roles.GOVERNMENT && st != null) {
            item {
                ActionRow(
                    icon = SettingsSection.SYNC.icon,
                    title = t(lang, "Sincronizar datos", "Sincronizar dados"),
                    subtitle = if (ui.data.pendingSyncPeerId.isNotBlank()) {
                        t(lang, "Esperando respuesta del Banco…", "Aguardando resposta do Banco…")
                    } else if (bankMember == null) {
                        t(lang, "Sin miembro Banco activo", "Sem membro Banco ativo")
                    } else {
                        t(lang, "Pedir al Banco su estado actual firmado", "Pedir ao Banco seu estado atual assinado")
                    },
                    onClick = { onOpen(SettingsSection.SYNC) },
                    enabled = bankMember != null || ui.data.pendingSyncPeerId.isNotBlank()
                )
            }
        }

        item { SettingsMenuLabel(lang, t(lang, "Preferencias y datos", "Preferências e dados")) }
        if (allows(SettingsSection.LANGUAGE)) item {
            ActionRow(
                icon = SettingsSection.LANGUAGE.icon,
                title = t(lang, "Idioma", "Idioma"),
                subtitle = if (lang == "pt") "Português (BR)" else "Español",
                onClick = { onOpen(SettingsSection.LANGUAGE) }
            )
        }
        if (allows(SettingsSection.GUIDES)) item {
            ActionRow(
                icon = SettingsSection.GUIDES.icon,
                title = t(lang, "Guías", "Guias"),
                subtitle = t(lang, "Volver a mostrar las guías de primera vez", "Mostrar novamente os guias de primeira vez"),
                onClick = { onOpen(SettingsSection.GUIDES) }
            )
        }
        if (allows(SettingsSection.BACKUP)) item {
            ActionRow(
                icon = SettingsSection.BACKUP.icon,
                title = t(lang, "Copia de seguridad", "Backup"),
                subtitle = t(lang, "Exportar o restaurar un ZIP cifrado", "Exportar ou restaurar um ZIP criptografado"),
                onClick = { onOpen(SettingsSection.BACKUP) }
            )
        }
        if (allows(SettingsSection.CONNECTION)) item {
            ActionRow(
                icon = SettingsSection.CONNECTION.icon,
                title = t(lang, "Conexión", "Conexão"),
                subtitle = relayLabel + " · " + t(lang, "URL del relay", "URL do relay"),
                onClick = { onOpen(SettingsSection.CONNECTION) },
                tone = if (ui.relayStatus == RelayStatus.OFFLINE) Tone.DANGER else Tone.PRIMARY
            )
        }

        if (allows(SettingsSection.UPDATES)) item {
            val approved = st?.approvedUpdate
            val currentCode = UpdateManager.currentVersionCode(LocalContext.current)
            val subtitle = when {
                approved == null -> "MIGOV ${ui.identity?.let { BuildConfig.VERSION_NAME } ?: ""} · " + t(lang, "sin actualización anunciada", "sem atualização anunciada")
                currentCode >= approved.versionCode -> t(lang, "Versión ${approved.versionName} instalada", "Versão ${approved.versionName} instalada")
                else -> t(lang, "Actualización ${approved.versionName} anunciada por Gobierno", "Atualização ${approved.versionName} anunciada pelo Governo")
            }
            ActionRow(
                icon = SettingsSection.UPDATES.icon,
                title = t(lang, "Actualizaciones", "Atualizações"),
                subtitle = subtitle,
                onClick = { onOpen(SettingsSection.UPDATES) },
                tone = if (approved != null && currentCode < approved.versionCode) Tone.WARNING else Tone.PRIMARY
            )
        }

        if (allows(SettingsSection.DANGER)) {
            item { SettingsMenuLabel(lang, t(lang, "Zona peligrosa", "Zona de perigo")) }
            item {
                ActionRow(
                    icon = SettingsSection.DANGER.icon,
                    title = t(lang, "Restablecer este dispositivo", "Redefinir este aparelho"),
                    subtitle = t(lang, "Borra datos, claves e identidad locales", "Apaga dados, chaves e identidade locais"),
                    onClick = { onOpen(SettingsSection.DANGER) },
                    tone = Tone.DANGER
                )
            }
        }
        item {
            Text(
                "MIGOV ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp)
            )
        }
    }
}

private fun approvalModeSummary(lang: String, mode: String): String = when (mode) {
    "PIN" -> t(lang, "Impacto + PIN en cada cambio", "Impacto + PIN em cada mudança")
    "AUTO" -> t(lang, "Permitir automáticamente", "Permitir automaticamente")
    else -> t(lang, "Confirmar con impacto", "Confirmar com impacto")
}

@Composable
private fun SettingsLanguageScreen(lang: String, repo: Repository, onBack: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Language,
                t(lang, "Idioma", "Idioma"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Español o portugués de Brasil.", "Espanhol ou português do Brasil.")
            )
        }
        item {
            SectionCard(title = t(lang, "Idioma de la app", "Idioma do app")) {
                Text(
                    t(lang, "El cambio se aplica de inmediato en todas las pantallas de este dispositivo.", "A mudança vale na hora em todas as telas deste aparelho."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = lang == "es", onClick = { repo.setLanguage("es") }, label = { Text("Español") })
                    FilterChip(selected = lang == "pt", onClick = { repo.setLanguage("pt") }, label = { Text("Português (BR)") })
                }
            }
        }
    }
}

@Composable
private fun SettingsDeviceScreen(ui: UiState, repo: Repository, lang: String, role: String, onBack: () -> Unit) {
    val st = ui.state
    val id = ui.identity
    val me = st?.members?.firstOrNull { it.deviceId == id?.deviceId }
    val context = LocalContext.current
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            loadAvatarBase64(context, uri)?.let { b64 ->
                repo.proposeChange(
                    type = "member.avatar",
                    payload = jsonObj("avatar" to b64.take(20000)),
                    title = t(lang, "Cambiar tu foto", "Trocar sua foto"),
                    impacts = listOf(
                        t(lang, "Tu foto de perfil se actualiza y se comparte con la familia.", "Sua foto de perfil é atualizada e compartilhada com a família."),
                        t(lang, "Solo cambia la foto; no toca saldos, roles ni permisos.", "Só muda a foto; não toca saldos, papéis nem permissões.")
                    ),
                    confirmLabel = t(lang, "Guardar foto", "Salvar foto")
                )
            }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.PhoneAndroid,
                t(lang, "Este dispositivo", "Este aparelho"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Identidad local y permisos de tu rol.", "Identidade local e permissões do seu papel.")
            )
        }
        item {
            SectionCard(title = t(lang, "Perfil", "Perfil")) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(me?.name ?: id?.name ?: "?", me?.avatar.orEmpty(), size = 60.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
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
                if (role != Roles.OBSERVER && me != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        t(lang, "Tu foto se muestra en Inicio y en las listas de la familia.", "Sua foto aparece no Início e nas listas da família."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(onClick = { photoLauncher.launch("image/*") }) {
                            Text(if (me.avatar.isBlank()) t(lang, "Poner foto", "Colocar foto") else t(lang, "Cambiar foto", "Trocar foto"))
                        }
                        if (me.avatar.isNotBlank()) {
                            OutlinedButton(onClick = {
                                repo.proposeChange(
                                    type = "member.avatar",
                                    payload = jsonObj("avatar" to ""),
                                    title = t(lang, "Quitar tu foto", "Remover sua foto"),
                                    impacts = listOf(t(lang, "Tu foto de perfil se elimina; el resto de tus datos no cambia.", "Sua foto de perfil é removida; o resto dos seus dados não muda.")),
                                    confirmLabel = t(lang, "Quitar foto", "Remover foto")
                                )
                            }) {
                                Text(t(lang, "Quitar foto", "Remover foto"))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                InfoRow(t(lang, "País", "País"), st?.name ?: "—")
                InfoRow(
                    t(lang, "Rol", "Papel"),
                    (if (me != null) memberRoleName(lang, me) else roleName(lang, id?.role ?: "")) + if (Roles.isReadOnly(id?.role ?: "")) " · " + t(lang, "solo lectura", "somente leitura") else ""
                )
                if (st != null) {
                    val me = st.members.firstOrNull { it.deviceId == id?.deviceId }
                    if (me != null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when (me.role) {
                                Roles.GOVERNMENT -> t(
                                    lang,
                                    "Como Gobierno ves y operas todos los módulos. Puedes editar fichas y cambiar roles (nunca el de un menor; siempre queda 1 o 2 Gobiernos).",
                                    "Como Governo você vê e opera todos os módulos. Pode editar fichas e mudar papéis (nunca o de um menor; sempre fica 1 ou 2 Governos)."
                                )
                                Roles.BANK -> t(
                                    lang,
                                    "Como Banco ves Saldos, Caja (caja real, tasa, presupuesto, cierre, métodos de pago y liquidación), Nómina, Pagos (agrupados por menor; apruebas y pagas en un paso) y Transferencias por ejecutar, además de Ajustes del dispositivo. No ves multas, miembros ni Gobierno.",
                                    "Como Banco você vê Saldos, Caixa (caixa real, taxa, orçamento, fechamento, métodos de pagamento e liquidação), Folha, Pagamentos (agrupados por menor; você aprova e paga em um passo) e Transferências por executar, além de Ajustes do aparelho. Não vê multas, membros nem Governo."
                                )
                                Roles.OBSERVER -> t(
                                    lang,
                                    "Como Observador solo lees y auditas: Inicio, Miembros, Historial y Ajustes, sin botones de acción.",
                                    "Como Observador você só lê e audita: Início, Membros, Histórico e Ajustes, sem botões de ação."
                                )
                                else -> t(
                                    lang,
                                    "Como Menor ves tu saldo, tus multas, pedir pago, trabajos y transferencias; tu rol no cambia hasta la mayoría de edad.",
                                    "Como Menor você vê seu saldo, suas multas, pedir pagamento, trabalhos e transferências; seu papel não muda até a maioridade."
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            SectionCard(title = t(lang, "Recuperar acceso", "Recuperar acesso")) {
                NoticeTip(
                    t(
                        lang,
                        "Si pierdes el acceso a este miembro (o cambias de teléfono), pide a Gobierno un código de recuperación (24 h, un solo uso) y escanéalo en Acceder → Recuperar cuenta. Los datos se descargan solos; conservas rol, saldos e historial y el dispositivo anterior queda fuera.",
                        "Se perder o acesso deste membro (ou trocar de aparelho), peça a Governo um código de recuperação (24 h, uso único) e escaneie em Acessar → Recuperar conta. Os dados baixam sozinhos; você mantém papel, saldos e histórico e o aparelho anterior fica fora."
                    )
                )
                if (st != null && role == Roles.GOVERNMENT) {
                    Spacer(Modifier.height(6.dp))
                    NoticeTip(
                        t(
                            lang,
                            "El código de recuperación de otros miembros se genera en Miembros → ficha del miembro → Dar código de recuperación. Para recuperar tu propia cuenta, pídelo al otro miembro de Gobierno (si existe).",
                            "O código de recuperação de outros membros é gerado em Membros → ficha do membro → Dar código de recuperação. Para recuperar sua própria conta, peça ao outro membro do Governo (se existir)."
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingsApprovalScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Security,
                t(lang, "Aprobación de cambios", "Aprovação de mudanças"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Cómo confirmas las acciones en este dispositivo.", "Como você confirma as ações neste aparelho.")
            )
        }
        item {
            SectionCard(title = t(lang, "Política local", "Política local")) {
                Text(
                    t(
                        lang,
                        "Antes de cada cambio ves una hoja con su impacto (qué cambia, qué no y si queda firmado). Elige cómo confirmar en este dispositivo:",
                        "Antes de cada mudança você vê uma folha com o impacto (o que muda, o que não muda e se fica assinado). Escolha como confirmar neste aparelho:"
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                listOf(
                    Triple(
                        "CONFIRM",
                        t(lang, "Confirmar con impacto", "Confirmar com impacto"),
                        t(lang, "Muestra el impacto y confirmas con un toque. Recomendado para uso normal.", "Mostra o impacto e confirma com um toque. Recomendado para uso normal.")
                    ),
                    Triple(
                        "PIN",
                        t(lang, "Impacto + PIN aprobatorio", "Impacto + PIN de aprovação"),
                        t(lang, "Además de revisar el impacto, pide tu PIN local en cada cambio.", "Além de revisar o impacto, pede seu PIN local em cada mudança.")
                    ),
                    Triple(
                        "AUTO",
                        t(lang, "Permitir automáticamente", "Permitir automaticamente"),
                        t(lang, "Aplica los cambios de bajo impacto sin preguntar. Las acciones importantes igual piden PIN.", "Aplica mudanças de baixo impacto sem perguntar. As ações importantes continuam pedindo PIN.")
                    )
                ).forEach { (mode, title, desc) ->
                    val active = ui.data.approvalMode == mode
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        border = BorderStroke(
                            1.dp,
                            if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { repo.setApprovalMode(mode) }
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (active) StatusPill(t(lang, "Activo", "Ativo"), Tone.PRIMARY)
                        }
                    }
                }
            }
        }
        item {
            SectionCard(title = t(lang, "PIN obligatorio", "PIN obrigatório")) {
                NoticeTip(
                    t(
                        lang,
                        "Las acciones importantes siempre piden tu PIN aunque elijas 'Permitir': publicar trabajos, aprobar/validar/pagar pagos, aprobar el presupuesto, mover caja, cambiar tasa o roles, recuperar miembros, liquidar cuentas y crear invitaciones o códigos de recuperación.",
                        "As ações importantes sempre pedem seu PIN mesmo que você escolha 'Permitir': publicar trabalhos, aprovar/validar/pagar pagamentos, aprovar o orçamento, movimentar caixa, mudar taxa ou papéis, recuperar membros, liquidar contas e criar convites ou códigos de recuperação."
                    )
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t(
                        lang,
                        "Con 5 intentos fallidos el PIN se bloquea 60 s. Con 2 Gobiernos, los cambios sensibles muestran un aviso de revisión del otro miembro.",
                        "Com 5 tentativas falhas o PIN fica bloqueado 60 s. Com 2 Governos, mudanças sensíveis mostram um aviso de revisão do outro membro."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsSyncScreen(ui: UiState, repo: Repository, lang: String, role: String, onBack: () -> Unit) {
    val st = ui.state
    val bankMember = st?.members?.firstOrNull { it.role == Roles.BANK && it.active }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Sync,
                t(lang, "Sincronizar datos", "Sincronizar dados"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Reparar un estado desfasado entre dispositivos.", "Reparar um estado defasado entre aparelhos.")
            )
        }
        if (role == Roles.GOVERNMENT && st != null) {
            item {
                SectionCard(title = t(lang, "Estado del país", "Estado do país")) {
                    Text(
                        t(
                            lang,
                            "Si un dispositivo quedó con datos viejos (por ejemplo, por una actualización), Gobierno puede pedir al Banco su estado actual firmado. Solo se acepta la respuesta del Banco solicitado y para esta petición; úsalo sin otros cambios en curso.",
                            "Se um aparelho ficou com dados antigos (por exemplo, por uma atualização), o Governo pode pedir ao Banco seu estado atual assinado. Só se aceita a resposta do Banco solicitado e para esta solicitação; use sem outras mudanças em andamento."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (ui.data.pendingSyncPeerId.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        NoticeTip(t(lang, "Solicitud enviada al Banco; esperando respuesta…", "Solicitação enviada ao Banco; aguardando resposta…"))
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { repo.requestStateSyncFromBank() },
                        enabled = bankMember != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(t(lang, "Pedir estado actual al Banco", "Pedir estado atual ao Banco"))
                    }
                    if (bankMember == null) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t(lang, "No hay un miembro Banco activo.", "Não há um membro Banco ativo."),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
        item {
            SectionCard(title = t(lang, "Sincronización automática", "Sincronização automática")) {
                NoticeTip(
                    t(
                        lang,
                        "MIGOV sincroniza solo en segundo plano (servicio en primer plano + respaldo periódico) aunque la app esté cerrada o bloqueada por PIN. Si el servidor no responde, los cambios quedan pendientes y se reenvían al volver.",
                        "O MIGOV sincroniza sozinho em segundo plano (serviço em primeiro plano + reserva periódica) mesmo com o app fechado ou bloqueado por PIN. Se o servidor não responder, as mudanças ficam pendentes e são reenviadas ao voltar."
                    )
                )
                Spacer(Modifier.height(6.dp))
                InfoRow(t(lang, "Cambios pendientes de enviar", "Mudanças pendentes de envio"), ui.pendingOutboxCount.toString())
            }
        }
        if (role != Roles.GOVERNMENT) {
            item {
                NoticeTip(
                    t(
                        lang,
                        "Solo Gobierno puede pedir la reparación del estado del país al Banco.",
                        "Só o Governo pode pedir a reparação do estado do país ao Banco."
                    )
                )
            }
        }
    }
}

@Composable
private fun SettingsGuidesScreen(repo: Repository, lang: String, onBack: () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.MenuBook,
                t(lang, "Guías", "Guias"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Ayuda de primera vez por módulo.", "Ajuda de primeira vez por módulo.")
            )
        }
        item {
            SectionCard(title = t(lang, "Guías de primera vez", "Guias de primeira vez")) {
                Text(
                    t(
                        lang,
                        "Cada módulo tiene una guía de primera vez y un botón de ayuda (?) en la cabecera. Puedes volver a mostrar todas las guías de primera vez.",
                        "Cada módulo tem um guia de primeira vez e um botão de ajuda (?) no cabeçalho. Você pode mostrar novamente todos os guias de primeira vez."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { repo.resetGuides() }, modifier = Modifier.fillMaxWidth()) {
                    Text(t(lang, "Ver guías de nuevo", "Ver guias novamente"))
                }
            }
        }
    }
}

@Composable
private fun SettingsBackupScreen(repo: Repository, lang: String, onBack: () -> Unit) {
    var password by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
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
            SubScreenHeader(
                Icons.Default.Backup,
                t(lang, "Copia de seguridad", "Backup"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "ZIP cifrado con tu contraseña.", "ZIP criptografado com sua senha.")
            )
        }
        item {
            SectionCard(title = t(lang, "Exportar o restaurar", "Exportar ou restaurar")) {
                Text(
                    t(lang, "Opcional. ZIP cifrado con tu contraseña (mín. 4 caracteres).", "Opcional. ZIP criptografado com sua senha (mín. 4 caracteres)."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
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
                Spacer(Modifier.height(6.dp))
                Text(
                    t(lang, "Restaurar reemplaza los datos de este dispositivo.", "Restaurar substitui os dados deste aparelho."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsConnectionScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    var relayText by remember(ui.data.relayUrl) { mutableStateOf(ui.data.relayUrl) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.Wifi,
                t(lang, "Conexión", "Conexão"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Estado del relay y dirección configurada.", "Estado do relay e endereço configurado.")
            )
        }
        item {
            SectionCard(title = t(lang, "Relay", "Relay")) {
                InfoRow(t(lang, "Estado", "Estado"), when (ui.relayStatus) {
                    RelayStatus.ONLINE -> t(lang, "En línea", "Online")
                    RelayStatus.OFFLINE -> t(lang, "Caído / sin respuesta", "Fora do ar / sem resposta")
                    RelayStatus.UNKNOWN -> t(lang, "Comprobando…", "Verificando…")
                })
                InfoRow(t(lang, "Cambios pendientes", "Mudanças pendentes"), ui.pendingOutboxCount.toString())
                Spacer(Modifier.height(4.dp))
                Field(t(lang, "URL del relay", "URL do relay"), relayText, { relayText = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { repo.setRelayUrl(relayText) }) { Text(t(lang, "Guardar", "Salvar")) }
                    OutlinedButton(onClick = { repo.refresh() }) { Text(t(lang, "Probar", "Testar")) }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    t(lang, "Por defecto: https://migov.raasdev.xyz. En red local también se permite http://.", "Por padrão: https://migov.raasdev.xyz. Em rede local também é permitido http://."),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

private fun updateStatusLabel(lang: String, status: String): String = when (status) {
    "INSTALLED" -> t(lang, "Instalada", "Instalada")
    "READY" -> t(lang, "Lista para instalar", "Pronta para instalar")
    "DOWNLOADING" -> t(lang, "Descargando", "Baixando")
    "FAILED" -> t(lang, "Falló", "Falhou")
    else -> status
}

@Composable
private fun SettingsUpdatesScreen(ui: UiState, repo: Repository, lang: String, role: String, onBack: () -> Unit) {
    val st = ui.state
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentCode = remember { UpdateManager.currentVersionCode(context) }
    val currentName = remember { UpdateManager.currentVersionName(context) }
    val approved = st?.approvedUpdate
    val isGov = role == Roles.GOVERNMENT
    var checking by remember { mutableStateOf(false) }
    var latest by remember { mutableStateOf<GithubUpdate?>(null) }
    var checkError by remember { mutableStateOf<String?>(null) }
    var requiredToggle by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.SystemUpdate,
                t(lang, "Actualizaciones", "Atualizações"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Solo Gobierno aprueba nuevas versiones; el APK se baja de GitHub.", "Só o Governo aprova novas versões; o APK baixa do GitHub.")
            )
        }
        item {
            SectionCard(title = t(lang, "Este dispositivo", "Este aparelho")) {
                InfoRow(t(lang, "Versión instalada", "Versão instalada"), "$currentName (código $currentCode)")
                val nowStatus = if (approved != null) UpdateManager.localStatus(context, approved.versionCode) else null
                if (approved != null && nowStatus != null) {
                    InfoRow(t(lang, "Estado de la actualización", "Estado da atualização"), updateStatusLabel(lang, nowStatus.first) + if (nowStatus.second.isNotBlank()) " · ${nowStatus.second}" else "")
                }
            }
        }
        if (approved != null) {
            val target = ApprovedUpdate(approved.versionCode, approved.versionName, approved.apkUrl, approved.sha256, approved.required)
            val status = UpdateManager.localStatus(context, approved.versionCode)
            val needsUpdate = currentCode < approved.versionCode
            item {
                SectionCard(title = t(lang, "Anunciada por Gobierno", "Anunciada pelo Governo")) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${approved.versionName} · " + t(lang, "código", "código") + " ${approved.versionCode}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(
                            if (approved.required) t(lang, "Obligatoria", "Obrigatória") else t(lang, "Opcional", "Opcional"),
                            if (approved.required) Tone.WARNING else Tone.PRIMARY
                        )
                    }
                    if (approved.notes.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(approved.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (!needsUpdate) {
                        NoticeTip(t(lang, "Este dispositivo ya tiene la versión anunciada o una más nueva.", "Este aparelho já tem a versão anunciada ou uma mais nova."))
                    } else {
                        when (status.first) {
                            "READY" -> {
                                NoticeTip(t(lang, "Descarga verificada. Toca para instalar; Android pedirá confirmar (o permitir instalar apps desconocidas para MIGOV).", "Download verificado. Toque para instalar; o Android pedirá confirmar (ou permitir instalar apps desconhecidas para o MIGOV)."))
                                Spacer(Modifier.height(6.dp))
                                PrimaryButton(
                                    text = t(lang, "Instalar actualización ${approved.versionName}", "Instalar atualização ${approved.versionName}"),
                                    onClick = {
                                        val ok = UpdateManager.launchInstall(context, UpdateManager.apkPath(context, approved.versionCode))
                                        if (!ok) hint = "unknown_sources"
                                    }
                                )
                            }
                            "FAILED" -> {
                                NoticeTip(t(lang, "La descarga falló (${status.second.ifBlank { "error" }}). No se reintenta sola para evitar bucles; puedes reintentar manualmente.", "O download falhou (${status.second.ifBlank { "erro" }}). Não tenta sozinho para evitar loops; você pode tentar manualmente."))
                                Spacer(Modifier.height(6.dp))
                                SecondaryButton(
                                    text = t(lang, "Reintentar descarga", "Tentar download novamente"),
                                    onClick = {
                                        hint = null
                                        UpdateManager.ensureDownloadScheduled(context, target, force = true)
                                        repo.refresh()
                                    }
                                )
                            }
                            else -> {
                                NoticeTip(t(lang, "Descargando en segundo plano desde GitHub… Se verifica SHA-256 y la firma antes de instalar.", "Baixando em segundo plano do GitHub… Verifica SHA-256 e a assinatura antes de instalar."))
                                Spacer(Modifier.height(6.dp))
                                SecondaryButton(
                                    text = t(lang, "Reintentar descarga", "Tentar download novamente"),
                                    onClick = {
                                        hint = null
                                        UpdateManager.ensureDownloadScheduled(context, target, force = true)
                                        repo.refresh()
                                    }
                                )
                            }
                        }
                    }
                    if (hint != null) {
                        Spacer(Modifier.height(4.dp))
                        NoticeTip(t(lang, "Para instalar: activa 'Instalar apps desconocidas' para MIGOV en Ajustes de Android y vuelve a intentar.", "Para instalar: ative 'Instalar apps desconhecidas' para o MIGOV nas configurações do Android e tente novamente."))
                    }
                    if (isGov) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                repo.proposeChange(
                                    type = "app.update.cancel",
                                    payload = buildJsonObject { },
                                    title = t(lang, "Retirar anuncio de actualización", "Retirar anúncio de atualização"),
                                    impacts = listOf(
                                        t(lang, "Se retira el anuncio de la versión ${approved.versionName}; los dispositivos que ya la instalaron la conservan.", "O anúncio da versão ${approved.versionName} é retirado; os aparelhos que já instalaram a mantêm."),
                                        t(lang, "Los dispositivos que aún no actualizaron dejan de descargarla. Requiere tu PIN.", "Os aparelhos que ainda não atualizaram deixam de baixá-la. Requer seu PIN.")
                                    ),
                                    confirmLabel = t(lang, "Retirar anuncio", "Retirar anúncio")
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(t(lang, "Retirar anuncio", "Retirar anúncio")) }
                    }
                }
            }
            item {
                SectionCard(title = t(lang, "Estado por miembro", "Estado por membro")) {
                    val members = st?.members?.filter { it.active } ?: emptyList()
                    val reports = st?.appUpdates ?: emptyMap()
                    if (members.isEmpty()) {
                        Text(t(lang, "Sin miembros activos.", "Sem membros ativos."), style = MaterialTheme.typography.bodySmall)
                    }
                    members.forEach { m ->
                        val rep = reports[m.deviceId]
                        val label = when {
                            m.deviceId == ui.identity?.deviceId -> updateStatusLabel(lang, if (currentCode >= approved.versionCode) "INSTALLED" else UpdateManager.localStatus(context, approved.versionCode).first)
                            rep == null -> t(lang, "Sin reportar", "Sem reportar")
                            else -> updateStatusLabel(lang, rep.status)
                        }
                        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name + " · " + roleName(lang, m.role), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                            StatusPill(label, if (label == updateStatusLabel(lang, "INSTALLED")) Tone.SUCCESS else if (label == updateStatusLabel(lang, "FAILED")) Tone.DANGER else Tone.PRIMARY)
                        }
                    }
                }
            }
        }
        if (isGov) {
            item {
                SectionCard(title = t(lang, "GitHub", "GitHub")) {
                    Text(
                        t(
                            lang,
                            "Gobierno puede revisar la última release de GitHub y anunciarla o no. Si no la aprueba, ningún dispositivo la descarga. El APK se publica en GitHub Releases; el relay solo reparte el aviso firmado.",
                            "O Governo pode revisar a última release do GitHub e anunciá-la ou não. Se não aprovar, nenhum aparelho a baixa. O APK é publicado no GitHub Releases; o relay só distribui o aviso assinado."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        enabled = !checking,
                        onClick = {
                            checking = true
                            checkError = null
                            latest = null
                            scope.launch {
                                val res = UpdateManager.fetchLatestRelease()
                                checking = false
                                latest = res.update
                                checkError = res.error
                                requiredToggle = res.update?.required ?: false
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (checking) t(lang, "Consultando GitHub…", "Consultando o GitHub…") else t(lang, "Buscar última release en GitHub", "Buscar última release no GitHub")) }
                    if (checkError != null) {
                        Spacer(Modifier.height(4.dp))
                        ErrorLine(
                            when (checkError) {
                                "no_update_manifest" -> t(lang, "La última release de GitHub no tiene migov-update.json; este build no puede anunciarla.", "A última release do GitHub não tem migov-update.json; este build não pode anunciá-la.")
                                else -> t(lang, "No se pudo consultar GitHub (${checkError}).", "Não foi possível consultar o GitHub (${checkError}).")
                            }
                        )
                    }
                    latest?.let { up ->
                        Spacer(Modifier.height(8.dp))
                        InfoRow(t(lang, "Última en GitHub", "Última no GitHub"), "${up.versionName} · " + t(lang, "código", "código") + " ${up.versionCode}")
                        if (up.notes.isNotBlank()) {
                            Text(up.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (up.versionCode <= currentCode) {
                            Spacer(Modifier.height(4.dp))
                            NoticeTip(t(lang, "Este dispositivo ya está en esa versión o una más nueva.", "Este aparelho já está nessa versão ou uma mais nova."))
                        } else {
                            Spacer(Modifier.height(6.dp))
                            FilterChip(
                                selected = requiredToggle,
                                onClick = { requiredToggle = !requiredToggle },
                                label = { Text(t(lang, "Obligatoria (bloquea MIGOV hasta actualizar)", "Obrigatória (bloqueia o MIGOV até atualizar)")) }
                            )
                            Spacer(Modifier.height(6.dp))
                            PrimaryButton(
                                text = t(lang, "Aprobar y anunciar ${up.versionName}", "Aprovar e anunciar ${up.versionName}"),
                                onClick = {
                                    repo.proposeChange(
                                        type = "app.update.approve",
                                        payload = jsonObj(
                                            "versionCode" to up.versionCode,
                                            "versionName" to up.versionName,
                                            "apkUrl" to up.apkUrl,
                                            "sha256" to up.sha256,
                                            "required" to requiredToggle,
                                            "notes" to up.notes
                                        ),
                                        title = t(lang, "Anunciar actualización ${up.versionName}", "Anunciar atualização ${up.versionName}"),
                                        impacts = listOf(
                                            t(lang, "Se anuncia MIGOV ${up.versionName} (código ${up.versionCode}) desde GitHub; los dispositivos la descargarán en segundo plano.", "Anuncia-se MIGOV ${up.versionName} (código ${up.versionCode}) do GitHub; os aparelhos vão baixá-la em segundo plano."),
                                            t(lang, "SHA-256: ${up.sha256.take(16)}… · firma del APK verificada antes de instalar.", "SHA-256: ${up.sha256.take(16)}… · assinatura do APK verificada antes de instalar."),
                                            if (requiredToggle) t(lang, "Es obligatoria: si un miembro no actualiza, MIGOV le quedará bloqueado (el teléfono sigue funcionando).", "É obrigatória: se um membro não atualizar, o MIGOV fica bloqueado para ele (o aparelho continua funcionando).")
                                            else t(lang, "Es opcional: se avisa y se descarga; el miembro decide cuándo instalar.", "É opcional: avisa e baixa; o membro decide quando instalar."),
                                            t(lang, "Si no apruebas nada, nadie actualiza. Requiere tu PIN.", "Se você não aprovar nada, ninguém atualiza. Requer seu PIN.")
                                        ),
                                        confirmLabel = t(lang, "Anunciar actualización", "Anunciar atualização")
                                    )
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsDangerScreen(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    var confirmReset by remember { mutableStateOf(false) }
    val st = ui.state
    val myId = ui.identity?.deviceId ?: ""
    val me = st?.members?.firstOrNull { it.deviceId == myId && it.active }
    val isGov = me?.hasRole(Roles.GOVERNMENT) == true
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.Default.DeleteForever,
                t(lang, "Zona peligrosa", "Zona de perigo"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Acciones irreversibles en este dispositivo.", "Ações irreversíveis neste aparelho.")
            )
        }
        if (isGov && st != null) {
            item {
                SectionCard(title = t(lang, "Eliminar el país", "Excluir o país")) {
                    NoticeTip(
                        t(
                            lang,
                            "Borra «${st.name}» de todos los dispositivos y pide al relay que elimine sus sobres, buzones y dispositivos. El relay solo conserva una marca mínima de país eliminado para que los demás dispositivos sepan borrarse al sincronizar. No se puede deshacer y requiere conexión y tu PIN.",
                            "Apaga «${st.name}» de todos os aparelhos e pede ao relay que elimine seus envelopes, caixas e dispositivos. O relay só guarda uma marca mínima de país excluído para que os outros aparelhos saibam se apagar ao sincronizar. Não pode ser desfeito e requer conexão e seu PIN."
                        )
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            repo.proposeChange(
                                type = "country.delete",
                                payload = jsonObj("confirm" to true),
                                title = t(lang, "Eliminar país «${st.name}»", "Excluir país «${st.name}»"),
                                impacts = listOf(
                                    t(lang, "Se borran los datos, claves, saldos, trabajos, multas e historial de este país en este dispositivo.", "Apagam-se os dados, chaves, saldos, trabalhos, multas e histórico deste país neste aparelho."),
                                    t(lang, "El relay elimina todos los sobres, entregas pendientes y registros de dispositivos del país; no guarda el contenido del país.", "O relay elimina todos os envelopes, entregas pendentes e registros de aparelhos do país; não guarda o conteúdo do país."),
                                    t(lang, "Los demás dispositivos se borrarán solos al sincronizar. Es irreversible y pide tu PIN.", "Os outros aparelhos se apagarão sozinhos ao sincronizar. É irreversível e pede seu PIN.")
                                ),
                                confirmLabel = t(lang, "Eliminar país", "Excluir país")
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(t(lang, "Eliminar país", "Excluir país"))
                    }
                }
            }
        }
        item {
            SectionCard(title = t(lang, "Restablecer este dispositivo", "Redefinir este aparelho")) {
                NoticeTip(
                    t(
                        lang,
                        "Se borrarán los datos, las claves y la identidad locales. Si tienes una copia ZIP podrás restaurarla; si no, tendrás que pedir una nueva invitación o recuperar tu cuenta.",
                        "Os dados, as chaves e a identidade locais serão apagados. Se tiver um backup ZIP poderá restaurá-lo; se não, precisará pedir um novo convite ou recuperar sua conta."
                    )
                )
                Spacer(Modifier.height(10.dp))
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
            onConfirm = {
                confirmReset = false
                repo.resetDevice()
            }
        )
    }
}
