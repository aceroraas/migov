package dev.raas.migov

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
import androidx.compose.material.icons.filled.Settings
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state
    val id = ui.identity
    val meRole = st?.members?.firstOrNull { it.deviceId == id?.deviceId && it.active }?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(meRole, "settings")) return
    val bankMember = st?.members?.firstOrNull { it.role == Roles.BANK && it.active }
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
                InfoRow(
                    t(lang, "Rol", "Papel"),
                    roleName(lang, id?.role ?: "") + if (Roles.isReadOnly(id?.role ?: "")) " · " + t(lang, "solo lectura", "somente leitura") else ""
                )
                if (st != null) {
                    val me = st.members.firstOrNull { it.deviceId == id?.deviceId }
                    if (me != null) {
                        Text(
                            when (me.role) {
                                Roles.GOVERNMENT -> t(
                                    lang,
                                    "Como Gobierno ves y operas todos los módulos. Puedes editar fichas y cambiar roles (nunca el de un menor; siempre queda 1 o 2 Gobiernos).",
                                    "Como Governo você vê e opera todos os módulos. Pode editar fichas e mudar papéis (nunca o de um menor; sempre fica 1 ou 2 Governos)."
                                )
                                Roles.BANK -> t(
                                    lang,
                                    "Como Banco ves Saldos, Caja (caja real, tasa, presupuesto, cierre y pagos por liquidar), Nómina y Transferencias por ejecutar, además de Ajustes del dispositivo. No ves multas, miembros ni Gobierno.",
                                    "Como Banco você vê Saldos, Caixa (caixa real, taxa, orçamento, fechamento e pagamentos por liquidar), Folha e Transferências por executar, além de Ajustes do aparelho. Não vê multas, membros nem Governo."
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
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                NoticeTip(
                    t(
                        lang,
                        "Si pierdes el acceso a este miembro (o cambias de teléfono), pide a Gobierno un código de recuperación (24 h, un solo uso) y escanéalo en Acceder → Recuperar cuenta. Los datos se descargan solos; conservas rol, saldos e historial y el dispositivo anterior queda fuera.",
                        "Se perder o acesso deste membro (ou trocar de aparelho), peça a Governo um código de recuperação (24 h, uso único) e escaneie em Acessar → Recuperar conta. Os dados baixam sozinhos; você mantém papel, saldos e histórico e o aparelho anterior fica fora."
                    )
                )
                if (st != null && id?.role == Roles.GOVERNMENT) {
                    Spacer(Modifier.height(4.dp))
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
        item {
            SectionCard(title = t(lang, "Aprobación de cambios", "Aprovação de mudanças")) {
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
                        t(lang, "Muestra el impacto y pides con un toque. Recomendado para uso normal.", "Mostra o impacto e confirma com um toque. Recomendado para uso normal.")
                    ),
                    Triple(
                        "PIN",
                        t(lang, "Impacto + PIN aprobatorio", "Impacto + PIN de aprovação"),
                        t(lang, "Además de revisar el impacto, pide tu PIN local. Útil si compartes el teléfono o quieres doble control.", "Além de revisar o impacto, pede seu PIN local. Útil se você compartilha o aparelho ou quer duplo controle.")
                    ),
                    Triple(
                        "AUTO",
                        t(lang, "Permitir automáticamente", "Permitir automaticamente"),
                        t(lang, "Aplica el cambio sin preguntar (modo 'permitir'). Cada acción igual queda firmada en el Historial.", "Aplica a mudança sem perguntar (modo 'permitir'). Cada ação continua assinada no Histórico.")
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
                Text(
                    t(
                        lang,
                        "Es una política local de este dispositivo (no viaja a los demás). Con 2 Gobiernos, los cambios sensibles muestran un aviso de revisión del otro miembro; el MVP registra tu firma y la doble firma automática llegará después.",
                        "É uma política local deste aparelho (não viaja aos demais). Com 2 Governos, mudanças sensíveis mostram um aviso de revisão do outro membro; o MVP registra sua assinatura e a dupla assinatura automática vem depois."
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        item {
            SectionCard(title = t(lang, "Guías", "Guias")) {
                Text(
                    t(
                        lang,
                        "Cada módulo tiene una guía de primera vez y un botón de ayuda (?) en la cabecera. Puedes volver a mostrar todas las guías de primera vez.",
                        "Cada módulo tem um guia de primeira vez e um botão de ajuda (?) no cabeçalho. Você pode mostrar novamente todos os guias de primeira vez."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = { repo.resetGuides() }, modifier = Modifier.fillMaxWidth()) {
                    Text(t(lang, "Ver guías de nuevo", "Ver guias novamente"))
                }
            }
        }
        if (meRole == Roles.GOVERNMENT && st != null) {
            item {
                SectionCard(title = t(lang, "Sincronizar datos", "Sincronizar dados")) {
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
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = { repo.requestStateSyncFromBank() },
                        enabled = bankMember != null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(t(lang, "Pedir estado actual al Banco", "Pedir estado atual ao Banco"))
                    }
                    if (bankMember == null) {
                        Spacer(Modifier.height(4.dp))
                        Text(t(lang, "No hay un miembro Banco activo.", "Não há um membro Banco ativo."), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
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
