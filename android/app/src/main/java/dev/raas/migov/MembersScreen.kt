package dev.raas.migov

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private fun makeQr(text: String, size: Int = 640): Bitmap? = try {
    val hints = mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8")
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (y in 0 until size) {
        for (x in 0 until size) {
            bmp.setPixel(x, y, if (matrix.get(x, y)) Color.BLACK else Color.WHITE)
        }
    }
    bmp
} catch (e: Exception) {
    null
}

private fun ageFromBirthDate(birthDate: String): String? = try {
    if (birthDate.isBlank()) null else {
        ChronoUnit.YEARS.between(LocalDate.parse(birthDate), LocalDate.now()).toString()
    }
} catch (_: Exception) {
    null
}

private fun roleTone(role: String): Tone = when (role) {
    Roles.GOVERNMENT -> Tone.PRIMARY
    Roles.BANK -> Tone.PRIMARY
    Roles.MINOR -> Tone.SUCCESS
    else -> Tone.NEUTRAL
}

private fun roleDescription(lang: String, role: String): String = when (role) {
    Roles.GOVERNMENT -> t(
        lang,
        "Administra el presupuesto del mes, reglas, trabajos, multas y apelaciones. Máximo 2 miembros.",
        "Administra o orçamento do mês, regras, trabalhos, multas e recursos. Máximo 2 membros."
    )
    Roles.BANK -> t(
        lang,
        "Registra caja real e ingresos, tasa de cambio, nómina, pagos y cierre mensual. No cambia roles ni reglas.",
        "Registra caixa real e entradas, taxa de câmbio, folha, pagamentos e fechamento mensal. Não muda papéis nem regras."
    )
    Roles.OBSERVER -> t(
        lang,
        "Solo lectura: revisa y audita todo el país (incluido el Historial) sin aprobar, pagar ni modificar nada.",
        "Somente leitura: revisa e audita todo o país (incluído o Histórico) sem aprovar, pagar nem modificar nada."
    )
    Roles.MINOR -> t(
        lang,
        "Participa con su cuenta y saldo: acepta trabajos, pide pagos, paga o apela multas y transfiere. Su rol no cambia.",
        "Participa com sua conta e saldo: aceita trabalhos, pede pagamentos, paga ou recorre multas e transfere. Seu papel não muda."
    )
    else -> role
}

private fun membersGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "Toca un miembro para abrir su ficha: ahí están sus datos y los ajustes disponibles según tu rol.",
        "Toque em um membro para abrir sua ficha: ali estão os dados e os ajustes disponíveis conforme seu papel."
    ),
    t(
        lang,
        "Gobierno puede editar datos y cambiar el rol de un miembro existente (nunca el de un menor; siempre queda 1 o 2 Gobiernos).",
        "Governo pode editar dados e mudar o papel de um membro existente (nunca o de um menor; sempre fica 1 ou 2 Governos)."
    ),
    t(
        lang,
        "Solo Gobierno gestiona miembros, invitaciones, roles y códigos de recuperación. Banco no ve esta sección.",
        "Só o Governo gerencia membros, convites, papéis e códigos de recuperação. Banco não vê esta seção."
    ),
    t(
        lang,
        "Invitar: eliges el rol y compartes un QR o código de un solo uso (7 días). El nuevo miembro escanea en Acceder → Unirme.",
        "Convidar: escolha o papel e compartilhe um QR ou código de uso único (7 dias). O novo membro escaneia em Acessar → Entrar."
    ),
    t(
        lang,
        "Recuperar cuenta: Gobierno genera un código de 24 h; el dispositivo nuevo escanea en Acceder → Recuperar cuenta y los datos se descargan solos.",
        "Recuperar conta: o Governo gera um código de 24 h; o aparelho novo escaneia em Acessar → Recuperar conta e os dados baixam sozinhos."
    ),
    t(
        lang,
        "Observador solo lee: no tiene botones para invitar ni modificar.",
        "Observador só lê: não tem botões para convidar nem modificar."
    )
)

@Composable
fun MembersScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    if (!Roles.canSeeModule(role, "members")) return
    val readOnly = Roles.isReadOnly(role)
    val govCount = st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active }

    var selectedId by remember { mutableStateOf<String?>(null) }
    var showInvite by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<Member?>(null) }
    var roleTarget by remember { mutableStateOf<Member?>(null) }
    var recoveryTarget by remember { mutableStateOf<Member?>(null) }
    var deleteTarget by remember { mutableStateOf<Member?>(null) }

    val selected = st.members.firstOrNull { it.deviceId == selectedId }
    LaunchedEffect(selectedId, st.members) {
        if (selectedId != null && selected == null) selectedId = null
    }
    BackHandler(enabled = selectedId != null) { selectedId = null }

    if (selected != null) {
        MemberDetail(
            ui = ui,
            repo = repo,
            lang = lang,
            member = selected,
            viewerRole = role,
            myId = myId,
            onBack = { selectedId = null },
            onEdit = { editTarget = selected },
            onRole = { roleTarget = selected },
            onRecovery = { recoveryTarget = selected },
            onDelete = { deleteTarget = selected },
            onHelp = { showGuide = true }
        )
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                ModuleHeader(
                    Icons.Default.Groups,
                    t(lang, "Miembros", "Membros"),
                    t(lang, "Tu familia, sus roles y accesos.", "Sua família, seus papéis e acessos."),
                    onHelp = { showGuide = true }
                )
            }
            item {
                FirstTimeGuide(
                    title = t(lang, "Cómo funcionan los miembros", "Como funcionam os membros"),
                    lines = membersGuide(lang).take(3),
                    lang = lang,
                    seen = "members" in ui.data.seenGuides,
                    onSeen = { repo.markGuideSeen("members") }
                )
            }
            if (readOnly) {
                item {
                    NoticeTip(
                        t(
                            lang,
                            "Como Observador puedes revisar la lista y las fichas, pero no invitar, editar, cambiar roles ni dar códigos de recuperación.",
                            "Como Observador você pode revisar a lista e as fichas, mas não convidar, editar, mudar papéis nem dar códigos de recuperação."
                        )
                    )
                }
            } else if (role == Roles.GOVERNMENT || role == Roles.BANK) {
                item {
                    ActionRow(
                        icon = Icons.Default.PersonAdd,
                        title = t(lang, "Invitar a alguien", "Convidar alguém"),
                        subtitle = t(
                            lang,
                            "Elige su rol y comparte un QR o código de un solo uso.",
                            "Escolha o papel e compartilhe um QR ou código de uso único."
                        ),
                        onClick = { showInvite = true }
                    )
                }
            }
            item {
                Text(
                    t(lang, "Miembros (${st.members.size})", "Membros (${st.members.size})"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp)
                )
            }
            items(st.members.sortedBy { roleOrder(it.role) }, key = { it.deviceId }) { m ->
                val age = if (m.role == Roles.MINOR) ageFromBirthDate(m.birthDate) else null
                val detail = buildList {
                    add(memberRoleName(lang, m))
                    if (age != null) add(t(lang, "$age años", "$age anos"))
                    if (m.role == Roles.MINOR && m.username.isNotBlank()) add("@${m.username}")
                    if (m.settled) add(t(lang, "liquidado", "liquidado"))
                    else if (!m.active) add(t(lang, "inactivo", "inativo"))
                }.joinToString(" · ")
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { selectedId = m.deviceId }
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(m.name, m.avatar, size = 46.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.name + if (m.deviceId == myId) " (" + t(lang, "tú", "você") + ")" else "",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                detail,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusPill(
                            memberRoleName(lang, m),
                            if (!m.active || m.settled) Tone.NEUTRAL else roleTone(m.role)
                        )
                    }
                }
            }
        }
    }

    if (showInvite) {
        InviteDialog(
            allowedRoles = allowedInviteRoles(role, govCount),
            lang = lang,
            repo = repo,
            onDismiss = { showInvite = false }
        )
    }
    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de miembros", "Guia de membros"),
            lines = membersGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
    editTarget?.let { target ->
        EditMemberDialog(target = target, lang = lang, repo = repo, onDismiss = { editTarget = null })
    }
    roleTarget?.let { target ->
        RoleDialog(target = target, govCount = govCount, lang = lang, repo = repo, onDismiss = { roleTarget = null })
    }
    recoveryTarget?.let { target ->
        RecoveryDialog(target = target, lang = lang, repo = repo, onDismiss = { recoveryTarget = null })
    }
    deleteTarget?.let { target ->
        DeleteMemberDialog(target = target, st = st, lang = lang, repo = repo, onDismiss = { deleteTarget = null })
    }
}

@Composable
private fun DeleteMemberDialog(
    target: Member,
    st: CountryState,
    lang: String,
    repo: Repository,
    onDismiss: () -> Unit
) {
    val acc = st.accounts[target.deviceId]
    val balance = (acc?.freeCents ?: 0L) + (acc?.reservedCents ?: 0L)
    var moneyAction by remember(target.deviceId) { mutableStateOf("budget") }
    var error by remember(target.deviceId) { mutableStateOf<String?>(null) }
    AppDialog(
        title = t(lang, "¿Borrar a ${target.name}?", "Apagar ${target.name}?"),
        lang = lang,
        onDismiss = onDismiss
    ) {
        NoticeTip(
            t(
                lang,
                "Se elimina a ${target.name} del país y su dispositivo queda fuera. Antes de borrarlo no debe tener pagos, transferencias, trabajos activos ni multas abiertas.",
                "${target.name} é removido do país e o aparelho dele fica fora. Antes de apagar não pode ter pagamentos, transferências, trabalhos ativos nem multas abertas."
            )
        )
        Spacer(Modifier.height(8.dp))
        if (balance > 0) {
            InfoRow(t(lang, "Dinero del miembro", "Dinheiro do membro"), fmtMoney(balance, st.currency), emphasize = true)
            Text(t(lang, "¿Qué hacer con ese dinero?", "O que fazer com esse dinheiro?"), style = MaterialTheme.typography.labelMedium)
            SegmentedToggle(
                options = listOf(
                    "budget" to t(lang, "Retribuir al presupuesto", "Devolver ao orçamento"),
                    "erase" to t(lang, "Borrarlo", "Apagar")
                ),
                selected = moneyAction,
                onSelect = { moneyAction = it; error = null }
            )
            Spacer(Modifier.height(4.dp))
            NoticeTip(
                if (moneyAction == "budget") {
                    t(lang, "El saldo libre pasa al presupuesto disponible del país; el menor desaparece.", "O saldo livre passa ao orçamento disponível do país; o menor desaparece.")
                } else {
                    t(lang, "El saldo se elimina del sistema; el menor desaparece y la cobertura sube.", "O saldo é apagado do sistema; o menor desaparece e a cobertura sobe.")
                }
            )
        } else {
            NoticeTip(t(lang, "Este miembro no tiene saldo en su cuenta.", "Este membro não tem saldo na conta."))
        }
        if (error != null) ErrorLine(errorText(lang, error!!))
        Spacer(Modifier.height(10.dp))
        PrimaryButton(
            text = t(lang, "Borrar miembro", "Apagar membro"),
            onClick = {
                val action = if (balance > 0) moneyAction else "erase"
                repo.proposeChange(
                    type = "member.delete",
                    payload = jsonObj("memberId" to target.deviceId, "moneyAction" to action),
                    title = t(lang, "Borrar miembro ${target.name}", "Apagar membro ${target.name}"),
                    impacts = listOf(
                        t(lang, "${target.name} (${memberRoleName(lang, target)}) sale del país y su dispositivo ya no podrá operar.", "${target.name} (${memberRoleName(lang, target)}) sai do país e o aparelho dele não poderá mais operar."),
                        if (balance > 0) {
                            if (action == "budget") t(lang, "Su saldo de ${fmtMoney(balance, st.currency)} se retribuye al presupuesto disponible del país.", "O saldo de ${fmtMoney(balance, st.currency)} é devolvido ao orçamento disponível do país.")
                            else t(lang, "Su saldo de ${fmtMoney(balance, st.currency)} se borra del sistema.", "O saldo de ${fmtMoney(balance, st.currency)} é apagado do sistema.")
                        } else t(lang, "No tiene saldo; no se mueve dinero.", "Não tem saldo; não se move dinheiro."),
                        t(lang, "Sus pagos y trabajos cerrados quedan en el Historial. Es irreversible y requiere tu PIN.", "Seus pagamentos e trabalhos fechados ficam no Histórico. É irreversível e requer seu PIN.")
                    ),
                    confirmLabel = t(lang, "Borrar miembro", "Apagar membro")
                )
                onDismiss()
            }
        )
        Spacer(Modifier.height(4.dp))
        SecondaryButton(t(lang, "Cancelar", "Cancelar"), onClick = onDismiss)
    }
}

private fun allowedInviteRoles(role: String, govCount: Int): List<String> = when (role) {
    Roles.GOVERNMENT -> if (govCount < 2) {
        listOf(Roles.OBSERVER, Roles.MINOR, Roles.BANK, Roles.GOVERNMENT)
    } else {
        listOf(Roles.OBSERVER, Roles.MINOR, Roles.BANK)
    }
    Roles.BANK -> listOf(Roles.OBSERVER, Roles.MINOR)
    else -> emptyList()
}

@Composable
private fun MemberDetail(
    ui: UiState,
    repo: Repository,
    lang: String,
    member: Member,
    viewerRole: String,
    myId: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onRole: () -> Unit,
    onRecovery: () -> Unit,
    onDelete: () -> Unit,
    onHelp: () -> Unit
) {
    val st = ui.state ?: return
    val readOnly = Roles.isReadOnly(viewerRole)
    val isSelf = member.deviceId == myId
    val age = if (member.role == Roles.MINOR) ageFromBirthDate(member.birthDate) else null
    val canEdit = !readOnly && viewerRole == Roles.GOVERNMENT && member.active && !member.settled
    val canChangeRole = canEdit && member.role != Roles.MINOR
    val canRecover = !readOnly &&
        (viewerRole == Roles.GOVERNMENT || viewerRole == Roles.BANK) &&
        member.active && !member.settled && !isSelf &&
        !(viewerRole == Roles.BANK && member.hasRole(Roles.GOVERNMENT))
    val canDelete = viewerRole == Roles.GOVERNMENT && !isSelf && member.active &&
        !(member.hasRole(Roles.GOVERNMENT) && st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } <= 1)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t(lang, "Volver", "Voltar"))
                }
                Text(
                    t(lang, "Ficha de miembro", "Ficha de membro"),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onHelp) {
                    Icon(Icons.Default.Groups, contentDescription = t(lang, "Guía", "Guia"), tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        item {
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(member.name, member.avatar, size = 62.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            member.name + if (isSelf) " (" + t(lang, "tú", "você") + ")" else "",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(4.dp))
                        StatusPill(memberRoleName(lang, member), if (member.hasRole(Roles.GOVERNMENT)) Tone.PRIMARY else roleTone(member.role))
                    }
                }
                Spacer(Modifier.height(12.dp))
                InfoRow(t(lang, "Rol", "Papel"), memberRoleName(lang, member), emphasize = true)
                if (member.role == Roles.MINOR) {
                    if (member.username.isNotBlank()) InfoRow(t(lang, "Usuario", "Usuário"), "@${member.username}")
                    if (member.doc.isNotBlank()) InfoRow(t(lang, "Documento ficticio", "Documento fictício"), member.doc)
                    if (member.birthDate.isNotBlank()) {
                        InfoRow(
                            t(lang, "Nacimiento", "Nascimento"),
                            member.birthDate + if (age != null) t(lang, " · $age años", " · $age anos") else ""
                        )
                    }
                }
                InfoRow(t(lang, "Desde", "Desde"), fmtTime(member.joinedAt))
                InfoRow(
                    t(lang, "Estado", "Estado"),
                    when {
                        member.settled -> t(lang, "Liquidado al cumplir 18", "Liquidado ao completar 18")
                        !member.active -> t(lang, "Inactivo", "Inativo")
                        else -> t(lang, "Activo", "Ativo")
                    }
                )
            }
        }

        item {
            NoticeTip(roleDescription(lang, member.role))
        }

        if (readOnly) {
            item {
                NoticeTip(
                    t(
                        lang,
                        "Vista de Observador: solo lectura. No hay ajustes disponibles.",
                        "Visão de Observador: somente leitura. Não há ajustes disponíveis."
                    )
                )
            }
        } else {
            if (canEdit || canChangeRole || canRecover || canDelete) {
                item {
                    Text(
                        t(lang, "Ajustes de este miembro", "Ajustes deste membro"),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                    )
                }
            }
            if (canEdit) {
                item {
                    ActionRow(
                        icon = Icons.Default.Edit,
                        title = t(lang, "Editar datos", "Editar dados"),
                        subtitle = if (member.role == Roles.MINOR) {
                            t(lang, "Nombre, usuario, documento ficticio y nacimiento.", "Nome, usuário, documento fictício e nascimento.")
                        } else {
                            t(lang, "Cambiar el nombre visible.", "Mudar o nome visível.")
                        },
                        onClick = onEdit
                    )
                }
            }
            if (canChangeRole) {
                item {
                    ActionRow(
                        icon = Icons.Default.SwapHoriz,
                        title = t(lang, "Cambiar rol", "Mudar papel"),
                        subtitle = t(
                            lang,
                            "Reasigna entre Gobierno, Banco y Observador.",
                            "Reatribui entre Governo, Banco e Observador."
                        ),
                        onClick = onRole
                    )
                }
            }
            if (member.role == Roles.MINOR && viewerRole == Roles.GOVERNMENT) {
                item {
                    NoticeTip(
                        t(
                            lang,
                            "Un menor nunca cambia de rol: permanece Menor hasta la mayoría de edad.",
                            "Um menor nunca muda de papel: permanece Menor até a maioridade."
                        )
                    )
                }
            }
            if (canRecover) {
                item {
                    ActionRow(
                        icon = Icons.Default.Key,
                        title = t(lang, "Dar código de recuperación", "Dar código de recuperação"),
                        subtitle = t(
                            lang,
                            "QR o código de 24 h para recuperar esta cuenta en un dispositivo nuevo.",
                            "QR ou código de 24 h para recuperar esta conta em um aparelho novo."
                        ),
                        onClick = onRecovery
                    )
                }
            }
            if (canDelete) {
                item {
                    ActionRow(
                        icon = Icons.Default.DeleteForever,
                        title = t(lang, "Borrar miembro", "Apagar membro"),
                        subtitle = t(
                            lang,
                            "Lo elimina del país y decide si su dinero se borra o se retribuye al presupuesto.",
                            "Remove-o do país e decide se o dinheiro dele é apagado ou devolvido ao orçamento."
                        ),
                        onClick = onDelete,
                        tone = Tone.DANGER
                    )
                }
            }
            if (isSelf && (viewerRole == Roles.GOVERNMENT || viewerRole == Roles.BANK)) {
                item {
                    NoticeTip(
                        if (viewerRole == Roles.BANK) {
                            t(
                                lang,
                                "Para recuperar tu propia cuenta, pide el código a un miembro de Gobierno.",
                                "Para recuperar sua própria conta, peça o código a um membro do Governo."
                            )
                        } else if (st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } > 1) {
                            t(
                                lang,
                                "Para recuperar tu propia cuenta, pide el código al otro miembro de Gobierno.",
                                "Para recuperar sua própria conta, peça o código ao outro membro do Governo."
                            )
                        } else {
                            t(
                                lang,
                                "Eres el único Gobierno: si pierdes este dispositivo, tendrás que pedir a otro Gobierno que cree uno nuevo o que recupere tu cuenta.",
                                "Você é o único Governo: se perder este aparelho, precisará pedir a outro Governo que crie um novo ou recupere sua conta."
                            )
                        }
                    )
                }
            }
            if (viewerRole == Roles.BANK && member.hasRole(Roles.GOVERNMENT)) {
                item {
                    NoticeTip(
                        t(
                            lang,
                            "El Banco no puede cambiar el rol ni el acceso de un miembro de Gobierno.",
                            "O Banco não pode mudar o papel nem o acesso de um membro do Governo."
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun InviteDialog(
    allowedRoles: List<String>,
    lang: String,
    repo: Repository,
    onDismiss: () -> Unit
) {
    var selectedRole by remember { mutableStateOf(allowedRoles.firstOrNull() ?: Roles.MINOR) }
    var invite by remember { mutableStateOf<Invite?>(null) }
    var inviteView by remember { mutableStateOf("qr") }
    var copied by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val encoded = remember(invite) { invite?.let { encodeInvite(it) } }
    val qrBitmap = remember(encoded, inviteView) {
        if (inviteView == "qr") encoded?.let { makeQr(it) } else null
    }

    AppDialog(
        title = t(lang, "Invitar a alguien", "Convidar alguém"),
        lang = lang,
        onDismiss = onDismiss
    ) {
        Text(
            t(lang, "Elige el rol antes de crear la invitación.", "Escolha o papel antes de criar o convite."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        ChipPicker(
            options = allowedRoles.map { it to roleName(lang, it) },
            selected = selectedRole,
            onSelect = { selectedRole = it; invite = null; copied = false; error = null; pin = "" }
        )
        Spacer(Modifier.height(8.dp))
        NoticeTip(roleDescription(lang, selectedRole))
        Spacer(Modifier.height(12.dp))
        if (invite == null) {
            NoticeTip(
                t(
                    lang,
                    "Crear una invitación es una acción importante: confirma con tu PIN de 4 dígitos. La invitación sirve una sola vez y dura 7 días.",
                    "Criar um convite é uma ação importante: confirme com seu PIN de 4 dígitos. O convite serve uma só vez e dura 7 dias."
                )
            )
            Spacer(Modifier.height(4.dp))
            PinField(t(lang, "PIN de aprobación", "PIN de aprovação"), pin, { pin = it; error = null })
            Spacer(Modifier.height(6.dp))
            PrimaryButton(
                text = t(lang, "Crear invitación con PIN", "Criar convite com PIN"),
                enabled = allowedRoles.isNotEmpty() && !loading && pin.length == 4,
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        val (created, err) = repo.createInvite(selectedRole, pin)
                        loading = false
                        pin = ""
                        if (created == null) error = err ?: "forbidden_or_status" else invite = created
                    }
                }
            )
        } else {
            val current = invite!!
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t(lang, "Para: ", "Para: ") + roleName(lang, current.role),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(t(lang, "Vence ", "Vence ") + fmtTime(current.expiresAt), Tone.NEUTRAL)
            }
            Spacer(Modifier.height(8.dp))
            SegmentedToggle(
                options = listOf("qr" to "QR", "code" to t(lang, "Código", "Código")),
                selected = inviteView,
                onSelect = { inviteView = it }
            )
            Spacer(Modifier.height(12.dp))
            if (inviteView == "qr") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = t(lang, "QR de invitación", "QR do convite"),
                            modifier = Modifier
                                .size(230.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(androidx.compose.ui.graphics.Color.White)
                                .padding(8.dp)
                        )
                    } else {
                        ErrorLine(t(lang, "No se pudo dibujar el QR.", "Não foi possível desenhar o QR."))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t(lang, "Muéstralo para que lo escaneen en Acceder → Unirme.", "Mostre para escanearem em Acessar → Entrar."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else if (encoded != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            encoded,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(encoded))
                        copied = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (copied) t(lang, "Código copiado", "Código copiado") else t(lang, "Copiar código", "Copiar código"))
                }
            }
            Spacer(Modifier.height(8.dp))
            SecondaryButton(
                text = t(lang, "Cerrar invitación", "Fechar convite"),
                onClick = onDismiss
            )
        }
        if (error != null) ErrorLine(errorText(lang, error!!))
        Spacer(Modifier.height(8.dp))
        BulletList(
            listOf(
                t(lang, "La invitación sirve una sola vez y vence en 7 días.", "O convite serve uma só vez e vence em 7 dias."),
                t(lang, "La otra persona la escanea o pega el código en Acceder → Unirme y crea su PIN.", "A outra pessoa escaneia ou cola o código em Acessar → Entrar e cria seu PIN."),
                t(lang, "Al aceptarla, el miembro nuevo recibe una copia cifrada del país automáticamente.", "Ao aceitar, o novo membro recebe uma cópia cifrada do país automaticamente.")
            )
        )
    }
}

@Composable
private fun EditMemberDialog(
    target: Member,
    lang: String,
    repo: Repository,
    onDismiss: () -> Unit
) {
    val isMinor = target.role == Roles.MINOR
    var name by remember(target) { mutableStateOf(target.name) }
    var username by remember(target) { mutableStateOf(target.username) }
    var doc by remember(target) { mutableStateOf(target.doc) }
    var birthDate by remember(target) { mutableStateOf(target.birthDate) }
    var error by remember(target) { mutableStateOf<String?>(null) }

    AppDialog(
        title = t(lang, "Editar datos de ${target.name}", "Editar dados de ${target.name}"),
        lang = lang,
        onDismiss = onDismiss
    ) {
        NoticeTip(
            if (isMinor) {
                t(
                    lang,
                    "Los datos de un menor son ficticios y únicos. El documento y el usuario no pueden repetirse.",
                    "Os dados de um menor são fictícios e únicos. O documento e o usuário não podem se repetir."
                )
            } else {
                t(lang, "Cambia el nombre visible para toda la familia.", "Mude o nome visível para toda a família.")
            }
        )
        Spacer(Modifier.height(8.dp))
        Field(t(lang, "Nombre", "Nome"), name, { if (it.length <= 80) name = it; error = null })
        if (isMinor) {
            Field(t(lang, "Usuario (sin @)", "Usuário (sem @)"), username, { if (it.length <= 32) username = it; error = null })
            Field(t(lang, "Documento ficticio", "Documento fictício"), doc, { if (it.length <= 32) doc = it; error = null })
            Field(t(lang, "Nacimiento (AAAA-MM-DD)", "Nascimento (AAAA-MM-DD)"), birthDate, { birthDate = it; error = null })
        }
        if (error != null) ErrorLine(errorText(lang, error!!))
        Spacer(Modifier.height(8.dp))
        BulletList(
            listOf(
                t(lang, "Los cambios se aplican a todos los dispositivos y quedan en el Historial.", "As mudanças valem para todos os aparelhos e ficam no Histórico."),
                t(lang, "No cambia el rol, el saldo ni los registros de este miembro.", "Não muda o papel, o saldo nem os registros deste membro.")
            )
        )
        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = t(lang, "Revisar y confirmar", "Revisar e confirmar"),
            onClick = {
                error = null
                val cleanName = name.trim()
                val cleanUser = username.trim().removePrefix("@")
                val cleanDoc = doc.trim()
                val cleanBirth = birthDate.trim()
                when {
                    cleanName.isBlank() -> error = "invalid_name"
                    isMinor && cleanUser.isBlank() -> error = "minor_requires_doc_username"
                    isMinor && cleanDoc.isBlank() -> error = "minor_requires_doc_username"
                    isMinor && cleanBirth.isNotBlank() && runCatching { LocalDate.parse(cleanBirth) }.isFailure -> error = "invalid_birthdate"
                    isMinor && cleanBirth.isNotBlank() && runCatching { LocalDate.parse(cleanBirth) }.getOrNull()?.isAfter(LocalDate.now()) == true -> error = "invalid_birthdate"
                    else -> {
                        val payload = buildJsonObject {
                            put("memberId", target.deviceId)
                            put("name", cleanName)
                            if (isMinor) {
                                put("username", cleanUser)
                                put("doc", cleanDoc)
                                put("birthDate", cleanBirth)
                            }
                        }
                        val impacts = buildList {
                            if (cleanName != target.name) add(t(lang, "Nombre: ${target.name} → $cleanName", "Nome: ${target.name} → $cleanName"))
                            if (isMinor && cleanUser != target.username) add(t(lang, "Usuario: @${target.username} → @$cleanUser", "Usuário: @${target.username} → @$cleanUser"))
                            if (isMinor && cleanDoc != target.doc) add(t(lang, "Documento ficticio: ${target.doc} → $cleanDoc", "Documento fictício: ${target.doc} → $cleanDoc"))
                            if (isMinor && cleanBirth != target.birthDate) add(t(lang, "Nacimiento: ${target.birthDate.ifBlank { "—" }} → ${cleanBirth.ifBlank { "—" }}", "Nascimento: ${target.birthDate.ifBlank { "—" }} → ${cleanBirth.ifBlank { "—" }}"))
                            add(t(lang, "Se actualiza la ficha en todos los dispositivos y queda en el Historial.", "A ficha é atualizada em todos os aparelhos e fica no Histórico."))
                            if (isMinor) add(t(lang, "El rol de menor no cambia.", "O papel de menor não muda."))
                        }
                        repo.proposeChange(
                            type = "member.update",
                            payload = payload,
                            title = t(lang, "Editar datos de ${target.name}", "Editar dados de ${target.name}"),
                            impacts = impacts,
                            confirmLabel = t(lang, "Guardar datos", "Salvar dados")
                        )
                        onDismiss()
                    }
                }
            }
        )
        Spacer(Modifier.height(4.dp))
        SecondaryButton(t(lang, "Cancelar", "Cancelar"), onClick = onDismiss)
    }
}

@Composable
private fun RoleDialog(
    target: Member,
    govCount: Int,
    lang: String,
    repo: Repository,
    onDismiss: () -> Unit
) {
    val options: List<Set<String>> = listOf(
        setOf(Roles.GOVERNMENT),
        setOf(Roles.BANK),
        setOf(Roles.OBSERVER),
        COMBINED_GOV_BANK
    )
    val targetRoles = target.effectiveRoles()
    val govWithoutTarget = govCount - if (target.hasRole(Roles.GOVERNMENT) && target.active) 1 else 0
    fun resultingGov(roles: Set<String>): Int = govWithoutTarget + if (Roles.GOVERNMENT in roles) 1 else 0
    fun enabledFor(roles: Set<String>): Boolean = roles != targetRoles && resultingGov(roles) in 1..2
    fun descFor(roles: Set<String>): String = if (roles == COMBINED_GOV_BANK) {
        t(lang, "Gobierno y Banco en el mismo miembro: ve todos los módulos y puede operar como Gobierno y como Banco (caja, tasa, nómina, cierre y pagos).", "Governo e Banco no mesmo membro: vê todos os módulos e pode operar como Governo e como Banco (caixa, taxa, folha, fechamento e pagamentos).")
    } else roleDescription(lang, primaryRoleFor(roles))

    var selectedRoles by remember(target) { mutableStateOf<Set<String>?>(null) }
    var reason by remember(target) { mutableStateOf("") }

    AppDialog(
        title = t(lang, "Cambiar rol de ${target.name}", "Mudar papel de ${target.name}"),
        lang = lang,
        onDismiss = onDismiss
    ) {
        NoticeTip(
            t(
                lang,
                "Rol actual: ${roleSetName(lang, targetRoles)}. El cambio afecta qué pestañas y acciones ve este miembro en todos los dispositivos; no mueve dinero ni cambia sus saldos.",
                "Papel atual: ${roleSetName(lang, targetRoles)}. A mudança afeta quais abas e ações este membro vê em todos os aparelhos; não move dinheiro nem muda seus saldos."
            )
        )
        Spacer(Modifier.height(10.dp))
        options.forEach { roles ->
            val enabled = enabledFor(roles)
            val selected = selectedRoles == roles
            val why = when {
                roles == targetRoles -> t(lang, "Rol actual", "Papel atual")
                resultingGov(roles) < 1 -> t(lang, "No puede quedar sin Gobierno", "Não pode ficar sem Governo")
                resultingGov(roles) > 2 -> t(lang, "Ya hay 2 Gobiernos activos", "Já há 2 Governos ativos")
                else -> descFor(roles)
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(enabled = enabled) { selectedRoles = roles }
            ) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            roleSetName(lang, roles),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        if (selected) StatusPill(t(lang, "Elegido", "Escolhido"), Tone.PRIMARY)
                    }
                    Text(why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Field(t(lang, "Motivo (opcional)", "Motivo (opcional)"), reason, { if (it.length <= 160) reason = it })
        Spacer(Modifier.height(10.dp))
        val chosen = selectedRoles
        if (chosen != null) {
            BulletList(
                listOf(
                    t(lang, "Rol: ${roleSetName(lang, targetRoles)} → ${roleSetName(lang, chosen)}", "Papel: ${roleSetName(lang, targetRoles)} → ${roleSetName(lang, chosen)}"),
                    descFor(chosen),
                    t(lang, "Se mantienen su identidad, saldos, historial y referencias.", "Mantêm-se sua identidade, saldos, histórico e referências."),
                    t(lang, "El miembro verá los módulos permitidos para su nuevo rol (o combinación).", "O membro verá os módulos permitidos para seu novo papel (ou combinação).")
                )
            )
            Spacer(Modifier.height(12.dp))
        }
        PrimaryButton(
            text = t(lang, "Revisar y confirmar rol", "Revisar e confirmar papel"),
            enabled = chosen != null,
            onClick = {
                val roles = chosen ?: return@PrimaryButton
                val payload = buildJsonObject {
                    put("memberId", target.deviceId)
                    if (roles == COMBINED_GOV_BANK) {
                        put("roles", buildJsonArray {
                            add(kotlinx.serialization.json.JsonPrimitive(Roles.GOVERNMENT))
                            add(kotlinx.serialization.json.JsonPrimitive(Roles.BANK))
                        })
                    } else {
                        put("role", primaryRoleFor(roles))
                    }
                    put("reason", reason.trim())
                }
                repo.proposeChange(
                    type = "member.role.set",
                    payload = payload,
                    title = t(lang, "Cambiar rol de ${target.name}", "Mudar papel de ${target.name}"),
                    impacts = listOf(
                        t(lang, "Rol de ${target.name}: ${roleSetName(lang, targetRoles)} → ${roleSetName(lang, roles)}", "Papel de ${target.name}: ${roleSetName(lang, targetRoles)} → ${roleSetName(lang, roles)}"),
                        descFor(roles),
                        t(lang, "No cambia el dinero ni los registros; solo los permisos y pestañas de ese miembro.", "Não muda o dinheiro nem os registros; apenas as permissões e abas desse membro."),
                        t(lang, if (reason.trim().isNotBlank()) "Motivo: ${reason.trim()}" else "Sin motivo indicado.", if (reason.trim().isNotBlank()) "Motivo: ${reason.trim()}" else "Sem motivo indicado.")
                    ),
                    confirmLabel = t(lang, "Cambiar rol", "Mudar papel")
                )
                onDismiss()
            }
        )
        Spacer(Modifier.height(4.dp))
        SecondaryButton(t(lang, "Cancelar", "Cancelar"), onClick = onDismiss)
    }
}

@Composable
private fun RecoveryDialog(
    target: Member,
    lang: String,
    repo: Repository,
    onDismiss: () -> Unit
) {
    var grant by remember(target) { mutableStateOf<RecoveryGrant?>(null) }
    var pin by remember(target) { mutableStateOf("") }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var loading by remember(target) { mutableStateOf(false) }
    var view by remember { mutableStateOf("qr") }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    val encoded = remember(grant) { grant?.let { encodeRecoveryGrant(it) } }
    val qrBitmap = remember(encoded, view) {
        if (view == "qr") encoded?.let { makeQr(it) } else null
    }

    AppDialog(
        title = t(lang, "Recuperar acceso de ${target.name}", "Recuperar acesso de ${target.name}"),
        lang = lang,
        onDismiss = onDismiss
    ) {
        NoticeTip(
            t(
                lang,
                "Este código sirve una sola vez durante 24 h. Quien lo escanee podrá entrar como ${target.name} y recibir todos sus datos; no lo compartas con cualquiera.",
                "Este código serve uma só vez durante 24 h. Quem escanear poderá entrar como ${target.name} e receber todos os seus dados; não compartilhe com qualquer um."
            )
        )
        Spacer(Modifier.height(12.dp))
        if (grant == null) {
            PinField(t(lang, "PIN de aprobación", "PIN de aprovação"), pin, { pin = it; error = null })
            if (error != null) ErrorLine(errorText(lang, error!!))
            Spacer(Modifier.height(8.dp))
            PrimaryButton(
                text = t(lang, "Generar código con PIN", "Gerar código com PIN"),
                enabled = pin.length == 4 && !loading,
                onClick = {
                    loading = true
                    error = null
                    scope.launch {
                        val (created, err) = repo.createRecoveryGrant(target.deviceId, pin)
                        loading = false
                        pin = ""
                        if (created == null) error = err ?: "forbidden_or_status" else grant = created
                    }
                }
            )
        } else {
            val current = grant!!
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    t(lang, "Para: ", "Para: ") + current.memberName + " · " + roleName(lang, current.memberRole),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(t(lang, "Vence ", "Vence ") + fmtTime(current.expiresAt), Tone.WARNING)
            }
            Spacer(Modifier.height(8.dp))
            SegmentedToggle(
                options = listOf("qr" to "QR", "code" to t(lang, "Código", "Código")),
                selected = view,
                onSelect = { view = it }
            )
            Spacer(Modifier.height(12.dp))
            if (view == "qr") {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (qrBitmap != null) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = t(lang, "QR de recuperación", "QR de recuperação"),
                            modifier = Modifier
                                .size(230.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(androidx.compose.ui.graphics.Color.White)
                                .padding(8.dp)
                        )
                    } else {
                        ErrorLine(t(lang, "No se pudo dibujar el QR.", "Não foi possível desenhar o QR."))
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t(lang, "El dispositivo nuevo lo escanea en Acceder → Recuperar cuenta.", "O aparelho novo escaneia em Acessar → Recuperar conta."),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                }
            } else if (encoded != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    SelectionContainer {
                        Text(
                            encoded,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(encoded))
                        copied = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (copied) t(lang, "Código copiado", "Código copiado") else t(lang, "Copiar código", "Copiar código"))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        BulletList(
            listOf(
                t(lang, "1. En el dispositivo nuevo: Acceder → Recuperar cuenta.", "1. No aparelho novo: Acessar → Recuperar conta."),
                t(lang, "2. Escanea este QR o pega el código y crea un PIN nuevo.", "2. Escaneie este QR ou cole o código e crie um PIN novo."),
                t(lang, "3. La solicitud llega sola a este dispositivo; la cuenta se actualiza y los datos se descargan automáticamente.", "3. A solicitação chega sozinha a este aparelho; a conta é atualizada e os dados baixam automaticamente."),
                t(lang, "4. Conserva su rol (${memberRoleName(lang, target)}), saldos, multas e historial. El dispositivo anterior pierde el acceso.", "4. Mantém seu papel (${memberRoleName(lang, target)}), saldos, multas e histórico. O aparelho anterior perde o acesso.")
            )
        )
        Spacer(Modifier.height(10.dp))
        SecondaryButton(t(lang, "Cerrar", "Fechar"), onClick = onDismiss)
    }
}

private fun roleOrder(role: String): Int = when (role) {
    Roles.GOVERNMENT -> 0
    Roles.BANK -> 1
    Roles.OBSERVER -> 2
    else -> 3
}
