package dev.raas.migov

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Groups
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
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.launch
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

@Composable
fun MembersScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId }
    val role = me?.role ?: Roles.OBSERVER
    val govCount = st.members.count { it.role == Roles.GOVERNMENT && it.active }
    val allowedRoles = when (role) {
        Roles.GOVERNMENT -> if (govCount < 2) {
            listOf(Roles.OBSERVER, Roles.MINOR, Roles.BANK, Roles.GOVERNMENT)
        } else {
            listOf(Roles.OBSERVER, Roles.MINOR, Roles.BANK)
        }
        Roles.BANK -> listOf(Roles.OBSERVER, Roles.MINOR)
        else -> emptyList()
    }
    var selectedRole by remember { mutableStateOf(allowedRoles.firstOrNull() ?: Roles.MINOR) }
    var invite by remember { mutableStateOf<Invite?>(null) }
    var inviteView by remember { mutableStateOf("qr") }
    var copied by remember(invite) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(allowedRoles) {
        if (allowedRoles.isNotEmpty() && allowedRoles.none { it == selectedRole }) {
            selectedRole = allowedRoles.first()
            invite = null
        }
    }

    val encodedInvite = remember(invite) { invite?.let { encodeInvite(it) } }
    val qrBitmap = remember(encodedInvite, inviteView) {
        if (inviteView == "qr") encodedInvite?.let { makeQr(it) } else null
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.Default.Groups,
                t(lang, "Miembros", "Membros"),
                t(lang, "Tu familia y quién puede entrar al país.", "Sua família e quem pode entrar no país.")
            )
        }

        if (allowedRoles.isNotEmpty()) {
            item {
                SectionCard(title = t(lang, "Invitar a alguien", "Convidar alguém")) {
                    Text(
                        t(lang, "Elige su rol y comparte una invitación de un solo uso.", "Escolha o papel e compartilhe um convite de uso único."),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.padding(top = 6.dp))
                    ChipPicker(
                        options = allowedRoles.map { it to roleName(lang, it) },
                        selected = selectedRole,
                        onSelect = { selectedRole = it; invite = null; copied = false }
                    )
                    if (invite == null) {
                        Spacer(Modifier.padding(top = 8.dp))
                        PrimaryButton(
                            text = t(lang, "Crear invitación", "Criar convite"),
                            onClick = { scope.launch { invite = repo.createInvite(selectedRole) } }
                        )
                    } else {
                        val current = invite!!
                        Spacer(Modifier.padding(top = 10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                t(lang, "Para: ", "Para: ") + roleName(lang, current.role),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            StatusPill(
                                t(lang, "Vence ", "Vence ") + fmtTime(current.expiresAt),
                                Tone.NEUTRAL
                            )
                        }
                        Spacer(Modifier.padding(top = 8.dp))
                        SegmentedToggle(
                            options = listOf("qr" to "QR", "code" to t(lang, "Código", "Código")),
                            selected = inviteView,
                            onSelect = { inviteView = it }
                        )
                        Spacer(Modifier.padding(top = 12.dp))
                        if (inviteView == "qr") {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (qrBitmap != null) {
                                    Image(
                                        bitmap = qrBitmap.asImageBitmap(),
                                        contentDescription = t(lang, "QR de invitación", "QR do convite"),
                                        modifier = Modifier
                                            .size(260.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(androidx.compose.ui.graphics.Color.White)
                                            .padding(8.dp)
                                    )
                                } else {
                                    ErrorLine(t(lang, "No se pudo dibujar el QR.", "Não foi possível desenhar o QR."))
                                }
                                Spacer(Modifier.padding(top = 6.dp))
                                Text(
                                    t(lang, "Muéstralo para que lo escaneen.", "Mostre para que escaneiem."),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else if (encodedInvite != null) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                SelectionContainer {
                                    Text(
                                        encodedInvite,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }
                            Spacer(Modifier.padding(top = 8.dp))
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(encodedInvite))
                                    copied = true
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (copied) t(lang, "Código copiado", "Código copiado") else t(lang, "Copiar código", "Copiar código"))
                            }
                        }
                        Spacer(Modifier.padding(top = 8.dp))
                        SecondaryButton(
                            text = t(lang, "Cerrar invitación", "Fechar convite"),
                            onClick = { invite = null; copied = false }
                        )
                    }
                }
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
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Avatar(m.name, m.avatar, size = 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            m.name + if (m.deviceId == myId) " (" + t(lang, "tú", "você") + ")" else "",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        val age = if (m.role == Roles.MINOR) ageFromBirthDate(m.birthDate) else null
                        val detail = buildList {
                            add(roleName(lang, m.role))
                            if (age != null) add(t(lang, "$age años", "$age anos"))
                            if (m.role == Roles.MINOR && m.username.isNotBlank()) add("@${m.username}")
                        }.joinToString(" · ")
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        roleName(lang, m.role),
                        if (!m.active || m.settled) Tone.NEUTRAL else roleTone(m.role)
                    )
                }
                if (m.role == Roles.MINOR && (!m.active || m.settled)) {
                    Spacer(Modifier.padding(top = 6.dp))
                    InfoRow(
                        t(lang, "Estado", "Estado"),
                        if (m.settled) t(lang, "Liquidado al cumplir 18", "Liquidado ao completar 18")
                        else t(lang, "Inactivo", "Inativo")
                    )
                }
            }
        }
    }
}

private fun roleOrder(role: String): Int = when (role) {
    Roles.GOVERNMENT -> 0
    Roles.BANK -> 1
    Roles.OBSERVER -> 2
    else -> 3
}
