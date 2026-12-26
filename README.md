# MIGOV — app familiar de banco y gobierno

App Android local-first (Kotlin + Compose) con relay mínimo en Go. Los datos y las reglas viven en los dispositivos; el relay solo transporta sobres firmados y cifrados. Sin dinero real: es una app educativa.

Documentos:
- [`Sistema familiar de banco y gobierno - propuesta ajustada.md`](Sistema%20familiar%20de%20banco%20y%20gobierno%20-%20propuesta%20ajustada.md) — reglas de negocio.
- [`PROTOCOL.md`](PROTOCOL.md) — contrato del relay y firma/cifrado de sobres (agnóstico de proveedor).
- [`android/DOMAIN.md`](android/DOMAIN.md) — modelo de dominio y reducer del MVP.
- [`FUTURO.md`](FUTURO.md) — ideas a evaluar a futuro (control parental del dispositivo, no implementado aún).
- [`UPDATES.md`](UPDATES.md) — actualizaciones por GitHub Releases: aprobación de Gobierno, descarga/instalación, límites anti-bucle y reglas para cambios que rompen compatibilidad.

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

### Relay propio (opcional)

La app viene por defecto apuntando al relay público de la familia: **`https://migov.raasdev.xyz`**. No necesitas montar nada para usarla. Si quieres tu **propio relay**:

1. Compílalo con `cd backend && go build -o relay .` o usa el `deploy/docker-compose.yml` con Docker (relay actual: 1.2.0 con purga de país en `/v1/country/delete`).
2. Ejecútalo con `DB_PATH=/ruta/relay.db LISTEN_ADDR=:8090 ./migov-relay-linux-amd64` (detrás de HTTPS/Caddy o en tu LAN con `http://`).
3. En la app, el miembro de **Gobierno** o **Banco** cambia la URL en **Ajustes → Conexión → URL del relay** antes de crear el país o invitar. La invitación (`migov1:...`) lleva la `relayUrl`, así que los nuevos miembros y recuperaciones usan automáticamente ese relay. Los menores no configuran URL: la reciben en la invitación.
4. El relay es agnóstico y sin lógica de negocio: solo guarda sobres cifrados; puedes cambiar de relay cuando quieras desde Ajustes (los dispositivos deben usar el mismo para encontrarse).

El release del relay incluye binarios estáticos Linux amd64/arm64 y las instrucciones de compilación Docker/Go.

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

APK verificado con `aapt`: paquete `dev.raas.migov`, versión `1.4.0`, minSdk 26, targetSdk 34.

- Onboarding por pasos: Acceder → perfil (Gobierno / Banco / Cliente) → crear país (wizard full-screen, solo Gobierno) o unirse con invitación por QR **o** código `migov1:...` (uno u otro). El menor registra nombre, edad y foto opcional; su documento ficticio se genera solo.
- Recuperación de acceso: si un miembro pierde el teléfono, Gobierno o Banco genera un código firmado de un solo uso y 24 h (`migovr1:...`); en el dispositivo nuevo se escanea en Acceder → “¿Perdiste el acceso? Recuperar cuenta” y los datos (rol, saldos, multas e historial) se descargan automáticamente. El dispositivo anterior queda fuera.
- PIN local de 4 dígitos (se pide al abrir la app; se guarda cifrado en el backups ZIP). La zona horaria se detecta automáticamente del teléfono y no se muestra en la UI.
- Roles y visibilidad (`modulesFor(role)` es la única fuente de la navegación y cada pantalla vuelve a validar el rol al abrir): Gobierno ve y opera todo; Banco ve solo Saldos (Inicio con saldos de menores), Caja (caja real, tasa, presupuesto, cierre, liquidación 18, métodos de pago y pagos por liquidar), Nómina (Trabajos) y Transferencias por ejecutar, más Ajustes del dispositivo; no ve multas, pagos como módulo, miembros, historial ni Gobierno. **Gobierno + Banco pueden combinarse en un mismo miembro** (desde Miembros → Cambiar rol): conserva permisos de ambos y puede autorizar eventos de Gobierno y de Banco; Observador no se puede combinar. Observador es solo lectura/auditoría (Inicio con totales agregados, Miembros, Historial, Ajustes), útil para un segundo adulto que solo supervisa sin operar; si no se necesita, simplemente no se invita a nadie con ese rol. Menor ve su saldo, sus multas, pedir pago, trabajos, transferencias y ajustes. Gobierno edita fichas y reasigna roles entre Gobierno/Banco/Observador o Gobierno+Banco (nunca a un menor; siempre queda 1 o 2 Gobiernos). Un miembro por dispositivo. La regla dura de qué rol puede crear cada tipo de evento vive en el reducer de cada dispositivo (`Roles.rolesForEvent`), no en el relay, que solo ve sobres cifrados.
- Aprobación de cambios: cada acción muestra una hoja de impacto (qué cambia, qué no y que queda firmado). En Ajustes se elige la política local del dispositivo: confirmar con impacto, impacto + PIN aprobatorio, o “Permitir” automático. Con 2 Gobiernos, los cambios sensibles avisan que el otro miembro puede revisarlos (doble firma automática pendiente en el MVP).
- Presupuesto y cierre: el Banco registra primero el dinero real (`cash.move IN`): suma a la caja real y, convertido a la tasa vigente, al presupuesto disponible del mes en curso (fondo único, sin bolsa separada de “próximo mes”; lo no gastado arrastra). Gobierno aprueba el plan del mes solo como habilitación (no mueve dinero); **no se puede aprobar con caja real en 0 ni con presupuesto disponible en 0** (`no_cash_for_budget` / `budget_empty`). Si un dispositivo quedó desfasado, Gobierno → Ajustes → Sincronizar datos puede pedir al Banco su estado actual firmado. Al empezar el día 1 (hora del país) el Banco cierra automáticamente los meses terminados, del más antiguo al más nuevo, sin voto extra, guardando una foto de caja/presupuesto/comprometido y pagando la retribución de buen ciudadano si está activa.
- Guías por módulo: cada pestaña tiene una guía de primera vez, botón de ayuda (?) y explicaciones por ajuste; “Ver guías de nuevo” en Ajustes.
- Protocolo de firma v2: el sobre incluye `payloadHashes` (SHA-256 de cada ciphertext) firmados; el relay recorta los payloads ajenos en el inbox sin romper la verificación del receptor.
- Banner sin conexión: “Servidor caído” indica cuántos cambios locales están pendientes de enviar (`pendingOutboxCount`). PIN local: bloqueo de 60 s tras 5 intentos fallidos (también para el PIN aprobatorio). Las acciones importantes (publicar trabajos, aprobar/validar/pagar pagos, aprobar presupuesto, mover caja, cambiar tasa/roles, recuperar miembros, liquidar cuentas y crear invitaciones o códigos de recuperación) piden siempre el PIN aunque el modo local sea Permitir.
- Actualizaciones: Gobierno puede revisar la última release de GitHub y anunciarla (opcional u obligatoria) en Ajustes → Actualizaciones; los dispositivos descargan el APK directo de GitHub en segundo plano, verifican SHA-256/firma y piden confirmación de instalación de Android. Si Gobierno no la aprueba, nadie actualiza. Reglas completas y cambios breaking en `UPDATES.md`.
- Listados de trabajos: **Todos los trabajos** muestra solo publicaciones activas con vacantes; Gobierno puede **cancelar** o **eliminar** trabajos sin trabajo real hecho (solo rechazados o sin entregas). Cancelar/eliminar libera el presupuesto, no pasa a Completados y no se escribe en el Historial; un trabajo cancelado no es un trabajo completado. **Trabajos completados** es solo información histórica de trabajos hechos y pagados (todas las entregas reales en `PAID` y sin vacantes); ya no se pueden cancelar, eliminar ni modificar. Privacidad: **solo Gobierno** ve todos los participantes de un trabajo; Banco solo ve nombres/datos en Nómina por pagar (confirmados) y en el resto no ve participantes; el Menor solo ve sus propias entregas, montos, tiempos y nombres, nunca datos de otros menores.
- Trabajos y planificación: Gobierno elige **pago directo** (se paga al aprobar la entrega) o **nómina** con día de pago semanal (se paga automáticamente al llegar la fecha; el Menor ve “Trabajo aprobado · nómina se paga el…”). Puede **repetir el trabajo durante la semana** eligiendo días y máximo de veces por menor: se crean automáticamente todas las ocurrencias con su fecha desde hoy hasta **fin de mes**, la vista previa muestra cuántos trabajos y cuánto presupuesto consume, y se controla el cupo por serie. El Menor solo ve las ocurrencias de la **semana actual** y los trabajos no recurrentes/directos. Las plazas son por ocurrencia: si alguien toma el lunes, solo ocupa ese lunes (las demás semanas siguen libres); con 1 plaza el trabajo desaparece para los demás y con 2 plazas dos menores pueden tomarlo por su cuenta. “Veces por día” limita cuántas instancias de esa ocurrencia puede hacer un mismo menor en el día. Cada publicación nueva avisa a los menores interesados. Gobierno tiene **Trabajos activos por menor** (quién trabaja en qué y tiempo transcurrido) y cada entrega muestra el **tiempo total** desde que aceptó hasta que entregó (formato “1 día, 2 horas”, sin fechas). Solo se paga la nómina cuando llega su fecha (automático en Banco al estar en línea).
- Pagos configurables: el Banco define métodos de pago y sus formularios dinámicos desde Banco → Métodos de pago (integrados: **Pix** con código copia y pega o foto del QR; **Pago Móvil** con código de banco, cédula, teléfono y monto real; **Transferencia bancaria** con cuenta, tipo, banco y monto real). El monto real se calcula según la tasa vigente y se muestra al menor y al adulto. La foto es temporal, solo la ve el Banco y se borra al resolver el pago. **Gobierno o Banco aprueban y pagan en un solo paso**: al aprobar se descuenta la caja real, se consume la reserva y queda `PAID` (sin validar/liquidar por separado). Pagos y multas se agrupan por menor en pantallas dedicadas; el menor ve en curso, aprobados y rechazados con totales, nunca puede pedir más que su saldo libre y tras la aprobación ya no puede cancelar.
- Interfaz por secciones: Ajustes, Gobierno, Banco y Trabajos son un menú propio y cada sección abre su pantalla dedicada con cabecera de regreso (idioma, dispositivo, aprobación, sincronización, guías, copia, conexión y zona peligrosa; presupuesto, reglas, manutención, inflación y cierre; caja, tasa, pagos por liquidar, cierre y liquidación; publicar, entregas por revisar, nómina y listados).
- Sincronización y batería: el servicio en primer plano (`SyncService`) mantiene el proceso vivo como mensajería, pero **el sondeo lo marca el rol** (`Repository.pollDelayMs`): Gobierno y Banco consultan el relay **cada 30 s en línea** (60 s sin red) y tienen un botón de **pull manual (Sincronizar ahora)** en la barra superior; el Menor hace **un pull simple por minuto** en cada pantalla, y además sincroniza al abrir la app o antes de pedir algo. Cada sincronización en línea hace una petición directa al buzón (y ACK solo si hay eventos); `/healthz` solo se consulta al estar desconectado/desconocido. WorkManager cada 15 min y `BootReceiver` tras reiniciar; sin FCM. Notificaciones por rol/evento con `POST_NOTIFICATIONS`: al Menor le avisa cuando recibe un pago, nómina, aprobación de trabajo o multa (también si Gobierno/Banco aprueban y pagan un pago o nómina).
- Eliminar el país: Gobierno (Ajustes → Zona peligrosa → Eliminar país, con PIN y conexión) pide al relay que purgue todos sus sobres, entregas, tombstones y dispositivos; el relay solo deja una marca mínima de país eliminado para avisar a los demás dispositivos (`410 country_deleted`), que borran sus datos locales al sincronizar. La app borra este dispositivo solo tras confirmar la purga en el relay. Sin conexión o con un relay antiguo muestra el error y no borra nada; **Restablecer este dispositivo** sigue siendo un borrado local independiente.
- Actualizaciones sin límite de API: la app consulta la lista de releases por el feed Atom público de GitHub y descarga `migov-update.json` como asset del release (sin `api.github.com`), así no falla por el rate limit 403 de la API no autenticada. Solo considera releases de app `vX.Y.Z` y omite releases del relay.
- Límites de dinero claros en Banco: no se publica más trabajo del que el presupuesto disponible permite (también validado en la vista previa de trabajos recurrentes); cancelar/eliminar devuelve como máximo lo realmente comprometido y nunca crea dinero ni mueve caja real; la cobertura de caja sigue exigiendo ≥ 100%.
- Cuenta de menor no aceptada o eliminada: un menor pendiente de ingreso puede cancelar/limpiar su dispositivo; si Gobierno elimina su cuenta (o se recupera en otro dispositivo), su teléfono borra los datos locales al sincronizar y vuelve al inicio con aviso.
- URL del relay configurable en Ajustes (por defecto `https://migov.raasdev.xyz`); permite `http://` en red local (`usesCleartextTraffic=true`).
- La app avisa con banner “Servidor caído” cuando `/healthz` o la sincronización fallan y encola las acciones en el outbox local.
- Invitaciones por QR/código firmado (vence 7 días, un solo uso); credenciales locales cifradas con Android Keystore.
- Copia de seguridad: ZIP opcional cifrado con contraseña (AES-256-GCM + PBKDF2), exportar/importar desde Ajustes (responsabilidad del Gobierno/familia).
- Bilingüe español / portugués (BR), tema claro/oscuro.

### Simplificaciones del MVP

- Un rol por miembro; no se implementa aún el doble voto de dos miembros de Gobierno ni el vencimiento de 72 h (cada acto de Gobierno lleva una firma y, con 2 Gobiernos, se muestra un aviso de revisión).
- Todos los miembros reciben los eventos cifrados por dispositivo; la UI limita lo que cada rol ve. Un dispositivo revocado tras recuperación es rechazado por clave aunque siga recibiendo eventos.
- La recuperación no revoca explícitamente el dispositivo anterior en el relay; deja de poder firmar eventos válidos porque su clave ya no coincide con el miembro activo.
- Los snapshots de `state.sync` recortan historial de visualización (300 entradas de ledger, 24 cierres y 24 trackers) para caber en el límite del relay.
- Sin FCM: la sincronización usa sondeo directo al relay según rol (30 s adultos), servicio en primer plano y WorkManager como respaldo.
- El relay es agnóstico: la app habla el contrato de `PROTOCOL.md`; para Firebase basta un adaptador que exponga los mismos endpoints o un `RelayTransport` nuevo.
