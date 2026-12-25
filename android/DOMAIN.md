# MIGOV Android — modelo de dominio y reducer (v1 MVP)

*Contrato interno para la app. El relay no conoce nada de esto. Fuente de reglas: `Sistema familiar de banco y gobierno - propuesta ajustada.md`; este documento fija los campos y decisiones de implementación del MVP.*

## Paquete y archivos

Paquete `dev.raas.migov`.

- `Models.kt`: clases `@Serializable` de estado y payloads; `Roles.canSeeModule` / `Roles.isReadOnly` (visibilidad por rol).
- `Reducer.kt`: `object Reducer` + helpers de cálculo monetario/cobertura, cierre y `pendingCloseMonths`.
- `Invite.kt`: `Invite` (`migov1:`) y `RecoveryGrant` (`migovr1:`), firma/verificación/encode/decode.
- `Protocol.kt`: sobre v2 con `payloadHashes` firmados; el receptor verifica el hash de su ciphertext aunque el relay recorte los demás payloads.
- `Repository.kt`: estado de UI, outbox/sync, política local de aprobación (`CONFIRM`/`PIN`/`AUTO`), invitación/recuperación y auto-cierre del Banco.
- `Storage.kt`: `AppData` persistido (identidad, eventos, guías vistas, `approvalMode`, `usedRecoveryIds`, `expectedInviterId`…).
- `ReducerTest.kt`: pruebas JUnit de las reglas críticas, roles, recuperación, presupuesto y cierre.

## Clases de estado (`Models.kt`)

Todas `@Serializable` con valores por defecto para tolerar evolución. Enums como `String` o enums serializables; usar strings constantes para simplificar UI/JSON.

```kotlin
@Serializable data class Member(
  val deviceId: String, val name: String, val role: String, // GOVERNMENT | BANK | OBSERVER | MINOR
  val sigPubKey: String, val encPubKey: String,
  val username: String = "", val birthDate: String = "", val doc: String = "", val avatar: String = "",
  val joinedAt: Long = 0, val active: Boolean = true, val settled: Boolean = false
)

@Serializable data class JobInstance(
  val id: String, val minorId: String,
  val status: String = "ACCEPTED", // ACCEPTED | COMPLETED | CONFIRMED | PAID | REJECTED
  val note: String = "", val percent: Int = 0, val confirmReason: String = "",
  val acceptedAt: Long = 0, val completedAt: Long = 0, val confirmedAt: Long = 0, val issuedAt: Long = 0,
  val inflationBps: Long = 0, val taxBps: Long = 0, val maintenanceBps: Long = 0,
  val grossCents: Long = 0, val taxCents: Long = 0, val maintenanceCents: Long = 0, val freeCents: Long = 0
)

@Serializable data class Job(
  val id: String, val title: String, val description: String = "",
  val baseCents: Long, val open: Boolean = false, val assigneeId: String? = null, val plazas: Int = 1,
  val instances: List<JobInstance> = emptyList(),
  val active: Boolean = true, val cancelled: Boolean = false,
  val createdBy: String, val createdAt: Long, val deadlineAt: Long = 0,
  val captureTaxBps: Long = 0, val captureMaintenanceBps: Long = 0, val committedCents: Long = 0
)

@Serializable data class Account(val deviceId: String, val freeCents: Long = 0, val reservedCents: Long = 0)

@Serializable data class Fine(
  val id: String, val minorId: String, val title: String, val amountCents: Long,
  val reason: String = "", val createdAt: Long = 0, val createdBy: String = "",
  val status: String = "PENDING", // PENDING | APPEAL_PENDING | ACCEPTED | DECIDED | CLOSED
  val paidCents: Long = 0, val debtCents: Long = 0,
  val appealCostCents: Long = 0, val appealOpenedAt: Long = 0,
  val resolution: String = "", val resolvedAt: Long = 0
)

@Serializable data class PaymentRequest(
  val id: String, val minorId: String, val amountCents: Long, val method: String,
  val concept: String, val details: String = "",
  val status: String = "REQUESTED", // REQUESTED | GOV_APPROVED | READY | PAID | REJECTED | BLOCKED | CANCELLED | FAILED
  val createdAt: Long = 0, val govBy: String = "", val govReason: String = "",
  val bankBy: String = "", val bankReason: String = "",
  val settledBy: String = "", val rateUsedPpm: Long = 0, val realAmountCents: Long = 0, val reference: String = ""
)

@Serializable data class Transfer(
  val id: String, val fromId: String, val toId: String, val amountCents: Long,
  val status: String = "REQUESTED", // REQUESTED | DONE | REJECTED
  val createdAt: Long = 0, val executedAt: Long = 0, val reason: String = ""
)

@Serializable data class PaymentMethod(val name: String, val active: Boolean = true)

@Serializable data class PendingRate(val ratePpm: Long, val effectiveAt: Long, val announcedAt: Long, val reason: String = "")

@Serializable data class MinorMonthStats(
  val grossCents: Long = 0, val taxCents: Long = 0, val maintenanceCents: Long = 0,
  val freeCreditedCents: Long = 0, val finesCreated: Int = 0, val retributionCents: Long = 0
)
@Serializable data class MonthTracker(
  val month: String, val perMinor: Map<String, MinorMonthStats> = emptyMap(),
  val cashInCents: Long = 0, val cashOutCents: Long = 0 // montos reales (no convertidos)
)

@Serializable data class BudgetPlan(
  val month: String, val approvedAt: Long, val approvedBy: String,
  val availableAtApprovalCents: Long, val committedAtApprovalCents: Long,
  val projectedIncomeCents: Long = 0, val note: String = ""
)

@Serializable data class MinorMonthSummary(
  val deviceId: String, val name: String, val grossCents: Long, val taxCents: Long,
  val maintenanceCents: Long, val freeCreditedCents: Long, val finesCreated: Int,
  val debtAtCloseCents: Long, val retributionCents: Long
)
@Serializable data class MonthSummary(
  val month: String, val closedAt: Long, val closedBy: String,
  val perMinor: List<MinorMonthSummary>, val retributionPaidCents: Long = 0,
  // Foto contable posterior al cierre; el sobrante sigue en budgetAvailableCents (arrastre automático).
  val budgetAvailableCents: Long = 0, val budgetCommittedCents: Long = 0,
  val cajaCents: Long = 0, val approvedMonth: String = ""
)

@Serializable data class LedgerEntry(
  val id: String, val at: Long, val type: String, val description: String,
  val amountCents: Long = 0, val currency: String = "", val actorId: String = "",
  val refId: String = ""
)

@Serializable data class CountryState(
  val schemaVersion: Int = 1,
  val countryId: String, val name: String, val currency: String = "BRL",
  val timezone: String = "America/Sao_Paulo", val createdAt: Long = 0, val createdBy: String = "",
  val members: List<Member> = emptyList(),
  val accounts: Map<String, Account> = emptyMap(),
  val cajaCents: Long = 0, val budgetAvailableCents: Long = 0, val budgetCommittedCents: Long = 0,
  val approvedMonth: String = "",
  val budgetPlans: Map<String, BudgetPlan> = emptyMap(),
  val ratePpm: Long = 1_000_000, val pendingRate: PendingRate? = null,
  val taxBps: Long = 1000, val maintenanceBps: Long = 0, val maintenanceAdjustments: Map<String, Long> = emptyMap(),
  val inflationBps: Long = 0, val inflationReason: String = "", val inflationReviewAt: Long = 0,
  val goodCitizenEnabled: Boolean = false,
  val paymentMethods: List<PaymentMethod> = listOf(PaymentMethod("Pix")),
  val jobs: List<Job> = emptyList(),
  val fines: List<Fine> = emptyList(),
  val paymentRequests: List<PaymentRequest> = emptyList(),
  val transfers: List<Transfer> = emptyList(),
  val monthTrackers: Map<String, MonthTracker> = emptyMap(),
  val lastClosedMonth: String = "", val monthlySummaries: List<MonthSummary> = emptyList(),
  val ledger: List<LedgerEntry> = emptyList()
)
```

`Member.role`: `GOVERNMENT`, `BANK`, `OBSERVER`, `MINOR`. Una persona con doble rol se modela como el mismo `deviceId` con un solo rol; el MVP usa un rol por miembro (simplificación aceptada).

### Visibilidad por rol (`Roles.canSeeModule`)

| Rol | Módulos visibles | Acciones |
| --- | --- | --- |
| `GOVERNMENT` | Todos | Todas las de Gobierno + lectura del resto |
| `BANK` | `home` (Saldos), `bank` (Caja), `jobs` (Nómina), `transfers` (Transferir), `settings` | Caja, tasa, presupuesto, cierre, liquidación 18, nómina, pagos por liquidar (en Caja), ejecutar transferencias. No ve multas, miembros, historial ni Gobierno |
| `OBSERVER` | `home, members, ledger, settings` | Solo lectura (`Roles.isReadOnly`): totales agregados de caja/presupuesto, sin jobs/multas/pagos/transferencias ni botones de acción |
| `MINOR` | `home` (Mi saldo), `jobs`, `fines` (Mis multas), `payments` (Pedir pago), `transfers`, `settings` | Aceptar/entregar trabajos, multas propias, pedir pagos, transferir |

La navegación se arma con `modulesFor(role)` (alias de `Roles.modulesFor`); cada pantalla sensible vuelve a comprobar `Roles.canSeeModule(role, módulo)` al abrir y no renderiza si no corresponde. El reducer sigue siendo la autoridad final: `Roles.rolesForEvent(type)` define la regla dura de qué rol puede crear cada tipo de evento, y se aplica en el reducer de cada dispositivo antes de despachar el handler (el relay no ve el tipo de regla ni el rol porque los payloads están cifrados).

## Interfaz del reducer

```kotlin
@Serializable data class EventInput(
  val eventId: String, val countryId: String, val authorDeviceId: String,
  val createdAt: Long, val type: String, val payload: JsonObject
)

data class ReduceOutcome(val state: CountryState?, val applied: Boolean, val error: String? = null)

object Reducer {
  fun reduce(state: CountryState?, event: EventInput): ReduceOutcome
  // helpers públicos (los usa la UI y SyncEngine):
  fun monthKey(atMillis: Long, timezone: String): String
  fun effectiveRatePpm(state: CountryState, atMillis: Long): Long
  fun obligationsCents(state: CountryState): Long
  fun coverageOk(state: CountryState, ratePpm: Long = effectiveRatePpm(state, System.currentTimeMillis())): Boolean
  fun coveragePercent(state: CountryState, ratePpm: Long = effectiveRatePpm(state, System.currentTimeMillis())): Double?
  fun totalDebtCents(state: CountryState, minorId: String): Long
  fun hasBlockingFine(state: CountryState, minorId: String): Boolean
  fun addMonths(month: String, delta: Int): String
  fun previousMonth(month: String): String
}
```

- `reduce` nunca lanza excepción por payload inválido: devuelve `ReduceOutcome(originalState, applied=false, error="motivo")`.
- Los payloads son el JSON plano descrito abajo. Para `country.create` y `state.sync`: `{"state":{...CountryState...}}`.
- El reducer asume que la firma del sobre ya fue verificada por `SyncEngine`. La autoridad se valida por `authorDeviceId` contra `state.members` (miembro `active=true` y rol).
- El estado es inmutable: crear copias de listas/mapas; no mutar el estado recibido.
- Cada evento aplicado añade una entrada a `ledger` (id = eventId, at = createdAt, type, description legible, amountCents cuando aplique, currency = state.currency salvo movimientos de caja real usar `"REAL:" + state.currency` o `currency`).

## Aritmética

- Todo monto en centavos enteros (`Long`).
- Redondeo mitad hacia arriba con `BigInteger`: `mulDivHalfUp(a, b, divisor) = (a*b + divisor/2) / divisor` para no negativos; usar BigInteger para evitar overflow.
- `taxBps`/`maintenanceBps`/`inflationBps` en puntos base (10000 = 100 %).
- `ratePpm`: unidades de moneda del país por 1 unidad de moneda real, en millonésimas (1 BRL = 1 BRL → 1_000_000). Siempre > 0.
- Cobertura: `cajaCents * ratePpm >= obligaciones * 1_000_000` (BigInteger), donde `obligaciones = budgetAvailableCents + budgetCommittedCents + Σ(freeCents + reservedCents)`. Si obligaciones == 0 → cobertura 100 %. Deudas no cuentan.
- `realToCountryCents(realCents, ratePpm) = mulDivHalfUp(realCents, ratePpm, 1_000_000)`.
- `countryToRealCents(countryCents, ratePpm) = mulDivHalfUp(countryCents, 1_000_000, ratePpm)` (para pagar/retirar usar floor: `countryCents * 1_000_000 / ratePpm` entero, para no romper cobertura).
- Tasa vigente en `at`: si `pendingRate != null && at >= pendingRate.effectiveAt` entonces `pendingRate.ratePpm`; si no `ratePpm`. (La tasa efectiva se evalúa por fecha; no hace falta evento aparte.)

## Bootstrap

- `state == null`:
  - Solo `country.create` o `state.sync` pueden aplicar. Parsear `payload["state"]` a `CountryState`; validar `state.countryId == event.countryId`, `state.members` no vacío, que `event.authorDeviceId` sea miembro activo con rol `GOVERNMENT` o `BANK` en ese snapshot, y que exista al menos un `GOVERNMENT`. Devolver ese estado (`applied=true`). Cualquier otro tipo/validación → `applied=false`.
- Con estado existente:
  - `country.create` → no-op inválido (`already_bootstrapped`).
  - `state.sync` → no-op inválido (`already_bootstrapped`).

## Eventos y reglas

Notación autoridad: **GOV** = miembro activo rol `GOVERNMENT`; **BANK** = miembro activo rol `BANK`; **SELF_MINOR** = autor es miembro activo rol `MINOR`, no `settled`, y coincide con el `minorId`/dueño indicado.

### Miembros

- `member.added` (GOV o BANK) — payload `{member: Member}`. Validar deviceId único, sigPubKey/encPubKey únicos, `role` válido, no vacío; si `role == MINOR`: `doc` y `username` no vacíos y únicos entre menores; `active=true`, `settled=false`, `joinedAt = event.createdAt`. Añadir a `members`. Si `role` no es MINOR, ignorar doc/username. Si el autor es BANK solo puede invitar `OBSERVER` o `MINOR`; si es GOV puede invitar cualquier rol (máximo 2 GOVERNMENT activos; si ya hay 2 y se intenta otro → inválido).
- `member.join.request`: no se aplica en reducer (lo procesa `SyncEngine`); devolver `applied=false, error="not_state_event"`.
- `member.role.set` (GOV) `{memberId, role, reason?}`: reasigna un miembro activo no `settled` entre `GOVERNMENT`, `BANK` y `OBSERVER` (nunca `MINOR`, ni desde `MINOR` → `cannot_change_minor_role`; mismo rol → `same_role`). Debe quedar entre 1 y 2 `GOVERNMENT` activos (`last_government` / `too_many_government`). No cambia claves ni saldos; registra en ledger.
- `member.update` (GOV) `{memberId, name, username?, doc?, birthDate?, avatar?}`: edita la ficha (nombre 1..80). Para menores, `username` y `doc` siguen siendo obligatorios y únicos entre menores (case-insensitive), `birthDate` debe ser `YYYY-MM-DD` y no futura; los campos en blanco conservan el valor previo. Para no menores ignora `username`/`doc`. No edita miembros `settled`.
- `member.recover` (GOV; o BANK si el objetivo no es `GOVERNMENT`) `{oldDeviceId, member}`: rota las llaves de un miembro activo no `settled`. `member.deviceId` debe ser nuevo y distinto de `oldDeviceId` (`same_device`), sin colisión de `deviceId`/llaves (`duplicate_device`/`duplicate_key`); `member.role` debe coincidir con el rol actual (`invalid_role`). Conserva nombre, ficha, rol, `joinedAt` y estado, y remapea todas las referencias de `oldDeviceId` → nuevo id: cuentas, ajustes de manutención, trabajos (`assigneeId`, `createdBy`, instancias), multas, pagos, transferencias, trackers, resúmenes, planes de presupuesto y ledger (`actorId`, `refId`, `createdBy`). El dispositivo anterior queda fuera al no coincidir su clave con el miembro activo. Registra en ledger.
- Recuperación (fuera del reducer): `RecoveryGrant` firmado por GOV/BANK (24 h, un solo uso, `migovr1:`) → nuevo dispositivo con `deviceId` nuevo envía `member.recover.request` al invitador del grant; solo ese invitador lo procesa, emite `member.recover` + `state.sync` privado y marca el grant como usado. El bootstrap `state.sync` solo se acepta del invitador esperado.

### Gobierno / reglas

- `rules.set` (GOV) `{taxBps, maintenanceBps}`: 0..10000, `taxBps + maintenanceBps <= 10000`. Actualiza ambos. (Los ajustes individuales existentes deben seguir cumpliendo `tax + base + extra <= 10000`; si algún ajuste existente lo incumple, rechazar el cambio.)
- `maintenance.adjust` (GOV) `{minorId, extraBps, reason}`: minor activo; `extraBps` 0..10000 (0 elimina ajuste); `taxBps + maintenanceBps + extraBps <= 10000`. Actualiza mapa.
- `inflation.set` (GOV) `{bps, reason, reviewAt}`: bps 0..10000; reemplaza inflación vigente; `inflationReason`, `inflationReviewAt`; requiere `reason` no vacío. `inflation.clear` (GOV) `{}`: pone bps 0, limpia motivo/reviewAt.
- `retribution.set` (GOV) `{enabled: Boolean}`: actualiza `goodCitizenEnabled`.
- `budget.approve` (GOV) `{month, projectedIncomeCents?, note?}`: `month` debe ser `monthKey(event.createdAt, state.timezone)` (`month_mismatch`) y formato `YYYY-MM`; `projectedIncomeCents >= 0`; `note <= 280`. Set `approvedMonth = month` y guarda `BudgetPlan` en `budgetPlans[month]` con `approvedBy`, `approvedAt`, `availableAtApprovalCents`, `committedAtApprovalCents`, `projectedIncomeCents` y `note`. Re-aprobar el mismo mes refresca la foto. Aprobar es solo una habilitación (impide/permite publicar trabajos y comprometer obligaciones nuevas): no mueve dinero ni crea saldo.
- `fine.create` (GOV) `{id, minorId, title, amountCents, reason}`: minor activo no settled; `amountCents > 0`; id único; `title` y `reason` no vacíos. Añade `Fine(status=PENDING)` y suma `finesCreated` en el tracker del mes del evento.
- `fine.indulto` (GOV) `{fineId, full: Boolean, newAmountCents?, reason}`: fine existente.
  - `full=true`: `debtCents=0`, `status=CLOSED`, `resolution="INDULTO_TOTAL"`, `resolvedAt=createdAt`.
  - `full=false`: `newAmountCents` en 1..`amountCents`. Si `status == PENDING`: `amountCents = newAmountCents` (sigue PENDING). Si `status == APPEAL_PENDING`: `amountCents = newAmountCents`, `debtCents=0`, `status=CLOSED`, `resolution="INDULTO_PARCIAL"`, `resolvedAt=createdAt`. Si `status == ACCEPTED` o `DECIDED`: `amountCents = newAmountCents`; recalcular deuda como `max(0, newAmountCents - paidCents)`; si queda 0 → `CLOSED`, `resolution="INDULTO_PARCIAL"`; si no, mantener estado y ajustar `debtCents`.
- `fine.appeal.resolve` (GOV) `{fineId, outcome, extraBps, reason}`: fine en `APPEAL_PENDING`. `outcome` en `ACCEPT|REDUCE|DENY`. Si `DENY`: `extraBps` se fuerza a 9000 (90 %). Si `ACCEPT|REDUCE`: `extraBps` 0..8900. `extra = mulDivHalfUp(amountCents, extraBps, 10000)`. `pay = min(extra, account.freeCents)`; `free -= pay`; `budgetAvailable += pay`; `debtCents = extra - pay`; `paidCents += pay`; `status = if (debtCents == 0) "CLOSED" else "DECIDED"`; `resolution=outcome`, `resolvedAt=createdAt`. Registrar ledger.
- `payment.gov` (GOV) `{id, approve: Boolean, reason}`: solicitud en `REQUESTED`. Si `approve`: `status=GOV_APPROVED`, `govBy=author`, `govReason=reason`. Si rechaza: `status=REJECTED`, `govBy`, `govReason`, y liberar reserva (`account.reservedCents -= amount; freeCents += amount`).
- `job.publish` (GOV) `{id, title, description, baseCents, open, assigneeId?, plazas, deadlineAt}`: `id` único, `title` no vacío, `baseCents>0`, `plazas>=1`, `active=true`. Requerir `state.approvedMonth == monthKey(event.createdAt, tz)` (si no, inválido `budget_not_approved`). Si `open=false`: `assigneeId` obligatorio, minor activo no settled; `commit = baseCents`. Si `open=true`: `assigneeId=null`, `commit = baseCents * plazas`. Requerir `budgetAvailableCents >= commit`; mover `budgetAvailable -= commit`, `budgetCommitted += commit`; crear `Job` con `captureTaxBps = state.taxBps`, `captureMaintenanceBps = state.maintenanceBps`, `committedCents = commit`, `createdBy=author`, `createdAt=event.createdAt`. Validar cobertura ≥100 tras el movimiento (si no, inválido).
- `job.cancel` (GOV) `{jobId, reason}`: job activo; permitir solo si ninguna instancia está en `ACCEPTED|COMPLETED|CONFIRMED` (las `PAID`/`REJECTED` sí); `active=false`, `cancelled=true`; `budgetCommitted -= job.committedCents`, `budgetAvailable += job.committedCents`, `job.committedCents = 0`.
- `job.confirm` (GOV) `{jobId, instanceId, percent, reason}`: instancia en `COMPLETED`; `percent` entero 1..100. Pasar a `CONFIRMED`, guardar `percent`, `confirmReason`, `confirmedAt`; capturar `inflationBps = state.inflationBps`, `taxBps = job.captureTaxBps`, `maintenanceBps = min(10000 - taxBps, job.captureMaintenanceBps + (state.maintenanceAdjustments[minorId] ?: 0))`. No mover presupuesto todavía.
- `job.reject` (GOV) `{jobId, instanceId, reason}`: instancia en `ACCEPTED` o `COMPLETED`; pasar a `REJECTED`; liberar `baseCents`: `job.committedCents -= base`, `budgetCommitted -= base`, `budgetAvailable += base`.
- `month.close` (BANK) `{month}`: cierre determinista y secuencial. Validaciones: formato `YYYY-MM` válido (`invalid_month`), estrictamente menor que `monthKey(event.createdAt, tz)` (`month_not_past`), no anterior al mes de creación del país (`month_before_country`), mayor que `lastClosedMonth` (`month_already_closed`) y exactamente el primer mes de `pendingCloseMonths(state, event.createdAt)` (`month_out_of_order`). `pendingCloseMonths` devuelve los meses terminados sin cerrar desde la creación (o el mes siguiente al último cerrado) hasta el mes anterior al actual, del más antiguo al más nuevo.
  - Calcula `MinorMonthSummary` para cada menor activo o con tracker en ese mes usando `monthTrackers[month]` (ceros si no existe): `name`, `debtAtCloseCents = totalDebtCents` al cierre, `finesCreated`, etc.
  - Retribución buen ciudadano: solo si `goodCitizenEnabled`; para cada menor con `finesCreated == 0` y `debtAtCloseCents == 0`, `ret = min(mulDivHalfUp(taxCents, 10, 100), budgetAvailableDisponible)` repartido secuencialmente (orden por deviceId) solo si `cajaCents > 0`; reduce `budgetAvailable`, acredita `account.freeCents += ret`, suma `retributionCents` al tracker y al resumen; si no hay caja/presupuesto no se paga ni genera deuda.
  - Guarda `MonthSummary` con la foto posterior al cierre: `budgetAvailableCents`, `budgetCommittedCents`, `cajaCents` y `approvedMonth`; actualiza `lastClosedMonth`. No resetea ni mueve el fondo: lo no gastado sigue disponible (arrastre automático). Mantiene los trackers del mes para historial.
  - El dispositivo Banco cierra automáticamente los meses pendientes al sincronizarse (`pendingCloseMonths`, hasta 24 por pasada), sin voto adicional. `Repository.closePendingMonths()` permite forzarlo a mano.
- `minor.settle` (BANK) `{minorId}`: miembro MINOR activo no settled. Requerir `account.reservedCents == 0` y que no tenga solicitudes de pago/transferencias activas (REQUESTED/GOV_APPROVED/READY). 1) Cobrar deudas: `payDebts = min(account.freeCents, totalDebtCents)`; aplicar a multas con deuda ordenadas por `createdAt` ascendente (luego id) reduciendo `debtCents`/`paidCents` y sumando a `budgetAvailable`; `free -= payDebts`; las multas con deuda 0 pasan a `CLOSED` (si no lo estaban). 2) Perdonar deuda restante: todas las multas con `debtCents>0` → `debtCents=0`, `status=CLOSED`, `resolution="MAYORIA_EDAD_PERDONADA"` (conservar paid). 3) Pago del saldo restante: `real = countryToRealCentsFloor(account.freeCents, effectiveRatePpm(state, event.createdAt))`; requerir `cajaCents >= real`; `cajaCents -= real`; `free = 0`; `member.settled = true`. Validar `coverageOk` tras el paso 3; si falla, rechazar evento completo (no mutar). Registrar ledger con el monto real pagado.

### Trabajos (menor)

- `job.accept` (SELF_MINOR) `{jobId}`: job activo y no cancelado; si `deadlineAt > 0 && event.createdAt > deadlineAt` → inválido. Si `open=false`: `assigneeId == author`; no debe existir instancia previa del mismo menor. Si `open=true`: contar instancias con status `!= REJECTED`; debe ser `< plazas`; el menor no puede tener otra instancia activa (`ACCEPTED|COMPLETED|CONFIRMED`) en este job. Crear `JobInstance(id = event.eventId, minorId = author, status = ACCEPTED, acceptedAt = event.createdAt)` y añadir.
- `job.complete` (autor dueño de la instancia) `{jobId, instanceId, note}`: instancia `ACCEPTED` del autor → `COMPLETED`, `completedAt`, `note`.
- `payroll.issue` (BANK) `{jobId, instanceId}`: instancia `CONFIRMED`. Calcular: `gross = mulDivHalfUp(baseCents * percent, (10000 - inflationBps), 100 * 10000)` (usar BigInteger: `baseCents * percent * (10000 - inflationBps) / 1_000_000` mitad hacia arriba). `tax = mulDivHalfUp(gross, taxBps, 10000)`. `maint = mulDivHalfUp(gross, maintenanceBps, 10000)`; si `tax + maint > gross`, `maint = gross - tax` (si `tax > gross`, `tax = gross`, `maint = 0`). `free = gross - tax - maint`.
  - `job.committedCents -= baseCents` (mínimo 0); `budgetCommittedCents -= baseCents` (mínimo 0); `budgetAvailableCents += (baseCents - gross) + tax + maint`.
  - Acreditar al menor `free` con regla de deudas: `garnish = min(totalDebtCents(minor), mulDivHalfUp(free, 80, 100))`; aplicar `garnish` a multas con deuda por antigüedad; `account.freeCents += free - garnish`; `budgetAvailableCents += garnish`.
  - Guardar en instancia `grossCents, taxCents, maintenanceCents, freeCents, issuedAt = event.createdAt, status = PAID`.
  - Trackers: mes de `event.createdAt`: `gross += gross`, `tax += tax`, `maintenance += maint`, `freeCredited += free`.
  - Validar `coverageOk` tras el evento; si falla, rechazar completo (no mutar).

### Multas (menor)

- `fine.accept` (SELF_MINOR) `{fineId}`: fine del menor en `PENDING`. `pay = min(amountCents, mulDivHalfUp(account.freeCents, 80, 100))`; `free -= pay`; `budgetAvailable += pay`; `paidCents = pay`; `debtCents = amountCents - pay`; `status = if (debtCents == 0) "CLOSED" else "ACCEPTED"`; `resolvedAt` solo si CLOSED.
- `fine.appeal` (SELF_MINOR) `{fineId}`: fine del menor en `PENDING`. `cost = mulDivHalfUp(amountCents, state.taxBps, 20000)` (mitad del % de impuesto sobre el valor fijo). Requerir `account.freeCents >= cost` (si cost=0 siempre). `free -= cost`; `budgetAvailable += cost`; `appealCostCents = cost`; `appealOpenedAt = event.createdAt`; `status = APPEAL_PENDING`. No modificar `paidCents` (el costo es separado, no reembolsable).
- `fine.pay` (SELF_MINOR) `{fineId, amountCents}`: fine del menor con `debtCents > 0`; `amountCents > 0`; `pay = min(amountCents, fine.debtCents, account.freeCents)`; si pay <= 0 inválido; `free -= pay`; `budgetAvailable += pay`; `debtCents -= pay`; `paidCents += pay`; si `debtCents == 0` → `status = CLOSED`.

### Solicitudes de pago

- `payment.request` (SELF_MINOR) `{id, amountCents, method, concept, details}`: `id` único; `amountCents > 0`; `method`/`concept` no vacíos; si existe lista de métodos, aceptar cualquier método con `active=true` que coincida por nombre (si la lista está vacía permitir); requerir `!hasBlockingFine(state, author)`; `account.freeCents >= amountCents`; mover `free -= amount`, `reserved += amount`; crear `PaymentRequest(status=REQUESTED, createdAt)`. Validar cobertura (la reserva no cambia obligaciones).
- `payment.cancel` (SELF_MINOR) `{id}`: solicitud propia en `REQUESTED|GOV_APPROVED|READY`; `reserved -= amount`, `free += amount`; `status=CANCELLED`.
- `payment.bank` (BANK) `{id, approve: Boolean, reason}`: solicitud en `GOV_APPROVED`; si `approve` → `READY`, `bankBy`, `bankReason`; si no → `REJECTED`, `bankBy`, `bankReason`, liberar reserva (`reserved -= amount`, `free += amount`).
- `payment.settle` (BANK) `{id, outcome, reference}`: solicitud en `READY`; `outcome` en `PAID|FAILED`. Requerir `!hasBlockingFine(state, minorId)` (si hay multa pendiente nueva, inválido; el Banco puede haberla bloqueado antes). Liberar `reserved -= amount`. Si `FAILED`: `free += amount`; `status=FAILED`; `reference`. Si `PAID`: `rate = effectiveRatePpm(state, event.createdAt)`; `real = mulDivHalfUp(amount, 1_000_000, rate)`; requerir `cajaCents >= real`; `cajaCents -= real`; `status=PAID`; `settledBy`, `rateUsedPpm=rate`, `realAmountCents=real`, `reference`; validar `coverageOk` con la tasa vigente al evento (si falla, rechazar). Ledger con monto real.

### Transferencias

- `transfer.request` (SELF_MINOR) `{id, toId, amountCents}`: `id` único; `amountCents > 0`; `toId != author`; destinatario miembro `MINOR` activo no settled (puede ser el mismo? no); `!hasBlockingFine(state, author)`; `free >= amountCents`; `free -= amount`, `reserved += amount`; crear `Transfer(status=REQUESTED, createdAt)`.
- `transfer.execute` (BANK) `{id}`: transferencia `REQUESTED`. Validar: emisor activo no settled, `!hasBlockingFine(sender)`, receptor activo no settled, `account(sender).reservedCents >= amount`. Si falla, tratar como `transfer.reject` con motivo y aplicar liberación (`reserved -= amount`, `free += amount`, `status=REJECTED`, `reason`). Si ok: `reserved -= amount`; acreditar al receptor con regla de deudas: `garnish = min(totalDebtCents(to), mulDivHalfUp(amount, 80, 100))`; aplicar `garnish` a multas (antigüedad); `to.free += amount - garnish`; `budgetAvailable += garnish`; `status=DONE`, `executedAt=event.createdAt`.
- `transfer.reject` (BANK) `{id, reason}`: transferencia `REQUESTED`; liberar reserva al emisor; `status=REJECTED`, `reason`.

### Banco: caja, tasa, pagos

- `cash.move` (BANK) `{direction, amountCents, reason}`: `amountCents > 0`; `reason` no vacío; `direction` en `IN|OUT`. `rate = effectiveRatePpm(state, event.createdAt)`; `country = realToCountryCents(amountCents, rate)`; `month = monthKey(event.createdAt, tz)`.
  - `IN`: `cajaCents += amountCents`; `budgetAvailableCents += country` (fondo único: entra al presupuesto disponible del mes en curso y el sobrante arrastra; no hay bolsa separada de “próximo mes”); tracker `cashInCents += amountCents` (monto real). Ledger con monto real y moneda `REAL:<currency>`.
  - `OUT`: requiere `cajaCents >= amountCents` (`insufficient_cash`) y `budgetAvailableCents >= country` (`insufficient_budget`); resta ambos; valida `coverageOk` con la tasa efectiva al evento (`coverage_below_100`); tracker `cashOutCents += amountCents`. Ledger con monto real.
  - `cashInCents`/`cashOutCents` se guardan en centavos reales; se muestran etiquetados como “real”.
- `rate.set` (BANK) `{ratePpm, reason}`: `ratePpm > 0` (y <= 1_000_000_000_000); `reason` no vacío; validar `coverageOk(state, ratePpm)`; `pendingRate = PendingRate(ratePpm, effectiveAt = event.createdAt + 24*3600*1000, announcedAt = event.createdAt, reason)`. Reemplaza cualquier pendiente anterior.
- `payment.bank` auto y `payment.settle` según arriba.

## Helpers exactos

- `hasBlockingFine(state, minorId) = fines.any { it.minorId == minorId && (it.status == "PENDING" || it.status == "APPEAL_PENDING") }`.
- `totalDebtCents = fines.filter { it.minorId == minorId }.sumOf { it.debtCents }`.
- Aplicar pago a deudas (`applyDebtPayment(fines, minorId, amount)`): ordenar multas con `debtCents>0` por `createdAt` ascendente y luego id; repartir hasta agotar `amount`; devolver fines actualizadas y total aplicado. Quien llame suma lo aplicado a `budgetAvailableCents` (en `fine.pay` el pago es directo a una multa; en garnishment/payroll/transfer se usa el helper).
- `monthKey(atMillis, timezone)`: `Instant.ofEpochMilli(atMillis).atZone(ZoneId.of(timezone)).toLocalDate()` → `YYYY-MM`. Si zona inválida usar `America/Sao_Paulo`.
- `pendingCloseMonths(state, nowMillis)`: meses `YYYY-MM` terminados y no cerrados, del más antiguo al más nuevo (máx. 240), desde el mes de creación del país o el siguiente a `lastClosedMonth`. Base del cierre manual y del auto-cierre del Banco.
- `realToCountryCents(realCents, ratePpm) = mulDivHalfUp(realCents, ratePpm, 1_000_000)`; `countryToRealCents` redondea mitad hacia arriba y `countryToRealCentsFloor` hacia abajo (liquidación 18).
- `addMonths("2026-12", 1) = "2027-01"`; `previousMonth("2026-01) = "2025-12"`.
- Trackers: helper `tracker(state, month)` que crea/actualiza `monthTrackers`; al modificar un menor, copiar mapa/listas.

## Cosas fuera del MVP (documentar, no implementar)

- Doble voto real de dos miembros de Gobierno y vencimiento de 72 h (cada evento GOV requiere una sola firma; con 2 Gobiernos la UI muestra un aviso de revisión).
- Política local de aprobación (`AppData.approvalMode`): `CONFIRM` (hoja de impacto + un toque), `PIN` (impacto + PIN local) y `AUTO` (“Permitir”, sin preguntar); cada acción queda igual firmada en el ledger.
- Revocación explícita del dispositivo anterior en el relay: tras `member.recover` deja de poder firmar eventos válidos porque su clave no coincide con el miembro activo.
- Cifrado selectivo por rol: todos los miembros reciben los eventos cifrados por dispositivo; la UI restringe lo visible.
- Fotos en entregas, campos tipados de pago, integración bancaria.
- Sanciones automáticas de trabajos vencidos más allá de bloquear aceptación tras `deadlineAt`.
- Verificación de firmas criptográficas dentro del reducer (la hace SyncEngine).
