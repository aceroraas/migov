# MIGOV — app familiar de banco y gobierno

App Android local-first (Kotlin + Compose) con relay mínimo en Go. Los datos y las reglas viven en los dispositivos; el relay solo transporta sobres firmados y cifrados. Sin dinero real: es una app educativa.

Documentos:
- [`Sistema familiar de banco y gobierno - propuesta ajustada.md`](Sistema%20familiar%20de%20banco%20y%20gobierno%20-%20propuesta%20ajustada.md) — reglas de negocio.
- [`PROTOCOL.md`](PROTOCOL.md) — contrato del relay y firma/cifrado de sobres (agnóstico de proveedor).
- [`android/DOMAIN.md`](android/DOMAIN.md) — modelo de dominio y reducer del MVP.

## Estructura

```text
backend/            Relay Go (SQLite embebido, rate limit, sin lógica de negocio)
deploy/             docker compose del relay (se une a la red infra_default de Caddy)
android/            App Android (Compose, Room/SQLite simple, Keystore, WorkManager)
PROTOCOL.md         Contrato HTTP + firma Ed25519 + cifrado X25519/AES-GCM
```

## Relay

```bash
cd deploy
docker compose up -d --build
docker compose logs -f relay
curl http://127.0.0.1:8090/healthz   # solo dentro de la red docker; público vía Caddy
```

El compose no publica puertos al host: Caddy lo alcanza como `migov-relay:8090` dentro de `infra_default`.

### Caddy y Cloudflare Tunnel

El bloque `migov.raasdev.xyz` ya está en `/home/raas/dev/dockerConfig/infra/caddy/data/Caddyfile` y el CNAME `migov.raasdev.xyz → b4f51566-…cfargotunnel.com` (proxied) ya existe en la zona `raasdev.xyz`.

El túnel `b4f51566-cb96-4070-b008-e24261047cab` ya tiene el Public Hostname `migov.raasdev.xyz` apuntando a Caddy. Verificado en público:

```bash
curl https://migov.raasdev.xyz/healthz
# {"ok":true,"service":"migov-relay",...}
```

Protección: Cloudflare delante + límites en Caddy (`request_body` 1 MB) + rate limit por IP y por dispositivo, límite de concurrencia, cuotas de buzón, TTL y tamaño máximo de sobre en el relay Go.

## App Android

```bash
cd android
./gradlew testDebugUnitTest assembleDebug --no-daemon
# APK: android/app/build/outputs/apk/debug/app-debug.apk (debug, ~20 MB)
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

APK verificado con `aapt`: paquete `dev.raas.migov`, versión `1.0.0`, minSdk 26, targetSdk 34.

- Onboarding por pasos: Acceder → perfil (Gobierno / Banco / Cliente) → crear país (wizard full-screen, solo Gobierno) o unirse con invitación por QR **o** código `migov1:...` (uno u otro). El menor registra nombre, edad y foto opcional; su documento ficticio se genera solo.
- PIN local de 4 dígitos (se pide al abrir la app; se guarda cifrado en el backups ZIP). La zona horaria se detecta automáticamente del teléfono y no se muestra en la UI.
- Roles en MVP: Gobierno (reglas, presupuesto, trabajos, multas, apelaciones, indultos), Banco (tasa, caja, nómina, pagos, transferencias, cierre mensual, liquidación 18), Observador y Menor (trabajos, multas, pagos, transferencias). Un miembro por dispositivo.
- Sincronización: loop en primer plano (5 s en línea / 10 s sin red) + WorkManager cada 15 min; sin FCM.
- URL del relay configurable en Ajustes (por defecto `https://migov.raasdev.xyz`); permite `http://` en red local (`usesCleartextTraffic=true`).
- La app avisa con banner “Servidor caído” cuando `/healthz` o la sincronización fallan y encola las acciones en el outbox local.
- Invitaciones por QR firmado (vence 7 días, un solo uso); credenciales locales cifradas con Android Keystore.
- Copia de seguridad: ZIP opcional cifrado con contraseña (AES-256-GCM + PBKDF2), exportar/importar desde Ajustes (responsabilidad del Gobierno/familia).
- Bilingüe español / portugués (BR), tema claro/oscuro.

### Simplificaciones del MVP

- Un rol por miembro; no se implementa aún el doble voto de dos miembros de Gobierno ni el vencimiento de 72 h (cada acto de Gobierno lleva una firma).
- Todos los miembros reciben los eventos cifrados por dispositivo; la UI limita lo que cada rol ve.
- Sin FCM: la sincronización usa long-poll en primer plano y WorkManager en segundo plano.
- El relay es agnóstico: la app habla el contrato de `PROTOCOL.md`; para Firebase basta un adaptador que exponga los mismos endpoints o un `RelayTransport` nuevo.
