package dev.raas.migov

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId

private fun profileTitle(lang: String, profile: String): String = when (profile) {
    "gov" -> t(lang, "Gobierno", "Governo")
    "bank" -> t(lang, "Banco", "Banco")
    else -> t(lang, "Cliente", "Cliente")
}

private fun inviteAllowedForProfile(profile: String, role: String): Boolean = when (profile) {
    "gov" -> role == Roles.GOVERNMENT
    "bank" -> role == Roles.BANK
    else -> role == Roles.OBSERVER || role == Roles.MINOR
}

fun loadAvatarBase64(context: Context, uri: Uri): String? = try {
    val src = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    if (src == null) null else {
        val side = minOf(src.width, src.height)
        val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, 64, 64, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 55, out)
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
} catch (_: Exception) {
    null
}

@Composable
private fun OnboardingHeader(onBack: (() -> Unit)?, lang: String, repo: Repository) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t(lang, "Atrás", "Voltar"))
            }
        } else {
            BrandMark(size = 34.dp)
        }
        Spacer(Modifier.weight(1f))
        LanguageSwitch(lang, repo)
    }
}

@Composable
private fun ProfileCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(48.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                Icons.Default.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun HeroIcon(icon: ImageVector) {
    Box(
        Modifier.size(64.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
    }
}

private fun pinStepError(pin: String, pin2: String, lang: String): String? = when {
    pin.length != 4 || !pin.all { it.isDigit() } -> errorText(lang, "invalid_pin")
    pin != pin2 -> t(lang, "Los PIN no coinciden.", "Os PINs não coincidem.")
    else -> null
}

@Composable
fun OnboardingScreen(ui: UiState, repo: Repository, lang: String) {
    var screen by rememberSaveable { mutableStateOf("welcome") }
    var profile by rememberSaveable { mutableStateOf("") }

    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        when (screen) {
            "welcome" -> WelcomeScreen(ui, lang, repo, onAccess = { screen = "profile" }, onRecover = { screen = "recover" })
            "profile" -> ProfilePickerScreen(lang, repo, onBack = { screen = "welcome" }) { chosen ->
                profile = chosen
                screen = if (chosen == "gov") "government" else "join"
            }
            "recover" -> RecoveryFlow(ui = ui, repo = repo, lang = lang, onBack = { screen = "welcome" })
            "government" -> GovernmentChoiceScreen(
                lang = lang,
                repo = repo,
                onBack = { screen = "profile" },
                onCreate = { screen = "create" },
                onJoin = { screen = "join" }
            )
            "create" -> CreateCountryWizard(ui, repo, lang, onBack = { screen = "government" })
            else -> JoinFlow(
                ui = ui,
                repo = repo,
                lang = lang,
                profile = profile.ifBlank { "client" },
                onBack = { screen = if (profile == "gov") "government" else "profile" }
            )
        }
    }
}

@Composable
private fun WelcomeScreen(ui: UiState, lang: String, repo: Repository, onAccess: () -> Unit, onRecover: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            LanguageSwitch(lang, repo)
        }
        if (ui.flash == "country_deleted" || ui.flash == "account_removed") {
            Spacer(Modifier.height(8.dp))
            FlashBanner(ui.flash, ui.flashOk, lang) { repo.clearFlash() }
        }
        Spacer(Modifier.weight(1f))
        BrandMark(size = 84.dp)
        Spacer(Modifier.height(20.dp))
        Text(
            "MIGOV",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(8.dp))
        Text(
            t(lang, "Tu familia, su banco y su gobierno.", "Sua família, seu banco e seu governo."),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.weight(1f))
        PrimaryButton(t(lang, "Acceder", "Acessar"), onClick = onAccess)
        Spacer(Modifier.height(6.dp))
        TextButton(onClick = onRecover) {
            Text(t(lang, "¿Perdiste el acceso? Recuperar cuenta", "Perdeu o acesso? Recuperar conta"))
        }
    }
}

@Composable
private fun RecoveryFlow(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(0) }
    var method by rememberSaveable { mutableStateOf("qr") }
    var grantText by rememberSaveable { mutableStateOf("") }
    var errorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pin by rememberSaveable { mutableStateOf("") }
    var pin2 by rememberSaveable { mutableStateOf("") }
    var submitting by rememberSaveable { mutableStateOf(false) }
    val grant = remember(grantText) { decodeRecoveryGrant(grantText) }

    LaunchedEffect(ui.flash) {
        if (ui.flash != null && !ui.flashOk) submitting = false
    }
    BackHandler(enabled = step > 0) { step -= 1 }

    fun acceptGrant(text: String) {
        val g = decodeRecoveryGrant(text)
        errorKey = when {
            g == null -> "invalid_recovery"
            g.expiresAt in 1..System.currentTimeMillis() -> "recovery_expired"
            else -> null
        }
        if (g != null && errorKey == null) {
            grantText = text.trim()
            step = 1
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { acceptGrant(it) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .padding(24.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (step == 0) onBack() else step -= 1 }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t(lang, "Atrás", "Voltar"))
            }
            Spacer(Modifier.weight(1f))
            LanguageSwitch(lang, repo)
        }

        if (step == 0) {
            Spacer(Modifier.height(8.dp))
            HeroIcon(Icons.Default.QrCodeScanner)
            Spacer(Modifier.height(18.dp))
            Text(
                t(lang, "Recuperar cuenta", "Recuperar conta"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(6.dp))
            Text(
                t(
                    lang,
                    "Pide a Gobierno o Banco un código de recuperación (dura 24 h y sirve una vez). Luego tus datos se descargan solos en este dispositivo.",
                    "Peça a Governo ou Banco um código de recuperação (dura 24 h e serve uma vez). Depois seus dados baixam sozinhos neste aparelho."
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(20.dp))
            SegmentedToggle(
                options = listOf("qr" to "QR", "code" to t(lang, "Código", "Código")),
                selected = method,
                onSelect = { method = it; errorKey = null }
            )
            Spacer(Modifier.height(20.dp))
            if (method == "qr") {
                Text(
                    t(lang, "Apunta la cámara al QR de recuperación.", "Aponte a câmera para o QR de recuperação."),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(14.dp))
                PrimaryButton(
                    t(lang, "Escanear QR", "Escanear QR"),
                    onClick = {
                        val opts = ScanOptions()
                            .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                            .setPrompt(t(lang, "Escanea el QR de recuperación", "Escaneie o QR de recuperação"))
                            .setBeepEnabled(false)
                            .setOrientationLocked(false)
                        scanLauncher.launch(opts)
                    }
                )
            } else {
                Field(
                    t(lang, "Pega el código de recuperación", "Cole o código de recuperação"),
                    grantText,
                    { grantText = it; errorKey = null },
                    singleLine = false
                )
                Spacer(Modifier.height(8.dp))
                PrimaryButton(
                    t(lang, "Continuar", "Continuar"),
                    enabled = grantText.isNotBlank(),
                    onClick = { acceptGrant(grantText) }
                )
            }
            if (errorKey != null) {
                Spacer(Modifier.height(10.dp))
                ErrorLine(errorText(lang, errorKey!!))
            }
        } else {
            val g = grant
            Spacer(Modifier.height(8.dp))
            HeroIcon(Icons.Default.Lock)
            Spacer(Modifier.height(18.dp))
            Text(
                t(lang, "Crea un PIN nuevo", "Crie um PIN novo"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            if (g != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    t(
                        lang,
                        "Cuenta: ${g.memberName} · ${roleName(lang, g.memberRole)} · código de ${g.inviterName}",
                        "Conta: ${g.memberName} · ${roleName(lang, g.memberRole)} · código de ${g.inviterName}"
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                t(lang, "4 dígitos para entrar a tu perfil en este dispositivo.", "4 dígitos para entrar no seu perfil neste aparelho."),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(16.dp))
            PinField(t(lang, "PIN", "PIN"), pin, { pin = it; errorKey = null })
            PinField(t(lang, "Repetir PIN", "Repetir PIN"), pin2, { pin2 = it; errorKey = null })
            Spacer(Modifier.height(6.dp))
            NoticeTip(
                t(
                    lang,
                    "Conservas tu rol, saldos, multas e historial. El dispositivo anterior pierde el acceso en cuanto se confirme; los datos se descargan automáticamente.",
                    "Você mantém seu papel, saldos, multas e histórico. O aparelho anterior perde o acesso assim que confirmado; os dados baixam automaticamente."
                )
            )
            if (errorKey != null) {
                Spacer(Modifier.height(8.dp))
                ErrorLine(errorText(lang, errorKey!!))
            } else if (ui.flash != null && !ui.flashOk) {
                Spacer(Modifier.height(8.dp))
                ErrorLine(errorText(lang, ui.flash!!))
            }
            Spacer(Modifier.height(16.dp))
            PrimaryButton(
                t(lang, "Recuperar mi cuenta", "Recuperar minha conta"),
                enabled = pin.length == 4 && pin2.length == 4 && !submitting && g != null,
                onClick = {
                    val err = pinStepError(pin, pin2, lang)
                    if (err != null) {
                        errorKey = if (pin != pin2) "pin_mismatch" else "invalid_pin"
                    } else if (g != null) {
                        submitting = true
                        repo.joinWithRecovery(grantText, pin)
                    }
                }
            )
        }
    }
}

@Composable
private fun ProfilePickerScreen(lang: String, repo: Repository, onBack: () -> Unit, onPick: (String) -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp).verticalScroll(rememberScrollState())
    ) {
        OnboardingHeader(onBack, lang, repo)
        Spacer(Modifier.height(20.dp))
        Text(
            t(lang, "¿Cómo quieres entrar?", "Como você quer entrar?"),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            t(lang, "Elige tu perfil para continuar.", "Escolha seu perfil para continuar."),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ProfileCard(
                Icons.Default.AccountBalance,
                t(lang, "Gobierno", "Governo"),
                t(lang, "Crea un país o únete con invitación", "Crie um país ou entre com convite")
            ) { onPick("gov") }
            ProfileCard(
                Icons.Default.AccountBalanceWallet,
                t(lang, "Banco", "Banco"),
                t(lang, "Gestiona la caja, la tasa y los pagos", "Cuida do caixa, da taxa e dos pagamentos")
            ) { onPick("bank") }
            ProfileCard(
                Icons.Default.Person,
                t(lang, "Cliente", "Cliente"),
                t(lang, "Trabaja, paga y ahorra en familia", "Trabalhe, pague e economize em família")
            ) { onPick("client") }
        }
    }
}

@Composable
private fun GovernmentChoiceScreen(
    lang: String,
    repo: Repository,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onJoin: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(24.dp).verticalScroll(rememberScrollState())
    ) {
        OnboardingHeader(onBack, lang, repo)
        Spacer(Modifier.height(20.dp))
        Text(
            t(lang, "Gobierno", "Governo"),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(6.dp))
        Text(
            t(lang, "¿Qué quieres hacer?", "O que você quer fazer?"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ProfileCard(
                Icons.Default.Add,
                t(lang, "Crear un país", "Criar um país"),
                t(lang, "Empieza un país nuevo en este teléfono", "Comece um país novo neste aparelho"),
                onCreate
            )
            ProfileCard(
                Icons.Default.QrCodeScanner,
                t(lang, "Unirme con invitación", "Entrar com convite"),
                t(lang, "Escanea el QR o usa el código", "Escaneie o QR ou use o código"),
                onJoin
            )
        }
    }
}

@Composable
private fun CreateCountryWizard(ui: UiState, repo: Repository, lang: String, onBack: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(0) }
    var countryName by rememberSaveable { mutableStateOf("") }
    var creatorName by rememberSaveable { mutableStateOf("") }
    var currency by rememberSaveable { mutableStateOf("BRL") }
    var pin by rememberSaveable { mutableStateOf("") }
    var pin2 by rememberSaveable { mutableStateOf("") }
    var localError by rememberSaveable { mutableStateOf<String?>(null) }
    var submitting by rememberSaveable { mutableStateOf(false) }
    val total = 4

    LaunchedEffect(ui.flash) {
        if (ui.flash != null && !ui.flashOk) submitting = false
    }

    BackHandler(enabled = step > 0) { step -= 1 }

    val icon: ImageVector = when (step) {
        0 -> Icons.Default.Groups
        1 -> Icons.Default.Person
        2 -> Icons.Default.AccountBalanceWallet
        else -> Icons.Default.Lock
    }
    val title = when (step) {
        0 -> t(lang, "Nombra tu país", "Dê um nome ao seu país")
        1 -> t(lang, "¿Cómo te llamas?", "Como você se chama?")
        2 -> t(lang, "Elige tu moneda", "Escolha sua moeda")
        else -> t(lang, "Crea tu PIN", "Crie seu PIN")
    }
    val subtitle = when (step) {
        0 -> t(lang, "El nombre de tu familia o uno inventado.", "O nome da sua família ou um inventado.")
        1 -> t(lang, "Serás el primer miembro de Gobierno.", "Você será o primeiro membro do Governo.")
        2 -> t(lang, "La moneda que se muestra en la app.", "A moeda mostrada no app.")
        else -> t(lang, "4 dígitos para entrar a tu perfil.", "4 dígitos para entrar no seu perfil.")
    }

    val canContinue = when (step) {
        0 -> countryName.isNotBlank()
        1 -> creatorName.isNotBlank()
        2 -> currency.isNotBlank()
        else -> pin.length == 4 && pin2.length == 4
    }

    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (step == 0) onBack() else step -= 1 }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t(lang, "Atrás", "Voltar"))
            }
            Spacer(Modifier.weight(1f))
            LanguageSwitch(lang, repo)
        }
        Spacer(Modifier.height(8.dp))
        StepProgress(step, total, lang)
        Spacer(Modifier.height(28.dp))
        HeroIcon(icon)
        Spacer(Modifier.height(18.dp))
        Text(title, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))

        when (step) {
            0 -> Field(t(lang, "Nombre", "Nome"), countryName, {
                if (it.length <= 40) countryName = it
                localError = null
            })
            1 -> Field(t(lang, "Tu nombre", "Seu nome"), creatorName, {
                if (it.length <= 40) creatorName = it
                localError = null
            })
            2 -> {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("BRL", "USD", "EUR", "ARS", "MXN", "COP").forEach { code ->
                        FilterChip(
                            selected = currency == code,
                            onClick = { currency = code; localError = null },
                            label = { Text(code) }
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Field(t(lang, "Moneda", "Moeda"), currency, {
                    if (it.length <= 5) currency = it.uppercase()
                    localError = null
                })
            }
            else -> {
                PinField(t(lang, "PIN", "PIN"), pin, { pin = it; localError = null })
                PinField(t(lang, "Repetir PIN", "Repetir PIN"), pin2, { pin2 = it; localError = null })
            }
        }

        if (localError != null) {
            Spacer(Modifier.height(8.dp))
            ErrorLine(errorText(lang, localError!!))
        } else if (ui.flash != null && !ui.flashOk) {
            Spacer(Modifier.height(8.dp))
            ErrorLine(errorText(lang, ui.flash!!))
        }

        Spacer(Modifier.weight(1f))

        PrimaryButton(
            text = if (step < total - 1) {
                t(lang, "Continuar", "Continuar")
            } else {
                t(lang, "Crear país", "Criar país")
            },
            enabled = canContinue && !submitting,
            onClick = {
                when (step) {
                    0 -> step = 1
                    1 -> step = 2
                    2 -> {
                        if (currency.trim().length != 3) {
                            localError = "invalid_currency"
                        } else step = 3
                    }
                    else -> {
                        val err = pinStepError(pin, pin2, lang)
                        if (err != null) {
                            localError = if (pin != pin2) "pin_mismatch" else "invalid_pin"
                        } else {
                            submitting = true
                            repo.createCountry(
                                countryName.trim(),
                                creatorName.trim(),
                                currency.trim().uppercase(),
                                ZoneId.systemDefault().id,
                                pin
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun JoinFlow(ui: UiState, repo: Repository, lang: String, profile: String, onBack: () -> Unit) {
    var step by rememberSaveable { mutableStateOf(0) }
    var method by rememberSaveable { mutableStateOf("qr") }
    var inviteText by rememberSaveable { mutableStateOf("") }
    var inviteEncoded by rememberSaveable { mutableStateOf("") }
    var errorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var age by rememberSaveable { mutableStateOf("") }
    var avatarB64 by rememberSaveable { mutableStateOf("") }
    var pin by rememberSaveable { mutableStateOf("") }
    var pin2 by rememberSaveable { mutableStateOf("") }
    var submitting by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val invite = remember(inviteEncoded) { decodeInvite(inviteEncoded) }

    LaunchedEffect(ui.flash) {
        if (ui.flash != null && !ui.flashOk) submitting = false
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            loadAvatarBase64(context, uri)?.let { avatarB64 = it }
        }
    }

    fun acceptInvite(text: String) {
        val inv = decodeInvite(text)
        errorKey = when {
            inv == null -> "invalid_invite"
            inv.expiresAt in 1..System.currentTimeMillis() -> "invite_expired"
            !inviteAllowedForProfile(profile, inv.role) -> "invalid_invite_role"
            else -> null
        }
        if (inv != null && errorKey == null) {
            inviteEncoded = text.trim()
            inviteText = text.trim()
            step = 1
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { acceptInvite(it) }
    }

    BackHandler(enabled = step > 0) { step -= 1 }

    Column(
        Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .padding(24.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (step == 0) onBack() else step -= 1 }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = t(lang, "Atrás", "Voltar"))
            }
            Spacer(Modifier.weight(1f))
            LanguageSwitch(lang, repo)
        }

        when (step) {
            0 -> {
                Spacer(Modifier.height(8.dp))
                StepProgress(0, 3, lang)
                Spacer(Modifier.height(24.dp))
                HeroIcon(Icons.Default.QrCodeScanner)
                Spacer(Modifier.height(18.dp))
                Text(
                    t(lang, "Unirme con invitación", "Entrar com convite"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t(lang, "Vas a entrar como ${profileTitle(lang, profile)}.", "Você vai entrar como ${profileTitle(lang, profile)}."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(24.dp))
                SegmentedToggle(
                    options = listOf("qr" to "QR", "code" to t(lang, "Código", "Código")),
                    selected = method,
                    onSelect = { method = it; errorKey = null }
                )
                Spacer(Modifier.height(24.dp))
                if (method == "qr") {
                    Text(
                        t(lang, "Apunta la cámara al QR que te muestre tu familia.", "Aponte a câmera para o QR que sua família mostrar."),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(16.dp))
                    PrimaryButton(
                        t(lang, "Escanear QR", "Escanear QR"),
                        onClick = {
                            val opts = ScanOptions()
                                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                                .setPrompt(t(lang, "Escanea el QR de invitación", "Escaneie o QR do convite"))
                                .setBeepEnabled(false)
                                .setOrientationLocked(false)
                            scanLauncher.launch(opts)
                        }
                    )
                } else {
                    Field(
                        t(lang, "Pega el código de invitación", "Cole o código do convite"),
                        inviteText,
                        { inviteText = it; errorKey = null },
                        singleLine = false
                    )
                    Spacer(Modifier.height(8.dp))
                    PrimaryButton(
                        t(lang, "Continuar", "Continuar"),
                        enabled = inviteText.isNotBlank(),
                        onClick = { acceptInvite(inviteText) }
                    )
                }
                if (errorKey != null) {
                    Spacer(Modifier.height(10.dp))
                    ErrorLine(errorText(lang, errorKey!!))
                }
            }

            1 -> {
                val inv = invite
                Spacer(Modifier.height(8.dp))
                StepProgress(1, 3, lang)
                Spacer(Modifier.height(24.dp))
                Text(
                    t(lang, "Tu perfil", "Seu perfil"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                if (inv != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        t(lang, "Invitación de ${inv.inviterName} · ${roleName(lang, inv.role)}", "Convite de ${inv.inviterName} · ${roleName(lang, inv.role)}"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(20.dp))
                if (inv?.role == Roles.MINOR) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Avatar(name.ifBlank { "?" }, avatarB64, size = 88.dp)
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { photoLauncher.launch("image/*") }) {
                                Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (avatarB64.isBlank()) t(lang, "Foto (opcional)", "Foto (opcional)") else t(lang, "Cambiar foto", "Trocar foto"))
                            }
                            if (avatarB64.isNotBlank()) {
                                TextButton(onClick = { avatarB64 = "" }) { Text(t(lang, "Quitar", "Remover")) }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
                Field(t(lang, "Nombre", "Nome"), name, {
                    if (it.length <= 40) name = it
                    errorKey = null
                })
                if (inv?.role == Roles.MINOR) {
                    Field(t(lang, "Edad", "Idade"), age, {
                        age = it.filter { c -> c.isDigit() }.take(2)
                        errorKey = null
                    }, numeric = true)
                }
                if (errorKey != null) {
                    Spacer(Modifier.height(8.dp))
                    ErrorLine(errorText(lang, errorKey!!))
                }
                Spacer(Modifier.height(20.dp))
                PrimaryButton(
                    t(lang, "Continuar", "Continuar"),
                    onClick = {
                        val ageNum = age.toIntOrNull()
                        when {
                            name.isBlank() -> errorKey = "missing_fields"
                            inv?.role == Roles.MINOR && (ageNum == null || ageNum !in 1..17) -> errorKey = "invalid_age"
                            else -> {
                                if (inv?.role == Roles.MINOR) age = ageNum.toString()
                                step = 2
                            }
                        }
                    }
                )
            }

            else -> {
                val inv = invite
                Spacer(Modifier.height(8.dp))
                StepProgress(2, 3, lang)
                Spacer(Modifier.height(24.dp))
                HeroIcon(Icons.Default.Lock)
                Spacer(Modifier.height(18.dp))
                Text(
                    t(lang, "Crea tu PIN", "Crie seu PIN"),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    t(lang, "4 dígitos para entrar a tu perfil.", "4 dígitos para entrar no seu perfil."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(20.dp))
                PinField(t(lang, "PIN", "PIN"), pin, { pin = it; errorKey = null })
                PinField(t(lang, "Repetir PIN", "Repetir PIN"), pin2, { pin2 = it; errorKey = null })
                if (errorKey != null) {
                    Spacer(Modifier.height(8.dp))
                    ErrorLine(errorText(lang, errorKey!!))
                } else if (ui.flash != null && !ui.flashOk) {
                    Spacer(Modifier.height(8.dp))
                    ErrorLine(errorText(lang, ui.flash!!))
                }
                Spacer(Modifier.height(20.dp))
                PrimaryButton(
                    t(lang, "Unirme", "Entrar"),
                    enabled = pin.length == 4 && pin2.length == 4 && !submitting,
                    onClick = {
                        val err = pinStepError(pin, pin2, lang)
                        if (err != null) {
                            errorKey = if (pin != pin2) "pin_mismatch" else "invalid_pin"
                        } else if (inv != null) {
                            submitting = true
                            val isMinor = inv.role == Roles.MINOR
                            val birth = if (isMinor) {
                                LocalDate.now().minusYears(age.toLongOrNull() ?: 10L).toString()
                            } else ""
                            repo.joinWithInvite(
                                inviteText = inviteText,
                                name = name.trim(),
                                birthDate = birth,
                                pin = pin,
                                avatar = if (isMinor) avatarB64 else ""
                            )
                        } else {
                            errorKey = "invalid_invite"
                        }
                    }
                )
            }
        }
    }
}

@Composable
fun WaitingJoinScreen(ui: UiState, repo: Repository, lang: String) {
    val id = ui.identity
    val recovering = ui.data.pendingMode == "RECOVER"
    var confirmReset by remember { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxSize().systemBarsPadding().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                LanguageSwitch(lang, repo)
            }
            if (ui.relayStatus == RelayStatus.OFFLINE) {
                Spacer(Modifier.height(8.dp))
                OfflineBanner(lang, ui.pendingOutboxCount)
            }
            if (ui.flash != null) {
                Spacer(Modifier.height(8.dp))
                FlashBanner(ui.flash, ui.flashOk, lang) { repo.clearFlash() }
            }
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Default.HourglassEmpty,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(42.dp)
                )
            }
            Spacer(Modifier.height(20.dp))
            Text(
                if (recovering) t(lang, "Recuperando tu cuenta", "Recuperando sua conta") else t(lang, "Solicitud enviada", "Pedido enviado"),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (recovering) {
                    t(
                        lang,
                        "Avisamos a quien te dio el código. En cuanto confirme, tus datos (rol, saldos, multas e historial) se descargan automáticamente en este dispositivo. No cierres la app.",
                        "Avisamos quem te deu o código. Assim que confirmar, seus dados (papel, saldos, multas e histórico) baixam automaticamente neste aparelho. Não feche o app."
                    )
                } else {
                    t(
                        lang,
                        "Tu perfil está listo. Avisamos a quien te invitó para que te active; cuando lo haga, tus datos se descargan automáticamente.",
                        "Seu perfil está pronto. Avisamos quem te convidou para ativar você; quando ativar, seus dados baixam automaticamente."
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (ui.relayStatus == RelayStatus.ONLINE) {
                    t(lang, "En línea · esperando datos…", "Online · aguardando dados…")
                } else if (ui.relayStatus == RelayStatus.OFFLINE) {
                    t(lang, "Servidor caído · reintentaremos solos", "Servidor fora do ar · tentaremos sozinhos")
                } else {
                    t(lang, "Conectando…", "Conectando…")
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(20.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Avatar(id?.name ?: "?", size = 40.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(id?.name ?: "—", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            roleName(lang, id?.role ?: ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            if (ui.lastError != null && ui.lastError != "server_down") {
                ErrorLine(errorText(lang, ui.lastError))
                Spacer(Modifier.height(6.dp))
            }
            PrimaryButton(t(lang, "Reintentar", "Tentar novamente"), onClick = { repo.refresh() })
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { confirmReset = true }) {
                Text(t(lang, "Cancelar", "Cancelar"))
            }
        }
    }
    if (confirmReset) {
        ConfirmDialog(
            title = t(lang, "¿Cancelar el ingreso?", "Cancelar a entrada?"),
            message = t(lang, "Se borrarán los datos de este perfil y volverás al inicio.", "Os dados deste perfil serão apagados e você voltará ao início."),
            lang = lang,
            onDismiss = { confirmReset = false },
            onConfirm = { repo.resetDevice() }
        )
    }
}
