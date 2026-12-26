package dev.raas.migov

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.security.MessageDigest
import java.time.ZoneId
import java.time.LocalDate

enum class RelayStatus { UNKNOWN, ONLINE, OFFLINE }

/** A state change waiting for the local impact confirmation / approval PIN. */
data class PendingChange(
    val type: String,
    val payload: JsonObject,
    val title: String,
    val impacts: List<String>,
    val confirmLabel: String = "",
    val pinRequired: Boolean = false
)

data class UiState(
    val ready: Boolean = false,
    val locked: Boolean = false,
    val pinError: Boolean = false,
    val data: AppData = AppData(),
    val relayStatus: RelayStatus = RelayStatus.UNKNOWN,
    val syncing: Boolean = false,
    val flash: String? = null,
    val flashOk: Boolean = true,
    val lastError: String? = null,
    val pendingChange: PendingChange? = null,
    val pinLockedUntil: Long = 0,
    val pendingOutboxCount: Int = 0
) {
    val identity: DeviceIdentity? get() = data.identity
    val state: CountryState? get() = data.state
    val language: String get() = data.language
}

/**
 * Owns local state, the outbox/inbox sync loop and all reducer-backed actions.
 * The relay only stores opaque envelopes; this class never delegates rules to it.
 */
class Repository(context: Context, private val transport: RelayTransport = HttpRelayTransport()) {
    private val appContext = context.applicationContext
    private val store = LocalStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()

    private var loaded = false
    private var data = AppData()
    private var secrets: DeviceSecrets? = null
    private var relayStatus = RelayStatus.UNKNOWN
    private var syncing = false
    private var unlocked = false
    private var pinError = false
    private var flash: String? = null
    private var flashOk = true
    private var lastError: String? = null
    private var pendingChange: PendingChange? = null
    private var lastInboxCount = 0
    private val deferredAttempts = mutableMapOf<String, Int>()

    @Volatile
    private var appForeground = false

    /** Notifications are only posted while no activity is visible. */
    fun setAppForeground(value: Boolean) {
        appForeground = value
    }

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    init {
        scope.launch {
            ensureLoaded()
            loop()
        }
    }

    private fun publish() {
        val hasPin = secrets?.pinHash?.isNotBlank() == true
        _ui.value = UiState(
            ready = loaded,
            locked = loaded && data.identity != null && hasPin && !unlocked,
            pinError = pinError,
            data = data,
            relayStatus = relayStatus,
            syncing = syncing,
            flash = flash,
            flashOk = flashOk,
            lastError = lastError,
            pendingChange = pendingChange,
            pinLockedUntil = data.pinLockedUntil,
            pendingOutboxCount = data.events.count { !it.uploaded }
        )
    }

    private fun persistLocked() {
        try {
            store.save(data)
        } catch (_: Exception) {
        }
    }

    private suspend fun ensureLoaded() {
        mutex.withLock {
            if (loaded) return@withLock
            data = store.load()
            secrets = data.identity?.let { id ->
                try {
                    store.unsealSecrets(id)
                } catch (_: Exception) {
                    null
                }
            }
            unlocked = data.identity == null || secrets?.pinHash.isNullOrBlank()
            loaded = true
            publish()
        }
    }

    private fun localRoleLocked(): String =
        localMemberLocked()?.role ?: data.identity?.role ?: ""

    /** Minor has something waiting for an adult response, so short-term polling makes sense. */
    private fun minorHasPendingLocked(): Boolean {
        val st = data.state ?: return false
        val me = localMemberLocked() ?: return false
        if (me.role != Roles.MINOR) return false
        val id = me.deviceId
        return st.paymentRequests.any {
            it.minorId == id && it.status in listOf(PaymentStatus.REQUESTED, PaymentStatus.GOV_APPROVED, PaymentStatus.READY)
        } || st.transfers.any {
            it.fromId == id && it.status == "REQUESTED"
        } || st.fines.any {
            it.minorId == id && it.status in listOf(FineStatus.PENDING, FineStatus.APPEAL_PENDING)
        } || st.jobs.any { job ->
            job.active && !job.cancelled && job.instances.any {
                it.minorId == id && it.status in listOf(InstanceStatus.ACCEPTED, InstanceStatus.COMPLETED, InstanceStatus.CONFIRMED)
            }
        }
    }

    private suspend fun loop() {
        while (true) {
            // Sync also while the UI is PIN-locked or the app is in background (notifications + data).
            val hasIdentity = mutex.withLock { data.identity != null && secrets != null }
            if (hasIdentity) {
                syncOnce()
                val delayMs = mutex.withLock {
                    pollDelayMs(
                        role = localRoleLocked(),
                        waitingForState = data.state == null,
                        minorPending = minorHasPendingLocked(),
                        online = relayStatus == RelayStatus.ONLINE
                    )
                }
                delay(delayMs)
            } else {
                delay(10000)
            }
        }
    }

    // ---- UI state actions ------------------------------------------------

    fun clearFlash() {
        scope.launch {
            mutex.withLock {
                flash = null
                publish()
            }
        }
    }

    fun refresh() {
        scope.launch { syncOnce() }
    }

    fun setLanguage(lang: String) {
        if (lang != "es" && lang != "pt") return
        scope.launch {
            mutex.withLock {
                ensureLoadedLockedOnly()
                data = data.copy(language = lang)
                persistLocked()
                publish()
            }
        }
    }

    /** Remembers that the local user already read the first-time guide of a module. */
    fun markGuideSeen(id: String) {
        if (id.isBlank()) return
        scope.launch {
            mutex.withLock {
                ensureLoadedLockedOnly()
                if (id !in data.seenGuides) {
                    data = data.copy(seenGuides = (data.seenGuides + id).takeLast(100))
                    persistLocked()
                    publish()
                }
            }
        }
    }

    /**
     * Local approval preference for sensitive changes:
     * CONFIRM = show impact + one tap; PIN = show impact + re-enter PIN; AUTO = permit without asking.
     */
    fun setApprovalMode(mode: String) {
        if (mode != "CONFIRM" && mode != "PIN" && mode != "AUTO") return
        scope.launch {
            mutex.withLock {
                ensureLoadedLockedOnly()
                if (mode == "PIN" && secrets?.pinHash.isNullOrBlank()) {
                    setFlashLocked("no_pin_set", false)
                    return@withLock
                }
                data = data.copy(approvalMode = mode)
                persistLocked()
                setFlashLocked("saved", true)
            }
        }
    }

    /** Clears first-visit guide flags so every module shows its guide again. */
    fun resetGuides() {
        scope.launch {
            mutex.withLock {
                ensureLoadedLockedOnly()
                data = data.copy(seenGuides = emptyList())
                persistLocked()
                setFlashLocked("saved", true)
            }
        }
    }

    private fun approvalPinRequiredLocked(): Boolean =
        data.approvalMode == "PIN" && !secrets?.pinHash.isNullOrBlank()

    fun isApprovalPinRequired(): Boolean = approvalPinRequiredLocked()

    fun verifyApprovalPin(pin: String): Boolean {
        val stored = secrets?.pinHash.orEmpty()
        return stored.isBlank() || pinMatches(pin, stored)
    }

    private fun localMemberLocked(): Member? {
        val meId = data.identity?.deviceId ?: return null
        return data.state?.members?.firstOrNull { it.deviceId == meId && it.active }
    }

    private fun dualGovNoticeLocked(type: String): String? {
        val st = data.state ?: return null
        val me = localMemberLocked() ?: return null
        if (!me.hasRole(Roles.GOVERNMENT)) return null
        if (st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } < 2) return null
        if (type !in DUAL_GOV_REVIEW_TYPES) return null
        return if (data.language == "pt") {
            "Há 2 membros do Governo: este MVP registra a sua assinatura e o outro membro pode revisar no Histórico; a dupla assinatura automática virá numa próxima versão."
        } else {
            "Hay 2 miembros de Gobierno: este MVP registra tu firma y el otro miembro puede revisarlo en el Historial; la doble firma automática llegará en una próxima versión."
        }
    }

    /**
     * Every screen submits state changes through here. With approvalMode=CONFIRM/PIN the change
     * is held and MainScreen shows the impact confirmation (asking for the approval PIN when needed).
     * With approvalMode=AUTO ("Permitir") it is applied immediately.
     */
    fun proposeChange(
        type: String,
        payload: JsonObject,
        title: String,
        impacts: List<String>,
        confirmLabel: String = ""
    ) {
        scope.launch {
            // A minor first refreshes from the relay to be up to date, then submits the request.
            ensureLoaded()
            if (mutex.withLock { localMemberLocked()?.role == Roles.MINOR }) syncOnce()
            var auto = false
            val err = mutex.withLock {
                ensureLoadedLockedOnly()
                val me = localMemberLocked()
                val pinRequired = requiresPinFor(type, data.approvalMode)
                when {
                    data.state == null -> "not_joined"
                    me == null -> "forbidden_or_status"
                    type == "country.delete" && !me.hasRole(Roles.GOVERNMENT) -> "forbidden"
                    !me.hasRole(Roles.GOVERNMENT) && !me.hasRole(Roles.BANK) && !me.hasRole(Roles.MINOR) -> "forbidden"
                    pinRequired && secrets?.pinHash.isNullOrBlank() -> "no_pin_set"
                    !pinRequired && data.approvalMode == "AUTO" -> {
                        auto = true
                        sendLocked(type, payload)
                    }
                    else -> {
                        val notice = dualGovNoticeLocked(type)
                        pendingChange = PendingChange(
                            type = type,
                            payload = payload,
                            title = title,
                            impacts = impacts + listOfNotNull(notice),
                            confirmLabel = confirmLabel,
                            pinRequired = pinRequired
                        )
                        publish()
                        null
                    }
                }
            }
            if (err != null) {
                flashAsync(err, false)
            } else if (auto) {
                flashAsync("saved", true)
                syncOnce()
            }
        }
    }

    fun confirmPendingChange(pin: String? = null) {
        scope.launch {
            ensureLoaded()
            if (mutex.withLock { localMemberLocked()?.role == Roles.MINOR }) syncOnce()
            var sent = false
            var deleteCountry = false
            val err = mutex.withLock {
                ensureLoadedLockedOnly()
                val pc = pendingChange ?: return@withLock "rejected"
                if (pc.pinRequired) {
                    verifyRequiredPinLocked(pin.orEmpty())?.let { return@withLock it }
                }
                pendingChange = null
                if (pc.type == "country.delete") {
                    // The relay purge must succeed before wiping this device; this keeps the
                    // country data out of the mailbox too (not only on the phones).
                    publish()
                    deleteCountry = true
                    null
                } else {
                    val e = sendLocked(pc.type, pc.payload)
                    if (e != null) publish()
                    sent = e == null
                    e
                }
            }
            if (err != null) {
                flashAsync(err, false)
            } else if (deleteCountry) {
                deleteCountryAndPurgeRelay()
            } else if (sent) {
                flashAsync("saved", true)
                syncOnce()
            }
        }
    }

    fun cancelPendingChange() {
        scope.launch {
            mutex.withLock {
                if (pendingChange != null) {
                    pendingChange = null
                    if (flash != null && !flashOk && flash == "wrong_pin") flash = null
                    publish()
                }
            }
        }
    }

    private fun ensureLoadedLockedOnly() {
        if (!loaded) {
            data = store.load()
            secrets = data.identity?.let { id -> runCatching { store.unsealSecrets(id) }.getOrNull() }
            loaded = true
        }
    }

    fun setRelayUrl(url: String) {
        val clean = url.trim().trimEnd('/')
        val error = when {
            clean.isBlank() -> "invalid_url"
            !(clean.startsWith("https://") || clean.startsWith("http://")) -> "invalid_url"
            else -> null
        }
        scope.launch {
            mutex.withLock {
                if (error != null) {
                    setFlashLocked(error, false)
                    return@withLock
                }
                data = data.copy(relayUrl = clean)
                persistLocked()
                relayStatus = RelayStatus.UNKNOWN
                lastError = null
                setFlashLocked("saved", true)
            }
            if (error == null) syncOnce()
        }
    }

    private fun setFlashLocked(code: String?, ok: Boolean) {
        flash = code
        flashOk = ok
        publish()
    }

    private fun flashAsync(code: String, ok: Boolean) {
        scope.launch {
            mutex.withLock { setFlashLocked(code, ok) }
        }
    }

    // ---- identity/country creation & join --------------------------------

    private fun isValidPin(pin: String): Boolean = pin.length == 4 && pin.all { it.isDigit() }

    private fun hashPin(pin: String): String {
        val salt = Crypto.hex(Crypto.randomBytes(8))
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((salt + ":" + pin).toByteArray(Charsets.UTF_8))
        return salt + ":" + Crypto.hex(digest)
    }

    private fun pinMatches(pin: String, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 2) return false
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((parts[0] + ":" + pin).toByteArray(Charsets.UTF_8))
        return Crypto.hex(digest) == parts[1]
    }

    /** Records one failed PIN check; after PIN_MAX_ATTEMPTS failures locks for PIN_LOCK_MS. */
    private fun registerPinFailureLocked(now: Long): String {
        val (attempts, lockedUntil) = nextPinFailure(data.pinFailedAttempts, now)
        data = data.copy(pinFailedAttempts = attempts, pinLockedUntil = lockedUntil)
        return if (lockedUntil > now) "pin_locked" else "wrong_pin"
    }

    fun unlockWithPin(pin: String) {
        scope.launch {
            val ok = mutex.withLock {
                ensureLoadedLockedOnly()
                val now = System.currentTimeMillis()
                if (data.pinLockedUntil > now) {
                    pinError = true
                    publish()
                    return@withLock false
                }
                val stored = secrets?.pinHash.orEmpty()
                val valid = stored.isBlank() || pinMatches(pin, stored)
                if (valid) {
                    unlocked = true
                    pinError = false
                    if (data.pinFailedAttempts != 0 || data.pinLockedUntil != 0L) {
                        data = data.copy(pinFailedAttempts = 0, pinLockedUntil = 0)
                        persistLocked()
                    }
                } else {
                    registerPinFailureLocked(now)
                    persistLocked()
                    pinError = true
                }
                publish()
                valid
            }
            if (ok) syncOnce()
        }
    }

    fun clearPinError() {
        scope.launch {
            mutex.withLock {
                if (pinError) {
                    pinError = false
                    publish()
                }
            }
        }
    }

    private fun generateIdentity(
        countryId: String,
        name: String,
        role: String,
        pin: String
    ): Pair<DeviceIdentity, DeviceSecrets> {
        val sigSeed = Crypto.randomBytes(32)
        val sigPub = Crypto.ed25519PublicFromSeed(sigSeed)
        val deviceId = Crypto.deviceIdFromSigPub(Crypto.b64(sigPub))
        val encPriv = Crypto.randomBytes(32)
        val encPub = Crypto.x25519PublicFromPrivate(encPriv)
        val sec = DeviceSecrets(
            sigSeedB64 = Crypto.b64(sigSeed),
            encPrivB64 = Crypto.b64(encPriv),
            deviceToken = "",
            pinHash = hashPin(pin)
        )
        val identity = DeviceIdentity(
            deviceId = deviceId,
            countryId = countryId,
            name = name,
            role = role,
            sigPubKey = Crypto.b64(sigPub),
            encPubKey = Crypto.b64(encPub),
            sealedSecrets = store.sealSecrets(sec)
        )
        return identity to sec
    }

    fun createCountry(countryName: String, creatorName: String, currency: String, timezone: String, pin: String = "") {
        scope.launch {
            val error = mutex.withLock {
                ensureLoadedLockedOnly()
                if (data.identity != null) return@withLock "already_has_identity"
                if (countryName.isBlank() || creatorName.isBlank()) return@withLock "missing_fields"
                if (!isValidPin(pin)) return@withLock "invalid_pin"
                val countryId = "MIG-" + Crypto.hex(Crypto.randomBytes(4)).uppercase()
                val now = System.currentTimeMillis()
                val (identity, sec) = generateIdentity(countryId, creatorName.trim(), Roles.GOVERNMENT, pin)
                secrets = sec
                val member = Member(
                    deviceId = identity.deviceId,
                    name = creatorName.trim(),
                    role = Roles.GOVERNMENT,
                    sigPubKey = identity.sigPubKey,
                    encPubKey = identity.encPubKey,
                    joinedAt = now
                )
                val initial = CountryState(
                    countryId = countryId,
                    name = countryName.trim(),
                    currency = currency.ifBlank { "BRL" },
                    timezone = timezone.ifBlank { ZoneId.systemDefault().id },
                    createdAt = now,
                    createdBy = identity.deviceId,
                    members = listOf(member),
                    paymentMethods = defaultPaymentMethods()
                )
                val eventId = newEventId()
                val payload = buildJsonObject {
                    put("state", AppJson.parseToJsonElement(AppJson.encodeToString(initial)))
                }
                val input = EventInput(eventId, countryId, identity.deviceId, now, "country.create", payload)
                val outcome = Reducer.reduce(null, input)
                if (!outcome.applied) return@withLock (outcome.error ?: "rejected")
                val state = outcome.state ?: return@withLock "rejected"
                val payloadJson = payload.toString()
                val env = buildEnvelope(
                    eventId = eventId,
                    countryId = countryId,
                    senderDeviceId = identity.deviceId,
                    sigSeed = Crypto.unb64(sec.sigSeedB64),
                    sigPubB64 = identity.sigPubKey,
                    seq = 1,
                    type = "country.create",
                    payloadJson = payloadJson,
                    recipientEncPubs = mapOf(identity.deviceId to identity.encPubKey),
                    createdAt = now
                )
                data = AppData(
                    identity = identity,
                    relayUrl = data.relayUrl,
                    language = data.language,
                    state = state,
                    events = listOf(StoredEvent(env, false)),
                    seenEventIds = listOf(eventId),
                    appliedEventIds = listOf(eventId),
                    seq = 1
                )
                unlocked = true
                pinError = false
                persistLocked()
                setFlashLocked("created", true)
                null
            }
            if (error != null) flashAsync(error, false) else syncOnce()
        }
    }

    fun joinWithInvite(
        inviteText: String,
        name: String,
        birthDate: String = "",
        doc: String = "",
        username: String = "",
        pin: String = "",
        avatar: String = ""
    ) {
        scope.launch {
            val error = mutex.withLock {
                ensureLoadedLockedOnly()
                if (data.identity != null) return@withLock "already_has_identity"
                val invite = decodeInvite(inviteText) ?: return@withLock "invalid_invite"
                val now = System.currentTimeMillis()
                if (invite.expiresAt in 1..now) return@withLock "invite_expired"
                if (invite.role !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR)) return@withLock "invalid_invite"
                if (name.isBlank()) return@withLock "missing_fields"
                if (!isValidPin(pin)) return@withLock "invalid_pin"
                val isMinor = invite.role == Roles.MINOR
                val fictionalDoc = if (isMinor) doc.trim().ifBlank { "FIC-" + Crypto.hex(Crypto.randomBytes(3)).uppercase() } else ""
                val slug = name.trim().lowercase().filter { it.isLetterOrDigit() }.take(12).ifBlank { "miembro" }
                val fictionalUser = if (isMinor) username.trim().ifBlank { "$slug-${Crypto.hex(Crypto.randomBytes(2))}" } else ""
                val birth = if (isMinor) birthDate.trim().ifBlank {
                    LocalDate.now().minusYears(10).toString()
                } else ""
                val (identity, sec) = generateIdentity(invite.countryId, name.trim(), invite.role, pin)
                secrets = sec
                val member = Member(
                    deviceId = identity.deviceId,
                    name = name.trim(),
                    role = invite.role,
                    sigPubKey = identity.sigPubKey,
                    encPubKey = identity.encPubKey,
                    username = fictionalUser,
                    doc = fictionalDoc,
                    birthDate = birth,
                    avatar = if (isMinor) avatar.take(20000) else "",
                    joinedAt = now,
                    active = true,
                    settled = false
                )
                val eventId = newEventId()
                val payload = buildJsonObject {
                    put("invite", AppJson.parseToJsonElement(AppJson.encodeToString(invite)))
                    put("member", AppJson.parseToJsonElement(AppJson.encodeToString(member)))
                }
                val env = buildEnvelope(
                    eventId = eventId,
                    countryId = invite.countryId,
                    senderDeviceId = identity.deviceId,
                    sigSeed = Crypto.unb64(sec.sigSeedB64),
                    sigPubB64 = identity.sigPubKey,
                    seq = 1,
                    type = "member.join.request",
                    payloadJson = payload.toString(),
                    recipientEncPubs = mapOf(invite.inviterDeviceId to invite.inviterEncPubKey),
                    createdAt = now
                )
                data = AppData(
                    identity = identity,
                    relayUrl = invite.relayUrl.ifBlank { data.relayUrl },
                    language = data.language,
                    state = null,
                    events = listOf(StoredEvent(env, false)),
                    seenEventIds = listOf(eventId),
                    appliedEventIds = emptyList(),
                    seq = 1,
                    expectedInviterId = invite.inviterDeviceId,
                    expectedInviterSigPubKey = invite.inviterSigPubKey,
                    pendingMode = "JOIN"
                )
                unlocked = true
                pinError = false
                persistLocked()
                setFlashLocked("join_requested", true)
                null
            }
            if (error != null) flashAsync(error, false) else syncOnce()
        }
    }

    /**
     * Recovery on a brand-new device: scans a signed RecoveryGrant from an authorized member
     * (Government or Bank), creates fresh local keys and sends a recovery request. The inviter
     * rotates the member's keys and pushes a private state snapshot; the sync loop downloads it
     * automatically without any extra taps.
     */
    fun joinWithRecovery(grantText: String, pin: String) {
        scope.launch {
            val error = mutex.withLock {
                ensureLoadedLockedOnly()
                if (data.identity != null) return@withLock "already_has_identity"
                val grant = decodeRecoveryGrant(grantText) ?: return@withLock "invalid_recovery"
                val now = System.currentTimeMillis()
                if (grant.expiresAt in 1..now) return@withLock "recovery_expired"
                if (grant.memberRole !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR)) {
                    return@withLock "invalid_recovery"
                }
                if (!isValidPin(pin)) return@withLock "invalid_pin"
                val (identity, sec) = generateIdentity(grant.countryId, grant.memberName, grant.memberRole, pin)
                secrets = sec
                val newMember = Member(
                    deviceId = identity.deviceId,
                    name = grant.memberName,
                    role = grant.memberRole,
                    sigPubKey = identity.sigPubKey,
                    encPubKey = identity.encPubKey,
                    joinedAt = now,
                    active = true
                )
                val eventId = newEventId()
                val payload = buildJsonObject {
                    put("grant", AppJson.parseToJsonElement(AppJson.encodeToString(grant)))
                    put("member", AppJson.parseToJsonElement(AppJson.encodeToString(newMember)))
                }
                val env = buildEnvelope(
                    eventId = eventId,
                    countryId = grant.countryId,
                    senderDeviceId = identity.deviceId,
                    sigSeed = Crypto.unb64(sec.sigSeedB64),
                    sigPubB64 = identity.sigPubKey,
                    seq = 1,
                    type = "member.recover.request",
                    payloadJson = payload.toString(),
                    recipientEncPubs = mapOf(grant.inviterDeviceId to grant.inviterEncPubKey),
                    createdAt = now
                )
                data = AppData(
                    identity = identity,
                    relayUrl = grant.relayUrl.ifBlank { data.relayUrl },
                    language = data.language,
                    state = null,
                    events = listOf(StoredEvent(env, false)),
                    seenEventIds = listOf(eventId),
                    appliedEventIds = emptyList(),
                    seq = 1,
                    expectedInviterId = grant.inviterDeviceId,
                    expectedInviterSigPubKey = grant.inviterSigPubKey,
                    pendingMode = "RECOVER"
                )
                unlocked = true
                pinError = false
                persistLocked()
                setFlashLocked("recovery_requested", true)
                null
            }
            if (error != null) flashAsync(error, false) else syncOnce()
        }
    }

    /** Verifies the local PIN for a sensitive action; handles lockout and persists counters. */
    private fun verifyRequiredPinLocked(pin: String): String? {
        val stored = secrets?.pinHash.orEmpty()
        if (stored.isBlank()) return "no_pin_set"
        val now = System.currentTimeMillis()
        if (data.pinLockedUntil > now) return "pin_locked"
        if (!pinMatches(pin, stored)) {
            val e = registerPinFailureLocked(now)
            persistLocked()
            publish()
            return e
        }
        if (data.pinFailedAttempts != 0 || data.pinLockedUntil != 0L) {
            data = data.copy(pinFailedAttempts = 0, pinLockedUntil = 0)
            persistLocked()
        }
        return null
    }

    /** Creates a 7-day single-use invitation; always requires the local approval PIN. */
    suspend fun createInvite(role: String, pin: String): Pair<Invite?, String?> = mutex.withLock {
        ensureLoadedLockedOnly()
        verifyRequiredPinLocked(pin)?.let { return@withLock null to it }
        val id = data.identity ?: return@withLock null to "no_identity"
        val sec = secrets ?: return@withLock null to "no_secrets"
        val st = data.state ?: return@withLock null to "not_joined"
        val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active }
            ?: return@withLock null to "forbidden_or_status"
        if (!me.hasRole(Roles.GOVERNMENT) && !me.hasRole(Roles.BANK)) return@withLock null to "forbidden_or_status"
        if (role !in listOf(Roles.GOVERNMENT, Roles.BANK, Roles.OBSERVER, Roles.MINOR)) return@withLock null to "invalid_role"
        if (!me.hasRole(Roles.GOVERNMENT) && me.hasRole(Roles.BANK) && role != Roles.OBSERVER && role != Roles.MINOR) return@withLock null to "forbidden_or_status"
        if (role == Roles.GOVERNMENT && st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } >= 2) {
            return@withLock null to "too_many_government"
        }
        val unsigned = Invite(
            inviteId = newInviteId(),
            countryId = st.countryId,
            inviterDeviceId = id.deviceId,
            inviterName = id.name,
            inviterSigPubKey = id.sigPubKey,
            inviterEncPubKey = id.encPubKey,
            relayUrl = data.relayUrl,
            role = role,
            expiresAt = System.currentTimeMillis() + 7L * 24 * 3600 * 1000
        )
        signInvite(unsigned, Crypto.unb64(sec.sigSeedB64)) to null
    }

    /** Creates a signed, single-use, 24 h recovery QR/code for an existing non-settled member. */
    suspend fun createRecoveryGrant(memberId: String, pin: String): Pair<RecoveryGrant?, String?> = mutex.withLock {
        ensureLoadedLockedOnly()
        verifyRequiredPinLocked(pin)?.let { return@withLock null to it }
        val id = data.identity ?: return@withLock null to "no_identity"
        val sec = secrets ?: return@withLock null to "no_secrets"
        val st = data.state ?: return@withLock null to "not_joined"
        val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active }
            ?: return@withLock null to "forbidden_or_status"
        if (!me.hasRole(Roles.GOVERNMENT) && !me.hasRole(Roles.BANK)) return@withLock null to "forbidden_or_status"
        val target = st.members.firstOrNull { it.deviceId == memberId && it.active && !it.settled }
            ?: return@withLock null to "member_not_found"
        if (target.deviceId == me.deviceId) return@withLock null to "forbidden_or_status"
        if (!me.hasRole(Roles.GOVERNMENT) && me.hasRole(Roles.BANK) && target.hasRole(Roles.GOVERNMENT)) return@withLock null to "forbidden_or_status"
        val unsigned = RecoveryGrant(
            grantId = newInviteId(),
            countryId = st.countryId,
            memberId = target.deviceId,
            memberName = target.name,
            memberRole = target.role,
            inviterDeviceId = id.deviceId,
            inviterName = id.name,
            inviterSigPubKey = id.sigPubKey,
            inviterEncPubKey = id.encPubKey,
            relayUrl = data.relayUrl,
            expiresAt = System.currentTimeMillis() + 24L * 3600 * 1000
        )
        signRecoveryGrant(unsigned, Crypto.unb64(sec.sigSeedB64)) to null
    }

    /** Deterministically closes finished months (oldest first) without asking for approval. */
    fun closePendingMonths() {
        scope.launch {
            val err = mutex.withLock {
                ensureLoadedLockedOnly()
                val st = data.state ?: return@withLock "not_joined"
                val months = Reducer.pendingCloseMonths(st, System.currentTimeMillis())
                if (months.isEmpty()) return@withLock null
                var firstErr: String? = null
                for (m in months) {
                    val e = sendLocked("month.close", jsonObj("month" to m))
                    if (e != null && firstErr == null) firstErr = e
                }
                firstErr
            }
            if (err != null) flashAsync(err, false) else syncOnce()
        }
    }

    /**
     * Government can request the current signed-state snapshot from the active Bank member
     * (one-time repair when an old client lost events before updating). The Bank only answers
     * the exact requester + requestId; no snapshot is accepted unsolicited.
     */
    fun requestStateSyncFromBank() {
        scope.launch {
            val err = mutex.withLock {
                ensureLoadedLockedOnly()
                val st = data.state ?: return@withLock "not_joined"
                val id = data.identity ?: return@withLock "no_identity"
                val sec = secrets ?: return@withLock "no_secrets"
                val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active } ?: return@withLock "forbidden"
                if (!me.hasRole(Roles.GOVERNMENT)) return@withLock "forbidden"
                val bank = st.members.firstOrNull { it.hasRole(Roles.BANK) && it.active && it.deviceId != me.deviceId }
                    ?: return@withLock "no_bank_member"
                val now = System.currentTimeMillis()
                val requestId = newEventId()
                val eventId = newEventId()
                val seq = data.seq + 1
                val payload = jsonObj("targetId" to bank.deviceId, "requestId" to requestId)
                val env = try {
                    buildLocalEnvelope(
                        id, sec, eventId, "state.request", payload,
                        mapOf(bank.deviceId to bank.encPubKey), seq, now
                    )
                } catch (_: Exception) {
                    return@withLock "encrypt_failed"
                }
                data = data.copy(
                    seq = seq,
                    events = data.events + StoredEvent(env, false),
                    seenEventIds = (data.seenEventIds + eventId).takeLast(3000),
                    pendingSyncRequestId = requestId,
                    pendingSyncPeerId = bank.deviceId,
                    pendingSyncPeerSigPubKey = bank.sigPubKey,
                    pendingSyncRequestedAt = now
                )
                persistLocked()
                publish()
                null
            }
            if (err != null) {
                flashAsync(err, false)
            } else {
                flashAsync("sync_requested", true)
                syncOnce()
            }
        }
    }

    fun resetDevice() {
        scope.launch {
            mutex.withLock {
                ensureLoadedLockedOnly()
                // Only an ACTIVE minor member is blocked from resetting. A minor whose join request was
                // never accepted (no state yet) or whose account was deleted/removed can clear the device.
                if (!canResetLocalAccount(localMemberLocked()?.role)) {
                    setFlashLocked("minor_cannot_reset", false)
                    return@withLock
                }
                val lang = data.language
                store.wipe()
                data = AppData(language = lang)
                secrets = null
                unlocked = true
                pinError = false
                relayStatus = RelayStatus.UNKNOWN
                lastError = null
                flash = null
                pendingChange = null
                deferredAttempts.clear()
                loaded = true
                publish()
            }
        }
    }

    /** Local wipe after the relay confirms the country deletion (or reports it was already deleted). */
    private fun wipeCountryDataLocked(flashCode: String = "country_deleted") {
        val lang = data.language
        val relay = data.relayUrl
        store.wipe()
        data = AppData(language = lang, relayUrl = relay)
        secrets = null
        unlocked = true
        pinError = false
        relayStatus = RelayStatus.UNKNOWN
        lastError = null
        pendingChange = null
        deferredAttempts.clear()
        loaded = true
        flash = flashCode
        flashOk = false
        persistLocked()
        publish()
    }

    /**
     * Government deletion of the entire country: signed purge request to the relay first
     * (removes devices, envelopes, deliveries and tombstones; keeps only a tiny country_deleted
     * marker so other devices wipe themselves on next sync), then wipe this device.
     * Requires the relay to be reachable; the local-only reset remains available offline.
     */
    private suspend fun deleteCountryAndPurgeRelay() {
        val err = mutex.withLock {
            ensureLoadedLockedOnly()
            val st = data.state ?: return@withLock "not_joined"
            val id = data.identity ?: return@withLock "no_identity"
            val sec = secrets ?: return@withLock "no_secrets"
            val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active }
            if (me == null || !me.hasRole(Roles.GOVERNMENT)) return@withLock "forbidden"
            var token = sec.deviceToken
            if (token.isBlank()) {
                val regErr = registerLocked()
                if (regErr == "country_deleted") {
                    wipeCountryDataLocked()
                    return@withLock null
                }
                if (regErr != null) return@withLock regErr
                token = secrets?.deviceToken.orEmpty()
            }
            val now = System.currentTimeMillis()
            val seed = try {
                Crypto.unb64(sec.sigSeedB64)
            } catch (_: Exception) {
                return@withLock "keystore_error"
            }
            val sig = Crypto.b64(
                Crypto.signEd25519(
                    seed,
                    countryDeleteSigningString(st.countryId, id.deviceId, now).toByteArray(Charsets.UTF_8)
                )
            )
            val req = DeleteCountryRequest(now, sig)
            var resultErr: String? = null
            for (attempt in 0..1) {
                try {
                    transport.deleteCountry(data.relayUrl, token, req)
                    resultErr = null
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RelayException) {
                    if (e.status == 401 && attempt == 0) {
                        val regErr = refreshTokenLocked()
                        if (regErr == "country_deleted") {
                            resultErr = null
                            break
                        }
                        if (regErr != null) {
                            resultErr = regErr
                            break
                        }
                        token = secrets?.deviceToken.orEmpty()
                        continue
                    }
                    if (e.errorCode == "country_deleted") {
                        resultErr = null
                        break
                    }
                    resultErr = if (e.status == 404 || e.status == 405) "relay_update_required"
                    else (e.errorCode ?: "delete_country_failed_${e.status}")
                    break
                } catch (e: IOException) {
                    resultErr = "server_down"
                    break
                } catch (e: Exception) {
                    resultErr = "delete_country_failed"
                    break
                }
            }
            if (resultErr == null) wipeCountryDataLocked()
            resultErr
        }
        if (err != null) flashAsync(err, false)
    }

    // ---- state-changing events -------------------------------------------

    /**
     * Low-level send used by callers that already went through impact confirmation
     * (or for harmless self-service actions). Prefer [proposeChange] in screens so the
     * user's approval mode (Confirmar / PIN / Permitir) is respected.
     */
    fun sendEvent(type: String, payload: JsonObject) {
        scope.launch {
            val err = mutex.withLock { sendLocked(type, payload) }
            if (err != null) {
                flashAsync(err, false)
            } else {
                flashAsync("saved", true)
                syncOnce()
            }
        }
    }

    private fun buildLocalEnvelope(
        identity: DeviceIdentity,
        sec: DeviceSecrets,
        eventId: String,
        type: String,
        payload: JsonObject,
        recipients: Map<String, String>,
        seq: Long,
        createdAt: Long
    ): Envelope = buildEnvelope(
        eventId = eventId,
        countryId = identity.countryId,
        senderDeviceId = identity.deviceId,
        sigSeed = Crypto.unb64(sec.sigSeedB64),
        sigPubB64 = identity.sigPubKey,
        seq = seq,
        type = type,
        payloadJson = payload.toString(),
        recipientEncPubs = recipients,
        createdAt = createdAt
    )

    private fun sendLocked(type: String, payload: JsonObject): String? {
        ensureLoadedLockedOnly()
        val id = data.identity ?: return "no_identity"
        val sec = secrets ?: return "no_secrets"
        val st = data.state ?: return "not_joined"
        val now = System.currentTimeMillis()
        val eventId = newEventId()
        val input = EventInput(eventId, st.countryId, id.deviceId, now, type, payload)
        val outcome = Reducer.reduce(st, input)
        if (!outcome.applied) return outcome.error ?: "rejected"
        val newState = outcome.state ?: return "rejected"
        val seq = data.seq + 1
        val recipients = newState.members.associate { it.deviceId to it.encPubKey }
        val env = try {
            buildLocalEnvelope(id, sec, eventId, type, payload, recipients, seq, now)
        } catch (e: Exception) {
            return "encrypt_failed"
        }
        data = data.copy(
            state = newState,
            seq = seq,
            events = data.events + StoredEvent(env, false),
            seenEventIds = (data.seenEventIds + eventId).takeLast(3000),
            appliedEventIds = (data.appliedEventIds + eventId).takeLast(3000)
        )
        persistLocked()
        publish()
        return null
    }

    // ---- relay sync -------------------------------------------------------

    private fun clearTokenLocked() {
        val id = data.identity ?: return
        val sec = secrets ?: return
        val ns = sec.copy(deviceToken = "")
        secrets = ns
        data = data.copy(identity = id.copy(sealedSecrets = store.sealSecrets(ns)))
        persistLocked()
    }

    private suspend fun registerLocked(): String? {
        ensureLoadedLockedOnly()
        val id = data.identity ?: return "no_identity"
        val sec = secrets ?: return "no_secrets"
        val sigSeed = try {
            Crypto.unb64(sec.sigSeedB64)
        } catch (_: Exception) {
            return "keystore_error"
        }
        val signing = registerSigningString(id.deviceId, id.countryId, id.sigPubKey, id.encPubKey)
        val signature = Crypto.b64(Crypto.signEd25519(sigSeed, signing.toByteArray(Charsets.UTF_8)))
        val req = RegisterRequest(id.deviceId, id.countryId, id.sigPubKey, id.encPubKey, signature)
        return try {
            val resp = transport.register(data.relayUrl, req)
            val ns = sec.copy(deviceToken = resp.deviceToken)
            secrets = ns
            data = data.copy(identity = id.copy(sealedSecrets = store.sealSecrets(ns)))
            persistLocked()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: RelayException) {
            e.errorCode ?: "register_failed"
        } catch (e: IOException) {
            "server_down"
        } catch (e: Exception) {
            "register_failed"
        }
    }

    private suspend fun ensureRegisteredLocked(): String? {
        val sec = secrets ?: return "no_secrets"
        if (sec.deviceToken.isNotBlank()) return null
        return registerLocked()
    }

    private suspend fun refreshTokenLocked(): String? {
        clearTokenLocked()
        return registerLocked()
    }

    private suspend fun flushOutboxLocked(): String? {
        while (true) {
            val idx = data.events.indexOfFirst { !it.uploaded }
            if (idx < 0) return null
            var token = secrets?.deviceToken.orEmpty()
            if (token.isBlank()) return "no_token"
            val env = data.events[idx].envelope
            var resultErr: String? = null
            var retryRegister = false
            try {
                transport.putEvent(data.relayUrl, token, env)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RelayException) {
                if (e.status == 401) {
                    retryRegister = true
                } else {
                    resultErr = e.errorCode ?: "put_failed_${e.status}"
                }
            } catch (e: IOException) {
                return "server_down"
            } catch (e: Exception) {
                resultErr = "put_failed"
            }
            if (retryRegister) {
                val regErr = refreshTokenLocked()
                if (regErr != null) return regErr
                token = secrets?.deviceToken.orEmpty()
                try {
                    transport.putEvent(data.relayUrl, token, env)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RelayException) {
                    resultErr = if (e.status == 401) "unauthorized" else (e.errorCode ?: "put_failed_${e.status}")
                } catch (e: IOException) {
                    return "server_down"
                } catch (e: Exception) {
                    resultErr = "put_failed"
                }
            }
            if (resultErr != null) return resultErr
            val updated = data.events.mapIndexed { i, se -> if (i == idx) se.copy(uploaded = true) else se }
            val pending = updated.filter { !it.uploaded }
            val uploadedTail = updated.filter { it.uploaded }.takeLast(60)
            data = data.copy(events = pending + uploadedTail)
            persistLocked()
        }
    }

    private suspend fun pollInboxLocked(): String? {
        val id = data.identity ?: return "no_identity"
        val sec = secrets ?: return "no_secrets"
        var token = sec.deviceToken
        if (token.isBlank()) return "no_token"
        var resp: InboxResponse? = null
        var err: String? = null
        for (attempt in 0..1) {
            try {
                resp = transport.inbox(data.relayUrl, token, 100, 0)
                err = null
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: RelayException) {
                if (e.status == 401 && attempt == 0) {
                    val regErr = refreshTokenLocked()
                    if (regErr != null) return regErr
                    token = secrets?.deviceToken.orEmpty()
                    continue
                }
                return e.errorCode ?: "inbox_failed_${e.status}"
            } catch (e: IOException) {
                return "server_down"
            } catch (e: Exception) {
                return "inbox_failed"
            }
        }
        val events = resp?.events ?: return err ?: "inbox_failed"
        lastInboxCount = events.size
        val ackIds = mutableListOf<String>()
        var changed = false
        var stateChanged = false
        for (env in events) {
            if (env.eventId in data.seenEventIds || env.eventId in ackIds) {
                ackIds += env.eventId
                continue
            }
            if (env.countryId != id.countryId ||
                env.senderDeviceId != Crypto.deviceIdFromSigPub(env.senderPubKey) ||
                !verifyEnvelopeSignature(env)
            ) {
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            val payloadJson = try {
                decryptEnvelopePayload(env, id.deviceId, sec.encPrivB64, id.encPubKey)
            } catch (e: Exception) {
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            val payloadObj = try {
                AppJson.parseToJsonElement(payloadJson) as? JsonObject
            } catch (e: Exception) {
                null
            }
            if (payloadObj == null) {
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }

            if (env.type == "member.join.request") {
                if (data.state == null) {
                    // Inviter might still be bootstrapping; retry a few times then drop poison.
                    val n = (deferredAttempts[env.eventId] ?: 0) + 1
                    deferredAttempts[env.eventId] = n
                    if (n <= 8) continue
                    markSeenLocked(env.eventId)
                    ackIds += env.eventId
                    changed = true
                    continue
                }
                deferredAttempts.remove(env.eventId)
                handleJoinRequestLocked(env, payloadObj)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }

            if (env.type == "member.recover.request") {
                if (data.state == null) {
                    val n = (deferredAttempts[env.eventId] ?: 0) + 1
                    deferredAttempts[env.eventId] = n
                    if (n <= 8) continue
                    markSeenLocked(env.eventId)
                    ackIds += env.eventId
                    changed = true
                    continue
                }
                deferredAttempts.remove(env.eventId)
                handleRecoveryRequestLocked(env, payloadObj)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }

            val current = data.state
            if (current == null) {
                if (env.type != "state.sync" && env.type != "country.create") {
                    // Wait for the state snapshot; do not ACK so it is redelivered.
                    continue
                }
                if (env.type == "state.sync") {
                    val expId = data.expectedInviterId
                    val expKey = data.expectedInviterSigPubKey
                    if (expId.isNotBlank() && env.senderDeviceId != expId) {
                        // Only the inviter who issued our invite/recovery grant may bootstrap us.
                        markSeenLocked(env.eventId)
                        ackIds += env.eventId
                        changed = true
                        continue
                    }
                    if (expKey.isNotBlank() && env.senderPubKey != expKey) {
                        markSeenLocked(env.eventId)
                        ackIds += env.eventId
                        changed = true
                        continue
                    }
                }
                if (env.type == "country.create" && data.expectedInviterId.isNotBlank()) {
                    // A joiner/recovering device must bootstrap from state.sync, never an arbitrary country.
                    markSeenLocked(env.eventId)
                    ackIds += env.eventId
                    changed = true
                    continue
                }
                val input = EventInput(env.eventId, env.countryId, env.senderDeviceId, env.createdAt, env.type, payloadObj)
                val out = Reducer.reduce(null, input)
                if (out.applied) {
                    data = data.copy(
                        state = out.state,
                        expectedInviterId = "",
                        expectedInviterSigPubKey = "",
                        pendingMode = ""
                    )
                    stateChanged = true
                    changed = true
                    deferredAttempts.remove(env.eventId)
                    markAppliedLocked(env.eventId)
                    markSeenLocked(env.eventId)
                    ackIds += env.eventId
                } else {
                    // Invalid bootstrap snapshot; drop after a few tries.
                    val n = (deferredAttempts[env.eventId] ?: 0) + 1
                    deferredAttempts[env.eventId] = n
                    if (n > 3) {
                        markSeenLocked(env.eventId)
                        ackIds += env.eventId
                        changed = true
                    }
                }
                continue
            }

            // Every non-bootstrap event must come from a current active member AND be signed
            // with that member's registered key. This blocks revoked/old devices after recovery.
            val senderMember = current.members.firstOrNull { it.deviceId == env.senderDeviceId && it.active }
            if (senderMember == null) {
                // The inviter's `member.added` may still be on its way; defer briefly.
                val n = (deferredAttempts[env.eventId] ?: 0) + 1
                deferredAttempts[env.eventId] = n
                if (n <= 8) continue
                deferredAttempts.remove(env.eventId)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            if (senderMember.sigPubKey != env.senderPubKey) {
                // Key rotated by recovery or forged sender: consume and drop silently.
                deferredAttempts.remove(env.eventId)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }

            if (env.type == "state.request") {
                handleStateRequestLocked(env, payloadObj, senderMember)
                deferredAttempts.remove(env.eventId)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            if (data.appliedEventIds.contains(env.eventId)) {
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            if (env.type == "state.sync" && payloadObj["requestId"] != null) {
                val expected = isExpectedSyncResponseLocked(env, payloadObj)
                if (expected) {
                    val out = Reducer.reduce(null, EventInput(env.eventId, env.countryId, env.senderDeviceId, env.createdAt, env.type, payloadObj))
                    val snapshot = out.state
                    val meId = id.deviceId
                    if (out.applied && snapshot != null && snapshot.countryId == current.countryId &&
                        snapshot.members.any { it.deviceId == meId && it.active }) {
                        data = data.copy(
                            state = snapshot,
                            pendingSyncRequestId = "",
                            pendingSyncPeerId = "",
                            pendingSyncPeerSigPubKey = "",
                            pendingSyncRequestedAt = 0
                        )
                        stateChanged = true
                        changed = true
                        deferredAttempts.remove(env.eventId)
                        markAppliedLocked(env.eventId)
                        markSeenLocked(env.eventId)
                        ackIds += env.eventId
                        continue
                    }
                }
            }
            if (env.type == "state.sync" || env.type == "country.create") {
                // Already bootstrapped: no-op, consume. (Unsolicited or expired syncs are ignored.)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                changed = true
                continue
            }
            val input = EventInput(env.eventId, env.countryId, env.senderDeviceId, env.createdAt, env.type, payloadObj)
            val out = Reducer.reduce(current, input)
            if (out.applied) {
                data = data.copy(state = out.state)
                stateChanged = true
                changed = true
                deferredAttempts.remove(env.eventId)
                markAppliedLocked(env.eventId)
                markSeenLocked(env.eventId)
                ackIds += env.eventId
                if (env.senderDeviceId != id.deviceId && (!appForeground || env.type == "job.publish")) {
                    val role = out.state?.members?.firstOrNull { it.deviceId == id.deviceId }?.role.orEmpty()
                    Notifier.notifyEvent(appContext, data.language, out.state!!, role, id.deviceId, env.type, payloadObj)
                }
            } else {
                val code = out.error ?: "rejected"
                val transient = isTransientError(code)
                if (transient) {
                    val n = (deferredAttempts[env.eventId] ?: 0) + 1
                    deferredAttempts[env.eventId] = n
                    if (n <= 8) {
                        // leave unacked; next sync retries after dependencies may arrive
                    } else {
                        deferredAttempts.remove(env.eventId)
                        markSeenLocked(env.eventId)
                        ackIds += env.eventId
                        changed = true
                    }
                } else {
                    markSeenLocked(env.eventId)
                    ackIds += env.eventId
                    changed = true
                }
            }
        }
        if (changed) {
            persistLocked()
            publish()
        }
        if (ackIds.isNotEmpty()) {
            var ackErr: String? = null
            for (attempt in 0..1) {
                try {
                    transport.ack(data.relayUrl, token, ackIds)
                    ackErr = null
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: RelayException) {
                    if (e.status == 401 && attempt == 0) {
                        val regErr = refreshTokenLocked()
                        if (regErr != null) {
                            ackErr = regErr
                            break
                        }
                        token = secrets?.deviceToken.orEmpty()
                        continue
                    }
                    ackErr = e.errorCode ?: "ack_failed_${e.status}"
                } catch (e: IOException) {
                    ackErr = "server_down"
                    break
                } catch (e: Exception) {
                    ackErr = "ack_failed"
                    break
                }
            }
            if (ackErr != null) return ackErr
        }
        if (stateChanged) {
            val stNow = data.state
            val localId = data.identity?.deviceId
            // A device removed by member.delete (or superseded by member.recover) must wipe its local
            // account and return to onboarding instead of keeping stale data.
            if (stNow != null && localId != null && stNow.members.none { it.deviceId == localId && it.active }) {
                wipeCountryDataLocked("account_removed")
            } else {
                publish()
            }
        }
        return null
    }

    private fun markSeenLocked(eventId: String) {
        if (eventId !in data.seenEventIds) {
            data = data.copy(seenEventIds = (data.seenEventIds + eventId).takeLast(3000))
        }
    }

    private fun markAppliedLocked(eventId: String) {
        if (eventId !in data.appliedEventIds) {
            data = data.copy(appliedEventIds = (data.appliedEventIds + eventId).takeLast(3000))
        }
    }

    /**
     * Processes a scanned invite on the inviter's device: validates the signed invite
     * and emits `member.added` for everyone plus a private `state.sync` for the newcomer.
     */
    private fun handleJoinRequestLocked(env: Envelope, payload: JsonObject) {
        val st = data.state ?: return
        val id = data.identity ?: return
        val sec = secrets ?: return
        val result = runCatching {
            val inviteEl = payload["invite"] ?: return@runCatching
            val memberEl = payload["member"] ?: return@runCatching
            val invite = AppJson.decodeFromString<Invite>(inviteEl.toString())
            val member = AppJson.decodeFromString<Member>(memberEl.toString())
            if (!verifyInvite(invite)) return@runCatching
            if (invite.countryId != st.countryId) return@runCatching
            if (invite.inviterDeviceId != id.deviceId) return@runCatching
            if (invite.inviterSigPubKey != id.sigPubKey) return@runCatching
            if (invite.expiresAt > 0 && invite.expiresAt < System.currentTimeMillis()) return@runCatching
            if (invite.inviteId in data.usedInviteIds) return@runCatching
            if (st.members.any { it.deviceId == member.deviceId }) return@runCatching
            if (member.deviceId != env.senderDeviceId) return@runCatching
            if (member.sigPubKey != env.senderPubKey) return@runCatching
            if (Crypto.deviceIdFromSigPub(member.sigPubKey) != member.deviceId) return@runCatching
            if (member.role != invite.role) return@runCatching
            val inviter = st.members.firstOrNull { it.deviceId == id.deviceId && it.active } ?: return@runCatching
            if (!inviter.hasRole(Roles.GOVERNMENT) && !inviter.hasRole(Roles.BANK)) return@runCatching
            if (!inviter.hasRole(Roles.GOVERNMENT) && inviter.hasRole(Roles.BANK) && member.role != Roles.OBSERVER && member.role != Roles.MINOR) return@runCatching
            if (member.role == Roles.GOVERNMENT && st.members.count { it.hasRole(Roles.GOVERNMENT) && it.active } >= 2) return@runCatching
            if (member.role == Roles.MINOR && (member.doc.isBlank() || member.username.isBlank() || member.name.isBlank())) return@runCatching

            val now = System.currentTimeMillis()
            val addedEventId = newEventId()
            val addedPayload = buildJsonObject {
                put("member", AppJson.parseToJsonElement(AppJson.encodeToString(member)))
            }
            val input = EventInput(addedEventId, st.countryId, id.deviceId, now, "member.added", addedPayload)
            val outcome = Reducer.reduce(st, input)
            if (!outcome.applied) return@runCatching
            val newState = outcome.state ?: return@runCatching
            val seqAdded = data.seq + 1
            val recipients = newState.members.associate { it.deviceId to it.encPubKey }
            val envAdded = buildLocalEnvelope(id, sec, addedEventId, "member.added", addedPayload, recipients, seqAdded, now)
            val syncEventId = newEventId()
            // The snapshot is already close to the relay payload limit once the family
            // has history; trim purely historical display lists for the newcomer.
            val snapshot = newState.copy(
                ledger = newState.ledger.takeLast(300),
                monthlySummaries = newState.monthlySummaries.takeLast(24),
                monthTrackers = newState.monthTrackers.entries.sortedBy { it.key }.takeLast(24).associate { it.key to it.value }
            )
            val syncPayload = buildJsonObject {
                put("state", AppJson.parseToJsonElement(AppJson.encodeToString(snapshot)))
            }
            val envSync = buildLocalEnvelope(
                id, sec, syncEventId, "state.sync", syncPayload,
                mapOf(member.deviceId to member.encPubKey), seqAdded + 1, now
            )
            data = data.copy(
                state = newState,
                seq = seqAdded + 1,
                events = data.events + StoredEvent(envAdded, false) + StoredEvent(envSync, false),
                seenEventIds = (data.seenEventIds + addedEventId + syncEventId).takeLast(3000),
                appliedEventIds = (data.appliedEventIds + addedEventId).takeLast(3000),
                usedInviteIds = (data.usedInviteIds + invite.inviteId).takeLast(500)
            )
            persistLocked()
            publish()
        }
        // Invalid join requests are consumed silently (they were signed but not authorized).
        if (result.isFailure) return
    }

    /**
     * Processes a scanned recovery grant on the inviter's device (Government or Bank):
     * rotates the target member's keys, keeps role/balances/history, sends `member.recover`
     * to everyone (including the old device, so it learns it was revoked) and a private
     * `state.sync` snapshot to the new device.
     */
    private fun handleRecoveryRequestLocked(env: Envelope, payload: JsonObject) {
        val st = data.state ?: return
        val id = data.identity ?: return
        val sec = secrets ?: return
        runCatching {
            val grantEl = payload["grant"] ?: return@runCatching
            val memberEl = payload["member"] ?: return@runCatching
            val grant = AppJson.decodeFromString<RecoveryGrant>(grantEl.toString())
            val incoming = AppJson.decodeFromString<Member>(memberEl.toString())
            if (!verifyRecoveryGrant(grant)) return@runCatching
            if (grant.countryId != st.countryId) return@runCatching
            if (grant.inviterDeviceId != id.deviceId) return@runCatching
            if (grant.inviterSigPubKey != id.sigPubKey) return@runCatching
            if (grant.expiresAt in 1..System.currentTimeMillis()) return@runCatching
            if (grant.grantId in data.usedRecoveryIds) return@runCatching
            if (incoming.deviceId != env.senderDeviceId) return@runCatching
            if (incoming.sigPubKey != env.senderPubKey) return@runCatching
            if (Crypto.deviceIdFromSigPub(incoming.sigPubKey) != incoming.deviceId) return@runCatching
            val inviter = st.members.firstOrNull { it.deviceId == id.deviceId && it.active } ?: return@runCatching
            if (!inviter.hasRole(Roles.GOVERNMENT) && !inviter.hasRole(Roles.BANK)) return@runCatching
            val target = st.members.firstOrNull { it.deviceId == grant.memberId && it.active && !it.settled }
                ?: return@runCatching
            if (target.deviceId == inviter.deviceId) return@runCatching
            if (target.role != grant.memberRole) return@runCatching
            if (!inviter.hasRole(Roles.GOVERNMENT) && inviter.hasRole(Roles.BANK) && target.hasRole(Roles.GOVERNMENT)) return@runCatching
            if (incoming.role != target.role) return@runCatching
            if (incoming.deviceId == target.deviceId) return@runCatching
            if (st.members.any { it.deviceId == incoming.deviceId }) return@runCatching
            if (st.members.any { it.sigPubKey == incoming.sigPubKey || it.encPubKey == incoming.encPubKey }) {
                return@runCatching
            }
            val now = System.currentTimeMillis()
            val recoverEventId = newEventId()
            val recoverPayload = buildJsonObject {
                put("oldDeviceId", target.deviceId)
                put("member", AppJson.parseToJsonElement(AppJson.encodeToString(incoming)))
            }
            val input = EventInput(recoverEventId, st.countryId, id.deviceId, now, "member.recover", recoverPayload)
            val outcome = Reducer.reduce(st, input)
            if (!outcome.applied) return@runCatching
            val newState = outcome.state ?: return@runCatching
            val seqRecover = data.seq + 1
            // Include the old device's key so it receives `member.recover` and learns it was revoked.
            val recipients = newState.members.associate { it.deviceId to it.encPubKey } + (target.deviceId to target.encPubKey)
            val envRecover = buildLocalEnvelope(id, sec, recoverEventId, "member.recover", recoverPayload, recipients, seqRecover, now)
            val syncEventId = newEventId()
            val snapshot = newState.copy(
                ledger = newState.ledger.takeLast(300),
                monthlySummaries = newState.monthlySummaries.takeLast(24),
                monthTrackers = newState.monthTrackers.entries.sortedBy { it.key }.takeLast(24).associate { it.key to it.value }
            )
            val syncPayload = buildJsonObject {
                put("state", AppJson.parseToJsonElement(AppJson.encodeToString(snapshot)))
            }
            val envSync = buildLocalEnvelope(
                id, sec, syncEventId, "state.sync", syncPayload,
                mapOf(incoming.deviceId to incoming.encPubKey), seqRecover + 1, now
            )
            data = data.copy(
                state = newState,
                seq = seqRecover + 1,
                events = data.events + StoredEvent(envRecover, false) + StoredEvent(envSync, false),
                seenEventIds = (data.seenEventIds + recoverEventId + syncEventId).takeLast(3000),
                appliedEventIds = (data.appliedEventIds + recoverEventId).takeLast(3000),
                usedRecoveryIds = (data.usedRecoveryIds + grant.grantId).takeLast(500)
            )
            persistLocked()
            publish()
        }
        // Invalid recovery requests are consumed silently.
    }

    private fun JsonObject.stringField(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }

    private fun isExpectedSyncResponseLocked(env: Envelope, payload: JsonObject): Boolean {
        val reqId = payload.stringField("requestId") ?: return false
        if (data.pendingSyncRequestId.isBlank() || reqId != data.pendingSyncRequestId) return false
        if (env.senderDeviceId != data.pendingSyncPeerId) return false
        if (env.senderPubKey != data.pendingSyncPeerSigPubKey) return false
        val age = System.currentTimeMillis() - data.pendingSyncRequestedAt
        return data.pendingSyncRequestedAt > 0 && age in 0..600_000L
    }

    /** Bank answers a Government `state.request` with a private signed snapshot for that request only. */
    private fun handleStateRequestLocked(env: Envelope, payload: JsonObject, sender: Member) {
        if (!sender.hasRole(Roles.GOVERNMENT)) return
        val st = data.state ?: return
        val id = data.identity ?: return
        val sec = secrets ?: return
        val targetId = payload.stringField("targetId") ?: return
        val requestId = payload.stringField("requestId") ?: return
        if (targetId != id.deviceId) return
        val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active } ?: return
        if (!me.hasRole(Roles.BANK)) return
        runCatching {
            val now = System.currentTimeMillis()
            val snapshot = st.copy(
                ledger = st.ledger.takeLast(300),
                monthlySummaries = st.monthlySummaries.takeLast(24),
                monthTrackers = st.monthTrackers.entries.sortedBy { it.key }.takeLast(24).associate { it.key to it.value }
            )
            val syncPayload = buildJsonObject {
                put("state", AppJson.parseToJsonElement(AppJson.encodeToString(snapshot)))
                put("requestId", requestId)
            }
            val syncEventId = newEventId()
            val seq = data.seq + 1
            val envSync = buildLocalEnvelope(
                id, sec, syncEventId, "state.sync", syncPayload,
                mapOf(sender.deviceId to sender.encPubKey), seq, now
            )
            data = data.copy(
                seq = seq,
                events = data.events + StoredEvent(envSync, false),
                seenEventIds = (data.seenEventIds + syncEventId).takeLast(3000)
            )
            persistLocked()
            publish()
        }
    }

    /**
     * Bank closes finished months deterministically when online. No vote is required:
     * closing only applies rules already signed and snapshots budget/committed/cash.
     */
    private fun autoClosePendingMonthsLocked(): Boolean {
        val st = data.state ?: return false
        val me = localMemberLocked() ?: return false
        if (!me.hasRole(Roles.BANK)) return false
        if (lastInboxCount >= 100) return false
        val now = System.currentTimeMillis()
        val months = Reducer.pendingCloseMonths(st, now)
        if (months.isEmpty()) return false
        var sentAny = false
        for (m in months.take(24)) {
            val cur = data.state ?: break
            if (!Reducer.pendingCloseMonths(cur, now).contains(m)) continue
            if (sendLocked("month.close", jsonObj("month" to m)) == null) {
                sentAny = true
            } else break
        }
        return sentAny
    }

    /**
     * Bank pays Government-confirmed payroll automatically when online (routine emission, no
     * extra vote), matching the domain rule that there is no unpaid payroll queue. A Bank member
     * can still press "Pagar nómina" manually; already-paid instances are never paid twice.
     */
    private fun autoIssuePayrollLocked(): Boolean {
        val st = data.state ?: return false
        val me = localMemberLocked() ?: return false
        if (!me.hasRole(Roles.BANK)) return false
        if (lastInboxCount >= 100) return false
        val now = System.currentTimeMillis()
        val pending = Reducer.pendingPayroll(st, now).take(24)
        if (pending.isEmpty()) return false
        var sentAny = false
        for ((jobId, instanceId) in pending) {
            val cur = data.state ?: break
            val job = cur.jobs.firstOrNull { it.id == jobId } ?: continue
            val inst = job.instances.firstOrNull { it.id == instanceId } ?: continue
            if (inst.status != InstanceStatus.CONFIRMED) continue
            if (sendLocked("payroll.issue", jsonObj("jobId" to jobId, "instanceId" to instanceId)) == null) {
                sentAny = true
            } else {
                break
            }
        }
        return sentAny
    }

    /** Starts the GitHub APK download in background when Government approved a newer version. */
    private fun maybeStartApprovedUpdateLocked() {
        val update = data.state?.approvedUpdate ?: return
        val current = UpdateManager.currentVersionCode(appContext)
        if (update.versionCode <= current) return
        try {
            UpdateManager.ensureDownloadScheduled(appContext, update, force = false)
        } catch (_: Exception) {
            // WorkManager may be unavailable; the next sync/foreground retries safely.
        }
    }

    /** Reports this device's update status (signed event) so Government/Bank see who updated. */
    private fun reportUpdateStatusLocked() {
        val st = data.state ?: return
        val approved = st.approvedUpdate ?: return
        val id = data.identity ?: return
        val me = st.members.firstOrNull { it.deviceId == id.deviceId && it.active } ?: return
        if (!me.hasRole(Roles.GOVERNMENT) && !me.hasRole(Roles.BANK) && !me.hasRole(Roles.MINOR)) return
        val current = UpdateManager.currentVersionCode(appContext)
        val statusDetail = if (current >= approved.versionCode) "INSTALLED" to "" else UpdateManager.localStatus(appContext, approved.versionCode)
        val prev = st.appUpdates[id.deviceId]
        if (prev != null && prev.versionCode == approved.versionCode && prev.status == statusDetail.first &&
            prev.detail == statusDetail.second && prev.versionName == approved.versionName
        ) return
        sendLocked(
            "app.update.status",
            jsonObj(
                "versionCode" to approved.versionCode,
                "versionName" to approved.versionName,
                "status" to statusDetail.first,
                "detail" to statusDetail.second
            )
        )
    }

    private suspend fun syncLocked() {
        ensureLoadedLockedOnly()
        if (data.identity == null || secrets == null) return
        syncing = true
        publish()
        try {
            // When already online, go straight to the actual mailbox request (fewer relay hits).
            // Health is only probed when unknown/offline; any failed sync marks the relay offline.
            if (relayStatus != RelayStatus.ONLINE) {
                val healthy = transport.health(data.relayUrl)
                if (!healthy) {
                    relayStatus = RelayStatus.OFFLINE
                    lastError = "server_down"
                    return
                }
                relayStatus = RelayStatus.ONLINE
            }
            lastInboxCount = 0
            var err: String? = ensureRegisteredLocked()
            if (err == null) err = flushOutboxLocked()
            if (err == null) err = pollInboxLocked()
            // Responses generated while processing the inbox (join/recover/state.request) go out now.
            if (err == null && data.events.any { !it.uploaded }) err = flushOutboxLocked()
            if (err == null && autoClosePendingMonthsLocked()) {
                err = flushOutboxLocked()
            }
            if (err == null && autoIssuePayrollLocked()) {
                err = flushOutboxLocked()
            }
            if (err == null) maybeStartApprovedUpdateLocked()
            if (err == null) reportUpdateStatusLocked()
            if (err == null && data.events.any { !it.uploaded }) err = flushOutboxLocked()
            if (err == "country_deleted") {
                // Another Government device deleted the country: relay purged everything and
                // answered 410 on re-registration. Wipe this device too.
                wipeCountryDataLocked("country_deleted")
            } else if (err == "server_down") {
                relayStatus = RelayStatus.OFFLINE
                lastError = "server_down"
            } else if (err != null) {
                lastError = err
            } else {
                lastError = null
                data = data.copy(lastSyncAt = System.currentTimeMillis())
                persistLocked()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = "sync_failed"
            relayStatus = RelayStatus.OFFLINE
        } finally {
            syncing = false
            persistLocked()
            publish()
        }
    }

    suspend fun syncOnce() {
        ensureLoaded()
        mutex.withLock { syncLocked() }
    }

    // ---- encrypted ZIP backups -------------------------------------------

    suspend fun exportBackup(uri: Uri, password: String) {
        val err = withContext(Dispatchers.IO) {
            runCatching {
                if (password.length < 4) return@runCatching "weak_password"
                val payload = mutex.withLock {
                    ensureLoadedLockedOnly()
                    val sec = secrets ?: return@withLock null
                    if (data.identity == null) return@withLock null
                    BackupPayload(version = 1, exportedAt = System.currentTimeMillis(), data = data, secrets = sec)
                } ?: return@runCatching "no_identity"
                val output = appContext.contentResolver.openOutputStream(uri, "w") ?: return@runCatching "io_error"
                output.use { out ->
                    BackupManager.writeZip(out, payload, password)
                }
                null
            }.getOrElse { e ->
                when (e) {
                    is javax.crypto.AEADBadTagException -> "bad_password"
                    is IOException -> "io_error"
                    else -> "backup_failed"
                }
            }
        }
        flashAsync(err ?: "backup_exported", err == null)
    }

    suspend fun importBackup(uri: Uri, password: String) {
        val err = withContext(Dispatchers.IO) {
            runCatching {
                val input = appContext.contentResolver.openInputStream(uri) ?: return@runCatching "io_error"
                val payload = input.use { inp -> BackupManager.readZip(inp, password) }
                if (payload.version != 1) return@runCatching "backup_version"
                val id = payload.data.identity ?: return@runCatching "invalid_backup"
                if (payload.data.state == null) return@runCatching "invalid_backup"
                mutex.withLock {
                    ensureLoadedLockedOnly()
                    val resealedIdentity = id.copy(sealedSecrets = store.sealSecrets(payload.secrets))
                    data = payload.data.copy(identity = resealedIdentity)
                    secrets = payload.secrets
                    unlocked = payload.secrets.pinHash.isBlank()
                    pinError = false
                    relayStatus = RelayStatus.UNKNOWN
                    lastError = null
                    deferredAttempts.clear()
                    persistLocked()
                    setFlashLocked("backup_restored", true)
                }
                null
            }.getOrElse { e ->
                when (e) {
                    is javax.crypto.AEADBadTagException -> "bad_password"
                    is java.util.zip.ZipException -> "invalid_backup"
                    is IOException -> "io_error"
                    is IllegalArgumentException -> "invalid_backup"
                    else -> "backup_failed"
                }
            }
        }
        if (err != null) flashAsync(err, false) else syncOnce()
    }

    companion object {
        /** Pending joiners (no state yet) and removed/deleted accounts may clear the device; active minors cannot. */
        fun canResetLocalAccount(localMemberRole: String?): Boolean = localMemberRole != Roles.MINOR

        const val PIN_MAX_ATTEMPTS = 5
        const val PIN_LOCK_MS = 60_000L

        // Relay polling policy: adults poll every 30 s; minors only burst briefly while waiting
        // for an adult response, otherwise they sync on open/action plus a 5 min fallback.
        const val POLL_ADULT_MS = 30_000L
        const val POLL_MINOR_MS = 60_000L
        const val POLL_OFFLINE_MS = 60_000L

        fun pollDelayMs(role: String, waitingForState: Boolean, minorPending: Boolean, online: Boolean): Long = when {
            waitingForState && online -> 2_500L
            waitingForState -> 5_000L
            // Minors: one simple pull per minute on each screen (no aggressive bursts).
            role == Roles.MINOR -> POLL_MINOR_MS
            !online -> POLL_OFFLINE_MS
            else -> POLL_ADULT_MS
        }

        /** Rejections that may resolve once a later event (relay serverSeq order) is applied. */
        fun isTransientError(code: String): Boolean =
            code == "not_bootstrapped" || code in TRANSIENT_REDUCER_ERRORS

        /** High-impact actions that always ask for the local PIN, even with approvalMode=CONFIRM/AUTO. */
        val ALWAYS_PIN_TYPES = setOf(
            "job.publish",
            "payment.gov", "payment.bank", "payment.settle",
            "payment.method.save", "payment.method.delete", "payment.method.seed",
            "budget.approve", "cash.move",
            "minor.settle",
            "rate.set", "job.cancel", "job.delete", "member.role.set", "member.recover", "member.delete",
            "country.delete", "app.update.approve", "app.update.cancel"
        )

        fun requiresPinFor(type: String, approvalMode: String): Boolean =
            type in ALWAYS_PIN_TYPES || approvalMode == "PIN"

        /** Pure PIN-attempt transition: 5th consecutive failure locks for 60 s and resets the counter. */
        fun nextPinFailure(failedAttempts: Int, now: Long): Pair<Int, Long> =
            if (failedAttempts + 1 >= PIN_MAX_ATTEMPTS) 0 to (now + PIN_LOCK_MS)
            else (failedAttempts + 1) to 0L

        private val TRANSIENT_REDUCER_ERRORS = setOf(
            "job_not_found", "fine_not_found", "request_not_found", "transfer_not_found",
            "instance_not_found", "author_not_member", "invalid_status", "not_in_appeal",
            "blocking_fine", "minor_not_found",
            // Arrival-order dependencies: an expense may be delivered before the income that
            // covers it (relay serverSeq order differs from wall clocks). Leave it unacked and
            // retry after the later events of the same/next poll have been applied.
            "insufficient_cash", "insufficient_budget", "coverage_below_100",
            "insufficient_free", "budget_not_approved"
        )

        /** Government changes that, with 2 active Government members, deserve a second review. */
        val DUAL_GOV_REVIEW_TYPES = setOf(
            "budget.approve", "rules.set", "maintenance.adjust", "inflation.set", "inflation.clear",
            "retribution.set", "member.role.set", "member.recover", "member.delete", "country.delete"
        )
    }
}
