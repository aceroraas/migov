# MIGOV — Actualizaciones de la app (GitHub Releases)

## Modelo

- El APK **no viaja por el relay**. Se publica como asset en un GitHub Release del repositorio `aceroraas/migov`.
- El relay solo reparte un evento firmado y pequeño de Gobierno: `app.update.approve`.
- Las apps leen la última release de app de GitHub por el feed Atom (`releases.atom`) y el asset `migov-update.json` (no usan `api.github.com`, evitando el rate limit 403), pero **solo descargan si Gobierno anunció esa versión**. Si Gobierno no aprueba nada, nadie actualiza (puede negarse).
- Gobierno puede anunciar una versión como **opcional** o **obligatoria**. Si es obligatoria, `MigovRoot` muestra una pantalla de “Actualización requerida por Gobierno” y bloquea el uso de MIGOV (no bloquea el teléfono) hasta instalar.
- Gobierno puede **retirar el anuncio** (`app.update.cancel`); los que ya instalaron la conservan.
- Gobierno ve el estado por miembro (`DOWNLOADING`, `READY`, `INSTALLED`, `FAILED`) reportado con eventos firmados `app.update.status`.

## Formato de release de app

Cada release de app debe llamarse `vX.Y.Z` (por ejemplo `v1.2.0`) y llevar:

- `migov-vX.Y.Z.apk` — APK release firmado con la **misma clave de firma** que la app instalada.
- `migov-vX.Y.Z.apk.sha256` — SHA-256 del APK.
- `migov-update.json` — manifiesto legible por la app:

```json
{
  "versionCode": 3,
  "versionName": "1.2.0",
  "apkUrl": "https://github.com/aceroraas/migov/releases/download/v1.2.0/migov-v1.2.0.apk",
  "sha256": "<64 hex en minúscula>",
  "required": false,
  "notes": "Cambios breves"
}
```

Reglas del manifiesto:
- `versionCode` es entero positivo y **estrictamente mayor** al `versionCode` de la versión instalada anterior. Nunca se reutiliza un `versionCode` para otro APK.
- `apkUrl` debe empezar por `https://github.com/` (el relay no sirve APKs).
- `sha256` coincide con el archivo APK publicado.
- La firma del APK debe coincidir con la del paquete instalado (`UpdateManager.sameSignature`). Android también rechaza firmas distintas.
- El manifiesto de una release ya publicada **no se modifica**; si algo estuvo mal, se publica una versión superior.

## Flujo en el dispositivo

1. Al sincronizar, si el estado del país tiene `approvedUpdate.versionCode > versionCode instalado`, `Repository` programa `UpdateWorker` (WorkManager, red disponible, trabajo único por versión).
2. `UpdateWorker` descarga **directo desde GitHub** a `filesDir/updates/migov-<code>.apk.part`, reanudando con `Range` si quedó a medias.
3. Verifica tamaño máximo, SHA-256 y certificado de firma; recién entonces renombra a `.apk`, marca `READY`, notifica y reporta estado.
4. Con `READY`, el miembro (o Gobierno si está en Ajustes → Actualizaciones) toca **Instalar actualización**. Android abre el instalador; si MIGOV no tiene permiso de “instalar apps desconocidas”, se abre el ajuste correspondiente y se reintenta manualmente.
5. Sin Device Owner, Android **no permite instalar en silencio**; siempre hay confirmación del instalador. Con un futuro MIGOV Tutor (Device Owner) se podría automatizar la instalación.

## Límites contra bucles y fallos

- Si la versión instalada es igual o mayor a la anunciada, **no se descarga ni instala**.
- No hay downgrade: Android no instala un `versionCode` menor y la app tampoco lo intenta.
- Fallos de red/hash/firma: el worker reintenta con backoff exponencial hasta **5 intentos**; al llegar al límite queda `FAILED` y **no se vuelve a programar solo**. Se reintenta manualmente desde Ajustes → Actualizaciones (o la pantalla de actualización obligatoria).
- Si WorkManager ya programó la versión (`scheduledVersion`), no se encola de nuevo en cada sincronización.
- Un APK descargado con hash/firma incorrecta se borra.
- El worker no instala nada por sí solo: evita bucles de “instalar y volver a bajar”.
- `app.update.status` evita spamear el Historial: solo se emite cuando cambia versión/estado/detalle.

## Reglas para actualizaciones que rompen compatibilidad (breaking changes)

El relay y la app deben poder convivir durante la transición. Orden obligatorio:

1. **Primero se publica la app nueva** en GitHub (`vX.Y.Z`) con su `migov-update.json`; esta versión debe entender tanto el protocolo viejo como el nuevo (ventana de compatibilidad).
2. Gobierno revisa y **anuncia la actualización** (`app.update.approve`), opcionalmente `required=true`.
3. Se espera a que los dispositivos instalen la versión nueva; Gobierno/Bank ven el estado por miembro en Ajustes → Actualizaciones.
4. **Solo después** se despliega el cambio incompatible del relay (por ejemplo nuevo protocolo/endpoint o versión mínima).

Reglas duras:

- **Nunca romper el relay antes de que exista una app compatible publicada, aprobada por Gobierno y descargable.** Un relay incompatible no debe dejar a los dispositivos viejos sin forma de recibir el aviso.
- Si el relay debe rechazar clientes viejos, debe responder `426 Upgrade Required` (o cabecera equivalente `minAppVersionCode`) con la URL del manifiesto/APK nuevo, y el cliente viejo debe mostrar “actualiza para continuar” sin perder datos locales; el relay no debe borrar/alterar el estado local del cliente.
- Mantener `PROTOCOL.md` con versión de protocolo; añadir campos opcionales es compatible; quitar/renombrar campos o cambiar semántica es breaking y exige la secuencia anterior.
- Cambiar la **clave de firma** del APK es breaking para siempre: Android no permite actualizar sobre una app con otra firma. Debe conservarse el mismo keystore; si se pierde, hay que desinstalar/reinstalar (con backup ZIP y recuperación de cuenta).
- `versionCode` nunca se reduce; un release malo se corrige con uno superior (aunque Gobierno puede retirar el anuncio antes de que se instale).
- El relay sigue siendo agnóstico de versiones de app más allá de la comprobación mínima de compatibilidad; no descarga ni aloja APKs por defecto.

## Publicar una release (recordatorio)

```bash
# 1) Subir versionCode/versionName en android/app/build.gradle.kts y compilar release
./gradlew testDebugUnitTest assembleRelease --no-daemon
# firmar con el keystore estable (el actual de desarrollo sirve mientras se conserve)
# 2) Crear tag y GitHub release vX.Y.Z con APK + .sha256 + migov-update.json
# 3) Subir un manifiesto nuevo; solo cuando Gobierno lo apruebe en Ajustes → Actualizaciones
#    los dispositivos empiezan a descargarlo.
```
