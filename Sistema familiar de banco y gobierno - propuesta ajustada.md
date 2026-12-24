# Sistema familiar de banco y gobierno

*Propuesta ajustada con decisiones cerradas el 23 de diciembre de 2026. Reemplaza el borrador del 22 de diciembre.*

## Objetivo

Crear una aplicación educativa para que cada familia tenga su propio país: los menores trabajan, cobran, aportan al presupuesto, administran su saldo libre y aprenden las consecuencias de sus hábitos y acciones.

La aplicación no ejecuta pagos bancarios ni se convierte en un banco. Pero cuando un país configura una moneda canjeable, el **saldo libre** representa una promesa real: el Banco debe responder con dinero real cuando un menor solicita usarlo y se cumplen las aprobaciones. El adulto ejecuta el pago fuera de la app; la app registra, reserva, aprueba y concilia la operación.

La información vive en los dispositivos de los miembros. No hay base de datos central ni servidor que calcule reglas: el relay solo transporta mensajes firmados entre dispositivos.

## Países familiares independientes

Cada familia crea un país completamente aislado. Una familia no puede consultar ni modificar los datos, roles, movimientos ni saldos de otra. El nombre inicial sugerido para el país se forma con los apellidos de los padres o responsables, pero la familia puede cambiarlo.

- Todos los registros pertenecen a un identificador de país, `countryId`.
- El estado del país se reconstruye en cada dispositivo por replay determinista de eventos firmados. No existe una copia central autoritativa.
- Cada país tiene un código corto inmutable (por ejemplo `MIG-7K3P`) visible para sus miembros, usado para el inicio de sesión de menores.
- La moneda real de caja (código ISO, por defecto `BRL`) y la zona horaria (por defecto `America/Sao_Paulo`) se fijan al crear el país y son inmutables.
- Una persona puede estar en varios países solo con invitaciones separadas.
- Un tío, abuelo u otro adulto puede ser Banco de un país sin obtener acceso a otros.
- La aplicación es única; cada dispositivo valida firmas y reglas, y solo las llaves de Gobierno y Banco autorizan cambios de estado. Los demás leen lo que les corresponde y emiten solicitudes.
- El rol y la pantalla bancaria se llaman siempre **Banco Central** dentro de cada país; el adulto que lo ejerce puede ser un progenitor o un garante externo.

## Roles y límites

| Rol | Responsabilidad |
| --- | --- |
| Gobierno | Hasta dos adultos, cada uno con usuario y llave separados. Define reglas educativas, moneda, trabajos, impuesto, manutención, inflación e infracciones. Administra el presupuesto y aprueba solicitudes dentro de sus reglas. |
| Banco Central | Uno o más adultos designados por el Gobierno. Puede ser también miembro del Gobierno o un garante externo. Valida y secuencia el libro, garantiza el respaldo real, emite o retira moneda, fija la tasa, concilia la caja, ejecuta o confirma pagos externos y bloquea operaciones que pongan en riesgo el saldo libre prometido. |
| Padre observador | Consulta totales agregados y resúmenes mensuales, sin saldos individuales, infracciones, deudas ni datos de pago. Solo lee; no firma cambios de estado. |
| Niño o niña | Consulta solo su cuenta; emite solicitudes firmadas para trabajos, pagos, transferencias y apelación de multas. Solo lee el estado; no escribe el libro. |

Reglas de gobierno:

- Un país tiene uno o dos miembros de Gobierno como máximo.
- Con dos miembros de Gobierno, toda decisión de Gobierno exige ambos votos: política, presupuesto, trabajos, nómina, pagos, apelaciones, indultos y reglas. La única excepción es habilitar la cuenta de un menor, que requiere un solo voto.
- Si una aprobación de Gobierno no obtiene ambos votos en 72 horas, vence y se rechaza. No existe aprobación tácita. La confirmación de un trabajo completado no vence; queda pendiente hasta decisión del Gobierno. La resolución de una apelación tiene plazo de 7 días.
- Cada aprobación, veto, rechazo, vencimiento o indulto conserva autor, fecha, motivo, regla aplicada y firma.
- No se exige que Gobierno y Banco sean personas distintas: un adulto con ambos roles puede aprobar como Gobierno y verificar como Banco la misma operación, y el hecho queda auditado. Solo quien tiene rol Banco puede verificar y secuenciar operaciones monetarias.
- Un solo adulto del Banco basta para cualquier operación, aunque haya varios. No hay doble firma bancaria.
- Un observador no cuenta como adulto con capacidad de decisión.
- El Gobierno designa y remueve Banco y observadores con ambos votos si hay dos miembros, mediante eventos firmados. Banco y observador pueden renunciar. El último miembro de Gobierno no puede salir sin nombrar antes a su sucesor.
- Si el país queda sin Banco, las operaciones monetarias se bloquean hasta nombrar uno. Las solicitudes pendientes del Banco removido siguen disponibles para otro adulto del Banco.
- El Gobierno dirige la política educativa. El Banco protege el dinero prometido: no define castigos, trabajos, impuestos ni manutención, pero puede impedir una emisión, cambio de tasa o pago sin respaldo. El Gobierno no puede tomar ni reducir unilateralmente un saldo libre ya emitido para financiar otras cosas.

## Registro, invitaciones y privacidad

1. Un adulto crea su identidad local con una llave Ed25519 en el Android Keystore, se registra con email o cuenta Google y crea un país. Se convierte en miembro del Gobierno y recibe el código del país.
2. El Gobierno designa a uno o más adultos como Banco Central. Si el adulto es externo, recibe un QR de invitación de un solo uso que vence en 24 h y acepta con su cuenta adulta; si ya es miembro del Gobierno, se le asigna el rol en el mismo país.
3. El Banco Central genera un QR de invitación para cada menor. El QR es de un solo uso y vence en 24 h.
4. El menor escanea el QR, genera su llave local y registra nombre visible, fecha de nacimiento, documento ficticio, usuario (único dentro del país) y PIN de 6 dígitos.
5. Un solo miembro de Gobierno habilita la cuenta, aunque haya dos miembros.
6. Para iniciar sesión, el menor ingresa código de país + usuario + PIN. Tras 5 intentos fallidos, se bloquea 15 minutos. La recuperación o el desbloqueo solo los hace el Banco mediante un QR de un solo uso que define un PIN nuevo.

Reglas de privacidad y seguridad:

- No se registra CPF, documento oficial, cuenta bancaria ni datos equivalentes de menores.
- El documento ficticio es único dentro del país, lo elige el menor al registrarse y solo el Banco puede corregirlo con auditoría. Sirve también para identificar al destinatario de una transferencia.
- Los datos de destino de un pago se guardan solo si son necesarios y solo los ven Banco y Gobierno. El observador no los ve.
- La huella del teléfono puede desbloquear la sesión; no sustituye el PIN ni la firma de eventos con la llave del dispositivo.
- Reautenticación y confirmación explícita con importe y efecto exactos:
  - Menor: PIN para aceptar o apelar una multa, crear o cancelar una solicitud de pago y transferir.
  - Adulto: contraseña o biometría para declarar caja, cambiar tasa, confirmar pago externo, crear o editar reglas, aprobar presupuesto, indultar, resolver apelación y borrar país.
- Los menores nunca reciben credenciales ni llaves de Gobierno o Banco.
- El relay solo ve metadatos de ruteo (destinatarios, tamaño, fecha y autor). El contenido va cifrado para los destinatarios autorizados; cada dispositivo guarda solo lo que su rol puede leer.

Matriz de visibilidad:

| Dato | Menor | Observador | Gobierno | Banco |
| --- | --- | --- | --- | --- |
| Su propia cuenta, saldo, deudas y solicitudes | Sí | No | Solo lo suyo si también es Gobierno | Sí, según rol |
| Totales agregados y resúmenes mensuales | No | Sí | Sí | Sí |
| Saldos individuales de otros menores | No | No | Sí | Sí, para conciliación |
| Trabajos, entregas, infracciones, motivos y apelaciones | Solo lo suyo | No | Sí | No |
| Deuda total | Solo la suya | No | Sí | Sí |
| Caja, reservas, presupuesto y cobertura | No | Agregado | Sí | Sí |
| Solicitudes y datos de pago | Solo las suyas | No | Sí | Sí |

## Plataforma técnica: local-first y relay mínimo

La app Android es local-first. Cada dispositivo tiene su propio backend local (Room/SQLite, reducer determinista, claves y cola de salida). El relay —Firebase o un relay propio compatible— es solo un buzón store-and-forward de sobres firmados y cifrados. No es fuente de verdad ni ejecuta reglas de negocio.

| Componente | Responsabilidad |
| --- | --- |
| Dispositivo Android | Fuente de verdad local de lo que le corresponde. Guarda estado, eventos, llaves Ed25519 en Android Keystore, outbox y réplicas de lectura. Valida firmas y reglas antes de aplicar cualquier evento. |
| Relay mínimo | Recibe sobres firmados, los retiene mientras el destinatario está offline, los entrega a quien corresponde y los borra tras ACK o vencimiento. Sin cálculo de saldos, sin presupuesto, sin validación de reglas. |
| FCM | Despertar la app cuando hay eventos pendientes. No transporta la verdad. Opcional. |
| Google Drive / archivo ZIP | Copia de seguridad comprimida exportada por el Gobierno. Responsabilidad de la familia, no de la app. No es obligatoria. |
| Room y WorkManager | Estado local de lectura, cola de solicitudes y sincronización en segundo plano. |

### Autoridad, eventos y relay

- **Gobierno** firma políticas, presupuesto, trabajos, aprobaciones, infracciones, indultos y apelaciones. Si hay dos miembros, las decisiones que lo requieren llevan las dos firmas.
- **Banco** valida contra el replay y firma/secuencia el libro: caja, emisión, tasa, reservas, nómina, pagos y transferencias.
- **Observador y menores** solo leen lo que les corresponde y emiten solicitudes firmadas. No escriben el libro ni firman actos de autoridad.
- La transferencia entre menores no requiere aprobación humana de Gobierno ni del Banco, pero el evento que mueve el saldo lo valida y firma el dispositivo del Banco como secuenciador; el emisor solo emite una solicitud firmada.
- Cada operación es un evento firmado:

  ```text
  { countryId, eventId, authorPubKey, seq, prevHash, type,
    payloadCifradoPorRol, recipients, signature }
  ```

- El `eventId` es único. Reenviar el mismo evento no duplica movimientos. Eventos con firma inválida, secuencia inválida o regla incumplida se rechazan en cada dispositivo.
- Un solo dispositivo del Banco es el secuenciador activo del libro. Los demás adultos del Banco son respaldo y rotación; firmar con dos secuenciadores a la vez crea forks y no se admite.
- Si el teléfono del Banco o del Gobierno está apagado, nada avanza: las solicitudes esperan en el relay y se procesan cuando el dispositivo del rol vuelve a conectarse.
- Cuando un dispositivo vuelve a la red, pide los eventos pendientes por su cursor y los que le falten; los dispositivos pueden intercambiar eventos faltantes por el mismo relay (anti-entropía). El relay no es copia de seguridad.
- Si se pierden todos los dispositivos y no existe copia exportada por el Gobierno, el país se pierde.
- La copia de seguridad la hace el Gobierno/familia cuando quiera: exporta un ZIP con eventos firmados, snapshot y manifest, y lo guarda en Drive u otro lugar. La app no custodia copias. Sin llaves privadas la copia sirve para leer y verificar, no para firmar como Gobierno o Banco.
- El protocolo es independiente del relay: la app habla HTTP/WebSocket con sobres firmados y puede apuntar a Firebase o a un relay propio (Go + Docker + cloudflared) sin cambiar las reglas.

API mínima del relay:

- registrar dispositivo y llave pública, más token de notificaciones si existe;
- enviar sobre firmado con destinatarios e `eventId`;
- listar o transmitir por WebSocket los sobres pendientes para un dispositivo;
- confirmar recepción (ACK) para liberar o borrar el sobre;
- estado de salud del servicio.

Precisión numérica:

- Dinero en centavos enteros de la moneda del país (2 decimales).
- Tasa en millonésimas (hasta 6 decimales): unidades de moneda del país por una unidad de moneda real.
- Porcentajes con 2 decimales.
- Redondeo mitad hacia arriba al centavo en impuesto, manutención, descuentos, costo de apelación, multas y conversión a moneda real. El saldo libre absorbe el residuo para que las partes sumen exactamente el bruto.
- La app es bilingüe portugués (pt-BR) y español; sigue el idioma del teléfono, usa pt-BR como respaldo y permite cambio manual en ajustes.

## Libro contable y garantía real

El libro contable es inmutable: ningún movimiento se elimina ni altera. Si existe un error, se crea un movimiento de corrección vinculado al original. Solo la eliminación total del país, cuando todo esté en cero, borra el libro.

### Respaldo y cobertura

- Toda moneda exige respaldo real. No existe moneda con tasa 0: si la familia quiere “puntos”, son una moneda respaldada con tasa baja.
- La tasa siempre es positiva y se expresa como unidades de la moneda del país por una unidad de moneda real.
- Cobertura:

  `caja real declarada ≥ (presupuesto disponible + presupuesto comprometido + saldo libre disponible + saldo libre reservado) × tasa vigente`

- Las deudas por multas no son pasivo y no entran en la cobertura.
- La cobertura debe ser siempre ≥ 100 %. Si baja de 100 %, los dispositivos validadores rechazan y bloquean automáticamente nuevas emisiones, publicaciones, reservas y pagos que aumenten la obligación. Nunca se elimina un saldo libre ya reconocido.
- Publicar un trabajo compromete presupuesto y cuenta una sola vez; no se suma encima del presupuesto. Un trabajo abierto compromete `plazas × valor base`.
- Todo ingreso o salida de dinero real se registra como par contable:
  - Aporte o fondo inicial: aumenta caja real y presupuesto no asignado.
  - Pago externo: disminuye caja real y saldo libre reservado en el mismo acto.
  - Retiro de caja real: disminuye caja y presupuesto disponible; solo se permite si la cobertura sigue ≥ 100 %.
  - Impuesto, manutención, multas, costo de apelación y retribución mueven unidades entre saldo libre y presupuesto sin cambiar la caja.
- Todo movimiento de caja real lo registra y firma un adulto del Banco con monto, fecha, motivo y comprobante opcional. No se edita ni borra; solo se corrige con movimiento inverso vinculado.
- La caja real es declarada por el Banco y conciliada contra presupuesto, reservas, deuda y saldo libre emitido.

### Tasa

- Solo el Banco decide la tasa; el Gobierno no la aprueba. El cambio se firma como evento del Banco.
- Todo cambio exige cobertura ≥ 100 % calculada con la tasa nueva.
- Entra en vigor con al menos 24 h de aviso y muestra tasa anterior, tasa nueva, fecha efectiva y motivo.
- Las operaciones pendientes conservan las unidades reservadas; el importe en moneda real se recalcula con la tasa vigente al pagar. No se pide reconfirmación al menor si el valor sube.

### Libro y emisiones automáticas

- Solo eventos firmados por las llaves del Banco crean o retiran moneda.
- Los dispositivos validadores aplican automáticamente las emisiones rutinarias (nómina aprobada, impuesto, manutención, retribución) cuando el presupuesto y la cobertura dan ≥ 100 %, sin que un adulto del Banco apruebe cada una. El dispositivo del Banco secuencia y firma el resultado cuando está online.
- El adulto del Banco firma eventos manuales para fijar tasa, declarar caja, confirmar pagos externos, bloquear operaciones y corregir.
- Cada pago externo se marca como pagado, fallido o cancelado, con el adulto responsable y una referencia o comprobante opcional.
- No existe cola de nómina impaga: un trabajo solo puede publicarse y una nómina solo puede aprobarse si el presupuesto comprometido ya cubre su valor base.

## Presupuesto mensual

- El presupuesto es mensual con arrastre y de un solo fondo, sin topes separados por categoría.
- El Banco primero registra el ingreso real (caja + presupuesto no asignado). Después el Gobierno aprueba el presupuesto del mes con ambos votos si hay dos miembros, incluyendo arrastre, aportes, ingresos proyectados, trabajos, nóminas y retribución. El dispositivo del Banco valida la cobertura y firma/secuencia el acto.
- No se puede aprobar un presupuesto sin contar todos los números.
- El límite de gasto del mes es el presupuesto disponible real: arrastre + aportes + impuestos, manutención y multas efectivamente cobrados.
- Lo no gastado arrastra automáticamente al mes siguiente.
- Si el mes empieza sin presupuesto aprobado, no se publican trabajos nuevos ni se crean compromisos nuevos, pero se pagan las obligaciones ya comprometidas: trabajos publicados, nóminas pendientes y reservas.
- El presupuesto paga nómina y retribuciones permitidas. Se alimenta con fondo inicial, aportes, impuestos, manutención, multas y costo de apelación.

## Cuenta, aportes y presupuesto

Cada nómina aprobada se reparte automáticamente en este orden:

1. **Inflación:** reduce el valor bruto del trabajo, no el saldo libre ya emitido.
2. **Impuesto:** se transfiere al presupuesto y suma al historial individual de aporte.
3. **Manutención:** se transfiere al presupuesto y suma al historial individual asociado al cuidado y hábitos.
4. **Saldo libre:** queda disponible para el menor y, cuando sea canjeable, es una obligación real garantizada por el Banco.

Fórmula: `bruto = base × (1 − inflación vigente al aprobar la entrega) × porcentaje aprobado`. Impuesto y manutención se calculan sobre el bruto. El saldo libre es el residuo.

Impuesto y manutención no son dinero retirable. Durante el mes se mantiene el detalle de trabajos y repartos. Al cerrarlo, se genera un resumen individual inalterable; normalmente se muestra el mes en curso y el detalle del mes anterior. El Gobierno ve el consolidado y cada detalle individual autorizado.

## Trabajos y nómina

- El Gobierno publica trabajos asignados a un responsable concreto o trabajos abiertos a varios menores con número de plazas. Cada plaza vale el valor base.
- Publicar compromete presupuesto: `plazas × valor base` en trabajos abiertos, o el valor base en trabajos asignados. Sin presupuesto y cobertura ≥ 100 % no se puede publicar ni aceptar.
- Flujo obligatorio en todos los casos: aceptar trabajo → completar trabajo → Gobierno confirma si lo hecho es cierto y en qué medida.
- Un trabajo abierto aceptado consume una plaza y crea una instancia individual del menor. Las plazas no aceptadas se liberan al vencer el trabajo.
- El menor no puede abandonar un trabajo aceptado. Solo el Gobierno puede cancelar con motivo, liberando plaza y presupuesto.
- Si un trabajo aceptado llega al vencimiento sin completarse, queda vencido pendiente: no libera presupuesto y el Gobierno decide si lo rechaza, lo acepta tardío o lo aprueba parcialmente.
- La entrega no usa fotos en esta versión; la nota escrita es opcional.
- El Gobierno confirma completo, parcial con porcentaje entero de 1 a 99 % y motivo, o rechazado con motivo. La aprobación parcial se calcula sobre el valor base antes de impuesto y manutención y cierra el trabajo.
- La confirmación de un trabajo completado no vence ni se rechaza por silencio; queda pendiente en el reporte de aprobaciones pendientes mientras el presupuesto comprometido sigue reservado.
- Los trabajos recurrentes son plantillas que se publican automáticamente cada semana o período elegido. Cada publicación es un trabajo nuevo que captura las reglas vigentes y compromete presupuesto. El Gobierno puede pausar la recurrencia. Si no hay presupuesto o cobertura, esa publicación no sale y se avisa. La publicación automática ocurre cuando el dispositivo del Gobierno está online y firma; si está apagado, se emite al volver.
- Toda política está versionada. Un trabajo captura impuesto y manutención al publicarse, la inflación aplicable al aprobarse la entrega y la tasa se aplica al pagarse. Cambios posteriores de reglas no alteran esa nómina.

## Corrección de conducta

| Herramienta | Qué corrige | Alcance | Efecto |
| --- | --- | --- | --- |
| Inflación | Mala convivencia o gestión colectiva: peleas, groserías, sabotaje o prácticas que perjudican a todos. | Todas las personas menores del país. | Temporal y colectiva; reduce trabajos futuros. |
| Manutención | Hábitos sostenidos de cuidado o descuido, colectivos e individuales. | General, individual o ambas. | Ajusta el porcentaje futuro que vuelve al presupuesto. |
| Infracción | Acción puntual y grave con valor definido. | Solo quien la cometió. | Cobro inmediato o deuda individual. |

### Inflación

- Existe como máximo una inflación activa a la vez. Una nueva inflación reemplaza a la anterior desde su fecha de inicio; no se suman.
- La aprueba el Gobierno con ambos votos si hay dos miembros. Exige motivo, porcentaje, duración y condición de revisión. No tiene tope de porcentaje ni de duración.
- Se aplica a pagos futuros, no al saldo libre ya emitido.
- Fórmula: `bruto = base × (1 − inflación vigente al aprobar la entrega) × porcentaje aprobado`; luego se calculan impuesto y manutención sobre el bruto.

### Manutención

- Existe una manutención base colectiva definida por el Gobierno.
- El Gobierno puede añadir un ajuste individual por descuido persistente. El ajuste suma puntos porcentuales a la base, exige motivo, no vence automáticamente y dura hasta que el Gobierno lo revoque.
- Impuesto + manutención nunca supera el 100 % del bruto.
- Todo ajuste indica persona afectada, motivo, porcentaje, fecha de inicio y fecha de revisión.

## Multas, deuda e indulto

Cada infracción tiene un monto fijo definido por el Gobierno al crearla; no se calcula a partir del saldo del menor ni tiene tope. El catálogo del país ofrece títulos iniciales con importes sugeridos, pero el Gobierno puede fijar un monto ad hoc mayor que cero. Contiene conducta, monto, fecha, regla aplicable, creador y explicación o evidencia opcional.

Títulos iniciales sugeridos: **malas notas**, **groserías**, **mal comportamiento**, **pago de objeto dañado**, **desobediencia** y **préstamo solicitado**. Cada país puede añadir, modificar, activar o desactivar sus tipos e importes.

Al crear una infracción, esta entra en la lista individual de infracciones y deudas del menor con estado **pendiente de decisión**.

- Mientras haya una infracción pendiente de decisión, el menor no puede crear nuevas solicitudes de pago ni transferir, y las solicitudes de pago existentes no pueden ejecutarse. Sus ingresos libres siguen llegando y no se cobran hasta que acepte o se resuelva la apelación.
- No hay aceptación automática: el menor debe aceptar o apelar. La infracción permanece pendiente hasta que decida.
- Al apelar, la infracción pasa a **apelación pendiente**.

### Aceptar

1. Reconoce la multa y se aplica el cobro ordinario: se cobra el 80 % del saldo libre disponible, o el total si la multa es menor. El resto queda como deuda de esa infracción.
2. El menor también puede pagar voluntariamente el 100 % de la multa si tiene saldo, o entregar el 100 % de su saldo disponible y mantener el resto como deuda.
3. El menor puede adelantar pagos cuando quiera: desde su lista de deudas elige una infracción concreta y decide si abona una parte o liquida el total pendiente, siempre que tenga saldo libre suficiente. El pago voluntario se aplica de inmediato a la deuda elegida; no respeta el orden automático de antigüedad.

### Apelación única

- Solo está disponible si existe saldo libre suficiente para el costo administrativo (salvo costo cero). Se cobra de inmediato y la infracción pasa a **apelación pendiente**.
- Costo administrativo = mitad del porcentaje de impuesto vigente al abrir la apelación, aplicado al valor fijo de la multa. Ejemplo: impuesto 10 % y multa 100 → costo 5. Se cobra del saldo libre, va al presupuesto y **no se devuelve**, aun cuando la apelación sea aceptada o la multa sea rebajada.
- Si el impuesto vigente es 0 %, el costo es 0 y la apelación no exige saldo.
- Antes de confirmar, la app muestra el importe exacto del costo y avisa que, si la apelación se niega, se exigirá de inmediato el 90 % del valor fijo de la multa, incluso si el saldo no alcanza y se genera deuda.
- Si el Gobierno acepta o rebaja la apelación, el costo administrativo ya cobrado se conserva y se fija la obligación adicional entre 0 % y 89 % del valor fijo de la multa.
- Si el Gobierno niega la apelación, se genera una obligación adicional por el 90 % del valor fijo de la multa. Se descuenta de inmediato todo lo que sea posible del saldo libre y el resto queda como deuda de esa infracción. Total pagado por el menor en este camino: 95 % de la multa.
- Si el Gobierno no resuelve en 7 días, la apelación se considera negada y se aplica la obligación adicional del 90 %.
- Una multa ya pagada por completo no se retribuye. La resolución, el indulto y todos los cobros quedan en el historial.

Ejemplo: saldo libre 100, multa fija 200 e impuesto de 10 %. Abrir la apelación cobra 10 (5 % de 200) y deja saldo 90. Si se niega la apelación, se exige el 90 % de la multa: 180. Se cobran de inmediato los 90 disponibles y queda una deuda de 90. Si luego entra un ingreso libre de 5, se cobran 4 (80 %) para esa deuda, queda 1 de saldo libre y la deuda baja a 86.

### Deudas e indulto

- De cada ingreso libre posterior se destina automáticamente el 80 % de ese ingreso a las deudas pendientes. Se aplica a todo crédito nuevo al saldo libre (nómina, retribución y transferencias recibidas), excepto reversos o correcciones contables.
- Cuando hay varias deudas, se paga primero la **infracción más antigua** y luego las siguientes en orden de antigüedad.
- No existe tope de deuda: una multa queda pagada o perdonada.
- El Gobierno puede indultar total o parcialmente una multa en cualquier estado, incluso pendiente de decisión o de apelación, con ambos votos si hay dos miembros.
  - Indulto total: cierra la multa de inmediato. Los cobros ya hechos, como el costo de apelación, no se devuelven.
  - Indulto parcial: reduce el valor fijo de la multa. Si sigue pendiente de decisión, el menor debe aceptar o apelar sobre el valor reducido. Si hay apelación pendiente, se cierra con el valor reducido. No devuelve lo ya pagado.
- Cada infracción conserva su propia deuda, pagos, apelación, indulto y estado. El menor ve en detalle qué importe está pagando para cada una; varias infracciones abiertas son visibles como un patrón de comportamiento.

## Solicitudes de pago y transferencias

Los métodos de pago son datos de una solicitud; no integran pagos automáticos. El Gobierno administra métodos personalizados (con ambos votos si hay dos): cada método es un nombre más un campo de texto libre para los datos, sin campos tipados. Se pueden activar o desactivar; las solicitudes existentes conservan el método y los datos con que se crearon. No hay integración bancaria.

1. El menor emite una solicitud firmada con monto en unidades de la moneda del país, método, concepto y los datos estrictamente necesarios. El importe queda reservado del saldo libre disponible. Mostrar un estimado en moneda real.
2. La reserva no vence automáticamente. El menor puede cancelarla antes del pago; si Gobierno rechaza o Banco bloquea o pide corrección, la reserva se libera y el menor debe crear una solicitud nueva.
3. La solicitud no admite aprobación parcial.
4. El Gobierno la aprueba o rechaza según las reglas educativas (ambos votos si hay dos), firmando el evento.
5. El dispositivo del Banco verifica saldo libre, reserva, tasa y respaldo real. Puede aprobar, bloquear o pedir corrección con motivo, y firma/secuencia la ejecución.
6. Un adulto realiza el pago fuera de la app y el Banco registra el resultado.
7. La tasa aplicable es la vigente al ejecutarse el pago. El importe en moneda real se recalcula y se muestra al pagar; no se exige reconfirmación al menor si sube. Si se pagó, se retira la moneda y baja la caja real; si falla, se rechaza o se cancela, se libera la reserva.
8. Una infracción pendiente de decisión congela también las solicitudes ya existentes.

Para transferencias entre menores:

- No requieren aprobación humana de Gobierno ni del Banco, pero el dispositivo del Banco valida y firma el evento que mueve el saldo como secuenciador del libro.
- El emisor elige al destinatario escaneando su QR o escribiendo su documento ficticio exacto; la app muestra solo el nombre visible del destinatario antes de confirmar.
- El emisor emite una solicitud firmada. El dispositivo del Banco verifica saldo libre disponible y firma el débito y crédito atómicamente; el evento se replica a ambos. No se puede transferir saldo reservado ni se crea deuda.
- La transferencia queda registrada y visible en el historial de ambos y en supervisión. Si el destinatario tiene deudas, el 80 % del crédito recibido se destina automáticamente a ellas.

## Cierre mensual, buen ciudadano y mayoría de edad

- El cierre mensual se calcula de forma determinista al inicio del día 1 según la zona horaria del país. El dispositivo del Banco firma el snapshot y el resumen individual inalterable; si ningún dispositivo autorizado está online, se emite cuando el primer dispositivo del Banco se conecte, con la fecha que corresponde. No requiere voto adicional porque aplica reglas ya firmadas.
- La retribución de buen ciudadano es opcional: el Gobierno puede activarla o desactivarla antes del mes (ambos votos si hay dos), sin efecto retroactivo. Vale como máximo el 10 % del impuesto aportado ese mes por el menor.
- Criterio único automático: es elegible el menor que durante el mes no tuvo ninguna infracción creada en su contra y que al cierre tiene deuda pendiente cero. Una multa indultada en el mes igual lo inhabilita. Una deuda antigua pagada antes del cierre no lo inhabilita.
- La retribución solo se paga si hay caja y presupuesto. Si no hay, se pierde y no genera deuda. Queda como movimiento separado y auditable del presupuesto al saldo libre.
- Al cumplir 18 años, la cuenta pasa a solo lectura: se descuentan primero todas las deudas pendientes del saldo libre hasta donde alcance, el resto del saldo libre se paga al joven solo con verificación del Banco (sin aprobación de Gobierno) y la deuda que quede impaga se perdona.
- Un país solo puede borrarse total e irreversiblemente, incluido su libro contable, cuando saldo libre, reservas, nóminas pendientes, trabajos abiertos, apelaciones, deudas, presupuesto y caja real estén todos en cero, con confirmación del Gobierno (ambos votos si hay dos) y confirmación del Banco de que no queda caja. Ningún movimiento individual se borra antes de eso.

## Supervisión

- Todo movimiento contiene identificador único (`eventId`), fecha, importe, moneda, tasa aplicada, motivo, solicitante, aprobadores, estado, referencias y firma.
- Reenviar la misma solicitud no duplica movimientos.
- El menor solo ve su información. Gobierno y Banco ven únicamente lo que exige su rol; el observador, solo agregados.
- El Banco dispone de conciliación de caja, presupuesto, emisión, reservas, deuda y saldo libre.
- El Gobierno dispone de trabajos, reglas, presupuesto, aportes, infracciones y deudas.
- Los reportes locales señalan discrepancias de respaldo, operaciones bloqueadas, aprobaciones pendientes y trabajos vencidos pendientes.
- El relay no tiene acceso a esos reportes ni a los datos descifrados.

## Alcance de la primera versión

- Una app Android bilingüe (pt-BR/es) con roles.
- Arquitectura local-first: datos y procesamiento en los dispositivos, relay mínimo store-and-forward; copia de seguridad opcional exportada por el Gobierno a Drive/ZIP.
- Países independientes con código corto, moneda real y zona horaria propias; invitaciones QR; registro con usuario + PIN; Gobierno de uno o dos miembros.
- Banco como garante y contrapeso del Gobierno, con caja real conciliada y tasa propia.
- Trabajos asignados y abiertos con plazas, recurrentes o no; nómina, presupuesto mensual con arrastre, impuesto, manutención, inflación y resúmenes mensuales.
- Libro contable inmutable, saldo libre, deuda, multas, apelación e indulto.
- Solicitudes manuales de pago con reserva, aprobaciones, tasa al pagar y resultado registrado.
- Transferencias internas directas entre menores por QR o documento ficticio, ejecutadas por el Banco y conciliadas.
- Retribución de buen ciudadano opcional con criterio automático.

Quedan fuera: ejecutar Pix desde la app, emitir tarjetas, conectarse a bancos, gift cards automáticas, comisiones, pagos sin intervención explícita del adulto en el pago externo, fotos en entregas de trabajo y campos tipados en métodos de pago.

## Decisiones cerradas

| Tema | Decisión |
| --- | --- |
| Arquitectura | Local-first: datos y reglas viven en los dispositivos; el relay (Firebase o Go/Docker/cloudflared) solo transporta sobres firmados y cifrados. |
| Autoridad | Solo llaves de Gobierno y Banco firman cambios de estado; observador y menores leen y emiten solicitudes. |
| Relay | Store-and-forward sin lógica de negocio; retiene pendientes hasta entrega/ACK; no es fuente de verdad ni backup. |
| Copia de seguridad | Responsabilidad del Gobierno/familia; exportación opcional de ZIP a Drive u otro destino; sin llaves privadas es solo lectura. |
| Moneda de puntos | Toda moneda exige respaldo real; prohibida la tasa 0. |
| Respaldo | Cobertura 100 % sobre presupuesto disponible, comprometido, saldo libre disponible y reservado; deudas no cuentan. |
| Presupuesto | Mensual con arrastre, un solo fondo, aprobado por Gobierno y verificado por Banco; caja primero; sin presupuesto no hay publicaciones nuevas. |
| Gobierno conjunto | Máximo dos miembros; doble voto en toda decisión de Gobierno salvo habilitar menor; silencio de 72 h rechaza. |
| Banco múltiple | Un solo adulto del Banco basta para cualquier operación; sin doble firma; un solo secuenciador activo del libro. |
| Gobierno y Banco | Un adulto puede tener ambos roles y verificar como Banco lo que aprobó como Gobierno; solo rol Banco verifica. |
| Tasa | Solo la decide el Banco, con cobertura 100 % y aviso de 24 h; rige al pagar. |
| Redondeo | Centavos enteros, tasa 6 decimales, porcentajes 2 decimales, mitad hacia arriba; residuo al saldo libre. |
| Trabajo parcial | Porcentaje entero de 1 a 99 % con motivo; confirmación sin vencimiento; trabajo vencido queda pendiente. |
| Manutención | Base colectiva más puntos porcentuales individuales, sin vencimiento, con motivo; tope total 100 %. |
| Inflación | Una activa que reemplaza a la anterior; sin topes; fórmula sobre valor bruto. |
| Apelación | Costo 5 % con impuesto 10 %; no reembolsable; negación con 90 % adicional (total 95 %); resolución fija 0–90 % adicional; silencio de 7 días niega. |
| Indulto | En cualquier estado; total cierra, parcial reduce; no devuelve pagos. |
| Deudas | 80 % de todo crédito nuevo al saldo libre; más antigua primero; sin tope; pago voluntario dirigido. |
| Reservas | Sin vencimiento automático; pago con tasa vigente al ejecutar; sin reconfirmación si sube. |
| Transferencias | Directas, sin aprobación humana, QR o documento ficticio, validadas y firmadas por el Banco, solo saldo disponible. |
| Cierre | Determinista por zona horaria; snapshot firmado por el Banco cuando está online; resumen inmutable. |
| Retribución | Opcional, máximo 10 % del impuesto, solo con caja; criterio automático sin infracción en el mes y deuda cero al cierre. |
| Mayoría de edad | Deudas primero, resto pagado solo con Banco, deuda restante perdonada. |
| Borrado de país | Solo con todo en cero, Gobierno de acuerdo y Banco confirmando caja cero; borrado total e irreversible. |
| Idioma | Bilingüe pt-BR/es; idioma del teléfono con pt-BR de respaldo. |
