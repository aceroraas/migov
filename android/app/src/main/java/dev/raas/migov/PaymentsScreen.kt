package dev.raas.migov

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private fun paymentsGuide(lang: String): List<String> = listOf(
    t(
        lang,
        "El menor pide un pago con monto, descripción breve, método y los datos del formulario. El monto se descuenta de su saldo libre en moneda local y nunca puede ser mayor a ese saldo; se muestra su equivalente en dinero real según la tasa vigente.",
        "O menor pede um pagamento com valor, descrição breve, método e os dados do formulário. O valor sai do saldo livre em moeda local e nunca pode ser maior que esse saldo; mostra-se o equivalente em dinheiro real conforme a taxa vigente."
    ),
    t(
        lang,
        "Gobierno o Banco aprueban y pagan en un solo paso: al aprobar se descuenta de la caja real el monto en dinero real (según la tasa) y se consume la reserva. Si rechazan, la reserva vuelve al menor. Ya no hay que validar y liquidar por separado.",
        "Governo ou Banco aprovam e pagam em um só passo: ao aprovar desconta-se do caixa real o valor em dinheiro real (conforme a taxa) e consome-se a reserva. Se recusarem, a reserva volta ao menor. Não é mais preciso validar e liquidar separadamente."
    ),
    t(
        lang,
        "Banco define los métodos y formularios en Banco → Métodos de pago: Pix (código copia e cola o foto del QR), Pago Móvil (código de banco, cédula, teléfono y monto real) y Transferencia bancaria (número de cuenta, tipo, banco y monto real). Solo Banco ve la foto temporal, que se borra al resolver el pago.",
        "Banco define os métodos e formulários em Banco → Métodos de pagamento: Pix (código copia e cola ou foto do QR), Pago Móvil (código do banco, cédula, telefone e valor real) e Transferência bancária (número da conta, tipo, banco e valor real). Só o Banco vê a foto temporária, que é apagada ao resolver o pagamento."
    ),
    t(
        lang,
        "Cada acción pide confirmación con su impacto y las aprobaciones piden PIN. Todo queda firmado en el Historial.",
        "Cada ação pede confirmação com seu impacto e as aprovações pedem PIN. Tudo fica assinado no Histórico."
    )
)

private fun paymentTone(status: String): Tone = when (status) {
    PaymentStatus.PAID -> Tone.SUCCESS
    PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY -> Tone.PRIMARY
    PaymentStatus.REJECTED, PaymentStatus.BLOCKED, PaymentStatus.FAILED -> Tone.DANGER
    else -> Tone.NEUTRAL
}

private val APPROVED_STATUSES = setOf(PaymentStatus.GOV_APPROVED, PaymentStatus.READY, PaymentStatus.PAID)
private val REJECTED_STATUSES = setOf(PaymentStatus.REJECTED, PaymentStatus.BLOCKED, PaymentStatus.FAILED)

@Composable
fun PaymentsScreen(ui: UiState, repo: Repository, lang: String) {
    val st = ui.state ?: return
    val myId = ui.identity?.deviceId ?: ""
    val me = st.members.firstOrNull { it.deviceId == myId && it.active }
    val role = me?.role ?: Roles.OBSERVER
    val isGov = me?.hasRole(Roles.GOVERNMENT) == true
    val isBank = me?.hasRole(Roles.BANK) == true
    val isMinor = me?.hasRole(Roles.MINOR) == true
    if (!Roles.canSeeModule(role, "payments")) return
    val nameOf = { id: String -> st.members.firstOrNull { it.deviceId == id }?.name ?: shortId(id) }
    val activeMethods = st.paymentMethods.filter { it.active }

    var showForm by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf("") }
    var method by remember { mutableStateOf(activeMethods.firstOrNull()?.name ?: "Pix") }
    var concept by remember { mutableStateOf("") }
    var fieldValues by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pendingPhotoKey by remember { mutableStateOf<String?>(null) }
    var pendingCameraKey by remember { mutableStateOf<String?>(null) }
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<PromptSpec?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var selectedMinorId by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val key = pendingPhotoKey
        pendingPhotoKey = null
        if (uri != null && key != null) {
            val b64 = loadPaymentPhotoBase64(context, uri)
            if (b64 == null) localError = "invalid_field_value"
            else { fieldValues = fieldValues + (key to b64); localError = null }
        }
    }
    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val key = pendingCameraKey
        val uri = cameraUri
        pendingCameraKey = null
        cameraUri = null
        if (ok && key != null && uri != null) {
            val b64 = loadPaymentPhotoBase64(context, uri)
            if (b64 == null) localError = "invalid_field_value"
            else { fieldValues = fieldValues + (key to b64); localError = null }
        }
    }
    fun launchCamera(key: String) {
        val uri = createPaymentPhotoUri(context)
        if (uri == null) {
            localError = "camera_error"
            pendingCameraKey = null
            return
        }
        pendingCameraKey = key
        cameraUri = uri
        takePictureLauncher.launch(uri)
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val key = pendingCameraKey
        if (granted && key != null) launchCamera(key)
        else {
            pendingCameraKey = null
            localError = "camera_permission"
        }
    }
    fun startCamera(key: String) {
        pendingPhotoKey = null
        pendingCameraKey = key
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCamera(key)
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    LaunchedEffect(activeMethods.map { it.name }) {
        if (activeMethods.isNotEmpty() && activeMethods.none { it.name == method }) method = activeMethods.first().name
    }
    LaunchedEffect(method) { fieldValues = emptyMap() }

    val myAcc = st.accounts[myId] ?: Account(myId)
    val blocking = Reducer.hasBlockingFine(st, myId)
    val selectedMethod = activeMethods.firstOrNull { it.name == method } ?: st.paymentMethods.firstOrNull { it.name == method }
    val formDefs = selectedMethod?.formFields().orEmpty()
    val effectiveRate = Reducer.effectiveRatePpm(st, System.currentTimeMillis())
    val parsedAmount = parseAmountCents(amountText)
    val realEstimate = if (parsedAmount != null && parsedAmount > 0 && effectiveRate > 0) Reducer.countryToRealCents(parsedAmount, effectiveRate) else 0L

    val subtitle = when (role) {
        Roles.MINOR -> t(lang, "Pide un pago; Gobierno aprueba y Banco paga.", "Peça um pagamento; Governo aprova e Banco paga.")
        Roles.GOVERNMENT -> t(lang, "Revisa y aprueba solicitudes de pago.", "Revise e aprove solicitações de pagamento.")
        Roles.BANK -> t(lang, "Valida y paga las solicitudes aprobadas.", "Valide e pague as solicitações aprovadas.")
        else -> t(lang, "Solicitudes de pago y su avance.", "Solicitações de pagamento e seu andamento.")
    }

    val mine = st.paymentRequests.filter { it.minorId == myId }
    val pendingMine = mine.filter { it.status == PaymentStatus.REQUESTED }.sortedByDescending { it.createdAt }
    val approvedMine = mine.filter { it.status in APPROVED_STATUSES }.sortedByDescending { it.createdAt }
    val rejectedMine = mine.filter { it.status in REJECTED_STATUSES || it.status == PaymentStatus.CANCELLED }.sortedByDescending { it.createdAt }
    val totalApprovedCents = approvedMine.sumOf { it.amountCents }
    val totalRejectedCents = mine.filter { it.status in REJECTED_STATUSES }.sumOf { it.amountCents }

    val ordered = st.paymentRequests.sortedWith(
        compareBy(
            { req ->
                when (role) {
                    Roles.GOVERNMENT -> if (req.status == PaymentStatus.REQUESTED) 0 else 1
                    Roles.BANK -> if (req.status == PaymentStatus.GOV_APPROVED || req.status == PaymentStatus.READY) 0 else 1
                    Roles.MINOR -> if (req.minorId == myId) 0 else 1
                    else -> 1
                }
            },
            { -it.createdAt }
        )
    )

    val selectedMinor = st.members.firstOrNull { it.deviceId == selectedMinorId }
    BackHandler(enabled = !isMinor && selectedMinorId != null) { selectedMinorId = null }
    if (!isMinor) {
        if (selectedMinor != null) {
            AdminMinorPaymentsScreen(
                ui = ui, repo = repo, lang = lang, minor = selectedMinor,
                isGov = isGov, isBank = isBank, onBack = { selectedMinorId = null }
            )
        } else {
            AdminPaymentsHub(
                ui = ui, repo = repo, lang = lang, st = st,
                onOpenMinor = { selectedMinorId = it.deviceId }
            )
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(Icons.AutoMirrored.Filled.Send, t(lang, "Pagos", "Pagamentos"), subtitle, onHelp = { showGuide = true })
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan los pagos", "Como funcionam os pagamentos"),
                lines = paymentsGuide(lang).take(3),
                lang = lang,
                seen = "payments" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("payments") }
            )
        }
        if (localError != null) {
            item { ErrorLine(errorText(lang, localError!!)) }
        }

        if (isMinor && me?.settled != true) {
            item {
                BalanceHero(
                    label = t(lang, "Saldo libre", "Saldo livre"),
                    value = fmtMoney(myAcc.freeCents, st.currency),
                    note = t(lang, "Reservado: ", "Reservado: ") + fmtMoney(myAcc.reservedCents, st.currency),
                    emphasize = true
                )
            }
            if (blocking) {
                item {
                    NoticeTip(t(lang, "Tienes una multa pendiente o en apelación: no puedes pedir pagos hasta regularizarla.", "Você tem uma multa pendente ou em recurso: não pode pedir pagamentos até regularizar."))
                }
            }
            if (activeMethods.isEmpty()) {
                item {
                    NoticeTip(t(lang, "El Banco todavía no configuró métodos de pago activos.", "O Banco ainda não configurou métodos de pagamento ativos."))
                }
            }
            item {
                if (!showForm) {
                    PrimaryButton(
                        text = t(lang, "Pedir un pago", "Pedir um pagamento"),
                        enabled = !blocking && activeMethods.isNotEmpty(),
                        onClick = {
                            showForm = true
                            localError = null
                            if (activeMethods.none { it.name == method } && activeMethods.isNotEmpty()) method = activeMethods.first().name
                            fieldValues = emptyMap()
                        }
                    )
                } else {
                    SectionCard(title = t(lang, "Nuevo pago", "Novo pagamento")) {
                        NoticeTip(t(lang, "Saldo libre disponible: ${fmtMoney(myAcc.freeCents, st.currency)}. No puedes pedir un pago mayor a ese saldo.", "Saldo livre disponível: ${fmtMoney(myAcc.freeCents, st.currency)}. Você não pode pedir um pagamento maior que esse saldo."))
                        Spacer(Modifier.height(4.dp))
                        Field(t(lang, "Monto (${st.currency})", "Valor (${st.currency})"), amountText, { amountText = it; localError = null }, numeric = true)
                        if (parsedAmount != null && parsedAmount > 0) {
                            NoticeTip(
                                t(
                                    lang,
                                    "Equivale a ${fmtMoney(realEstimate, "real")} en dinero real (tasa vigente ${fmtPpm(effectiveRate)}). El Banco paga ese monto real al aprobar.",
                                    "Equivale a ${fmtMoney(realEstimate, "real")} em dinheiro real (taxa vigente ${fmtPpm(effectiveRate)}). O Banco paga esse valor real ao aprovar."
                                )
                            )
                            Spacer(Modifier.height(4.dp))
                        }
                        Field(t(lang, "Descripción breve", "Descrição breve"), concept, { concept = it; localError = null })
                        Spacer(Modifier.height(4.dp))
                        Text(t(lang, "Método de pago", "Método de pagamento"), style = MaterialTheme.typography.labelMedium)
                        ChipPicker(activeMethods.map { it.name to it.name }, method, { method = it; localError = null })
                        if (formDefs.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(t(lang, "Datos de ${selectedMethod?.name ?: method}", "Dados de ${selectedMethod?.name ?: method}"), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                            formDefs.forEach { def ->
                                val value = fieldValues[def.key].orEmpty()
                                val label = def.label + if (def.required) " *" else ""
                                if (def.key == "monto") {
                                    InfoRow(
                                        label,
                                        if (realEstimate > 0) "≈ ${fmtMoney(realEstimate, "real")} (" + t(lang, "según tasa", "conforme taxa") + " ${fmtPpm(effectiveRate)})" else t(lang, "Escribe el monto arriba", "Digite o valor acima"),
                                        emphasize = true
                                    )
                                } else when (def.type) {
                                    PaymentFieldType.PHOTO -> {
                                        Spacer(Modifier.height(4.dp))
                                        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (value.isBlank()) {
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { pendingPhotoKey = def.key; pendingCameraKey = null; photoLauncher.launch("image/*") },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(t(lang, "Galería", "Galeria"))
                                                }
                                                OutlinedButton(
                                                    onClick = { startCamera(def.key) },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(t(lang, "Cámara", "Câmera"))
                                                }
                                            }
                                            Text(
                                                t(lang, "Foto temporal: solo la ve el Banco y se borra al resolver el pago.", "Foto temporária: só o Banco vê e é apagada ao resolver o pagamento."),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        } else {
                                            Text(t(lang, "Foto adjunta ✓", "Foto anexada ✓"), style = MaterialTheme.typography.bodyMedium)
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                OutlinedButton(
                                                    onClick = { pendingPhotoKey = def.key; pendingCameraKey = null; photoLauncher.launch("image/*") },
                                                    modifier = Modifier.weight(1f)
                                                ) { Text(t(lang, "Cambiar", "Trocar")) }
                                                OutlinedButton(
                                                    onClick = { startCamera(def.key) },
                                                    modifier = Modifier.weight(1f)
                                                ) { Text(t(lang, "Cámara", "Câmera")) }
                                            }
                                            OutlinedButton(
                                                onClick = { fieldValues = fieldValues - def.key; localError = null },
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(t(lang, "Quitar foto", "Remover foto"))
                                            }
                                        }
                                    }
                                    PaymentFieldType.NUMBER -> Field(label, value, { fieldValues = fieldValues + (def.key to it.filter { c -> c.isDigit() || c == '.' || c == ',' }) ; localError = null }, numeric = true)
                                    PaymentFieldType.MULTILINE -> Field(label, value, { fieldValues = fieldValues + (def.key to it); localError = null }, singleLine = false)
                                    else -> Field(label, value, { fieldValues = fieldValues + (def.key to it); localError = null })
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        PrimaryButton(
                            text = t(lang, "Reservar y solicitar", "Reservar e solicitar"),
                            onClick = {
                                localError = null
                                val cents = parseAmountCents(amountText)
                                val methodObj = selectedMethod ?: PaymentMethod(method)
                                val realNow = if (cents != null && cents > 0 && effectiveRate > 0) Reducer.countryToRealCents(cents, effectiveRate) else 0L
                                val submitValues = if (formDefs.any { it.key == "monto" }) {
                                    fieldValues + ("monto" to Reducer.money(realNow, "real"))
                                } else fieldValues
                                val fieldErr = if (cents != null && cents > 0 && concept.isNotBlank()) Reducer.paymentFieldsError(methodObj, submitValues) else null
                                when {
                                    cents == null || cents <= 0 -> localError = "invalid_amount"
                                    cents > myAcc.freeCents -> localError = "insufficient_free"
                                    method.isBlank() || selectedMethod == null -> localError = "missing_method"
                                    concept.isBlank() -> localError = "missing_concept"
                                    fieldErr != null -> localError = fieldErr
                                    else -> {
                                        val newFree = (myAcc.freeCents - cents).coerceAtLeast(0L)
                                        val fieldsJson = buildJsonObject {
                                            submitValues.forEach { (k, v) -> if (v.isNotBlank()) put(k, JsonPrimitive(v.trim())) }
                                        }
                                        repo.proposeChange(
                                            type = "payment.request",
                                            payload = jsonObj(
                                                "id" to newEventId(),
                                                "amountCents" to cents,
                                                "method" to methodObj.name,
                                                "concept" to concept.trim(),
                                                "details" to "",
                                                "fields" to fieldsJson
                                            ),
                                            title = t(lang, "Pedir pago: ${concept.trim()}", "Pedir pagamento: ${concept.trim()}"),
                                            impacts = listOf(
                                                t(lang, "Monto ${fmtMoney(cents, st.currency)} (≈ ${fmtMoney(realNow, "real")} a tasa ${fmtPpm(effectiveRate)}) por ${methodObj.name}. Descripción: ${concept.trim()}.", "Valor ${fmtMoney(cents, st.currency)} (≈ ${fmtMoney(realNow, "real")} pela taxa ${fmtPpm(effectiveRate)}) por ${methodObj.name}. Descrição: ${concept.trim()}."),
                                                t(
                                                    lang,
                                                    "Se reserva ese monto: saldo libre ${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney(newFree, st.currency)}; reservado ${fmtMoney(myAcc.reservedCents, st.currency)} → ${fmtMoney(myAcc.reservedCents + cents, st.currency)}.",
                                                    "Esse valor fica reservado: saldo livre ${fmtMoney(myAcc.freeCents, st.currency)} → ${fmtMoney(newFree, st.currency)}; reservado ${fmtMoney(myAcc.reservedCents, st.currency)} → ${fmtMoney(myAcc.reservedCents + cents, st.currency)}."
                                                ),
                                                t(lang, "No sale dinero todavía: Gobierno aprueba, luego ya no puedes cancelar, y Banco valida y paga. La foto adjunta es temporal y solo la ve el Banco.", "Ainda não sai dinheiro: Governo aprova, depois você não pode cancelar, e Banco valida e paga. A foto anexada é temporária e só o Banco vê."),
                                                t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                            ),
                                            confirmLabel = t(lang, "Reservar y solicitar", "Reservar e solicitar")
                                        )
                                        amountText = ""; concept = ""; fieldValues = emptyMap()
                                        showForm = false
                                    }
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Cancelar", "Cancelar"),
                            onClick = { showForm = false; localError = null }
                        )
                    }
                }
            }
            item {
                NoticeTip(t(lang, "Puedes cancelar solo mientras la solicitud está pendiente de Gobierno. Una vez aprobada, pasa a la sección Aprobados y ya no se cancela.", "Você pode cancelar só enquanto a solicitação está pendente do Governo. Depois de aprovada, vai para a seção Aprovados e não é mais cancelada."))
            }

            item { Text(t(lang, "Solicitudes en curso", "Solicitações em andamento"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
            if (pendingMine.isEmpty()) {
                item { NoticeTip(t(lang, "No tienes solicitudes esperando aprobación de Gobierno.", "Você não tem solicitações aguardando aprovação do Governo.")) }
            }
            items(pendingMine, key = { "pend-${it.id}" }) { req ->
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(req.concept, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusPill(statusName(lang, req.status), paymentTone(req.status))
                    }
                    Text(fmtTime(req.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(fmtMoney(req.amountCents, st.currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    InfoRow(t(lang, "Método", "Método"), req.method)
                    PaymentFieldsView(req, if (isBank) Roles.BANK else role, lang)
                    Spacer(Modifier.height(6.dp))
                    SecondaryButton(
                        text = t(lang, "Cancelar solicitud", "Cancelar solicitação"),
                        onClick = {
                            repo.proposeChange(
                                type = "payment.cancel",
                                payload = jsonObj("id" to req.id),
                                title = t(lang, "Cancelar solicitud de pago", "Cancelar solicitação de pagamento"),
                                impacts = listOf(
                                    t(lang, "La solicitud «${req.concept}» se cancela y ya no se pagará.", "A solicitação «${req.concept}» é cancelada e não será mais paga."),
                                    t(lang, "Se libera la reserva de ${fmtMoney(req.amountCents, st.currency)} y vuelve a tu saldo libre.", "A reserva de ${fmtMoney(req.amountCents, st.currency)} é liberada e volta ao seu saldo livre."),
                                    t(lang, "Queda en el Historial.", "Fica no Histórico.")
                                ),
                                confirmLabel = t(lang, "Cancelar solicitud", "Cancelar solicitação")
                            )
                        }
                    )
                }
            }

            item { Text(t(lang, "Pagos aprobados", "Pagamentos aprovados"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
            item {
                SectionCard {
                    InfoRow(t(lang, "Total de pagos aprobados", "Total de pagamentos aprovados"), fmtMoney(totalApprovedCents, st.currency), emphasize = true)
                    InfoRow(t(lang, "Cantidad aprobados", "Quantidade aprovados"), approvedMine.size.toString())
                }
            }
            if (approvedMine.isEmpty()) {
                item { NoticeTip(t(lang, "Aún no tienes pagos aprobados.", "Você ainda não tem pagamentos aprovados.")) }
            }
            items(approvedMine, key = { "app-${it.id}" }) { req -> MinorPaymentResultCard(req, st.currency, lang) }

            item { Text(t(lang, "Pagos rechazados", "Pagamentos recusados"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp, start = 4.dp)) }
            item {
                SectionCard {
                    InfoRow(t(lang, "Total de pagos rechazados", "Total de pagamentos recusados"), fmtMoney(totalRejectedCents, st.currency), emphasize = true)
                    InfoRow(t(lang, "Cantidad rechazados", "Quantidade recusados"), mine.count { it.status in REJECTED_STATUSES }.toString())
                }
            }
            if (rejectedMine.isEmpty()) {
                item { NoticeTip(t(lang, "No tienes pagos rechazados ni cancelados.", "Você não tem pagamentos recusados nem cancelados.")) }
            }
            items(rejectedMine, key = { "rej-${it.id}" }) { req -> MinorPaymentResultCard(req, st.currency, lang) }
        } else if (isMinor) {
            item {
                NoticeTip(t(lang, "Tu cuenta ya fue liquidada al cumplir la mayoría de edad.", "Sua conta já foi liquidada ao completar a maioridade."))
            }
        }

    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
    if (showGuide) {
        GuideDialog(
            title = t(lang, "Guía de pagos", "Guia de pagamentos"),
            lines = paymentsGuide(lang),
            lang = lang,
            onDismiss = { showGuide = false }
        )
    }
}

@Composable
private fun AdminPaymentsHub(
    ui: UiState,
    repo: Repository,
    lang: String,
    st: CountryState,
    onOpenMinor: (Member) -> Unit
) {
    val minors = st.members.filter { it.role == Roles.MINOR }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            ModuleHeader(
                Icons.AutoMirrored.Filled.Send,
                t(lang, "Pagos", "Pagamentos"),
                t(lang, "Pagos agrupados por menor; aprobar paga de inmediato.", "Pagamentos agrupados por menor; aprovar paga na hora."),
                onHelp = null
            )
        }
        item {
            FirstTimeGuide(
                title = t(lang, "Cómo funcionan los pagos", "Como funcionam os pagamentos"),
                lines = paymentsGuide(lang).take(3),
                lang = lang,
                seen = "payments" in ui.data.seenGuides,
                onSeen = { repo.markGuideSeen("payments") }
            )
        }
        item {
            NoticeTip(
                t(
                    lang,
                    "Elige un menor para ver sus solicitudes pendientes, pagos aprobados y rechazados. Al aprobar una solicitud, el pago se ejecuta de inmediato desde la caja real en dinero real según la tasa vigente.",
                    "Escolha um menor para ver suas solicitações pendentes, pagamentos aprovados e recusados. Ao aprovar uma solicitação, o pagamento é executado na hora do caixa real em dinheiro real conforme a taxa vigente."
                )
            )
        }
        item {
            Text(
                t(lang, "Menores", "Menores"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
            )
        }
        if (minors.isEmpty()) {
            item { EmptyState(lang, "No hay menores registrados.", "Não há menores registrados.") }
        }
        items(minors, key = { it.deviceId }) { m ->
            val mine = st.paymentRequests.filter { it.minorId == m.deviceId }
            val pendingCount = mine.count { it.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY) }
            val approvedTotal = mine.filter { it.status == PaymentStatus.PAID }.sumOf { it.amountCents }
            val rejectedCount = mine.count { it.status in REJECTED_STATUSES }
            ActionRow(
                icon = Icons.AutoMirrored.Filled.Send,
                title = m.name,
                subtitle = t(
                    lang,
                    "Pendientes $pendingCount · Pagados ${fmtMoney(approvedTotal, st.currency)} · Rechazados $rejectedCount",
                    "Pendentes $pendingCount · Pagos ${fmtMoney(approvedTotal, st.currency)} · Recusados $rejectedCount"
                ),
                onClick = { onOpenMinor(m) },
                tone = if (pendingCount > 0) Tone.WARNING else Tone.PRIMARY
            )
        }
    }
}

@Composable
private fun AdminMinorPaymentsScreen(
    ui: UiState,
    repo: Repository,
    lang: String,
    minor: Member,
    isGov: Boolean,
    isBank: Boolean,
    onBack: () -> Unit
) {
    val st = ui.state ?: return
    val mine = st.paymentRequests.filter { it.minorId == minor.deviceId }
    val pending = mine.filter { it.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY) }.sortedByDescending { it.createdAt }
    val paid = mine.filter { it.status == PaymentStatus.PAID }.sortedByDescending { it.createdAt }
    val rejected = mine.filter { it.status in REJECTED_STATUSES || it.status == PaymentStatus.CANCELLED }.sortedByDescending { it.createdAt }
    val acc = st.accounts[minor.deviceId] ?: Account(minor.deviceId)
    val totalPaid = paid.sumOf { it.amountCents }
    val totalRejected = mine.filter { it.status in REJECTED_STATUSES }.sumOf { it.amountCents }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            SubScreenHeader(
                Icons.AutoMirrored.Filled.Send,
                t(lang, "Pagos de ${minor.name}", "Pagamentos de ${minor.name}"),
                lang,
                onBack = onBack,
                subtitle = t(lang, "Aprobar y pagar es un solo paso; el dinero sale de la caja real.", "Aprovar e pagar é um só passo; o dinheiro sai do caixa real.")
            )
        }
        item {
            SectionCard(title = t(lang, "Resumen", "Resumo")) {
                InfoRow(t(lang, "Saldo libre", "Saldo livre"), fmtMoney(acc.freeCents, st.currency))
                InfoRow(t(lang, "Reservado", "Reservado"), fmtMoney(acc.reservedCents, st.currency))
                InfoRow(t(lang, "Total pagado (aprobados)", "Total pago (aprovados)"), fmtMoney(totalPaid, st.currency), emphasize = true)
                InfoRow(t(lang, "Total rechazado", "Total recusado"), fmtMoney(totalRejected, st.currency))
            }
        }
        item {
            Text(
                t(lang, "Solicitudes pendientes", "Solicitações pendentes"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
            )
        }
        if (pending.isEmpty()) {
            item { NoticeTip(t(lang, "No hay solicitudes pendientes de ${minor.name}.", "Não há solicitações pendentes de ${minor.name}.")) }
        }
        items(pending, key = { "admin-p-${it.id}" }) { req ->
            AdminPendingPaymentCard(req = req, st = st, repo = repo, lang = lang, isGov = isGov, isBank = isBank, currency = st.currency)
        }
        item {
            Text(
                t(lang, "Pagos aprobados / pagados", "Pagamentos aprovados / pagos"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
            )
        }
        if (paid.isEmpty()) {
            item { NoticeTip(t(lang, "Aún no hay pagos aprobados para ${minor.name}.", "Ainda não há pagamentos aprovados para ${minor.name}.")) }
        }
        items(paid, key = { "admin-ok-${it.id}" }) { req ->
            SectionCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(fmtMoney(req.amountCents, st.currency), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                        Text(req.concept, style = MaterialTheme.typography.bodyMedium)
                        Text(fmtTime(req.createdAt).take(10) + " · ${req.method}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        StatusPill(statusName(lang, req.status), paymentTone(req.status))
                        Text(t(lang, "Pagado real ", "Pago real ") + fmtMoney(req.realAmountCents, "real"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                PaymentFieldsView(req, if (isBank) Roles.BANK else Roles.GOVERNMENT, lang)
            }
        }
        item {
            Text(
                t(lang, "Pagos rechazados", "Pagamentos recusados"),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 6.dp, start = 4.dp)
            )
        }
        if (rejected.isEmpty()) {
            item { NoticeTip(t(lang, "No hay pagos rechazados para ${minor.name}.", "Não há pagamentos recusados para ${minor.name}.")) }
        }
        items(rejected, key = { "admin-rej-${it.id}" }) { req ->
            MinorPaymentResultCard(req, st.currency, lang)
        }
    }
}

@Composable
private fun AdminPendingPaymentCard(
    req: PaymentRequest,
    st: CountryState,
    repo: Repository,
    lang: String,
    isGov: Boolean,
    isBank: Boolean,
    currency: String
) {
    var prompt by remember(req.id) { mutableStateOf<PromptSpec?>(null) }
    var localError by remember(req.id) { mutableStateOf<String?>(null) }
    val canApprove = isBank || (isGov && req.status == PaymentStatus.REQUESTED)
    val eventType = if (isGov && req.status == PaymentStatus.REQUESTED) "payment.gov" else "payment.bank"
    val now = System.currentTimeMillis()
    val rate = Reducer.effectiveRatePpm(st, now)
    val real = if (rate > 0) Reducer.countryToRealCents(req.amountCents, rate) else 0L

    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(req.concept, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            StatusPill(statusName(lang, req.status), paymentTone(req.status))
        }
        Text(fmtTime(req.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        Text(fmtMoney(req.amountCents, currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        InfoRow(t(lang, "Método", "Método"), req.method)
        InfoRow(t(lang, "Monto en dinero real", "Valor em dinheiro real"), "${fmtMoney(real, "real")} · " + t(lang, "tasa", "taxa") + " ${fmtPpm(rate)}", emphasize = true)
        PaymentFieldsView(req, if (isBank) Roles.BANK else Roles.GOVERNMENT, lang)
        if (!canApprove) {
            NoticeTip(t(lang, "Solo Gobierno o Banco pueden aprobar y pagar esta solicitud.", "Só Governo ou Banco podem aprovar e pagar esta solicitação."))
        }
        if (localError != null) ErrorLine(errorText(lang, localError!!))
        if (canApprove) {
            Spacer(Modifier.height(6.dp))
            PrimaryButton(
                text = t(lang, "Aprobar y pagar", "Aprovar e pagar"),
                onClick = {
                    repo.proposeChange(
                        type = eventType,
                        payload = jsonObj("id" to req.id, "approve" to true, "reason" to "", "reference" to "auto-${shortId(req.id)}"),
                        title = t(lang, "Aprobar y pagar «${req.concept}»", "Aprovar e pagar «${req.concept}»"),
                        impacts = listOf(
                            t(lang, "Al aprobar se paga de inmediato ${fmtMoney(req.amountCents, currency)} (${fmtMoney(real, "real")} a la tasa ${fmtPpm(rate)}) por ${req.method}.", "Ao aprovar paga-se na hora ${fmtMoney(req.amountCents, currency)} (${fmtMoney(real, "real")} pela taxa ${fmtPpm(rate)}) por ${req.method}."),
                            t(lang, "Salen ${fmtMoney(real, "real")} de la caja real (${fmtMoney(st.cajaCents, currency)} → ${fmtMoney(st.cajaCents - real, currency)}); se consume la reserva de ${fmtMoney(req.amountCents, currency)}. El presupuesto disponible no cambia.", "Saem ${fmtMoney(real, "real")} do caixa real (${fmtMoney(st.cajaCents, currency)} → ${fmtMoney(st.cajaCents - real, currency)}); consome-se a reserva de ${fmtMoney(req.amountCents, currency)}. O orçamento disponível não muda."),
                            t(lang, "Exige caja suficiente, cobertura ≥ 100% y que el menor no tenga multa bloqueante. La foto temporal se borra.", "Exige caixa suficiente, cobertura ≥ 100% e que o menor não tenha multa bloqueante. A foto temporária é apagada."),
                            t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                        ),
                        confirmLabel = t(lang, "Aprobar y pagar", "Aprovar e pagar")
                    )
                }
            )
            Spacer(Modifier.height(4.dp))
            SecondaryButton(
                text = t(lang, "Rechazar", "Recusar"),
                onClick = {
                    prompt = PromptSpec(
                        title = t(lang, "Rechazar pago", "Recusar pagamento"),
                        fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                        confirmLabel = t(lang, "Rechazar", "Recusar")
                    ) { vals ->
                        prompt = null
                        val reason = vals.getOrElse(0) { "" }.trim()
                        repo.proposeChange(
                            type = eventType,
                            payload = jsonObj("id" to req.id, "approve" to false, "reason" to reason),
                            title = t(lang, "Rechazar pago «${req.concept}»", "Recusar pagamento «${req.concept}»"),
                            impacts = listOf(
                                t(lang, "Se rechaza la solicitud de ${fmtMoney(req.amountCents, currency)} y se libera la reserva al saldo libre del menor.", "Recusa-se a solicitação de ${fmtMoney(req.amountCents, currency)} e libera-se a reserva ao saldo livre do menor."),
                                t(lang, "No se toca la caja real. La foto temporal se borra.", "O caixa real não é tocado. A foto temporária é apagada."),
                                t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda firmado en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica assinado no Histórico.")
                            ),
                            confirmLabel = t(lang, "Rechazar pago", "Recusar pagamento")
                        )
                    }
                }
            )
        }
    }
    prompt?.let { spec -> InputDialog(spec = spec, lang = lang, onDismiss = { prompt = null }) }
}

/** Compact result card for a minor: amount, short description and date only. */
@Composable
private fun MinorPaymentResultCard(req: PaymentRequest, currency: String, lang: String) {
    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    fmtMoney(req.amountCents, currency),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    req.concept,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    fmtTime(req.createdAt).take(10),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            StatusPill(statusName(lang, req.status), paymentTone(req.status))
        }
        val reason = when (req.status) {
            PaymentStatus.REJECTED, PaymentStatus.BLOCKED -> listOf(req.govReason, req.bankReason).firstOrNull { it.isNotBlank() }.orEmpty()
            PaymentStatus.FAILED -> req.reference
            else -> ""
        }
        if (reason.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
