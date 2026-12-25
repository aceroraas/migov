# MIGOV — Ideas a evaluar a futuro (no implementadas)

## Control parental del dispositivo / “MIGOV Tutor” (evaluar a futuro, NO implementar aún)

Solicitado por el padre de familia como evolución futura. Gobierno y Banco verían el panel y emitirían órdenes firmadas; el teléfono del menor las ejecutaría localmente. **No forma parte del MVP actual.**

### Capacidades deseadas
- Bloquear el teléfono con pantalla propia y PIN especial para volver a usarlo.
- Temporizador de trabajo a pantalla completa (modo kiosco): al iniciar un trabajo, el teléfono queda en MIGOV con cuenta regresiva y no se puede salir hasta terminar o autorización del padre.
- Impedir que el menor desinstale MIGOV.
- Restringir aplicaciones (lista blanca) o pedir PIN para abrirlas; “cerrar” apps no permitidas.
- Apagar/limitar internet del teléfono (idealmente dejando solo el relay de MIGOV).
- Hacer sonar el teléfono y ubicarlo/activar GPS bajo solicitud del padre.
- Congelar cuenta del menor (pausar pagos, transferencias o trabajos).

### Restricciones técnicas reales
- Una app normal **no puede** hacer nada de eso: Android exige **Device Owner / Administrador del dispositivo** (modo dispositivo familiar administrado, normalmente con restablecimiento de fábrica y QR/ADB `dpm set-device-owner`), o usar **Family Link / control parental de Xiaomi** para lo del sistema.
- Con Device Owner se puede: kiosco/lock task, PIN de salida, ocultar/suspender apps, bloquear desinstalación y restablecimiento en Ajustes, restricciones de red, VPN local para filtrar tráfico, hacer sonar y solicitar ubicación. No se puede “matar” cualquier app de forma arbitraria; se restringe con lista blanca/kiosco.
- Un restablecimiento de fábrica físico con botones puede vencer cualquier app común; no hay garantía absoluta sin MDM/FRP dedicado.
- En Xiaomi/HyperOS hay que probar autostart, batería y permisos USB/seguridad.
- Privacidad y ética: el menor debe saber que el teléfono es administrado; llamada de emergencia siempre disponible; ubicación solo bajo solicitud; evitar comportamiento tipo spyware.
- La app se distribuye fuera de Play Store (APK/ADB), así que las políticas de Play sobre administradores de dispositivo no bloquean el uso familiar, pero deben revisarse si se publica.

### Enfoque sugerido para evaluar en el futuro
1. Separar “MIGOV Tutor” (Device Owner en teléfono del menor) del resto.
2. Eventos firmados desde Gobierno/Banco: `device.lock`, `device.unlock`, `device.timer.start`, `device.policy.set`, `device.ring`, `device.locate`, `device.freeze`.
3. Panel de control parental para Gobierno y Banco con PIN obligatorio y registro en Historial.
4. Alternativa corta plazo sin Device Owner: usar Family Link para bloqueo/horarios/ubicación y dejar MIGOV solo para reglas educativas.

## Pagos — ideas relacionadas (algunas ya implementadas en el MVP)
- Métodos de pago configurables por el Banco con formularios dinámicos (campos texto/número/texto largo/foto): implementado.
- Pix con código copia e cola o foto temporal del QR: implementado; la foto solo la ve el Banco y se borra al resolver el pago.
- Totales de pagos aprobados y rechazados en la vista del menor: implementado.
- Posibles mejoras futuras: comprobantes de pago permanentes opcionales, validación de QR por imagen, historial descargable.
