package dev.raas.migov

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
private fun PinKey(modifier: Modifier = Modifier, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.size(68.dp).clip(CircleShape).clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
fun LockScreen(ui: UiState, repo: Repository, lang: String) {
    val id = ui.identity
    val meRole = ui.state?.members?.firstOrNull { it.deviceId == id?.deviceId }?.role ?: id?.role
    var pin by remember { mutableStateOf("") }
    var confirmReset by remember { mutableStateOf(false) }
    var nowMs by remember { mutableStateOf(System.currentTimeMillis()) }
    val remainingSec = ((ui.pinLockedUntil - nowMs + 999L) / 1000L).coerceAtLeast(0L)
    LaunchedEffect(ui.pinLockedUntil) {
        nowMs = System.currentTimeMillis()
        while (ui.pinLockedUntil > System.currentTimeMillis()) {
            delay(250)
            nowMs = System.currentTimeMillis()
        }
        nowMs = System.currentTimeMillis()
    }

    LaunchedEffect(ui.pinError) {
        if (ui.pinError) pin = ""
    }

    fun push(digit: String) {
        if (remainingSec > 0L || pin.length >= 4) return
        repo.clearPinError()
        val next = pin + digit
        pin = next
        if (next.length == 4) repo.unlockWithPin(next)
    }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LanguageSwitch(lang, repo)
            }
            Spacer(Modifier.weight(1f))
            BrandMark(size = 64.dp)
            Spacer(Modifier.height(18.dp))
            Text(
                t(lang, "Hola de nuevo", "Olá de novo"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            Text(
                id?.name ?: "",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(
                t(lang, "Ingresa tu PIN", "Digite seu PIN"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(24.dp))
            PinDots(pin.length)
            Spacer(Modifier.height(12.dp))
            Box(Modifier.height(36.dp), contentAlignment = Alignment.Center) {
                if (remainingSec > 0L) {
                    Text(
                        t(
                            lang,
                            "PIN bloqueado por demasiados intentos. Espera ${remainingSec} s.",
                            "PIN bloqueado por muitas tentativas. Aguarde ${remainingSec} s."
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                } else if (ui.pinError) {
                    Text(
                        errorText(lang, "wrong_pin"),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            val rows = listOf(
                listOf("1", "2", "3"),
                listOf("4", "5", "6"),
                listOf("7", "8", "9"),
                listOf("back", "0", "empty")
            )
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                rows.forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { key ->
                            when (key) {
                                "empty" -> Spacer(Modifier.size(68.dp))
                                "back" -> PinKey(onClick = { if (pin.isNotEmpty()) { repo.clearPinError(); pin = pin.dropLast(1) } }) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Backspace,
                                        contentDescription = t(lang, "Borrar", "Apagar"),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                else -> PinKey(onClick = { push(key) }) {
                                    Text(
                                        key,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (meRole == Roles.MINOR) {
                Text(
                    t(
                        lang,
                        "¿Olvidaste tu PIN? Un menor no puede borrar este dispositivo; pide a Gobierno un código de recuperación.",
                        "Esqueceu seu PIN? Um menor não pode apagar este aparelho; peça ao Governo um código de recuperação."
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
            } else {
                TextButton(onClick = { confirmReset = true }) {
                    Text(t(lang, "Olvidé mi PIN", "Esqueci meu PIN"))
                }
            }
        }
    }
    if (confirmReset && meRole != Roles.MINOR) {
        ConfirmDialog(
            title = t(lang, "¿Restablecer este dispositivo?", "Redefinir este aparelho?"),
            message = t(lang, "Se borrarán los datos de este perfil. Si tienes una copia de seguridad, podrás restaurarla después.", "Os dados deste perfil serão apagados. Se tiver um backup, poderá restaurá-lo depois."),
            lang = lang,
            onDismiss = { confirmReset = false },
            onConfirm = { repo.resetDevice() }
        )
    }
}
