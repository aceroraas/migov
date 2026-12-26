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
    "pin_locked" -> t(lang, "Demasiados intentos fallidos: PIN bloqueado temporalmente. Espera un minuto.", "Muitas tentativas falhas: PIN bloqueado temporariamente. Aguarde um minuto.")
    "sync_requested" -> t(lang, "Solicitud enviada al Banco. Cuando responda, tus datos se actualizarán solos.", "Solicitação enviada ao Banco. Quando responder, seus dados serão atualizados sozinhos.")
    "no_bank_member" -> t(lang, "No hay un miembro Banco activo para pedir el estado.", "Não há um membro Banco ativo para pedir o estado.")
    "minor_cannot_reset" -> t(lang, "Un menor no puede restablecer este dispositivo por sí mismo; pide a Gobierno un código de recuperación.", "Um menor não pode redefinir este aparelho sozinho; peça ao Governo um código de recuperação.")
    "missing_payment_field" -> t(lang, "Completa los campos obligatorios del método de pago.", "Preencha os campos obrigatórios do método de pagamento.")
    "missing_pix_data" -> t(lang, "Para Pix escribe el código copia e cola o adjunta la foto del QR.", "Para Pix escreva o código copia e cola ou anexe a foto do QR.")
    "invalid_field_value" -> t(lang, "El valor de un campo del formulario es inválido o demasiado largo.", "O valor de um campo do formulário é inválido ou muito longo.")
    "invalid_payment_field" -> t(lang, "Campo de formulario inválido (etiqueta, clave o tipo).", "Campo de formulário inválido (rótulo, chave ou tipo).")
    "missing_payment_fields" -> t(lang, "El método de pago necesita entre 1 y 10 campos.", "O método de pagamento precisa de 1 a 10 campos.")
    "duplicate_payment_field" -> t(lang, "Hay dos campos con la misma clave.", "Há dois campos com a mesma chave.")
    "too_many_photo_fields" -> t(lang, "Cada método puede tener como máximo un campo de foto.", "Cada método pode ter no máximo um campo de foto.")
    "method_not_found" -> t(lang, "Método de pago no encontrado.", "Método de pagamento não encontrado.")
    "methods_already_present" -> t(lang, "Los métodos integrados ya están configurados.", "Os métodos integrados já estão configurados.")
    "invalid_paymode" -> t(lang, "Forma de pago inválida (directo o nómina).", "Forma de pagamento inválida (direto ou folha).")
    "invalid_payday" -> t(lang, "Día de pago inválido (1 a 7).", "Dia de pagamento inválido (1 a 7).")
    "invalid_max_per_minor" -> t(lang, "La cantidad de veces debe ser entre 1 y 1000.", "A quantidade de vezes deve ser entre 1 e 1000.")
    "max_instances_reached" -> t(lang, "Ese menor ya alcanzó el máximo de veces para este trabajo.", "Esse menor já atingiu o máximo de vezes para este trabalho.")
    "payroll_not_due" -> t(lang, "La nómina aún no llega a su fecha de pago.", "A folha ainda não chegou à data de pagamento.")
    "job_has_work" -> t(lang, "Ese trabajo ya tiene entregas hechas; no se puede eliminar, solo queda como histórico.", "Esse trabalho já tem entregas feitas; não pode ser eliminado, só fica como histórico.")
    "camera_permission" -> t(lang, "Permiso de cámara denegado; puedes adjuntar la foto desde la galería.", "Permissão de câmera negada; você pode anexar a foto da galeria.")
    "camera_error" -> t(lang, "No se pudo abrir la cámara en este dispositivo.", "Não foi possível abrir a câmera neste aparelho.")
    "cannot_delete_self" -> t(lang, "No puedes borrar tu propia cuenta de miembro.", "Você não pode apagar sua própria conta de membro.")
    "missing_money_action" -> t(lang, "Indica qué hacer con el dinero del miembro.", "Indique o que fazer com o dinheiro do membro.")
    "invalid_money_action" -> t(lang, "Opción de dinero inválida.", "Opção de dinheiro inválida.")
    "member_has_pending" -> t(lang, "Ese miembro tiene pagos, transferencias, trabajos activos o multas abiertas. Resuélvelos antes de borrarlo.", "Esse membro tem pagamentos, transferências, trabalhos ativos ou multas abertas. Resolva antes de apagá-lo.")
    "missing_versionCode" -> t(lang, "Falta el código de versión.", "Falta o código de versão.")
    "missing_versionName" -> t(lang, "Falta el nombre de versión.", "Falta o nome da versão.")
    "invalid_version" -> t(lang, "Versión inválida.", "Versão inválida.")
    "missing_apkUrl" -> t(lang, "Falta la URL del APK en GitHub.", "Falta a URL do APK no GitHub.")
    "invalid_apk_url" -> t(lang, "La URL del APK debe ser https://github.com/...", "A URL do APK deve ser https://github.com/...")
    "missing_sha256" -> t(lang, "Falta el SHA-256 del APK.", "Falta o SHA-256 do APK.")
    "invalid_sha256" -> t(lang, "SHA-256 inválido (64 hex).", "SHA-256 inválido (64 hex).")
    "old_update_version" -> t(lang, "No puedes anunciar una versión menor a la ya anunciada.", "Não pode anunciar uma versão menor que a já anunciada.")
    "no_update" -> t(lang, "No hay una actualización anunciada.", "Não há uma atualização anunciada.")
    "missing_status" -> t(lang, "Falta el estado de la actualización.", "Falta o estado da atualização.")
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
    "no_cash_for_budget" -> t(lang, "No se puede aprobar el presupuesto sin dinero en caja: el Banco debe registrar primero un ingreso real (caja > 0).", "Não se pode aprovar o orçamento sem dinheiro em caixa: o Banco deve registrar primeiro uma entrada real (caixa > 0).")
    "budget_empty" -> t(lang, "No hay presupuesto disponible (0) para aprobar; el Banco debe registrar un ingreso real primero.", "Não há orçamento disponível (0) para aprovar; o Banco deve registrar uma entrada real primeiro.")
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
    "no_pin_set" -> t(lang, "Este dispositivo no tiene PIN; no se puede pedir PIN aprobatorio.", "Este aparelho não tem PIN; não é possível pedir PIN de aprovação.")
    "member_not_found" -> t(lang, "Miembro no encontrado o inactivo.", "Membro não encontrado ou inativo.")
    "invalid_role" -> t(lang, "Rol inválido.", "Papel inválido.")
    "cannot_change_minor_role" -> t(lang, "No se puede cambiar el rol de un menor.", "Não é possível mudar o papel de um menor.")
    "last_government" -> t(lang, "Debe quedar al menos un miembro de Gobierno.", "Deve ficar pelo menos um membro do Governo.")
    "too_many_government" -> t(lang, "Ya hay 2 Gobiernos activos.", "Já há 2 Governos ativos.")
    "same_role" -> t(lang, "El miembro ya tiene ese rol.", "O membro já tem esse papel.")
    "invalid_role_combination" -> t(lang, "Combinación de roles inválida. Solo Gobierno + Banco se pueden juntar.", "Combinação de papéis inválida. Só Governo + Banco podem ser juntados.")
    "invalid_name" -> t(lang, "Escribe un nombre válido (máx. 80 caracteres).", "Digite um nome válido (máx. 80 caracteres).")
    "duplicate_username" -> t(lang, "Ese usuario ya lo usa otro menor.", "Esse usuário já é usado por outro menor.")
    "duplicate_doc" -> t(lang, "Ese documento ficticio ya lo usa otro menor.", "Esse documento fictício já é usado por outro menor.")
    "minor_requires_doc_username" -> t(lang, "El menor necesita usuario y documento ficticio.", "O menor precisa de usuário e documento fictício.")
    "invalid_member_fields" -> t(lang, "Datos de miembro inválidos.", "Dados de membro inválidos.")
    "forbidden_or_status" -> t(lang, "Tu rol o el estado actual no permiten esta acción.", "Seu papel ou o estado atual não permitem esta ação.")
    "invalid_rates" -> t(lang, "Porcentajes inválidos.", "Percentuais inválidos.")
    "exceeds_limit" -> t(lang, "La suma supera 100%.", "A soma passa de 100%.")
    "invalid_recovery" -> t(lang, "Código de recuperación inválido o alterado.", "Código de recuperação inválido ou alterado.")
    "recovery_expired" -> t(lang, "El código de recuperación expiró (dura 24 h). Pide uno nuevo.", "O código de recuperação expirou (dura 24 h). Peça um novo.")
    "recovery_requested" -> t(lang, "Recuperación enviada. Descargando tus datos automáticamente…", "Recuperação enviada. Baixando seus dados automaticamente…")
    "invalid_birthdate" -> t(lang, "Fecha de nacimiento inválida (usa AAAA-MM-DD).", "Data de nascimento inválida (use AAAA-MM-DD).")
    "invalid_member" -> t(lang, "Ficha de miembro inválida.", "Ficha de membro inválida.")
    "missing_memberId" -> t(lang, "Falta el miembro.", "Falta o membro.")
    "missing_oldDeviceId" -> t(lang, "Falta el dispositivo anterior.", "Falta o aparelho anterior.")
    "same_device" -> t(lang, "El dispositivo nuevo debe ser distinto al anterior.", "O aparelho novo deve ser diferente do anterior.")
    "duplicate_key" -> t(lang, "Esas claves ya están registradas.", "Essas chaves já estão registradas.")
    "month_before_country" -> t(lang, "Ese mes es anterior a la creación del país.", "Esse mês é anterior à criação do país.")
    "month_out_of_order" -> t(lang, "Cierra los meses terminados del más antiguo al más nuevo.", "Feche os meses terminados do mais antigo para o mais novo.")
    "month_mismatch" -> t(lang, "Solo se puede aprobar el presupuesto del mes en curso.", "Só é possível aprovar o orçamento do mês atual.")
    "note_too_long" -> t(lang, "La nota es demasiado larga (máx. 280 caracteres).", "A nota é longa demais (máx. 280 caracteres).")
    "missing_member" -> t(lang, "Falta el miembro.", "Falta o membro.")
    "missing_role" -> t(lang, "Falta el rol.", "Falta o papel.")
    "missing_month" -> t(lang, "Falta el mes.", "Falta o mês.")
    "missing_reason" -> t(lang, "Falta el motivo.", "Falta o motivo.")
    "missing_title" -> t(lang, "Falta el título.", "Falta o título.")
    "missing_id" -> t(lang, "Falta el identificador.", "Falta o identificador.")
    "invalid_direction" -> t(lang, "Dirección inválida.", "Direção inválida.")
    "missing_direction" -> t(lang, "Falta la dirección (ingreso o retiro).", "Falta a direção (entrada ou retirada).")
    "instance_not_found" -> t(lang, "Entrega de trabajo no encontrada.", "Entrega de trabalho não encontrada.")
    "minor_not_found" -> t(lang, "Menor no encontrado o inactivo.", "Menor não encontrado ou inativo.")
    "not_in_appeal" -> t(lang, "La multa no está en apelación.", "A multa não está em recurso.")
    "already_bootstrapped" -> t(lang, "El país ya está inicializado.", "O país já está inicializado.")
    "invalid_assignee" -> t(lang, "Menor asignado inválido.", "Menor atribuído inválido.")
    "invalid_base" -> t(lang, "Pago base inválido.", "Pagamento base inválido.")
    "invalid_plazas" -> t(lang, "Plazas inválidas.", "Vagas inválidas.")
    "invalid_bps" -> t(lang, "Porcentaje inválido.", "Percentual inválido.")
    "invalid_outcome" -> t(lang, "Resultado inválido.", "Resultado inválido.")
    "invalid_rate" -> t(lang, "Tasa inválida.", "Taxa inválida.")
    "same_rate" -> t(lang, "Esa tasa ya está vigente; no hay cambio que anunciar.", "Essa taxa já está vigente; não há mudança a anunciar.")
    "inactive_method" -> t(lang, "Método de pago inactivo.", "Método de pagamento inativo.")
    "has_reserved" -> t(lang, "Hay saldo reservado en pagos o transferencias en curso.", "Há saldo reservado em pagamentos ou transferências em andamento.")
    "has_pending_payment" -> t(lang, "Hay una solicitud de pago pendiente.", "Há uma solicitação de pagamento pendente.")
    "has_pending_transfer" -> t(lang, "Hay una transferencia pendiente.", "Há uma transferência pendente.")
    "self_transfer" -> t(lang, "No puedes transferirte a ti mismo.", "Você não pode transferir para si mesmo.")
    "recipient_not_minor" -> t(lang, "El destinatario debe ser un menor activo.", "O destinatário deve ser um menor ativo.")
    "not_assigned" -> t(lang, "El trabajo no está asignado a ese menor.", "O trabalho não está atribuído a esse menor.")
    "no_debt" -> t(lang, "No hay deuda pendiente.", "Não há dívida pendente.")
    "no_government" -> t(lang, "Debe existir al menos un miembro de Gobierno.", "Deve existir pelo menos um membro do Governo.")
    "no_members" -> t(lang, "El país no tiene miembros.", "O país não tem membros.")
    "job_inactive" -> t(lang, "El trabajo ya no está activo.", "O trabalho não está mais ativo.")
    "job_has_active_instances" -> t(lang, "Ese trabajo ya tiene trabajo hecho o en curso; no se puede cancelar ni eliminar, solo queda como información histórica.", "Esse trabalho já tem trabalho feito ou em andamento; não pode ser cancelado nem excluído, só fica como informação histórica.")
    "already_active_instance" -> t(lang, "Ya tienes una entrega activa de este trabajo.", "Você já tem uma entrega ativa deste trabalho.")
    "already_has_instance" -> t(lang, "Ya existe una entrega para ese trabajo.", "Já existe uma entrega para esse trabalho.")
    "fine_already_closed" -> t(lang, "La multa ya está cerrada.", "A multa já está fechada.")
    "author_not_authority" -> t(lang, "Solo Gobierno o Banco pueden hacer esta acción.", "Só Governo ou Banco podem fazer esta ação.")
    "author_not_member" -> t(lang, "El autor no es miembro activo.", "O autor não é membro ativo.")
    "bank_cannot_add_role" -> t(lang, "El Banco solo puede invitar Observadores o Menores.", "O Banco só pode convidar Observadores ou Menores.")
    "country_mismatch" -> t(lang, "El evento pertenece a otro país.", "O evento pertence a outro país.")
    "duplicate_fine" -> t(lang, "Multa duplicada.", "Multa duplicada.")
    "duplicate_job" -> t(lang, "Trabajo duplicado.", "Trabalho duplicado.")
    "duplicate_request" -> t(lang, "Solicitud duplicada.", "Solicitação duplicada.")
    "duplicate_transfer" -> t(lang, "Transferencia duplicada.", "Transferência duplicada.")
    "missing_approve" -> t(lang, "Falta la decisión.", "Falta a decisão.")
    "missing_bps" -> t(lang, "Falta el porcentaje.", "Falta o percentual.")
    "missing_concept" -> t(lang, "Falta el concepto.", "Falta o conceito.")
    "missing_enabled" -> t(lang, "Falta activar o desactivar.", "Falta ativar ou desativar.")
    "missing_full" -> t(lang, "Falta indicar si es total.", "Falta indicar se é total.")
    "missing_method" -> t(lang, "Falta el método.", "Falta o método.")
    "missing_outcome" -> t(lang, "Falta el resultado.", "Falta o resultado.")
    "missing_percent" -> t(lang, "Falta el porcentaje.", "Falta o percentual.")
    "missing_state" -> t(lang, "Falta el estado.", "Falta o estado.")
    "not_state_event" -> t(lang, "Evento de estado inválido.", "Evento de estado inválido.")
    "overflow" -> t(lang, "El monto es demasiado grande.", "O valor é grande demais.")
    "unknown_event" -> t(lang, "Evento desconocido.", "Evento desconhecido.")
    "invalid_state_json" -> t(lang, "Estado inicial inválido.", "Estado inicial inválido.")
    "sync_failed" -> t(lang, "No se pudo sincronizar. Reintentando…", "Não foi possível sincronizar. Tentando de novo…")
    "register_failed" -> t(lang, "No se pudo registrar el dispositivo en el relay.", "Não foi possível registrar o aparelho no relay.")
    "inbox_failed" -> t(lang, "No se pudo leer el buzón.", "Não foi possível ler a caixa de entrada.")
    "country_deleted" -> t(lang, "Este país fue eliminado. Tus datos locales se borraron.", "Este país foi excluído. Seus dados locais foram apagados.")
    "account_removed" -> t(lang, "Tu cuenta fue eliminada o recuperada en otro dispositivo. Tus datos locales se borraron.", "Sua conta foi excluída ou recuperada em outro aparelho. Seus dados locais foram apagados.")
    "delete_country_failed" -> t(lang, "No se pudo avisar al relay para eliminar el país; inténtalo de nuevo con conexión.", "Não foi possível avisar o relay para excluir o país; tente de novo com conexão.")
    "relay_update_required" -> t(lang, "El relay actual no permite eliminar el país (requiere relay 1.2.0). No se borró nada; actualiza el relay o usa Restablecer este dispositivo.", "O relay atual não permite excluir o país (requer relay 1.2.0). Nada foi apagado; atualize o relay ou use Redefinir este aparelho.")
    else -> t(lang, "No se pudo completar la acción ($code).", "Não foi possível concluir a ação ($code).")
}

fun roleSetName(lang: String, roles: Set<String>): String = when {
    Roles.GOVERNMENT in roles && Roles.BANK in roles -> t(lang, "Gobierno + Banco", "Governo + Banco")
    else -> roleName(lang, primaryRoleFor(roles))
}

fun memberRoleName(lang: String, member: Member): String = roleSetName(lang, member.effectiveRoles())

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
    "INDULTO_PARCIAL" -> t(lang, "Reducción del indulto", "Redução do indulto")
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

/** Human-readable elapsed time, e.g. "1 día, 2 horas" / "3 horas, 15 min" (no dates). */
fun formatDuration(lang: String, ms: Long): String {
    val t = ms.coerceAtLeast(0L)
    val days = t / 86_400_000L
    val hours = (t % 86_400_000L) / 3_600_000L
    val mins = (t % 3_600_000L) / 60_000L
    fun part(n: Long, esSing: String, esPl: String, ptSing: String, ptPl: String): String =
        if (lang == "pt") "$n " + (if (n == 1L) ptSing else ptPl) else "$n " + (if (n == 1L) esSing else esPl)
    return when {
        days > 0 -> {
            val d = part(days, "día", "días", "dia", "dias")
            if (hours > 0) d + ", " + part(hours, "hora", "horas", "hora", "horas") else d
        }
        hours > 0 -> {
            val h = part(hours, "hora", "horas", "hora", "horas")
            if (mins > 0) h + ", " + part(mins, "min", "min", "min", "min") else h
        }
        mins > 0 -> part(mins, "min", "min", "min", "min")
        else -> t(lang, "menos de 1 min", "menos de 1 min")
    }
}

fun weekdayShort(lang: String, isoDay: Int): String = when (isoDay) {
    1 -> t(lang, "Lun", "Seg")
    2 -> t(lang, "Mar", "Ter")
    3 -> t(lang, "Mié", "Qua")
    4 -> t(lang, "Jue", "Qui")
    5 -> t(lang, "Vie", "Sex")
    6 -> t(lang, "Sáb", "Sáb")
    else -> t(lang, "Dom", "Dom")
}
