# MIGOV — Protocolo de relay y eventos firmados

*Versión 1. El relay es intercambiable: la app solo conoce este contrato HTTP. Cambiar a Firebase (Functions/Hosting) u otro proveedor implica exponer los mismos endpoints o añadir otro `RelayTransport` en la app; las reglas, los datos y las firmas no cambian.*

## Principios

- La verdad vive en los dispositivos. El relay es un buzón store-and-forward de sobres opacos.
- El relay no descifra, no valida reglas de negocio, no calcula saldos y no es copia de seguridad.
- Cada dispositivo tiene dos pares de llaves:
  - **Ed25519** para firmar eventos y el registro.
  - **X25519** para recibir cargas cifradas.
- `deviceId = hex(SHA-256(sigPubKey))[0:32]` (32 caracteres hex en minúscula).
- Todas las llaves y firmas viajan en Base64 estándar con padding.

## Firma de registro

Mensaje UTF-8:

```text
migov-register-v1\n
{deviceId}\n
{countryId}\n
{sigPubKey}\n
{encPubKey}
```

`signature = Base64(Ed25519(sigPrivKey, mensaje))`.

## Invitación y recuperación

- **Invitación** (`migov1:<Base64(JSON)>`): `Invite{inviteId, countryId, inviterDeviceId, inviterName, inviterSigPubKey, inviterEncPubKey, relayUrl, role, expiresAt, signature}`. Firma `migov-invite-v1` + campos; vence a los 7 días y es de un solo uso. El nuevo miembro crea sus propias llaves (su `deviceId = hash(sigPubKey)`), envía `member.join.request` al invitador y este emite `member.added` + `state.sync` privado.
- **Recuperación** (`migovr1:<Base64(JSON)>`): `RecoveryGrant{grantId, countryId, memberId, memberName, memberRole, inviterDeviceId, inviterName, inviterSigPubKey, inviterEncPubKey, relayUrl, expiresAt, signature}`. Firma `migov-recovery-v1` + campos; la emite Gobierno o Banco (nunca Banco sobre un Gobierno), vence a las 24 h y es de un solo uso.
- El dispositivo nuevo crea llaves nuevas (`deviceId` nuevo), envía `member.recover.request` con el grant + su `Member` al invitador; solo el invitador del grant lo procesa: valida firma/expiración/rol, emite `member.recover` (remap del `deviceId` anterior al nuevo en todo el estado, conservando rol, ficha, saldos, multas, trabajos e historial) y un `state.sync` privado al dispositivo nuevo.
- Un dispositivo que espera `state.sync` (invitado o recuperado) solo acepta el bootstrap si viene del `inviterDeviceId`/`inviterSigPubKey` esperado. Tras la recuperación, los eventos del dispositivo anterior se descartan porque su clave ya no coincide con el miembro activo.

## Sobre de evento

```json
{
  "eventId": "uuid-o-id-unico",
  "countryId": "MIG-7K3P",
  "senderDeviceId": "…",
  "senderPubKey": "…",
  "createdAt": 1766510000000,
  "seq": 1,
  "type": "job.publish",
  "recipients": ["deviceA", "deviceB"],
  "payloads": {
    "deviceA": "base64(ephemeralPub||nonce||aesGcmCiphertext)",
    "deviceB": "base64(…)"
  },
  "payloadHashes": {
    "deviceA": "hex(sha256(payloads[deviceA]))",
    "deviceB": "hex(sha256(payloads[deviceB]))"
  },
  "signature": "base64(ed25519)"
}
```

`seq` es un contador local del autor; el orden global lo asigna el relay como `serverSeq` (no firmado).

## Eliminación del país

- Gobierno (con PIN) puede **Eliminar el país** desde Ajustes → Zona peligrosa. La app firma y envía `POST /v1/country/delete`; el relay valida la firma del dispositivo registrado y borra del país todos los dispositivos, sobres, entregas y tombstones. Solo conserva una marca mínima `deleted_countries(country_id, deleted_at)` (sin contenido del país) para que los demás dispositivos reciban `410 country_deleted` al reintentar registrarse y borren sus datos locales.
- Mensaje firmado (`migov-country-delete-v1`):

```text
migov-country-delete-v1\n
{countryId}\n
{deviceId}\n
{requestedAt}
```

- `requestedAt` en milisegundos; el relay rechaza peticiones con más de 5 minutos de diferencia. El relay no conoce roles: la app solo permite esta acción a Gobierno; el relay solo comprueba que quien firma es el dispositivo autenticado de ese país.
- Si el relay no está disponible o no soporta el endpoint, la app no borra nada localmente y muestra el error; **Restablecer este dispositivo** sigue disponible como borrado local sin conexión.

`payloadHashes[r]` es el SHA-256 (hex) de los bytes descifrados en Base64 de `payloads[r]`. El relay valida que cada hash corresponda a su payload antes de aceptar el sobre; en el inbox entrega solo el ciphertext del destinatario, pero conserva todos los hashes para que la firma siga siendo verificable.

Mensaje firmado (UTF-8), con `recipients` ordenados alfabéticamente:

```text
migov-envelope-v2\n
{eventId}\n
{countryId}\n
{senderDeviceId}\n
{senderPubKey}\n
{createdAt}\n
{seq}\n
{type}\n
{recipients.join(",")}\n
{para cada recipient ordenado: recipient + ":" + payloadHashes[recipient], unidos por "\n"}
```

## Cifrado por destinatario

Para cada destinatario con su `encPubKey` X25519:

1. Generar par efímero X25519 `(ephPriv, ephPub)`.
2. `shared = X25519(ephPriv, recipientEncPub)` (32 bytes).
3. `salt = ephPub || recipientEncPub` (64 bytes).
4. `key = HKDF-SHA256(ikm = shared, salt = salt, info = "migov-payload-v1", length = 32)`.
5. `nonce` aleatorio de 12 bytes; AES-256-GCM con `AAD = eventId + "|" + countryId + "|" + senderDeviceId + "|" + type` (UTF-8).
6. `payload = Base64(ephPub || nonce || ciphertext||tag)`.

El texto plano es un JSON UTF-8 con los campos del evento (la app usa `{...}` específico por tipo). El relay nunca lo ve.

## Contrato HTTP del relay

Base configurable en la app (por defecto `https://migov.raasdev.xyz`). Respuestas JSON; errores `{"error":"codigo","message":"texto"}`.

| Método | Ruta | Auth | Cuerpo / Query | Respuesta |
| --- | --- | --- | --- | --- |
| GET | `/healthz` | no | — | `{"ok":true,"service":"migov-relay","version":"1.2.0","time":"…"}` |
| POST | `/v1/devices/register` | no | `{deviceId,countryId,sigPubKey,encPubKey,signature}` | 201 `{deviceId,deviceToken,serverTime}` |
| POST | `/v1/events` | Bearer | Sobre completo | 201/200 `{eventId,serverSeq,duplicate}` |
| GET | `/v1/inbox?limit=100&wait=20` | Bearer | — | `{events:[sobre recortado a mi payload + serverSeq],pending,serverTime}` |
| POST | `/v1/acks` | Bearer | `{eventIds:[…]}` | `{acked}` |
| POST | `/v1/country/delete` | Bearer | `{requestedAt,signature}` | `{deleted,countryId,serverTime}` (purga todo el país; deja solo la marca de borrado) |

- `Authorization: Bearer <deviceToken>`.
- Registrar de nuevo el mismo `deviceId` (misma llave Ed25519 y país) rota el token; el registro en otro país se rechaza.
- El relay solo entrega a cada dispositivo su propio ciphertext + todos los `payloadHashes` firmados, en orden `serverSeq`, y lo borra tras ACK; guarda un tombstone para que reintentos con el mismo `eventId` sigan siendo idempotentes. El receptor verifica que su ciphertext coincide con el hash firmado y luego la firma Ed25519.
- Pendientes vencen a los 30 días por defecto. El relay no conserva historial tras ACK.
- Límites: cuerpo ≤ 512 KiB, payload ≤ 160 KiB, ≤ 64 destinatarios, ≤ 32 dispositivos por país, rate limit por IP y por dispositivo (general, registro, escritura y lectura/ACK), concurrencia global limitada (429/503 con `Retry-After`).
- La app muestra estado “servidor caído” cuando `/healthz` o la sincronización fallan; las acciones se encolan en el outbox local.

## Adaptador Firebase (sin backend propio)

Para usar Firebase sin cambiar reglas ni eventos, exponer los mismos endpoints con Firebase Hosting + Cloud Functions (o un servicio mínimo) y guardar los sobres en Firestore/RTDB como buzón por dispositivo. La app solo cambiaría la URL base o el `RelayTransport`; los sobres, firmas y cifrado permanecen idénticos.

## Reparación de estado (`state.request` / `state.sync`)

- Gobierno puede pedir al Banco su estado actual con un evento `state.request` privado `{targetId, requestId}`. Solo el miembro Banco activo destinatario responde con un `state.sync` privado `{state, requestId}` dirigido al solicitante.
- El dispositivo que pidió solo acepta ese `state.sync` si coincide el `requestId`, el `senderDeviceId` y la llave del Banco solicitado, dentro de 10 minutos, y si el snapshot pasa la validación de bootstrap (país, autor activo, Gobierno activo). Sin solicitud previa, un `state.sync` recibido con estado ya cargado se ignora.

## Reglas de negocio

No viven en el relay. Viven en el reducer determinista de la app (ver propuesta y README).
