# VisionGuard

**Plataforma de inspección visual de calidad asistida por inteligencia artificial**

VisionGuard centraliza la revisión visual de cajas de cartón y cables USB a partir de fotografías. Permite registrar hallazgos preliminares, consultar su historial, gestionar decisiones de calidad y generar reportes, con un asistente que consulta inspecciones y documentación técnica.

Su objetivo es facilitar la trazabilidad y la revisión humana mediante una aplicación de pila completa que integra servicios de IA. La última versión funcional etiquetada es **`v0.8.0`**.

## Características principales

| Funcionalidad | Alcance implementado |
| --- | --- |
| Inspección visual | Carga de una fotografía JPG o PNG por inspección, con selección de caja de cartón (`BOX`) o cable USB (`USB_CABLE`). Valida formato, contenido, tamaño y dimensiones antes del análisis. |
| Clasificación de defectos | Categorías específicas por producto, gravedad estimada, ubicación textual aproximada, descripción y recomendaciones en español. Valida la respuesta estructurada de IA antes de guardarla. |
| Dashboard interactivo | Indicadores, distribución de defectos y gravedad, evolución temporal e inspecciones recientes; filtros por producto y fechas. Interfaz adaptable con temas claro y oscuro. |
| Historial y trazabilidad | Búsqueda exacta por identificador, filtros de producto, estado, gravedad y fechas, paginación y detalle con fotografía, UUID, modelo registrado y decisión. Un producto puede inspeccionarse varias veces. |
| Decisiones de calidad | Aceptación o rechazo manual dentro del plazo y rechazo automático al vencer. El backend conserva el estado y calcula los vencimientos con el reloj de PostgreSQL. |
| Notificaciones por correo | Alertas configurables para defectos detectados, inspecciones no evaluables o gravedad desconocida; incluyen enlace al detalle y PDF individual. Cola persistente, reintentos acotados y seguimiento de fallos o envíos inciertos. |
| PDF individual | Informe de una inspección guardada con fotografía, hallazgos, recomendaciones y estado de decisión. Disponible desde resultados, historial y detalle. |
| PDF consolidado | Resumen de inspecciones y decisiones por producto o ambos productos; todo el historial, últimos 30 días o rango personalizado. Gráficas y tabla detallada opcionales. |
| Documentos técnicos | Carga de PDF con texto extraíble, catálogo paginado, consulta del original, clasificación por producto, reintento, reindexación y eliminación. Requiere habilitar RAG. |
| Asistente de IA | Consultas en lenguaje natural sobre inspecciones, defectos, decisiones, periodos y comparaciones entre productos, con métricas, gráficas y enlaces a registros según la consulta. Es de solo lectura. |
| RAG y referencias | Recuperación semántica de pasajes de manuales compatibles con el producto, referencias al documento y páginas, y consultas híbridas que combinan evidencia documental con registros de inspección. |

### Productos y resultados de inspección

| Perfil | Defectos contemplados |
| --- | --- |
| `BOX` · Cajas de cartón | Abolladuras (`DENT`), roturas (`TEAR`), deformaciones (`DEFORMATION`), embalaje abierto (`OPEN_PACKAGING`) y problemas visibles de etiquetado (`LABEL_ISSUE`). |
| `USB_CABLE` · Cables USB | Aislamiento dañado (`INSULATION_DAMAGE`), conductores expuestos (`EXPOSED_WIRES`), conector dañado (`CONNECTOR_DAMAGE`), unión cable-conector dañada (`STRAIN_RELIEF_DAMAGE`), corrosión visible (`VISIBLE_CORROSION`) y cable cortado (`CABLE_CUT`). |

El perfil USB contempla USB-A, USB-C y micro-USB sin selector de variante. Cada perfil utiliza instrucciones y categorías propias; el tipo de producto queda fijado al guardar la inspección. El contrato conserva `boxId` como identificador por compatibilidad y expone también su alias `productId`.

El análisis devuelve uno de tres estados: **sin defectos visibles** (`NO_VISIBLE_DEFECTS`), **con defectos** (`DEFECTS_DETECTED`) o **no evaluable** (`NOT_EVALUABLE`). La gravedad utiliza `NONE`, `LOW`, `MEDIUM`, `HIGH` o `UNKNOWN`. Estos resultados preliminares se conservan separados de la decisión de calidad: no observar defectos no equivale a aceptar el producto.

Cuando las alertas están habilitadas y corresponde crear un ciclo, la decisión espera la confirmación de aceptación SMTP antes de iniciar su plazo. Después pasa a pendiente y puede terminar como aceptada, rechazada manualmente o rechazada por vencimiento. La configuración permite elegir destinatario y plazos de 1 minuto, 5 minutos, 30 minutos, 1 hora, 24 horas o 3 días para nuevas inspecciones. Un envío fallido o incierto no inicia el plazo; la aceptación SMTP no confirma recepción ni lectura del correo.

## Tecnologías

Las versiones del frontend proceden de [`package-lock.json`](frontend/package-lock.json); las del backend, de [`pom.xml`](backend/pom.xml) y del [Maven Wrapper](backend/.mvn/wrapper/maven-wrapper.properties).

| Componente | Tecnologías y versiones verificadas |
| --- | --- |
| Frontend | React y React DOM **19.3.1**, TypeScript **6.0.3**, Vite **8.4.1**, React Router DOM **7.18.7**. |
| Interfaz y gráficas | Tailwind CSS **4.3.5**, Recharts **3.11.3**, Lucide React **1.87.0** y CSS propio. |
| Backend | Java **21**, Spring Boot **4.2.0**, Spring MVC, Spring Data JPA, JDBC, Bean Validation y Spring Mail. Maven **3.10.2** mediante Wrapper **3.3.4**. |
| Base de datos | PostgreSQL en Supabase; acceso privado mediante JDBC/JPA. La versión del servidor no está fijada en el repositorio; la del controlador JDBC la administra Spring Boot. |
| Almacenamiento | Supabase Storage mediante su API HTTP desde el backend; fotografías y PDF originales en buckets privados. Sin SDK de Supabase en el frontend. |
| Inteligencia artificial | OpenRouter mediante `RestClient`: análisis visual y traducción de preguntas a planes estructurados. Modelo solicitado por defecto: `openrouter/free`; el modelo concreto resuelto puede variar. |
| RAG y embeddings | PostgreSQL con **pgvector**, sin versión fijada de la extensión. Embeddings vía OpenRouter con `openai/text-embedding-3-small` y **1536 dimensiones** por defecto. |
| Generación y lectura de PDF | Apache PDFBox **3.0.8**, con fuentes Noto Sans incluidas y licencia SIL OFL. |
| Pruebas del frontend | Vitest **5.1.2**, Testing Library React **16.3.3**, jest-dom **8.0.0**, user-event **14.6.14** y jsdom **31.0.1**. |
| Pruebas del backend | JUnit Jupiter, Mockito, pruebas de Spring y H2; versiones administradas por Spring Boot. |
| Calidad de código | ESLint **10.16.0**, Prettier **3.10.2** y TypeScript en modo estricto. |

## Arquitectura

```mermaid
flowchart LR
    UI["Frontend React / Vite"] <-->|"HTTP /api"| API

    subgraph Backend["Backend Spring Boot"]
        API["API REST y servicios de inspección / asistente"]
        RAG["Gestión documental y recuperación RAG"]
        PDF["Servicios PDF / PDFBox"]
        JOBS["Procesadores de correo y decisiones"]
        API --> RAG
        API --> PDF
        JOBS --> PDF
    end

    DB[("PostgreSQL / Supabase + pgvector")]
    STORAGE["Supabase Storage privado"]
    AI["OpenRouter: visión, interpretación, embeddings y respaldo documental"]
    SMTP["Servidor SMTP"]

    API <-->|"JPA / JDBC"| DB
    API <--> STORAGE
    API --> AI
    RAG <--> DB
    RAG <--> STORAGE
    RAG --> AI
    PDF --> DB
    PDF -->|"Fotografía del informe individual"| STORAGE
    JOBS <--> DB
    JOBS --> SMTP
```

El navegador utiliza la API del backend y no recibe claves de los proveedores. En desarrollo, Vite redirige `/api` al backend local. Las inspecciones validan la imagen, consultan OpenRouter, guardan la fotografía en Storage y persisten inspección y defectos; cuando corresponde, la notificación y el ciclo de decisión se crean en la misma transacción de datos. Las llamadas externas de análisis, Storage, PDF y SMTP se realizan fuera de las transacciones de persistencia correspondientes.

El asistente transforma la pregunta en un plan validado. Las consultas sobre registros usan plantillas SQL parametrizadas y respuestas construidas con los datos obtenidos; el modelo no ejecuta SQL libre ni modifica decisiones.

### Flujo documental RAG

1. PDFBox valida el PDF y extrae texto por página; se comprueba duplicidad mediante SHA-256 y se crean fragmentos con solapamiento.
2. El original se conserva en Storage y los fragmentos y embeddings se guardan en PostgreSQL. Solo los documentos completamente indexados quedan disponibles para recuperación.
3. La pregunta se convierte en un embedding y pgvector realiza una búsqueda exacta por similitud coseno, filtrando estado, modelo, dimensiones y clasificación documental.
4. El modelo selecciona pasajes recuperados y una segunda llamada evalúa su respaldo. El backend construye las referencias con texto y metadatos del índice; si no encuentra evidencia suficiente, lo indica sin presentar fuentes como respaldo.

Los documentos se clasifican como `BOX`, `USB_CABLE` o `GENERAL`. Las consultas de un producto recuperan sus manuales y los generales; sin un producto definido, el alcance documental se limita a `GENERAL`. Las consultas híbridas combinan estadísticas de inspección con referencias documentales, sin declarar automáticamente cumplimiento o incumplimiento.

Los PDF se generan en memoria a partir de registros guardados, sin volver a analizar fotografías. El individual recupera la fotografía asociada; si existe una referencia pero la imagen no está disponible, informa del fallo. El consolidado consulta una instantánea de lectura consistente y admite hasta **10 000 inspecciones y 50 000 defectos**; al superar esos límites solicita acotar el rango. Sus periodos se interpretan en `America/Mexico_City`.

### Organización del repositorio

```text
backend/
  src/main/java/com/visionguard/backend/
    controller/          API de inspecciones, reportes y configuración
    service/             Análisis, persistencia e integración con proveedores
    entity/ repository/  Modelo persistente y consultas JPA
    product/             Perfiles BOX y USB_CABLE
    decision/            Ciclo de decisiones y vencimientos
    notification/        Cola persistente y envío SMTP
    assistant/           Interpretación y consultas de solo lectura
    knowledge/           Gestión de PDF, embeddings y RAG
    report/ settings/    Renderizado PDF y configuración de negocio
    dto/                 Contratos de datos
  src/main/resources/    Configuración, esquema JSON y fuentes PDF
  src/test/              Pruebas y esquemas aislados de prueba
  sql/                   Migraciones manuales 007 a 011
frontend/
  src/pages/             Pantallas de la aplicación
  src/components/        Componentes compartidos
  src/services/          Clientes HTTP y descargas
  src/hooks/             Consultas, decisiones, tema y estado compartido
  src/types/ src/utils/  Contratos, validaciones y funciones auxiliares
  src/test/              Preparación y datos de prueba
```

## Capturas de pantalla

Recorrido visual por VisionGuard en un entorno local. Las cifras y los estados corresponden al momento de cada captura. Selecciona una imagen para verla en su tamaño original.

### Dashboard

Vista general de las inspecciones, con filtros por producto y periodo, indicadores de resultados preliminares y gráficas de evolución, tipos de defecto y gravedad estimada.

<p align="center">
  <a href="docs/screenshots/01-dashboard1.png"><img src="docs/screenshots/01-dashboard1.png" alt="Dashboard de VisionGuard: filtros e indicadores de inspecciones y defectos" width="900"></a>
</p>

<p align="center">
  <a href="docs/screenshots/01-dashboard2.png"><img src="docs/screenshots/01-dashboard2.png" alt="Dashboard de VisionGuard: evolución temporal y distribución por tipo de defecto y gravedad" width="900"></a>
</p>

### Nueva inspección

Registro del tipo e identificador del producto y carga de su fotografía para el análisis visual asistido por IA. La vista incluye recomendaciones de captura y los límites de la evaluación preliminar.

<p align="center">
  <a href="docs/screenshots/02-nueva-inspeccion.png"><img src="docs/screenshots/02-nueva-inspeccion.png" alt="Nueva inspección de un cable USB con fotografía cargada y recomendaciones de captura" width="900"></a>
</p>

### Resultados del análisis

Consulta de la fotografía original junto con el estado preliminar, la gravedad estimada, la evaluación general y las recomendaciones. El identificador de inspección y la fecha permiten relacionar el resultado con su registro.

<p align="center">
  <a href="docs/screenshots/03-resultado.png"><img src="docs/screenshots/03-resultado.png" alt="Resultado del análisis de un cable USB con defectos visibles, evaluación y recomendaciones" width="900"></a>
</p>

### Historial de inspecciones

Listado de inspecciones con filtros de búsqueda, producto, fecha, estado preliminar y gravedad. Cada registro muestra la decisión de calidad y ofrece acceso al detalle y al informe PDF individual.

<p align="center">
  <a href="docs/screenshots/04-historial.png"><img src="docs/screenshots/04-historial.png" alt="Historial de inspecciones con resultados preliminares, decisiones y acceso al detalle y PDF" width="900"></a>
</p>

### Notificaciones por correo

Alerta por correo con el resumen de los defectos detectados y la gravedad estimada. La segunda vista muestra el estado del envío en la aplicación y el plazo para aceptar o rechazar la inspección; la aceptación SMTP no confirma recepción ni lectura.

<p align="center">
  <a href="docs/screenshots/05-1Email.png"><img src="docs/screenshots/05-1Email.png" alt="Correo de VisionGuard con resumen de defectos detectados en un cable USB" width="900"></a>
</p>

<p align="center">
  <a href="docs/screenshots/05-2Email.png"><img src="docs/screenshots/05-2Email.png" alt="Detalle de inspección con correo enviado, cuenta regresiva y acciones de aceptación o rechazo" width="900"></a>
</p>

### Asistente IA con RAG

Consultas en lenguaje natural sobre inspecciones y documentación técnica mediante RAG. Esta captura muestra una consulta sobre rechazos automáticos, con indicadores y filtros basados en registros de inspección; no muestra recuperación documental ni citas RAG.

<p align="center">
  <a href="docs/screenshots/05-3asistente-rag.png"><img src="docs/screenshots/05-3asistente-rag.png" alt="Asistente IA con respuesta sobre inspecciones rechazadas automáticamente e indicadores del historial" width="900"></a>
</p>

### Reportes consolidados

Configuración de informes PDF por producto y periodo, con opciones para incluir gráficas, distribución de defectos y una tabla detallada de inspecciones antes de generar y descargar el reporte.

<p align="center">
  <a href="docs/screenshots/06-reportes.png"><img src="docs/screenshots/06-reportes.png" alt="Configuración de un reporte consolidado con selección de producto, periodo y contenido del PDF" width="900"></a>
</p>

### Gestión de documentos

Carga e indexación de manuales PDF clasificados por producto para la consulta documental del asistente. El catálogo muestra documentos de demostración, su disponibilidad, número de páginas y acciones para consultar el original o eliminarlo.

<p align="center">
  <a href="docs/screenshots/07-documentos.png"><img src="docs/screenshots/07-documentos.png" alt="Gestión de manuales PDF de demostración con clasificación por producto y estado de disponibilidad" width="900"></a>
</p>

## Instalación y ejecución local

### Requisitos previos

- **JDK 21**, con `JAVA_HOME` y el ejecutable Java configurados para esa versión.
- **Node.js 24.15 o posterior de la rama 24**, con npm, compatible con los requisitos declarados por las dependencias bloqueadas. El proyecto no fija una versión propia de Node mediante `engines` o un archivo de versión.
- Maven Wrapper incluido; no es necesario instalar Maven por separado. Su primera ejecución descarga la distribución y las dependencias declaradas.
- Acceso a un proyecto Supabase con PostgreSQL y Storage, y una clave de OpenRouter con acceso a modelos compatibles. SMTP se necesita únicamente para habilitar el correo.
- Conexión de red con los proveedores y repositorios de dependencias. IntelliJ IDEA es opcional.

### 1. Preparar PostgreSQL y Supabase

> **Límite de reproducibilidad:** falta el DDL inicial de las tablas `public.inspections` y `public.defects`, incluidas sus restricciones y permisos. Los scripts disponibles comienzan en `007` y no permiten reconstruir una base vacía por sí solos. Antes de instalar desde cero, se necesita ese esquema base revisado. Los esquemas H2 de `src/test/resources` son exclusivos de pruebas y no sustituyen una migración PostgreSQL.

Con el esquema base preparado, revisar los archivos completos y aplicar **manualmente, una sola vez y en este orden**, únicamente los pendientes en el entorno de destino:

| Orden | Script | Propósito |
| --- | --- | --- |
| 1 | [`007_inspection_notifications.sql`](backend/sql/007_inspection_notifications.sql) | Cola persistente de notificaciones. |
| 2 | [`008_inspection_decisions.sql`](backend/sql/008_inspection_decisions.sql) | Configuración de alertas y ciclos de decisión. |
| 3 | [`009_inspection_decision_transitions.sql`](backend/sql/009_inspection_decision_transitions.sql) | Restricción de decisiones manuales antes del vencimiento. |
| 4 | [`010_quality_documents_rag.sql`](backend/sql/010_quality_documents_rag.sql) | Extensión vectorial, catálogo documental y fragmentos. |
| 5 | [`011_multi_product_inspections.sql`](backend/sql/011_multi_product_inspections.sql) | Tipos de producto, categorías compatibles y clasificación documental. Depende de 007–010, incluso con RAG deshabilitado. |

El script `010` requiere pgvector en el esquema `extensions`; si ya está instalado en otro esquema, aborta y exige revisar la configuración. El `011` incluye comprobaciones previas y posteriores, requiere revisar las restricciones históricas y coordinar la suspensión de escrituras. Consultar [`MULTI_PRODUCT.md`](backend/MULTI_PRODUCT.md) antes de aplicarlo.

Spring tiene deshabilitada la generación de esquema (`spring.jpa.hibernate.ddl-auto=none`). No hay Flyway ni ejecución automática de estos SQL. Preparar un respaldo y verificar permisos antes de cualquier instalación; este README no ejecuta migraciones.

En Supabase Storage, preparar los buckets **privados**:

- `inspection-images`: fotografías JPG/PNG, hasta 5 MiB por imagen. La aplicación limita además la imagen a 20 millones de píxeles.
- `quality-manuals`: originales PDF si se habilita RAG; por defecto, hasta 5 MiB y 150 páginas. Su nombre es configurable.

La clave secreta de Storage pertenece exclusivamente al backend. La conexión JDBC debe tener los permisos y políticas del rol privado necesarios para las tablas utilizadas; las migraciones añaden RLS y restringen el acceso público a las tablas nuevas. Revisar los detalles en [`RAG.md`](backend/RAG.md) y [`REPORTS.md`](backend/REPORTS.md), sin desactivar RLS ni publicar los buckets.

### 2. Configurar el backend

Revisar [`application.properties`](backend/src/main/resources/application.properties), [`inspection-defaults.properties`](backend/src/main/resources/inspection-defaults.properties) y [`rag-defaults.properties`](backend/src/main/resources/rag-defaults.properties). La conexión actual espera un host PostgreSQL accesible por el puerto 5432, base `postgres` y SSL requerido; si el entorno usa otro puerto o base, será necesario ajustar la configuración privada de Spring.

Definir las variables en el entorno del proceso o en una configuración privada de ejecución. A continuación se enumeran **solo sus nombres**, sin valores de credenciales ni ejemplos privados:

| Grupo | Variables |
| --- | --- |
| Obligatorias para el backend | `DB_HOST`, `DB_USER`, `DB_PASSWORD`, `OPENROUTER_API_KEY`, `SUPABASE_URL`, `SUPABASE_SECRET_KEY` |
| Correo y enlace al frontend | `EMAIL_ALERTS_ENABLED`, `EMAIL_FROM`, `EMAIL_TO`, `EMAIL_SENDER_NAME`, `FRONTEND_BASE_URL` |
| Servidor SMTP | `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_AUTH`, `SMTP_STARTTLS` |
| Tiempos de espera SMTP | `SMTP_CONNECTION_TIMEOUT_MS`, `SMTP_READ_TIMEOUT_MS`, `SMTP_WRITE_TIMEOUT_MS` |
| Procesamiento de correo | `EMAIL_POLL_DELAY_MS`, `EMAIL_BATCH_SIZE`, `EMAIL_MAX_ATTEMPTS`, `EMAIL_RETRY_DELAY_SECONDS`, `EMAIL_LEASE_SECONDS` |
| Procesamiento de decisiones | `DECISION_POLL_DELAY_MS`, `DECISION_BATCH_SIZE` |
| Habilitación e índice RAG | `RAG_ENABLED`, `RAG_EMBEDDING_MODEL`, `RAG_EMBEDDING_DIMENSIONS`, `RAG_STORAGE_BUCKET` |
| Carga y fragmentación RAG | `RAG_MAX_DOCUMENT_SIZE`, `RAG_MAX_DOCUMENT_PAGES`, `RAG_CHUNK_SIZE`, `RAG_CHUNK_OVERLAP` |
| Recuperación y respaldo RAG | `RAG_SEARCH_TOP_K`, `RAG_MIN_SIMILARITY`, `RAG_GROUNDING_MODEL`, `RAG_GROUNDING_TIMEOUT` |
| Zona del PDF individual | `VISIONGUARD_REPORTS_ZONE` |

Las alertas y RAG están deshabilitados por defecto. Para usar el correo, completar la configuración SMTP y del remitente, definir un destinatario inicial y habilitar las alertas después de preparar la base. La pantalla **Configuración** guarda el destinatario y plazo para nuevas inspecciones. Para RAG, preparar tablas, extensión, permisos y bucket antes de habilitarlo; el modelo de embeddings debe admitir las dimensiones configuradas. Su consumo puede generar costes.

El modelo visual se configura con la propiedad Spring `openrouter.model`; el intérprete puede usar `visionguard.assistant.model`. Los identificadores de modelos son configuración del proveedor, no resultados de precisión garantizados.

Spring **no carga archivos `.env` automáticamente**. No se incluye una plantilla `.env.example`; no hace falta crearla para ejecutar si las variables están definidas en el proceso. No copiar secretos al README, a archivos versionados ni al frontend.

### 3. Ejecutar el backend

Desde la raíz, en PowerShell, con las variables ya cargadas en esa terminal:

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

En Linux/macOS, desde `backend`, el equivalente es `./mvnw spring-boot:run`. El backend escucha por defecto en `http://127.0.0.1:8080` y está limitado a la interfaz local.

**En IntelliJ IDEA:** abrir `backend/pom.xml` como proyecto Maven, seleccionar JDK 21 tanto para el proyecto como para Maven y crear una configuración Application/Spring Boot para `com.visionguard.backend.BackendApplication`. Añadir las variables en **Run → Edit Configurations → Environment variables**, mantener esa configuración privada y ejecutar la clase principal.

### 4. Instalar y ejecutar el frontend

En otra terminal, desde la raíz:

```powershell
cd frontend
npm ci
npm run dev
```

Abrir `http://127.0.0.1:5173` o la dirección local indicada por Vite. El frontend no requiere variables de entorno propias: utiliza rutas relativas `/api` y el proxy de [`vite.config.ts`](frontend/vite.config.ts) hacia `http://127.0.0.1:8080`. No utiliza claves de Supabase ni OpenRouter en el navegador.

En IntelliJ también se puede abrir `frontend/package.json` y ejecutar el script `dev` con un intérprete Node compatible. Ambos procesos deben permanecer activos para utilizar la aplicación completa.

### 5. Compilar

Backend, desde `backend`:

```powershell
.\mvnw.cmd package
java -jar target/backend-0.8.0.jar
```

El empaquetado ejecuta las pruebas; el JAR necesita la misma configuración privada y base preparada que el arranque desde Maven o IntelliJ. En Linux/macOS usar `./mvnw package`.

Frontend, desde `frontend`:

```powershell
npm run build
npm run preview
```

La compilación ejecuta TypeScript y genera los archivos en `frontend/dist`; `preview` permite revisar el resultado local. Un despliegue posterior deberá resolver `/api` hacia el backend y las rutas de navegación de React. El repositorio no incluye una URL de despliegue público.

## Pruebas

### Frontend

Desde `frontend`:

```powershell
npm test
npm run lint
npm run build
```

**Última verificación local: 236 pruebas aprobadas en 19 archivos**, con Vitest. ESLint y la compilación también finalizaron correctamente. Para desarrollo continuo está disponible `npm run test:watch`.

Las pruebas cubren clientes HTTP, validaciones, flujos de inspección, decisiones, notificaciones, reportes, asistente, documentos, evolución temporal y componentes de interfaz. Utilizan respuestas simuladas y jsdom; no demuestran por sí solas la integración con proveedores reales.

### Backend

Desde `backend`, con JDK 21:

```powershell
.\mvnw.cmd test
```

En Linux/macOS: `./mvnw test`. Los resultados se generan en `backend/target/surefire-reports`. No se declara un total actual de pruebas del backend sin una ejecución completa de esa versión.

La suite incluye pruebas unitarias y de integración aislada de controladores, validación de imágenes, contratos de IA, persistencia, notificaciones, decisiones, perfiles de producto, PDF y RAG. Utiliza H2, dobles de prueba y proveedores HTTP simulados; no requiere credenciales reales ni ejecuta las migraciones en Supabase. La concurrencia, RLS y operaciones vectoriales específicas necesitan validación adicional en PostgreSQL/pgvector.

## Limitaciones y seguridad

- El análisis visual asistido por IA **no reemplaza una certificación industrial, una prueba eléctrica ni la validación humana**. Depende de la calidad, ángulo y cobertura de la fotografía; no permite evaluar daños ocultos ni medir sin una referencia fiable.
- En cables USB no verifica carga, transferencia de datos, continuidad, funcionamiento del conector ni conformidad eléctrica. En cajas no certifica las caras ocultas ni el contenido.
- Los resultados y respuestas de IA pueden contener errores y requieren revisión. Las citas documentales proceden del índice, pero su pertinencia semántica también puede evaluarse incorrectamente. Un manual de demostración no acredita una norma industrial.
- RAG requiere PDF con texto extraíble: no incorpora OCR ni interpretación especializada de tablas. El cambio de modelo o dimensiones exige reindexación explícita; los modelos no se entrenan localmente.
- Fotografías, preguntas y texto documental se envían al proveedor de IA según el flujo utilizado. Los buckets privados no implican procesamiento completamente local; revisar los datos que se comparten y los costes del proveedor.
- La aplicación está preparada como **demostración local sin autenticación, autorización por usuario ni aislamiento entre organizaciones**. No debe exponerse públicamente con datos o credenciales reales sin incorporar esos controles. Publicar el código en GitHub y publicar el servicio son operaciones distintas.
- Antes de publicar el repositorio, revisar secretos e historial de Git, artefactos, capturas y rutas personales en documentación auxiliar. Los archivos privados y `target` están ignorados, pero `.gitignore` no retira información ya versionada.

## Estado del proyecto

**Última versión funcional etiquetada: `v0.8.0`**, disponible en la rama `main` al preparar esta documentación. Backend y frontend declaran la versión `0.8.0`.

VisionGuard es una demostración técnica de ingeniería de software de pila completa e integración de IA: API REST, persistencia relacional, almacenamiento privado, procesamiento asíncrono de correo, decisiones con vencimiento, generación de PDF y recuperación documental. No se presenta como un sistema industrial certificado ni se atribuyen métricas de precisión o impacto productivo sin evidencia.

Para reproducirlo desde una base vacía falta incorporar el esquema SQL inicial. Para completar su presentación pública quedan pendientes las capturas versionadas, los datos de autor que se decida publicar y la elección de una licencia del proyecto; no hay un archivo de licencia general en la raíz.

## Autor

Proyecto de portafolio de ingeniería de software. La identificación y los enlaces públicos del autor quedan pendientes de incorporación por su titular.
