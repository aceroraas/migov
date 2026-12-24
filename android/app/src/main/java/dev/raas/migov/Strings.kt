package dev.raas.migov

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bilingual helper: Spanish is the default, `pt` switches to Brazilian Portuguese. */
fun t(lang: String, es: String, pt: String): String = if (lang == "pt") pt else es

fun errorText(lang: String, code: String): String = when (code) {
    "server_down" -> t(lang, "Servidor caído. Los cambios se guardan en el dispositivo y se enviarán al volver.", "Servidor fora do ar. As mudanças ficam salvas no aparelho e serão enviadas quando voltar.")
    "invalid_url" -> t(lang, "URL inválida (debe empezar por http:// o https://).", "URL inválida (deve começar com http:// ou https://).")
    "missing_fields" -> t(lang, "Completa los campos obligatorios.", "Preencha os campos obrigatórios.")
    "invalid_pin" -> t(lang, "El PIN debe tener 4 dígitos.", "O PIN deve ter 4 dígitos.")
    "wrong_pin" -> t(lang, "PIN incorrecto. Inténtalo de nuevo.", "PIN incorreto. Tente novamente.")
    "pin_mismatch" -> t(lang, "Los PIN no coinciden.", "Os PINs não coincidem.")
    "invalid_invite_role" -> t(lang, "Esta invitación no es para el perfil elegido.", "Este convite não é para o perfil escolhido.")
    "invalid_age" -> t(lang, "Escribe una edad válida (1 a 17).", "Digite uma idade válida (1 a 17).")
    "invalid_currency" -> t(lang, "Usa un código de moneda de 3 letras (BRL, USD…).", "Use um código de moeda de 3 letras (BRL, USD…).")
    "already_has_identity" -> t(lang, "Este dispositivo ya tiene una identidad. Restablécelo en Ajustes para empezar de nuevo.", "Este aparelho já tem uma identidade. Redefina em Ajustes para começar de novo.")
    "invalid_invite" -> t(lang, "Invitación inválida o alterada.", "Convite inválido ou alterado.")
    "invite_expired" -> t(lang, "La invitación expiró.", "O convite expirou.")
    "join_requested" -> t(lang, "Solicitud enviada. Esperando que el anfitrión te agregue…", "Pedido enviado. Aguardando o anfitrião adicionar você…")
    "created" -> t(lang, "País creado en este dispositivo.", "País criado neste aparelho.")
    "saved" -> t(lang, "Guardado.", "Salvo.")
    "backup_exported" -> t(lang, "Copia ZIP exportada.", "Backup ZIP exportado.")
    "backup_restored" -> t(lang, "Copia restaurada.", "Backup restaurado.")
    "bad_password" -> t(lang, "Contraseña incorrecta o archivo dañado.", "Senha incorreta ou arquivo corrompido.")
    "weak_password" -> t(lang, "Usa una contraseña de al menos 4 caracteres.", "Use uma senha de pelo menos 4 caracteres.")
    "io_error" -> t(lang, "No se pudo leer/escribir el archivo.", "Não foi possível ler/gravar o arquivo.")
    "backup_failed" -> t(lang, "Falló la copia de seguridad.", "Falhou o backup.")
    "invalid_backup" -> t(lang, "Archivo de copia inválido.", "Arquivo de backup inválido.")
    "backup_version" -> t(lang, "Versión de copia no soportada.", "Versão de backup não suportada.")
    "no_identity" -> t(lang, "Este dispositivo aún no tiene identidad.", "Este aparelho ainda não tem identidade.")
    "no_secrets" -> t(lang, "No se pudieron abrir las claves locales.", "Não foi possível abrir as chaves locais.")
    "keystore_error" -> t(lang, "Error del almacén de claves del dispositivo.", "Erro no cofre de chaves do aparelho.")
    "not_joined" -> t(lang, "Todavía no estás dentro del país.", "Você ainda não está dentro do país.")
    "encrypt_failed" -> t(lang, "No se pudo cifrar el evento.", "Não foi possível cifrar o evento.")
    "no_token" -> t(lang, "Sin sesión con el relay.", "Sem sessão com o relay.")
    "unauthorized" -> t(lang, "El relay rechazó la sesión.", "O relay recusou a sessão.")
    "country_full" -> t(lang, "El país alcanzó el máximo de dispositivos.", "O país atingiu o máximo de aparelhos.")
    "device_country_mismatch" -> t(lang, "Este dispositivo está registrado en otro país.", "Este aparelho está registrado em outro país.")
    "unknown_recipient" -> t(lang, "Un destinatario aún no está registrado en el relay.", "Um destinatário ainda não está registrado no relay.")
    "mailbox_full" -> t(lang, "Buzón lleno; reintentando más tarde.", "Caixa de entrada cheia; tentando mais tarde.")
    "rate_limited" -> t(lang, "Demasiadas peticiones; espera un momento.", "Muitas requisições; espere um pouco.")
    "blocking_fine" -> t(lang, "Hay una multa pendiente o en apelación que bloquea esta operación.", "Há uma multa pendente ou em recurso que bloqueia esta operação.")
    "coverage_below_100" -> t(lang, "La caja real no cubre el 100% de las obligaciones.", "O caixa real não cobre 100% das obrigações.")
    "insufficient_free" -> t(lang, "Saldo libre insuficiente.", "Saldo livre insuficiente.")
    "insufficient_budget" -> t(lang, "Presupuesto disponible insuficiente.", "Orçamento disponível insuficiente.")
    "insufficient_cash" -> t(lang, "Caja real insuficiente.", "Caixa real insuficiente.")
    "budget_not_approved" -> t(lang, "El presupuesto del mes aún no está aprobado.", "O orçamento do mês ainda não foi aprovado.")
    "job_not_found" -> t(lang, "Trabajo no encontrado.", "Trabalho não encontrado.")
    "fine_not_found" -> t(lang, "Multa no encontrada.", "Multa não encontrada.")
    "request_not_found" -> t(lang, "Solicitud no encontrada.", "Solicitação não encontrada.")
    "transfer_not_found" -> t(lang, "Transferencia no encontrada.", "Transferência não encontrada.")
    "invalid_amount" -> t(lang, "Monto inválido.", "Valor inválido.")
    "invalid_percent" -> t(lang, "Porcentaje inválido (1 a 100).", "Percentual inválido (1 a 100).")
    "forbidden" -> t(lang, "Tu rol no puede hacer esta acción.", "Seu papel não pode fazer esta ação.")
    "not_bootstrapped" -> t(lang, "El país aún no está inicializado.", "O país ainda não foi inicializado.")
    "invalid_status" -> t(lang, "El elemento no está en el estado necesario.", "O item não está no estado necessário.")
    "job_expired" -> t(lang, "El trabajo ya venció.", "O trabalho já venceu.")
    "no_plazas" -> t(lang, "Ya no hay plazas disponibles.", "Não há mais vagas disponíveis.")
    "invalid_month" -> t(lang, "Mes inválido (YYYY-MM).", "Mês inválido (YYYY-MM).")
    "month_not_past" -> t(lang, "Solo se puede cerrar un mes ya terminado.", "Só é possível fechar um mês já terminado.")
    "month_already_closed" -> t(lang, "Ese mes ya fue cerrado.", "Esse mês já foi fechado.")
    "adjustment_exceeds_limit" -> t(lang, "Impuesto + manutención + ajustes supera 100%.", "Imposto + manutenção + ajustes passa de 100%.")
    "duplicate_device" -> t(lang, "Ese dispositivo ya es miembro.", "Esse aparelho já é membro.")
    "join_rejected" -> t(lang, "Solicitud de ingreso rechazada.", "Pedido de entrada recusado.")
    else -> code
}

fun roleName(lang: String, role: String): String = when (role) {
    Roles.GOVERNMENT -> t(lang, "Gobierno", "Governo")
    Roles.BANK -> t(lang, "Banco", "Banco")
    Roles.OBSERVER -> t(lang, "Observador", "Observador")
    Roles.MINOR -> t(lang, "Menor", "Menor")
    else -> role
}

fun statusName(lang: String, status: String): String = when (status) {
    "PENDING" -> t(lang, "Pendiente", "Pendente")
    "APPEAL_PENDING" -> t(lang, "En apelación", "Em recurso")
    "ACCEPTED" -> t(lang, "Aceptada", "Aceita")
    "DECIDED" -> t(lang, "Decidida", "Decidida")
    "CLOSED" -> t(lang, "Cerrada", "Fechada")
    "COMPLETED" -> t(lang, "Completado", "Concluído")
    "CONFIRMED" -> t(lang, "Confirmado", "Confirmado")
    "PAID" -> t(lang, "Pagado", "Pago")
    "REJECTED" -> t(lang, "Rechazado", "Recusado")
    "REQUESTED" -> t(lang, "Solicitado", "Solicitado")
    "GOV_APPROVED" -> t(lang, "Aprobado por Gobierno", "Aprovado pelo Governo")
    "READY" -> t(lang, "Listo para pagar", "Pronto para pagar")
    "BLOCKED" -> t(lang, "Bloqueado", "Bloqueado")
    "CANCELLED" -> t(lang, "Cancelado", "Cancelado")
    "FAILED" -> t(lang, "Fallido", "Falhou")
    "DONE" -> t(lang, "Hecha", "Feita")
    "INDULTO_TOTAL" -> t(lang, "Indulto total", "Indulto total")
    "INDULTO_PARCIAL" -> t(lang, "Indulto parcial", "Indulto parcial")
    "MAYORIA_EDAD_PERDONADA" -> t(lang, "Perdonada al cumplir 18", "Perdoada ao completar 18")
    "ACCEPT" -> t(lang, "Aceptada", "Aceita")
    "REDUCE" -> t(lang, "Reducida", "Reduzida")
    "DENY" -> t(lang, "Rechazada", "Recusada")
    else -> status
}

fun fmtMoney(cents: Long, currency: String): String {
    val v = BigDecimal.valueOf(cents).movePointLeft(2).setScale(2, RoundingMode.HALF_UP)
    return "${v.toPlainString()} $currency"
}

fun fmtPctBps(bps: Long): String {
    val v = BigDecimal.valueOf(bps).movePointLeft(2).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
    return "${v.toPlainString()}%"
}

fun fmtPpm(ppm: Long): String {
    val v = BigDecimal.valueOf(ppm).movePointLeft(6).stripTrailingZeros().toPlainString()
    return v
}

fun amountInput(cents: Long): String =
    BigDecimal.valueOf(cents).movePointLeft(2).stripTrailingZeros().toPlainString()

fun bpsInput(bps: Long): String =
    BigDecimal.valueOf(bps).movePointLeft(2).stripTrailingZeros().toPlainString()

fun fmtTime(ms: Long): String {
    if (ms <= 0) return "—"
    return try {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(ms))
    } catch (e: Exception) {
        ms.toString()
    }
}

fun parseAmountCents(text: String): Long? {
    val clean = text.trim().replace(",", ".")
    if (clean.isEmpty()) return null
    return try {
        val v = BigDecimal(clean).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        if (v < 0) null else v
    } catch (e: Exception) {
        null
    }
}

fun parsePercentBps(text: String): Long? {
    val clean = text.trim().replace(",", ".")
    if (clean.isEmpty()) return null
    return try {
        val v = BigDecimal(clean).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
        if (v < 0) null else v
    } catch (e: Exception) {
        null
    }
}

fun parseRatePpm(text: String): Long? {
    val clean = text.trim().replace(",", ".")
    if (clean.isEmpty()) return null
    return try {
        val v = BigDecimal(clean).movePointRight(6).setScale(0, RoundingMode.HALF_UP).longValueExact()
        if (v <= 0) null else v
    } catch (e: Exception) {
        null
    }
}

fun shortId(id: String): String = if (id.length <= 12) id else id.take(6) + "…" + id.takeLast(4)
