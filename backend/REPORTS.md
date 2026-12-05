# Informes, alertas y decisiones · Fases 6, 7, 8A y 8B

## Integración de historial · Fase 8C

La interfaz y pruebas manuales se documentan en [`../frontend/README.md`](../frontend/README.md). La única ampliación funcional del backend añade `decisionAvailability` y `decisionStatus` al DTO `InspectionSummary`. Los estados se leen para todos los UUID de la página con una consulta nativa agrupada; el servicio reutiliza `NotificationPolicy` para clasificar los registros sin ciclo. No hay consultas por fila ni carga de defectos: máximo tres sentencias por página incluyendo el COUNT cuando procede. No se modifican estadísticas, reglas, transiciones, correo, PDF ni migraciones 007/008/009.

La suite completa pasa con Java 21: **402 pruebas**, sin fallos ni omisiones. La nueva prueba comprueba los estados/disponibilidades, conserva los resultados de IA y limita las consultas del historial. La fixture reducida de esta consulta solo se carga en H2; las pruebas de integridad del outbox siguen usando las definiciones completas. Se mantiene pendiente la verificación específica de concurrencia en PostgreSQL descrita en 8B.

## Automatización de decisiones · Fase 8B

La fase 8B activa los ciclos creados en 8A, permite decisiones manuales y procesa vencimientos desde Spring Boot. React, PDF, hallazgos de IA y prompt no cambian. El prototipo sigue siendo local, sin autenticación ni publicación. Las descripciones históricas de 8A que aparecen después reflejan su alcance al cerrar esa etapa.

### Confirmación SMTP y recuperación

`NotificationOutbox.sent` primero confirma `SENT`/`sent_at` con el token de reserva existente. Solo si el UPDATE modifica una fila, llama a `InspectionDecisionService.activateForSent` en **la misma transacción**. La decisión asociada pasa condicionalmente de `WAITING_NOTIFICATION` a `PENDING`: `started_at = sent_at` y `deadline_at = sent_at + response_timeout_seconds`. El cálculo usa la copia de plazo de esa decisión, nunca la configuración global actual. Una repetición o un token inválido no cambia fechas ni estados. Si falla la activación, se revierte también el registro de `SENT`, su fecha y la liberación del token; el envío SMTP ya aceptado no se puede deshacer y se mantiene el manejo conservador de resultados inciertos del outbox.

La generación de PDF y SMTP siguen fuera de cualquier transacción. El trabajador consulta únicamente el plazo capturado antes de construir el MIME, cierra esa consulta y realiza el envío como antes. `FAILED`, `UNCERTAIN`, `PENDING` y `SENDING` de notificación nunca activan un ciclo. Una notificación histórica sin decisión se puede enviar sin crear una decisión ni anunciar un plazo.

En cada ciclo de procesamiento se recuperan decisiones existentes de 8A con notificación `SENT` y estado `WAITING_NOTIFICATION`, usando su `sent_at` original. Si su límite ya pasó, pueden rechazarse automáticamente en ese mismo ciclo. No se crean decisiones retroactivas, no se reenvían correos y no se modifican inspecciones históricas sin ciclo. Los estados terminales no se reactivan.

### Reloj, bloqueos y vencimientos

`DecisionDatabaseClock` consulta `SELECT clock_timestamp()` en PostgreSQL. A diferencia de `CURRENT_TIMESTAMP`, esta función refleja la hora real durante la ejecución, no el inicio de la transacción; véase la [documentación de fechas de PostgreSQL](https://www.postgresql.org/docs/current/functions-datetime.html#FUNCTIONS-DATETIME-CURRENT).

La solicitud manual adquiere primero `SELECT ... FOR UPDATE` sobre la decisión y **después** consulta el reloj PostgreSQL. Solo permite `ACCEPTED`/`REJECTED` si el estado sigue siendo `PENDING` y la hora efectiva es estrictamente anterior a `deadline_at`. Guarda esa misma muestra como `decided_at`. Dos solicitudes se serializan sobre la misma fila: la segunda observa el estado confirmado de la primera. Se aplican los [bloqueos de fila de PostgreSQL](https://www.postgresql.org/docs/current/explicit-locking.html#LOCKING-ROWS), no bloqueos en memoria del backend ni el reloj del navegador.

En el instante exacto del vencimiento o después, la solicitud materializa `AUTO_REJECTED`. El servicio devuelve un resultado normal para confirmar la transacción y solo entonces el controlador responde HTTP 409 con el estado actualizado. Así el rechazo automático no se revierte al devolver el conflicto. Los estados `ACCEPTED`, `REJECTED` y `AUTO_REJECTED` son terminales: ninguna operación manual ni programada los modifica.

`DecisionScheduler` usa su propio ejecutor `decisionTaskScheduler`, separado del ejecutor SMTP `notificationTaskScheduler`. Procesa recuperaciones y vencimientos en transacciones cortas independientes. Un fallo en la recuperación no impide intentar los vencimientos. No depende de React ni de `EMAIL_ALERTS_ENABLED`: con alertas desactivadas sigue resolviendo ciclos anteriores y recuperando pendientes tras reiniciar el backend.

Los vencimientos seleccionan únicamente `PENDING` con `deadline_at <=` hora PostgreSQL, ordenados por límite/UUID y con `FOR UPDATE SKIP LOCKED`. El índice parcial existente de 008 facilita esta consulta. Cada proceso reserva un lote distinto y vuelve a muestrear la hora después de los bloqueos para registrar la materialización real. `deadline_at` se conserva como instante efectivo del vencimiento; `decided_at` puede ser posterior por carga, reinicio o frecuencia del procesador. `WAITING_NOTIFICATION` nunca se rechaza por vencimiento antes de ser activado. Cada operación es condicional e idempotente y no envía correos adicionales.

| Variable | Propiedad | Valor predeterminado |
| --- | --- | --- |
| `DECISION_POLL_DELAY_MS` | `visionguard.decisions.poll-delay-ms` | `1000`; espera entre ciclos terminados y antes del primero, mínimo 100 ms |
| `DECISION_BATCH_SIZE` | `visionguard.decisions.batch-size` | `100`; máximo de filas por recuperación/vencimiento y ciclo, rango 1–1000 |

### Contratos actualizados

GET `/api/inspections/{uuid}/decision` conserva `availability` y `decision`, y añade `serverNow` en ISO-8601 UTC de PostgreSQL. La decisión incluye estado, duración capturada, `startedAt`, `deadlineAt`, `decidedAt`, identificadores y `createdAt`. `NOT_REQUIRED` y `NOT_REGISTERED` conservan `decision: null` y también incluyen `serverNow`. GET no crea ciclos ni materializa vencimientos: una decisión vencida puede seguir figurando como `PENDING` hasta la siguiente ejecución o solicitud manual.

POST `/api/inspections/{uuid}/decision` acepta exclusivamente:

```json
{"status":"ACCEPTED"}
```

También acepta `REJECTED`. No acepta estados automáticos ni datos temporales del cliente. Un éxito responde HTTP 200 con la misma estructura que GET:

```json
{
  "availability": "REGISTERED",
  "decision": {
    "id": "<UUID>", "inspectionId": "<UUID>", "notificationId": "<UUID>",
    "status": "ACCEPTED", "responseTimeoutSeconds": 60,
    "createdAt": "<fecha UTC>", "startedAt": "<fecha UTC>",
    "deadlineAt": "<fecha UTC>", "decidedAt": "<hora PostgreSQL de decisión>"
  },
  "serverNow": "<hora PostgreSQL>"
}
```

HTTP 409 para ciclo ausente, espera de notificación, estado terminal o vencimiento:

```json
{
  "code": "DECISION_CONFLICT",
  "message": "La decisión no está pendiente o su plazo ya venció.",
  "timestamp": "<hora PostgreSQL>",
  "current": {
    "availability": "REGISTERED",
    "decision": {
      "id": "<UUID>", "inspectionId": "<UUID>", "notificationId": "<UUID>",
      "status": "AUTO_REJECTED", "responseTimeoutSeconds": 60,
      "createdAt": "<fecha UTC>", "startedAt": "<fecha UTC>",
      "deadlineAt": "<fecha UTC>", "decidedAt": "<hora PostgreSQL de materialización>"
    },
    "serverNow": "<hora PostgreSQL>"
  }
}
```

Si no hay ciclo, `current` conserva `NOT_REQUIRED` o `NOT_REGISTERED` y decisión nula. Un UUID inválido devuelve HTTP 400/`INVALID_INSPECTION_ID`; inspección inexistente, HTTP 404/`INSPECTION_NOT_FOUND`; estado no permitido o ausente, HTTP 400/`INVALID_DECISION_STATUS`; JSON ilegible, HTTP 400/`INVALID_REQUEST_BODY`. Los endpoints responden con `Cache-Control: no-store`. La configuración GET/PUT de 8A se conserva sin cambios.

### Correo y TLS

El correo mantiene diseño, contenido original, asunto, PDF y botón «Ver inspección». Cuando existe decisión, HTML y texto plano añaden el plazo real capturado: «1 minuto», «5 minutos», «30 minutos», «1 hora», «24 horas» o «3 días», el aviso de rechazo automático y la instrucción de consultar la inspección. Explica que el plazo empieza cuando SMTP acepta la notificación; no inventa una fecha límite antes del envío ni añade botones de aceptación/rechazo. Para notificaciones sin decisión, no anuncia plazos. Los bytes, tipo MIME y nombre del PDF se conservan.

SMTP añade `mail.smtp.ssl.checkserveridentity=true`. Se conservan autenticación, STARTTLS obligatorio cuando está habilitado, timeouts y depuración desactivada. No se leen ni modifican credenciales privadas para implementar o probar la fase.

### Migración y permisos

008 permanece **intacta**, pues ya fue aplicada. La nueva [`sql/009_inspection_decision_transitions.sql`](sql/009_inspection_decision_transitions.sql) se debe revisar y ejecutar manualmente: añade `CHECK` para exigir `decided_at < deadline_at` en estados manuales, además de las restricciones de 008. No actualiza ni elimina registros. Si existieran registros manuales incompatibles, la validación fallaría y se requiere revisión del administrador, sin corregirlos automáticamente.

La migración conserva RLS y no crea permisos o políticas públicas. El rol JDBC ahora necesita `UPDATE` sobre `inspection_decisions` y la política privada de UPDATE correspondiente si no es propietario ni tiene BYPASSRLS, además de los permisos previos de SELECT/INSERT. El administrador debe verificarlo antes del despliegue. El esquema y datos reales no fueron modificados por las herramientas de desarrollo.

### Verificación y límites de pruebas

Las pruebas usan Java 21, H2 y servicios externos simulados. Cubren activación atómica, tokens, plazo capturado, fallos SMTP/PDF anteriores, aceptación/rechazo, límite exacto, 409 con rechazo persistido, terminales, recuperación 8A/reinicio, funcionamiento sin correo activo, hilo separado, reloj consultado después del bloqueo, competencia de solicitudes y procesadores, aviso MIME en los seis plazos, PDF intacto e identidad TLS. La consulta SQL del reloj se verifica expresamente; los relojes de las pruebas H2 son controlados.

Resultado de 8B: **401 pruebas correctas, sin fallos ni omisiones**, ejecutando la suite completa con Temurin **21.0.13.1** (34 pruebas nuevas sobre las 367 de 8A). `git diff --check` correcto. Maven utilizó ajustes y caché locales sin secretos en `target`, fuera del sandbox para evitar el fallo de acceso a JAR del compilador. No se ejecutaron pruebas de frontend porque no se modificó. 008 permanece intacta y `v0.4.0` sigue apuntando a `0781aa7`. No se ejecutó 009 en un servidor real ni se realizaron llamadas a SMTP, OpenRouter o Storage reales.

**Limitación:** no se ejecutaron pruebas contra PostgreSQL real. No hay binarios PostgreSQL disponibles y el motor Docker local no está iniciado. Las pruebas de bloqueo/concurrencia H2 son complementarias y **no verifican la semántica MVCC ni los bloqueos específicos de PostgreSQL**. No se utilizó Supabase ni se leyó configuración privada para suplir esa ausencia.

Antes de pasar a un uso real, verificar en un PostgreSQL local aislado: dos POST opuestos simultáneos (un éxito y un conflicto), una solicitud bloqueada hasta después del vencimiento (409 con AUTO_REJECTED), dos procesadores de vencimiento (una única transición), competencia entre POST y Scheduler y recuperación de ciclos 8A con `sent_at` original. Aplicar allí las migraciones manualmente y usar solo fixtures y credenciales de prueba de ese entorno. No apuntar esas pruebas al proyecto Supabase real.

### Continuación en 8C

Construir el contador de React a partir de `serverNow` y `deadlineAt`, sin tratar el reloj del navegador como autoridad. Añadir aceptación/rechazo mediante POST y gestionar HTTP 409 mostrando `current`, refrescar estados y presentar los terminales. No deducir recepción o lectura del correo a partir de `SENT`. Antes, revisar/aplicar 009 y verificar permisos y concurrencia PostgreSQL en el entorno aislado. Esta fase no implementa componentes React ni modifica el PDF.

## Fundamentos de decisiones · Fase 8A

Al cerrar 8A se añadió configuración global persistente y la creación/consulta de ciclos; las decisiones permanecían en `WAITING_NOTIFICATION` incluso después del envío. La sección 8B anterior documenta la activación, decisiones y vencimientos añadidos posteriormente. La configuración y creación atómica de 8A se conservan.

### Configuración y captura por inspección

`settings/AlertSettingsService` utiliza JDBC y el mismo datasource del outbox. Una fila global con `id = 1` guarda destinatario, plazo y fecha de actualización. Sin fila, GET devuelve el destinatario inicial de `EMAIL_TO` y **60 segundos**; la consulta no persiste nada. Tras el primer PUT válido, PostgreSQL prevalece sobre `EMAIL_TO`, incluso al reiniciar o cambiar/vaciar esa variable.

El destinatario debe ser una sola dirección válida (hasta 320 caracteres), sin nombre visible, grupos, destinatarios múltiples ni controles. Se recortan espacios exteriores. Los plazos admitidos son exactamente `60`, `300`, `1800`, `3600`, `86400` y `259200` segundos. Se rechazan valores fraccionarios, negativos, no permitidos, ausentes o fuera de rango. La operación PUT guarda ambos valores atómicamente y admite dos primeras escrituras concurrentes sin duplicar el singleton.

La validación SMTP de arranque sigue comprobando remitente, proveedor y tiempos; la validación del destinatario efectivo corresponde ahora al servicio de configuración. Si no hay configuración guardada y `EMAIL_TO` está vacío o no es válido, GET muestra ese valor inicial, pero no se permite crear un ciclo: `ALERT_SETTINGS_NOT_CONFIGURED`, HTTP 503. Se puede corregir con PUT sin cambiar credenciales SMTP. Ninguno de los nuevos endpoints devuelve contraseñas, servidor SMTP ni otras opciones privadas.

`NotificationOutbox.enqueue` sigue aplicando `NotificationPolicy` y solo continúa si las alertas están habilitadas. Lee destinatario y plazo juntos, inserta la notificación con ese destinatario y llama a `InspectionDecisionService.createWaiting` con su UUID. Este método exige una transacción existente. JPA y JDBC participan en la misma transacción: inspección, defectos, notificación y decisión se confirman o revierten juntos. Cada inspección conserva su propia copia del plazo y el destinatario queda en la notificación. Un cambio de configuración solo afecta a las creaciones posteriores; no actualiza ciclos o correos pendientes anteriores.

Las condiciones OR siguen siendo `DEFECTS_DETECTED`, `NOT_EVALUABLE` o gravedad `UNKNOWN`. La combinación de condiciones crea exactamente una notificación y una decisión. Una inspección `NO_VISIBLE_DEFECTS` con gravedad conocida no crea ciclo. Con alertas desactivadas no se consulta la configuración para crear inspecciones ni se crean ciclos automáticos. No se revisan datos anteriores para crearlos. Una notificación histórica pendiente puede enviarse normalmente sin que se le añada una decisión.

### Migración manual y estructura

Ejecutar manualmente [`sql/008_inspection_decisions.sql`](sql/008_inspection_decisions.sql), después de la migración 007 y antes de reanudar nuevas inspecciones con alertas habilitadas. Coordinar el despliegue deteniendo el backend mientras se instala el esquema. No hay ejecución automática ni cambios en `spring.jpa.hibernate.ddl-auto=none`.

| Tabla | Campos |
| --- | --- |
| `public.alert_settings` | `id smallint` PK limitado a 1, `recipient varchar(320)`, `response_timeout_seconds integer` predeterminado 60, `updated_at timestamptz` |
| `public.inspection_decisions` | `id uuid` PK, `inspection_id uuid` único con FK, `notification_id uuid` único, `status varchar(24)`, copia de `response_timeout_seconds integer`, `created_at`, `started_at`, `deadline_at`, `decided_at` como timestamps con zona horaria |

Todas las fechas se representan con `Instant` en Java. La FK compuesta `(notification_id, inspection_id)` impide asociar una notificación de otra inspección. Para soportarla, el script añade únicamente una restricción UNIQUE `(id, inspection_id)` a `inspection_notifications`: PostgreSQL exige esa clave compuesta referenciada. Este cambio es de esquema; no modifica registros. No altera `inspections` ni `defects`, no elimina datos y no añade filas iniciales ni ciclos históricos.

La base valida los cinco estados y los plazos permitidos. `WAITING_NOTIFICATION` exige fechas de inicio/límite/decisión nulas; `PENDING` exige inicio y límite sin decisión; los estados terminales `ACCEPTED`, `REJECTED` y `AUTO_REJECTED` exigen las tres fechas. El inicio no puede preceder a la creación; el límite debe ser inicio más el plazo capturado; la decisión no puede preceder al inicio y un rechazo automático no puede preceder al vencimiento. La aplicación de 8A solo inserta `WAITING_NOTIFICATION`: no expone operaciones que modifiquen estados. `DecisionStatus.isTerminal` identifica los tres estados terminales para la siguiente fase.

Los índices parciales por `(deadline_at, id)` para `PENDING` y por `(created_at, id)` para `WAITING_NOTIFICATION` preparan las búsquedas futuras. Las referencias no usan borrados en cascada.

Ambas tablas tienen RLS habilitado y revocación de acceso a `anon` y `authenticated`, sin políticas públicas. La migración debe ejecutarla el propietario/administrador con permisos DDL y de referencia a las tablas existentes. El rol JDBC necesita `USAGE` sobre `public`, `SELECT/INSERT/UPDATE` sobre `alert_settings` (el INSERT con ON CONFLICT también requiere esos permisos) y `SELECT/INSERT` sobre `inspection_decisions`, además de sus permisos actuales sobre inspecciones, defectos y outbox. Si no es propietario ni tiene `BYPASSRLS`, un administrador debe crear políticas exclusivamente para ese rol privado, con permisos de SELECT e INSERT/UPDATE según corresponda. No concederlas a `PUBLIC`, `anon` ni `authenticated`, ni desactivar RLS. No se requiere una secuencia: los UUID se generan en Java.

Antes de usar la versión, verificar manualmente las tablas, restricciones, índices, RLS y permisos con el rol JDBC correspondiente. H2 comprueba las definiciones de tablas y sus restricciones en las pruebas; RLS e índices parciales siguen requiriendo comprobación en PostgreSQL. Antes de la migración, las nuevas consultas que requieren estas tablas devolverán el error de acceso a datos existente; no se ignora un esquema incompleto.

### Contratos HTTP

GET y PUT `/api/settings/alerts` responden HTTP 200, JSON y `Cache-Control: no-store`. PUT reemplaza ambos valores de negocio; no es un PATCH. Cuerpo y respuesta:

```json
{"recipient":"responsable@example.com","responseTimeoutSeconds":60}
```

El correo del ejemplo solo ilustra el contrato; no se carga en la base ni se utiliza para enviar. Valores inválidos producen HTTP 400 con `INVALID_ALERT_SETTINGS`. JSON ausente, ilegible o de tipos incompatibles produce HTTP 400 con `INVALID_REQUEST_BODY`. Los errores mantienen `{code,message,timestamp}` y no incorporan contenido recibido ni secretos.

GET `/api/inspections/{uuid}/decision` responde HTTP 200, JSON y `Cache-Control: no-store`:

```json
{
  "availability": "REGISTERED",
  "decision": {
    "id": "<UUID de decisión>",
    "inspectionId": "<UUID de inspección>",
    "notificationId": "<UUID de notificación>",
    "status": "WAITING_NOTIFICATION",
    "responseTimeoutSeconds": 60,
    "createdAt": "<fecha ISO-8601 UTC>",
    "startedAt": null,
    "deadlineAt": null,
    "decidedAt": null
  }
}
```

| Resultado | Respuesta |
| --- | --- |
| Ciclo existente | `availability: REGISTERED`, objeto `decision` completo |
| Resultado de IA que no requiere decisión | `availability: NOT_REQUIRED`, `decision: null` |
| Inspección que cumple la política pero no tiene ciclo | `availability: NOT_REGISTERED`, `decision: null` |
| Inspección inexistente | HTTP 404, `INSPECTION_NOT_FOUND` |
| UUID inválido | HTTP 400, `INVALID_INSPECTION_ID` |

`NOT_REGISTERED` permite identificar inspecciones históricas sin ciclo y también las creadas con alertas desactivadas. No se afirma cuál de esas causas ocurrió: no hay metadatos históricos para distinguirlas. La clasificación usa el resultado original de IA y nunca crea registros al consultar. No existen endpoints para aceptar o rechazar.

### Pruebas y continuación en 8B

Las pruebas nuevas reutilizan el contexto JPA/JDBC del outbox con H2 y SMTP/PDF simulados. Cubren valores iniciales, persistencia, actualización concurrente, validación, captura inmutable de configuración, política OR, ausencia de ciclos, desactivación, unicidad, FK compuesta, fechas/estados, atomicidad y los tres endpoints. También comprueban que un correo nuevo enviado deja su decisión en `WAITING_NOTIFICATION` y que las notificaciones históricas siguen enviándose sin crear decisiones. Los estados futuros se prueban mediante fixtures SQL exclusivamente locales, sin implementar transiciones operativas.

Resultado de 8A: **367 pruebas de backend correctas, sin fallos ni omisiones**, con Temurin **21.0.13.1**; incluye 60 nuevas pruebas de integración de decisiones y la suite anterior de notificaciones. `git diff --check` correcto. Se invocó Maven desde la distribución local con ajustes sin secretos en `target/decisions-test-settings.xml` y dependencias de la caché local; fue necesario ejecutarlo fuera del sandbox por el fallo de permisos de Java al cerrar recursos JAR. No se ejecutaron pruebas de frontend porque no se modificó. No se consultaron credenciales privadas, no se ejecutó la migración en Supabase y no se realizaron llamadas ni envíos reales. La etiqueta `v0.4.0` se conserva en `0781aa7`.

Para continuar con 8B: enlazar la confirmación persistida `SENT`/`sent_at` con una transición atómica e idempotente `WAITING_NOTIFICATION → PENDING`, usando ese `sent_at` como inicio y la copia del plazo para calcular el límite. Recuperar también confirmaciones interrumpidas, sin activar plazos para notificaciones fallidas o inciertas ni generar ciclos retroactivos. Después implementar decisiones manuales y vencimientos con operaciones condicionales que impidan salir de estados terminales y resuelvan carreras entre acciones y Scheduler. No alterar el resultado preliminar original. Nada de ello se activa en 8A.

## Alertas automáticas · Fase 7

Desde la fase 8A, el destinatario y el plazo se resuelven en la configuración persistente descrita arriba; `EMAIL_TO` solo proporciona el destinatario inicial. El resto del envío y del formato de correo descrito en esta sección se conserva.

Spring Mail y su starter de pruebas ya estaban incluidos; no se añaden dependencias. La implementación usa `JavaMailSender` y `MimeMessageHelper`, según la [documentación oficial de Spring](https://docs.spring.io/spring-framework/reference/integration/email.html).

### Arquitectura y flujo

1. `InspectionPersistenceService.save` guarda inspección y defectos con JPA. Dentro de la misma transacción, `NotificationOutbox.enqueue` escribe el pendiente mediante `JdbcTemplate`, usando el mismo datasource y `JpaTransactionManager`. Un fallo de escritura revierte el conjunto; nunca queda una alerta de una inspección no confirmada.
2. `NotificationPolicy` aplica OR: `DEFECTS_DETECTED`, `NOT_EVALUABLE` o gravedad `UNKNOWN`. La unicidad de `inspection_id` permite una única alerta inicial aunque coincidan condiciones. Una caja puede tener varias inspecciones, cada una con su UUID.
3. `NotificationWorker` usa Spring Scheduler, separado de la petición de análisis. Reserva un pendiente en una transacción corta mediante UPDATE condicional y un token UUID. Dos procesos pueden seleccionar el mismo candidato; solo uno consigue cambiarlo a `SENDING` y procesarlo.
4. Fuera de transacción, reutiliza `InspectionReportService.generate` y consulta el detalle guardado. La consulta de datos abre y cierra su propia transacción. Storage privado y PDFBox conservan su comportamiento. No se llama a OpenRouter ni se guardan archivos PDF adicionales.
5. `NotificationMailService` construye MIME multipart con alternativas texto plano y HTML, adjunta los bytes `application/pdf` y conserva exactamente el nombre seguro del generador. Si falla el PDF, no prepara ni envía un correo incompleto.
6. Antes de SMTP se comprueba y renueva la reserva en otra transacción corta. El envío usa `Propagation.NEVER`. Tras la aceptación SMTP, una nueva transacción guarda `SENT` y `sent_at`. Las consultas de historial, detalle, estado o PDF nunca crean pendientes.

No se revisan inspecciones anteriores para crear alertas. Desactivar alertas detiene creación y procesamiento; los pendientes existentes permanecen y se procesarán al reactivar. Los estados existentes siguen siendo consultables al desactivar. Antes de instalar la tabla, el endpoint devuelve `NONE` para inspecciones existentes con alertas desactivadas.

### Migración manual de Supabase

Archivo: [`sql/007_inspection_notifications.sql`](sql/007_inspection_notifications.sql).

Mantener `EMAIL_ALERTS_ENABLED=false`. Abrir el editor SQL de Supabase con el proyecto correcto, revisar el script completo y ejecutarlo manualmente como administrador. El script crea exclusivamente `public.inspection_notifications`, con UUID, referencia sin borrado en cascada, destinatario, estados, fechas, intentos, código de error, próxima ejecución y token. Incluye UNIQUE por inspección, restricciones de coherencia e índices para pendientes, reintentos y reservas vencidas. No modifica `inspections`, `defects` ni registros existentes. No se integra en el arranque; `spring.jpa.hibernate.ddl-auto=none` se conserva.

RLS permanece habilitado, sin políticas públicas. Se revocan permisos a `anon` y `authenticated`. La conexión JDBC privada debe usar un rol con acceso a la tabla: el rol administrativo del backend actual o un rol al que el administrador conceda permisos y una política exclusiva. Si el rol restringido no ve/escribe filas, no activar alertas hasta corregir sus permisos; no desactivar RLS ni añadir políticas públicas.

Comprobaciones manuales antes de activar:

```sql
select relrowsecurity from pg_class
where oid = 'public.inspection_notifications'::regclass;
select indexname from pg_indexes
where schemaname = 'public' and tablename = 'inspection_notifications';
select policyname, roles from pg_policies
where schemaname = 'public' and tablename = 'inspection_notifications';
```

La primera consulta debe devolver `true`; no deben existir políticas públicas permisivas. Verificar también el acceso con el rol de ejecución mediante una sesión privada administrada. No hay migraciones ni consultas a Supabase ejecutadas por las pruebas automatizadas.

### Configuración

Todas las propiedades viven bajo `visionguard.alerts`. `application.properties` proporciona los siguientes enlaces a variables. Los valores sensibles solo se establecen en el entorno del proceso o en configuraciones privadas de ejecución; no versionar valores reales. Spring no carga archivos `.env` automáticamente.

| Variable | Propiedad relativa | Predeterminado / finalidad |
| --- | --- | --- |
| `EMAIL_ALERTS_ENABLED` | `enabled` | `false`; activar solo tras migración y revisión SMTP |
| `EMAIL_FROM` | `from` | Vacío; dirección autorizada por el proveedor |
| `EMAIL_TO` | `to` | Vacío; destinatario inicial mientras no exista configuración persistida |
| `EMAIL_SENDER_NAME` | `sender-name` | `VisionGuard` |
| `FRONTEND_BASE_URL` | `frontend-base-url` | `http://localhost:5173` |
| `SMTP_HOST` | `smtp.host` | Vacío; servidor del proveedor |
| `SMTP_PORT` | `smtp.port` | `587`; puerto STARTTLS del proveedor |
| `SMTP_USERNAME` | `smtp.username` | Vacío; requerido si hay autenticación |
| `SMTP_PASSWORD` | `smtp.password` | Vacío; secreto requerido si hay autenticación |
| `SMTP_AUTH` | `smtp.auth` | `true` |
| `SMTP_STARTTLS` | `smtp.starttls` | `true`; cuando se activa también exige STARTTLS |
| `SMTP_CONNECTION_TIMEOUT_MS` | `smtp.connection-timeout-ms` | `5000` |
| `SMTP_READ_TIMEOUT_MS` | `smtp.read-timeout-ms` | `10000` |
| `SMTP_WRITE_TIMEOUT_MS` | `smtp.write-timeout-ms` | `10000` |
| `EMAIL_POLL_DELAY_MS` | `poll-delay-ms` | `10000`; espera entre lotes y antes del primer lote |
| `EMAIL_BATCH_SIZE` | `batch-size` | `10`; máximo 100 por ciclo |
| `EMAIL_MAX_ATTEMPTS` | `max-attempts` | `3`; incluye el primer intento, máximo 10 |
| `EMAIL_RETRY_DELAY_SECONDS` | `retry-delay-seconds` | `60`; espera multiplicada por el número de intento fallido |
| `EMAIL_LEASE_SECONDS` | `lease-seconds` | `600`; al menos 60 y superior a la suma de los timeouts SMTP |

Con alertas activas, el arranque valida remitente sin caracteres de control, host, puerto, credenciales cuando corresponda, URL HTTP(S) sin usuario/contraseña/query/fragmento y límites positivos. Desde 8A, el destinatario efectivo se valida al crear el ciclo, después de resolver la configuración persistente. No prueba la conexión ni envía mensajes al arrancar. La validación propia no incorpora valores ni causas con secretos. Mantener los tiempos configurados por debajo de la reserva. SMTP usa las opciones estándar de Jakarta Mail y no depende de una API específica del proveedor. Para un servidor de captura local se puede desactivar autenticación y STARTTLS, solo en la configuración privada de prueba correspondiente.

El enlace apunta a la ruta real de React: `{FRONTEND_BASE_URL}/inspecciones/{UUID}`. Admite una ruta base y elimina barras finales. Una URL `localhost` solo permite acceder desde el equipo correspondiente; desde otro equipo apunta a ese otro equipo. Esta fase no publica la aplicación ni añade autenticación.

### Diseño y contenido

HTML español con tablas compatibles con correo y CSS inline: encabezado `#0F172A`, botón `#2563EB`, fondo blanco, rojo para defectos de gravedad alta y ámbar para no evaluables o gravedad desconocida. Sin JavaScript, fuentes externas ni imágenes remotas. Todo texto dinámico se escapa en HTML y se eliminan controles del identificador usado en el asunto.

Incluye identidad, caja, fecha/hora con zona del reporte, estado preliminar, gravedad, cantidad real de defectos, tipos sin duplicados, descripción, botón «Ver inspección», PDF, pie «Evaluación preliminar asistida por IA» e indicación de notificación automática. Explica la necesidad de revisión humana. Con lista vacía indica «Ninguno registrado», incluso cuando no pudo evaluarse; no inventa hallazgos. `Auto-Submitted: auto-generated` identifica el mensaje automático.

Prioridad de asuntos: `[VisionGuard] Defectos detectados — {boxId}`; después `[VisionGuard] Inspección no evaluable — {boxId}`; en los demás casos `[VisionGuard] Gravedad desconocida — {boxId}`. La gravedad desconocida también queda explícita en el cuerpo cuando coincide con otro estado.

### Fallos, reintentos y recuperación

| Estado | Significado |
| --- | --- |
| `PENDING` | En espera del procesador |
| `SENDING` | Reserva exclusiva durante preparación y envío |
| `SENT` | JavaMailSender confirmó aceptación SMTP; `sent_at` queda persistido |
| `FAILED` | Fallo conocido; reintento solo si `next_attempt_at` tiene valor |
| `UNCERTAIN` | Puede haberse enviado; sin reintentos automáticos y sin `sent_at` |

Solo se reintentan automáticamente errores de PDF representados por HTTP 429/5xx y fallos inequívocos de establecimiento de conexión SMTP (conexión rechazada o DNS). Los intentos se limitan y espacian persistentemente. Fallos de autenticación o construcción del mensaje son terminales. Timeouts SMTP, desconexiones y otros resultados no inequívocos son `UNCERTAIN`. La clasificación es conservadora: algunos rechazos conocidos del proveedor también exigirán revisión manual.

Tras un reinicio, el siguiente ciclo recupera las reservas `SENDING` más antiguas que `EMAIL_LEASE_SECONDS` como `UNCERTAIN`, incluso si la interrupción pudo ser anterior al envío. No recupera reservas recientes para evitar interferir con otro backend activo. Los tokens impiden autorizar o finalizar trabajos que ya perdieron su reserva. Si SMTP aceptó pero falló la confirmación en BD, se aplica la misma recuperación; no se promete entrega exactamente una vez. Un fallo de notificación posterior al guardado nunca modifica ni invalida la inspección.

Los errores persistidos son códigos cerrados (`PDF_TEMPORARY`, `PDF_FAILED`, `MESSAGE_FAILED`, `SMTP_CONNECT_FAILED`, `SMTP_AUTH_FAILED`, `SMTP_UNCERTAIN`, `INTERRUPTED`). Los logs propios solo registran UUID, estados/códigos y resultados; no se guardan mensajes de proveedores, direcciones, credenciales ni trazas. La tabla conserva el destinatario necesario para enviar el pendiente y permanece privada.

Para un reintento manual, detener primero todos los procesadores, consultar la fila y revisar los registros del proveedor. No devolver ciegamente un `UNCERTAIN` a `PENDING`: podría duplicar el correo. Si un administrador confirma que no se aceptó el envío y autoriza reintentarlo, debe actualizar exclusivamente la fila revisada a `PENDING`, limpiar token/error/próxima ejecución y conservar el historial de intentos y fechas para auditoría. No hay endpoint de reenvío ni pantalla de administración en esta fase.

### Estado en React y siguiente fase

`GET /api/inspections/{uuid}/notification` devuelve únicamente `{ status, sentAt }` con `Cache-Control: no-store`; `NONE` significa sin notificación. Mantiene los errores existentes para UUID inválido o inspección inexistente. No expone destinatarios ni información SMTP.

El detalle muestra «Pendiente», «Enviando», «Correo enviado», «Error de envío», «Envío incierto» o «Sin notificación», con fecha local cuando existe. Consulta cada 10 segundos mientras está pendiente/enviando/con error, ofrece actualización manual y cancela solicitudes al desmontar. Un fallo de esta consulta no oculta la inspección. Conserva las superficies y colores de los temas claro y oscuro. «Correo enviado» aclara que no confirma recepción ni lectura.

`sent_at` se reserva para la futura fase de decisiones: solo una aceptación SMTP confirmada podrá iniciar su plazo. No se implementan temporizadores, plazos, aceptación, rechazo, vencimientos ni cambios del estado preliminar. No hay confirmaciones de entrega, lectura o rebotes. La apariencia se deberá verificar manualmente en los clientes de correo elegidos.

### Pruebas y primer envío real

Las pruebas usan contextos aislados, H2 y `JavaMailSender` simulado; no arrancan un servidor SMTP ni entregan mensajes. Cubren reglas OR, desactivación/configuración, MIME y PDF válido, escape, enlaces, atomicidad JPA/JDBC, unicidad, trabajadores concurrentes, reintentos acotados, recuperación, resultados inciertos, conservación de la inspección, transacciones cerradas antes de PDF/SMTP y consulta del estado en React. H2 ejecuta la definición real de la tabla; RLS y los índices parciales requieren verificación manual en PostgreSQL. Los tests existentes del reporte siguen comprobando Storage y PDF sin transacciones abiertas.

Ejecutar backend con Java 21: `mvn test` o `./mvnw.cmd test`. En frontend: `npm run build`, `npm run lint`, `npm test`. Las pruebas no requieren secretos reales. El contexto completo de pruebas fuerza alertas desactivadas.

Resultado verificado de esta fase: backend completo, **307 pruebas correctas**, sin fallos ni omisiones, con Temurin 21.0.13.1 (45 pruebas nuevas de notificaciones); frontend, **96 pruebas correctas en 8 archivos**, y `npm run build` / `npm run lint` correctos. También se verificó `git diff --check`. Para evitar problemas del wrapper y permisos Java del entorno Windows se invocó Maven de la caché instalada, con una copia de dependencias y ajustes sin secretos en `target/email-*`; estos artefactos están ignorados por Git. No se cambió el POM ni la versión Java. No se verificaron entregas reales ni se ejecutó el SQL en Supabase.

Para el primer envío real, en este orden:

1. Mantener alertas desactivadas y ejecutar/verificar manualmente el SQL y los permisos del rol JDBC.
2. Elegir proveedor SMTP, validar el remitente autorizado y confirmar host, puerto STARTTLS, autenticación y credencial. Configurarlos solo en el entorno privado. Revisar también destinatario y URL base accesible desde el equipo que abrirá el enlace.
3. Si se desea validar la integración antes, usar un servidor de captura SMTP local sin entrega externa. La aplicación no realiza una prueba de conexión al inicio.
4. Cuando se autorice manualmente el envío real, activar `EMAIL_ALERTS_ENABLED=true` y reiniciar. Inspeccionar cualquier pendiente preexistente antes de reactivar un entorno que ya utilizó alertas.
5. Crear una nueva inspección real que cumpla una condición. Esperar el ciclo programado, consultar su estado y revisar el correo, las dos alternativas, el PDF y el botón de detalle. Una inspección sin defectos y gravedad conocida no debe crear alerta.
6. Confirmar `SENT` y `sent_at` en la tabla. Revisar el proveedor si el estado es fallido o incierto; no inferir entrega o lectura a partir de `SENT`.

La implementación automatizada no ejecuta esta migración, no consulta secretos privados y no realiza el primer envío real.

## Arquitectura

- `service/InspectionReportService`: consulta una inspección guardada, recupera su fotografía privada y devuelve `InspectionReport(byte[] bytes, String filename)`. No usa OpenRouter, no escribe PDF en disco y no altera la inspección.
- `report/InspectionPdfRenderer`: genera el documento con Apache PDFBox 3.0.8, en memoria. Es independiente de HTTP y no accede a la base de datos ni a proveedores externos.
- `report/PdfReportDocument`: maquetación A4 vertical, medición de texto, salto de página, división de filas largas, repetición del encabezado de tabla y numeración final de páginas.
- `report/ReportLabels`: traducciones y colores de estados, gravedad y tipos de defecto.
- `report/ReportSettings`: zona horaria configurable, predeterminada a `America/Mexico_City`.
- `controller/InspectionReportController`: valida el UUID y expone la descarga.
- `dto/InspectionReport`: documento efímero y nombre de archivo, reutilizables para futuros adjuntos.
- `resources/fonts`: Noto Sans Regular/Bold, SIL OFL 1.1 y procedencia con hashes.

PDFBox 3.0.8 es la versión estable de la línea 3.0 consultada en la [página oficial de Apache](https://pdfbox.apache.org/download). Java se mantiene en 21. No se añadieron librerías de gráficos ni servicios PDF externos: la gráfica de defectos se dibuja con vectores PDF.

La consulta `InspectionQueryService.detail` termina su transacción y materializa todos los resultados en un DTO antes de volver al servicio de informes. `generate` usa `Propagation.NEVER`: rechaza la llamada si ya existe una transacción externa. Así no se mantiene una transacción PostgreSQL abierta durante Storage o la generación. Una prueba de integración con JPA/H2 comprueba este límite en tiempo de ejecución.

## Contrato HTTP

```http
GET /api/inspections/{uuid}/report
Accept: application/pdf, application/json
```

Respuesta correcta:

```http
HTTP/1.1 200 OK
Content-Type: application/pdf
Content-Disposition: attachment; filename="VisionGuard_CAJA_2026-12-04_uuid-completo.pdf"
Cache-Control: no-store
X-Content-Type-Options: nosniff
Content-Length: ...
```

El nombre contiene la caja normalizada a ASCII seguro (máximo 40 caracteres), la fecha de inspección en la zona del informe y el UUID completo para distinguir inspecciones de una misma caja. No contiene rutas, saltos de línea ni contenido de proveedores. Los cinco endpoints existentes se conservan.

Los errores mantienen `{ code, message, timestamp }` en JSON, incluso cuando se solicita únicamente PDF:

| Caso | Resultado |
| --- | --- |
| UUID mal formado | 400, `INVALID_INSPECTION_ID` |
| Inspección inexistente | 404, `INSPECTION_NOT_FOUND` |
| Error de consulta | 503, `INSPECTION_QUERY_ERROR` |
| Fotografía asociada que no se puede recuperar o incorporar | `REPORT_IMAGE_UNAVAILABLE`; 502 para objeto inexistente o imagen inválida, o estado controlado del proveedor para indisponibilidad, timeout o límite de solicitudes |
| Fallo al generar PDF | 500, `REPORT_GENERATION_ERROR` |

Los mensajes no incluyen rutas internas, cuerpos de proveedores ni credenciales. Un error al recuperar una foto asociada impide la descarga, con un mensaje que distingue ese fallo de una inspección antigua que nunca tuvo foto. No se entrega un PDF incompleto como si la evidencia hubiese estado disponible.

## Documento

El informe siempre tiene fondo blanco y no depende del tema de React. Incluye caja, UUID completo, fechas, zona horaria, modelo registrado, estado preliminar, gravedad, fotografía original sin anotaciones, descripción, total de defectos, hallazgos individuales, distribución por tipo, recomendaciones y limitaciones de IA.

Las fechas se muestran como `dd/MM/aaaa HH:mm:ss`, con la zona indicada. La fecha de inspección procede del registro y la fecha de generación del `Clock` de la aplicación. No se infiere ni se modifica `UNKNOWN`: se traduce a «No determinada».

Sin defectos, se omiten tabla y gráfica vacías. En una inspección no evaluable se presenta el motivo registrado y se mantienen sus recomendaciones; cualquier hallazgo guardado se conserva. Los registros sin `imagePath` tienen un indicador discreto de fotografía no asociada. Las ubicaciones son exclusivamente textuales.

Los textos se ajustan por el ancho real de la fuente, incluidos identificadores largos sin espacios. Las filas pueden continuar en otras páginas y repiten sus encabezados. Se incrustan fuentes Noto Sans con su licencia. Los glifos no incluidos —por ejemplo algunos emojis o ideogramas— se conservan como códigos `[U+XXXX]` con una nota explícita; no se promete cobertura tipográfica de todo Unicode ni composición avanzada de todos los sistemas de escritura.

## Configuración de zona

No es necesario modificar configuraciones existentes. Puede indicarse una zona IANA mediante la propiedad pública:

```text
visionguard.reports.zone=America/Mexico_City
```

O con la variable de entorno `VISIONGUARD_REPORTS_ZONE`. Esta configuración no contiene secretos. Una zona inválida impide el arranque, en lugar de producir fechas engañosas.

## Reutilización del PDF desde notificaciones

El procesador de correo de la fase 7 llama al generador fuera de una transacción:

```java
InspectionReport report = inspectionReportService.generate(inspectionId);
byte[] attachment = report.bytes();
String attachmentName = report.filename();
```

La generación no depende de una respuesta HTTP. El correo de la fase 7 reutiliza estos bytes y el nombre de archivo después de confirmar la persistencia, manteniendo SMTP separado de la transacción de datos. Los plazos y las decisiones siguen pendientes.

## Pruebas y verificación del PDF · Fase 6

Resultado registrado en la fase 6 con Temurin **21.0.13.1**, usando ajustes Maven aislados y H2/servicios externos simulados: **243 pruebas aprobadas** (217 existentes y 26 nuevas). El resultado completo actual, con alertas, aparece en la sección de fase 7 anterior.

Las nuevas pruebas cubren PDF válido, metadatos, A4, fuentes incrustadas, fechas, todos los estados y gravedad desconocida, fotografías ausentes, JPG/PNG, Unicode, textos largos y múltiples páginas, encabezados repetidos, límites de texto, errores de almacenamiento/generación, UUID inexistente, nombres y encabezados HTTP, y ausencia de transacción durante Storage y renderizado.

Para ejecutar en PowerShell con Java 21 ya instalado:

```powershell
$env:JAVA_HOME = 'C:/Users/Lenovo/.jdks/temurin-21.0.13.1'
.\mvnw.cmd test
```

Durante esta implementación se usó además `-s target/report-test-settings.xml`, con ajustes vacíos de Maven, para no leer configuraciones privadas. No se usó el Java 27 predeterminado del equipo.

Se rasterizaron y revisaron visualmente las dos páginas de un PDF de prueba. Los artefactos opcionales de revisión se generan solo con `-Dvisionguard.report.preview=true` en `target/report-preview`, nunca desde el endpoint. No se ejecutaron análisis reales con OpenRouter ni se verificó una descarga de datos reales en navegador.

Verificación manual recomendada: descargar un informe desde resultados, historial, detalle y Reportes; abrirlo con un lector PDF; comprobar estados, fotografía, fechas, nombres, acentos, recomendaciones y paginación. Probar también una inspección antigua sin foto y un fallo controlado de recuperación. El frontend conserva los temas y los demás filtros.
