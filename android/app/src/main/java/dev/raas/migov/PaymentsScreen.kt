package dev.raas.migov

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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
        "El menor pide un pago con monto, descripción breve, método y los datos del formulario del método (por ejemplo Pix: código copia e cola o foto del QR). Al pedirlo, el monto queda reservado y sale de su saldo libre.",
        "O menor pede um pagamento com valor, descrição breve, método e os dados do formulário do método (por exemplo Pix: código copia e cola ou foto do QR). Ao pedir, o valor fica reservado e sai do saldo livre."
    ),
    t(
        lang,
        "Gobierno revisa y aprueba o rechaza la solicitud. Si aprueba, el menor ya no puede cancelarla. Después Banco valida y paga usando los datos/foto temporal del formulario.",
        "Governo revisa e aprova ou recusa a solicitação. Se aprovar, o menor não pode mais cancelá-la. Depois o Banco valida e paga usando os dados/foto temporária do formulário."
    ),
    t(
        lang,
        "Banco define los métodos de pago y sus formularios en Banco → Métodos de pago. Solo Banco ve la foto temporal adjunta y esa foto se borra cuando el pago se resuelve. Si Banco marca fallido, la reserva vuelve al menor.",
        "Banco define os métodos de pagamento e seus formulários em Banco → Métodos de pagamento. Só o Banco vê a foto temporária anexada e essa foto é apagada quando o pagamento é resolvido. Se o Banco marcar falho, a reserva volta ao menor."
    ),
    t(
        lang,
        "Pagar un pago externo no cambia el presupuesto disponible (el saldo del menor ya estaba respaldado). Cada acción pide confirmación con su impacto.",
        "Pagar um pagamento externo não muda o orçamento disponível (o saldo do menor já estava respaldado). Cada ação pede confirmação com seu impacto."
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
                                when (def.type) {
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
                                val fieldErr = if (cents != null && cents > 0 && concept.isNotBlank()) Reducer.paymentFieldsError(methodObj, fieldValues) else null
                                when {
                                    cents == null || cents <= 0 -> localError = "invalid_amount"
                                    cents > myAcc.freeCents -> localError = "insufficient_free"
                                    method.isBlank() || selectedMethod == null -> localError = "missing_method"
                                    concept.isBlank() -> localError = "missing_concept"
                                    fieldErr != null -> localError = fieldErr
                                    else -> {
                                        val newFree = (myAcc.freeCents - cents).coerceAtLeast(0L)
                                        val fieldsJson = buildJsonObject {
                                            fieldValues.forEach { (k, v) -> if (v.isNotBlank()) put(k, JsonPrimitive(v.trim())) }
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
                                                t(lang, "Monto ${fmtMoney(cents, st.currency)} por ${methodObj.name}. Descripción: ${concept.trim()}.", "Valor ${fmtMoney(cents, st.currency)} por ${methodObj.name}. Descrição: ${concept.trim()}."),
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

        if (!isMinor) {
            if (st.paymentRequests.isEmpty()) {
                item { EmptyState(lang, "No hay solicitudes de pago.", "Não há solicitações de pagamento.") }
            }
            items(ordered, key = { "admin-${it.id}" }) { req ->
                val isOwner = isMinor && req.minorId == myId && me?.settled != true
                SectionCard {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                        Text(req.concept, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusPill(statusName(lang, req.status), paymentTone(req.status))
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("${nameOf(req.minorId)} · ${fmtTime(req.createdAt)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(10.dp))
                    Text(fmtMoney(req.amountCents, st.currency), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    InfoRow(t(lang, "Método", "Método"), req.method)
                    PaymentFieldsView(req, if (isBank) Roles.BANK else role, lang)
                    if (req.details.isNotBlank()) Text(req.details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (req.govBy.isNotBlank()) InfoRow(t(lang, "Gobierno", "Governo"), nameOf(req.govBy) + if (req.govReason.isNotBlank()) " · ${req.govReason}" else "")
                    if (req.bankBy.isNotBlank()) InfoRow(t(lang, "Banco", "Banco"), nameOf(req.bankBy) + if (req.bankReason.isNotBlank()) " · ${req.bankReason}" else "")
                    if (req.status == PaymentStatus.PAID) {
                        InfoRow(t(lang, "Pagado real", "Pago real"), fmtMoney(req.realAmountCents, t(lang, "real", "real")))
                        InfoRow(t(lang, "Tasa usada", "Taxa usada"), fmtPpm(req.rateUsedPpm))
                        if (req.reference.isNotBlank()) InfoRow(t(lang, "Referencia", "Referência"), req.reference)
                    }
                    if (isOwner && req.status == PaymentStatus.REQUESTED) {
                        Spacer(Modifier.height(8.dp))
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
                    if (isGov && req.status == PaymentStatus.REQUESTED) {
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = t(lang, "Aprobar", "Aprovar"),
                            onClick = {
                                repo.proposeChange(
                                    type = "payment.gov",
                                    payload = jsonObj("id" to req.id, "approve" to true, "reason" to ""),
                                    title = t(lang, "Aprobar pago «${req.concept}»", "Aprovar pagamento «${req.concept}»"),
                                    impacts = listOf(
                                        t(lang, "Apruebas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method}).", "Você aprova a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method})."),
                                        t(lang, "Pasa a Banco para validar y pagar. El menor ya no podrá cancelarla. Aprobar no mueve dinero todavía; el monto sigue reservado.", "Passa ao Banco para validar e pagar. O menor não poderá mais cancelá-la. Aprovar não move dinheiro ainda; o valor continua reservado."),
                                        t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                                    ),
                                    confirmLabel = t(lang, "Aprobar pago", "Aprovar pagamento")
                                )
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Rechazar", "Recusar"),
                            onClick = {
                                prompt = PromptSpec(
                                    title = t(lang, "Rechazar pago (Gobierno)", "Recusar pagamento (Governo)"),
                                    fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                    confirmLabel = t(lang, "Rechazar", "Recusar")
                                ) { vals ->
                                    prompt = null
                                    val reason = vals.getOrElse(0) { "" }.trim()
                                    repo.proposeChange(
                                        type = "payment.gov",
                                        payload = jsonObj("id" to req.id, "approve" to false, "reason" to reason),
                                        title = t(lang, "Rechazar pago «${req.concept}»", "Recusar pagamento «${req.concept}»"),
                                        impacts = listOf(
                                            t(lang, "Rechazas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}.", "Você recusa a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}."),
                                            t(lang, "Se libera la reserva y el monto vuelve al saldo libre del menor. La foto temporal se borra.", "A reserva é liberada e o valor volta ao saldo livre do menor. A foto temporária é apagada."),
                                            t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Rechazar pago", "Recusar pagamento")
                                    )
                                }
                            }
                        )
                    }
                    if (isBank && req.status == PaymentStatus.GOV_APPROVED) {
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = t(lang, "Validar", "Validar"),
                            onClick = {
                                repo.proposeChange(
                                    type = "payment.bank",
                                    payload = jsonObj("id" to req.id, "approve" to true, "reason" to ""),
                                    title = t(lang, "Validar pago «${req.concept}»", "Validar pagamento «${req.concept}»"),
                                    impacts = listOf(
                                        t(lang, "Validas la solicitud aprobada de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method}).", "Você valida a solicitação aprovada de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)} (${req.method})."),
                                        t(lang, "Queda lista para confirmar el pago real. Validar no mueve dinero todavía; el monto sigue reservado.", "Fica pronta para confirmar o pagamento real. Validar não move dinheiro ainda; o valor continua reservado."),
                                        t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                                    ),
                                    confirmLabel = t(lang, "Validar pago", "Validar pagamento")
                                )
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Rechazar", "Recusar"),
                            onClick = {
                                prompt = PromptSpec(
                                    title = t(lang, "Bloquear/rechazar pago (Banco)", "Bloquear/recusar pagamento (Banco)"),
                                    fields = listOf(t(lang, "Motivo", "Motivo") to ""),
                                    confirmLabel = t(lang, "Rechazar", "Recusar")
                                ) { vals ->
                                    prompt = null
                                    val reason = vals.getOrElse(0) { "" }.trim()
                                    repo.proposeChange(
                                        type = "payment.bank",
                                        payload = jsonObj("id" to req.id, "approve" to false, "reason" to reason),
                                        title = t(lang, "Bloquear pago «${req.concept}»", "Bloquear pagamento «${req.concept}»"),
                                        impacts = listOf(
                                            t(lang, "Bloqueas la solicitud de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}.", "Você bloqueia a solicitação de ${nameOf(req.minorId)} por ${fmtMoney(req.amountCents, st.currency)}."),
                                            t(lang, "Se libera la reserva y el monto vuelve al saldo libre del menor. La foto temporal se borra.", "A reserva é liberada e o valor volta ao saldo livre do menor. A foto temporária é apagada."),
                                            t(lang, "Motivo: ${reason.ifBlank { t(lang, "sin motivo", "sem motivo") }}. Queda en el Historial.", "Motivo: ${reason.ifBlank { t(lang, "sem motivo", "sem motivo") }}. Fica no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Rechazar pago", "Recusar pagamento")
                                    )
                                }
                            }
                        )
                    }
                    if (isBank && req.status == PaymentStatus.READY) {
                        Spacer(Modifier.height(8.dp))
                        PrimaryButton(
                            text = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                            onClick = {
                                prompt = PromptSpec(
                                    title = t(lang, "Confirmar pago realizado", "Confirmar pagamento realizado"),
                                    fields = listOf(t(lang, "Referencia", "Referência") to "pago-${shortId(req.id)}"),
                                    confirmLabel = t(lang, "Marcar pagado", "Marcar pago")
                                ) { vals ->
                                    prompt = null
                                    val reference = vals.getOrElse(0) { "" }.trim()
                                    val rate = Reducer.effectiveRatePpm(st, System.currentTimeMillis())
                                    val real = if (rate > 0) req.amountCents * 1_000_000L / rate else 0L
                                    repo.proposeChange(
                                        type = "payment.settle",
                                        payload = jsonObj("id" to req.id, "outcome" to "PAID", "reference" to reference),
                                        title = t(lang, "Confirmar pago real de «${req.concept}»", "Confirmar pagamento real de «${req.concept}»"),
                                        impacts = listOf(
                                            t(lang, "Marcas como pagado el pago de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} (${req.method}). Referencia: ${reference.ifBlank { "—" }}.", "Você marca como pago o pagamento de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} (${req.method}). Referência: ${reference.ifBlank { "—" }}."),
                                            t(lang, "Se descuentan ~${fmtMoney(real, "real")} de la caja real a la tasa vigente (${fmtPpm(rate)}) y se consume la reserva del menor; no cambia el presupuesto disponible.", "Descontam-se ~${fmtMoney(real, "real")} do caixa real pela taxa vigente (${fmtPpm(rate)}) e consome-se a reserva do menor; não muda o orçamento disponível."),
                                            t(lang, "Exige cobertura ≥ 100% y que el menor no tenga multa bloqueante; si no, se rechaza. La foto temporal se borra al resolver.", "Exige cobertura ≥ 100% e que o menor não tenha multa bloqueante; se não, é recusado. A foto temporária se apaga ao resolver."),
                                            t(lang, "Queda firmado en el Historial y requiere tu PIN.", "Fica assinado no Histórico e requer seu PIN.")
                                        ),
                                        confirmLabel = t(lang, "Marcar pagado", "Marcar pago")
                                    )
                                }
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        SecondaryButton(
                            text = t(lang, "Marcar pago fallido", "Marcar pagamento falho"),
                            onClick = {
                                prompt = PromptSpec(
                                    title = t(lang, "Marcar pago fallido (libera reserva)", "Marcar pagamento falho (libera reserva)"),
                                    fields = listOf(t(lang, "Referencia / motivo", "Referência / motivo") to ""),
                                    confirmLabel = t(lang, "Marcar fallido", "Marcar falho")
                                ) { vals ->
                                    prompt = null
                                    val reference = vals.getOrElse(0) { "" }.trim()
                                    repo.proposeChange(
                                        type = "payment.settle",
                                        payload = jsonObj("id" to req.id, "outcome" to "FAILED", "reference" to reference),
                                        title = t(lang, "Marcar pago fallido", "Marcar pagamento falho"),
                                        impacts = listOf(
                                            t(lang, "El pago de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} se marca como fallido" + if (reference.isNotBlank()) " · referencia/motivo: $reference" else ".", "O pagamento de ${fmtMoney(req.amountCents, st.currency)} a ${nameOf(req.minorId)} é marcado como falho" + if (reference.isNotBlank()) " · referência/motivo: $reference" else "."),
                                            t(lang, "Se libera la reserva de ${fmtMoney(req.amountCents, st.currency)} y vuelve al saldo libre del menor. No se toca la caja real. La foto temporal se borra.", "A reserva de ${fmtMoney(req.amountCents, st.currency)} é liberada e volta ao saldo livre do menor. O caixa real não é tocado. A foto temporária se apaga."),
                                            t(lang, "Queda firmado en el Historial.", "Fica assinado no Histórico.")
                                        ),
                                        confirmLabel = t(lang, "Marcar fallido", "Marcar falho")
                                    )
                                }
                            }
                        )
                    }
                }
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
