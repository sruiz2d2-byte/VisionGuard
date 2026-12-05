# VisionGuard · Frontend

Prototipo local de inspección visual de cajas de cartón. Interfaz en español con React, TypeScript, Vite, Tailwind CSS, React Router, Recharts y Lucide. Los resultados son preliminares y requieren revisión humana.

## Inicio local

Requisitos: Node.js compatible con Vite 8 (en esta implementación se verificó con Node 24), Java 21 y la configuración del backend ya preparada en tu entorno. El frontend no necesita variables de entorno, claves ni acceso directo a Supabase u OpenRouter.

En una terminal de PowerShell:

```powershell
cd C:\Users\Lenovo\Desktop\VisionGuard\backend
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.address=127.0.0.1"
```

El argumento limita el backend a loopback para esta ejecución; no cambia sus archivos de configuración. Usa las variables que ya tiene configuradas tu entorno. No copies credenciales al frontend.

En otra terminal:

```powershell
cd C:\Users\Lenovo\Desktop\VisionGuard\frontend
npm ci
npm run dev
```

Abre la dirección local que imprime Vite, normalmente `http://127.0.0.1:5173`. Desarrollo y preview escuchan únicamente en `127.0.0.1`. No uses `--host 0.0.0.0`. El proxy de desarrollo redirige `/api` a `http://127.0.0.1:8080`.

```powershell
npm test
npm run build
npm run lint
```

`npm run test:watch` ejecuta las pruebas durante el desarrollo. `npm run preview` sirve la compilación local, pero no incluye el proxy de desarrollo: para probar la integración usa `npm run dev`. Una futura publicación necesitará enrutar `/api` al backend en el mismo origen.

## Estructura y archivos

- `src/App.tsx`: rutas y carga diferida del dashboard para separar Recharts del arranque.
- `src/layouts/AppLayout.tsx`: menú lateral responsive, encabezado, enlace para saltar al contenido, foco al navegar y aviso de análisis activo.
- `src/pages/`: `DashboardPage`, `NewInspectionPage`, `HistoryPage`, `DetailPage`, `ComingSoonPage` y `NotFoundPage`.
- `src/components/`: `DashboardCharts`, `InspectionTable`, `InspectionResults`, `InspectionImage`, `AnalysisProvider`, `DateFields`, `PageHeading`, `Badges` y `Feedback`.
- `src/services/api.ts`: cliente HTTP relativo, multipart, errores estructurados y señal de cancelación para lecturas. No reintenta POST automáticamente.
- `src/types/inspection.ts`: DTOs y enumeraciones compatibles con los records de Java.
- `src/hooks/useApiQuery.ts`: consultas cancelables, carga, error y reintento; descarta respuestas de consultas anteriores.
- `src/hooks/analysisContext.ts`: contexto de análisis que permanece al navegar; impide envíos simultáneos. Advierte antes de cerrar la pestaña durante un análisis.
- `src/utils/labels.ts`: traducciones de estados, gravedad y tipos de defecto, y colores de las gráficas.
- `src/utils/format.ts`: fechas locales, números y conversión de días locales completos a instantes ISO para los filtros.
- `src/utils/validation.ts`: identificador de caja, formato MIME/extensión, archivo vacío, límite de 5 MiB, decodificación y máximo de 20 millones de píxeles. El backend sigue siendo la validación definitiva.
- `src/index.css`: Tailwind mediante `@import`, identidad visual, componentes y reglas responsive/reducción de movimiento.
- `src/test/`, `src/services/api.test.ts`, `src/utils/validation.test.ts`, `src/pages/workflows.test.tsx`: fixtures y pruebas aisladas de red con Vitest, Testing Library y jsdom.
- `vite.config.ts`: plugins React/Tailwind, proxy y host local. `vitest.config.ts`: entorno de pruebas.
- `index.html`, `public/favicon.svg`: metadatos en español y escudo de VisionGuard.
- `package.json`, `package-lock.json`: dependencias de pruebas, formateador y scripts.

Se sustituyó la pantalla inicial de Vite y se eliminaron sus estilos e imágenes de ejemplo. `src/main.tsx` conserva el punto de entrada con StrictMode. Todos los cambios pertenecen a `frontend`; el backend y su prompt no se modificaron.

## Contratos HTTP

| Endpoint | Uso |
| --- | --- |
| `GET /api/inspections/stats?from=&to=` | Seis indicadores, evolución diaria, defectos por tipo e inspecciones por gravedad. El porcentaje procede del backend y excluye las no evaluables; si no hay evaluables se muestra «—». |
| `GET /api/inspections` | Últimas cinco inspecciones del dashboard e historial paginado por el servidor, con diez resultados por página. Filtros `boxId`, `preliminaryStatus`, `estimatedSeverity`, `from`, `to`, `page` y `size`. |
| `POST /api/inspections/analyze` | `FormData` con `boxId` e `image`. El navegador establece el boundary. Muestra progreso, resultado guardado y enlace al detalle. |
| `GET /api/inspections/{id}` | Resultado completo, UUID, caja, fecha local, modelo, descripción, defectos y recomendaciones. |
| `GET /api/inspections/{id}/image` | Fotografía original y miniaturas, siempre a través del backend. Nunca se utiliza `imagePath` como URL pública ni se accede al bucket desde React. |

La búsqueda de caja es **exacta**, según el contrato existente. Se admiten varias inspecciones con el mismo identificador y cada fila utiliza el UUID de inspección. El historial conserva los filtros y la página en la URL.

Los filtros cubren días completos de la zona local del navegador y envían límites ISO inclusivos con zona. Las fechas individuales usan esa zona; la evolución diaria conserva las agrupaciones UTC del backend. Las gráficas incluyen una alternativa textual accesible.

Una fotografía ausente en registros antiguos no impide leer los resultados. Los errores al descargar imágenes tienen un estado específico y permiten reintentar. No se dibujan recuadros de detección: solo existen ubicaciones textuales.

## Pruebas y límites

Las pruebas simulan todas las solicitudes HTTP. Cubren contratos multipart, filtros/paginación, errores y cancelación, límites de archivos, decodificación de imágenes, indicadores y gráficas, resultados completos, registros antiguos sin foto, drag and drop, bloqueo de duplicados y persistencia del bloqueo al remontar la pantalla. Los fixtures solo se importan desde pruebas; no hay datos ficticios en la interfaz.

No se realizan llamadas reales a OpenRouter durante pruebas. La integración real debe revisarse con ambos servidores iniciados y fotografías que el usuario decida analizar. Las pruebas DOM no sustituyen la revisión visual en navegador.

El bloqueo de solicitudes se mantiene mientras la aplicación permanece abierta; todavía no existe idempotencia persistente entre pestañas o recargas. Tras un error de red o servidor se recomienda consultar el historial antes de reenviar una imagen, porque el guardado podría haberse completado.

## Pendiente

Asistente IA permanece como «Próximamente». Reportes permite buscar inspecciones y descargar PDF individuales. Siguen pendientes autenticación/autorización, revisión humana persistente, correo, alertas, temporizadores, decisiones automáticas, reportes consolidados y RAG. No se cambiaron RLS, el bucket privado, las credenciales o la configuración existente del backend. Es un prototipo local en desarrollo, no una aplicación lista para producción.

## Verificación de esta implementación

- `npm run build`: aprobado (TypeScript y Vite); dashboard separado en un chunk diferido, sin advertencia de tamaño.
- `npm run lint`: aprobado, sin errores ni advertencias.
- `npm test`: 29 pruebas aprobadas en 3 archivos, con respuestas simuladas.
- HTTP local: `/`, `/historial` y la transformación de `src/App.tsx` respondieron 200 mediante Vite en `127.0.0.1:5173`.
- El proxy se intentó contra `/api/inspections/stats`, pero el backend no estaba accesible en `127.0.0.1:8080` (`ECONNREFUSED`); no se completó una comprobación integrada con datos reales durante esta ejecución.
- No se realizó inspección visual en un navegador ni un análisis real con OpenRouter. El servidor temporal de Vite se detuvo al terminar las comprobaciones.

## Refinamiento visual y de experiencia de usuario

Trabajo realizado sobre `feature/ui-refinement`, sin commits, merges, cambios de rama ni modificaciones de la etiqueta `v0.1.0`. No se añadieron dependencias. Los cambios se limitan a este frontend.

### Evolución temporal

`components/EvolutionChart.tsx` separa la gráfica temporal de las distribuciones que permanecen en `DashboardCharts.tsx`. Usa exclusivamente `GET /api/inspections/stats` con `from` y `to`; nunca descarga inspecciones individuales para calcular la evolución.

El selector ofrece 1, 7, 30 (predeterminado) y 90 días, 1 año e intervalo personalizado. Los períodos rápidos terminan en el día actual UTC. «1 año» significa doce meses naturales incluyendo el actual hasta hoy. Un intervalo personalizado exige ambas fechas, admite un solo día histórico y se puede limpiar para volver a 30 días.

Los períodos rápidos y personalizados solo afectan a la evolución. Los otros indicadores, las distribuciones y las inspecciones recientes conservan el alcance general del dashboard. Cuando se aplica un filtro general, este controla también la evolución: el selector independiente queda deshabilitado y se reutiliza la respuesta general, sin otra consulta. Los límites generales siguen siendo instantes de días locales completos; los extremos de la gráfica pueden abarcar dos fechas UTC para un único día local. El texto de alcance aclara esta diferencia. Si el filtro general deja un extremo abierto, la extensión de la serie utiliza los días realmente devueltos y, cuando corresponde, la fecha actual.

`utils/evolution.ts` centraliza funciones puras y comprobables:

| Intervalo | Agrupación |
| --- | --- |
| 1 día | Una barra, ancho máximo de 56 px y total visible |
| 7 y 30 días | Diaria |
| 90 días | Semanal, lunes a domingo UTC |
| 1 año | Mensual, con meses naturales |
| Personalizado de hasta 31 días | Diaria |
| Personalizado de 32 a 180 días | Semanal |
| Personalizado de 181 días a cinco años | Mensual |
| Personalizado de más de cinco años | Anual o plurianual |

Se suman los recuentos diarios del backend dentro del intervalo, conservando extremos parciales y completando con cero únicamente los períodos sin actividad. No se suavizan valores. Si solo un período contiene actividad, se usan barras; en los demás casos se usa un área lineal. El estado sin registros es explícito.

La serie nunca supera 60 puntos. Un intervalo mensual con extremos parciales que alcance 61 meses combina pares de meses naturales. Los intervalos muy largos combinan años completos con el paso necesario. Se generan directamente los períodos finales; no se construye una lista de días de miles de años. La altura del área permanece en 240 px, su ancho depende del contenedor y las etiquetas se reducen automáticamente. Los tooltips y la alternativa textual muestran intervalos UTC y cantidades exactas.

Las consultas anteriores se cancelan y sus respuestas tardías se descartan. Aplicar de nuevo el mismo intervalo no inicia otra solicitud. El montaje de comprobación de StrictMode se descarta antes de iniciar HTTP.

### Tema y fotografías

`theme.css` concentra las variables de superficies, bordes, texto, acentos y colores semánticos. El encabezado incorpora `ThemeToggle`; `utils/theme.ts` y `hooks/useTheme.ts` centralizan su manejo. El tema claro es el predeterminado y la preferencia se guarda como `visionguard.theme` en localStorage. El script inicial de `index.html` aplica el atributo de tema antes de cargar React; las páginas comparten el mismo estado y los cambios de almacenamiento de otras pestañas se sincronizan. Si localStorage no está disponible, el cambio sigue funcionando durante la sesión.

Las gráficas, tooltips, formularios, tablas, modales, estados y avisos usan las mismas variables. Los estados no evaluables o desconocidos se presentan en gris. Las fotografías conservan sus colores: no se aplican filtros ni inversiones.

`InspectionImage` abre el componente reutilizable `PhotoModal` desde el historial, resultados y detalle. Muestra la imagen original mediante el endpoint existente, conserva su proporción y ofrece cierre por botón, Escape o fondo. El foco queda dentro del modal y vuelve al control que lo abrió; se bloquea el desplazamiento del fondo y se restaura al cerrar. El contenido de la aplicación queda temporalmente inerte. Las fotografías ausentes o que no se pueden descargar conservan un estado informativo sin romper los resultados.

### Distribución y fechas

Se redujeron las alturas y espacios de los seis indicadores; en escritorios amplios se usa una fila de seis. Se alinearon las gráficas secundarias y se compactó el resultado sin defectos. Se ajustaron mínimos de grids/flexbox, nombres de archivo, textos largos, UUID, modelos y contenedores de imagen; las tablas conservan su desplazamiento horizontal interno.

Las fechas individuales comparten `formatDate`: `dd/mm/aaaa` y hora local de 24 horas mediante es-MX. Los controles nativos llevan `lang="es-MX"`; el idioma y la presentación final del calendario dependen del navegador. Se conserva la validación y la lógica de filtros generales. La navegación devuelve el scroll al inicio; las transiciones son discretas y se respeta la preferencia de movimiento reducido.

Se activó `strict` en TypeScript. Se conservaron las pruebas anteriores y se ampliaron los casos de consultas, agrupaciones, tema, fotografías y navegación. Las pruebas DOM no ejecutan solicitudes reales a OpenRouter.

### Archivos de esta fase

Nuevos: `components/EvolutionChart.tsx`, `components/EvolutionChart.test.tsx`, `components/PhotoModal.tsx`, `components/ThemeToggle.tsx`, `components/ui-refinement.test.tsx`, `hooks/useTheme.ts`, `theme.css`, `utils/evolution.ts`, `utils/evolution.test.ts` y `utils/theme.ts`.

Modificados: `index.html`, `src/main.tsx`, `src/index.css`, `layouts/AppLayout.tsx`, `pages/DashboardPage.tsx`, `components/DashboardCharts.tsx`, `components/DateFields.tsx`, `components/Feedback.tsx`, `components/InspectionImage.tsx`, `components/InspectionResults.tsx`, `hooks/useApiQuery.ts`, `utils/format.ts`, `utils/labels.ts`, `pages/workflows.test.tsx`, `utils/validation.test.ts`, `test/setup.ts`, `tsconfig.app.json` y este README.

### Verificación manual pendiente en navegador

No se dispone de herramientas de navegador en esta sesión. Los cambios de CSS, contraste y responsive no se consideran verificados visualmente. Con ambos servidores iniciados, revisar en escritorio (1440 × 900), tablet (1024 × 768) y móvil (390 × 844 y 320 px de ancho), tanto en tema claro como oscuro:

1. Navegar por todas las secciones y comprobar que el menú móvil y el encabezado caben; el scroll debe volver al inicio. En la consola, `document.documentElement.scrollWidth <= window.innerWidth` debe ser verdadero. Las tablas pueden desplazarse dentro de su contenedor.
2. Ver los seis indicadores, las gráficas y el acceso al historial. Cambiar períodos rápidos y comprobar que los otros indicadores y recientes mantienen su alcance.
3. Elegir 1 día, un día histórico concreto, intervalos sin actividad y rangos con huecos. Comparar totales, ceros y tooltips con las estadísticas reales. Aplicar y limpiar un filtro general para verificar la prioridad del filtro.
4. Cambiar de tema, navegar y recargar; comprobar superficies, contraste, gráficos, tooltips y estados. Confirmar que las fotos no cambian de color.
5. Abrir fotos desde historial, resultados y detalle. Probar botón, Escape, clic en el fondo, Tab/Shift+Tab, retorno del foco y recuperación del desplazamiento. Verificar también registros antiguos sin foto.
6. Revisar Nueva inspección con un nombre de archivo largo y resultados con identificadores o textos largos. Realizar un análisis real solo si se desea comprobar ese flujo y sus llamadas a IA.

La aplicación continúa siendo un prototipo local. No se añadieron autenticación, revisión humana persistente, PDF, correo ni chatbot.

### Resultado de la verificación del refinamiento

- `npm run build`: aprobado, incluido TypeScript con `strict: true`.
- `npm run lint`: aprobado, sin errores ni advertencias.
- `npm test`: **73 pruebas aprobadas en 6 archivos**, incluidas las pruebas existentes; respuestas simuladas, sin llamadas reales a IA.
- `git diff --check`: aprobado. Rama final `feature/ui-refinement`. La etiqueta `v0.1.0` conserva `8aa2a9606858fa6900713d1e7ac64853a2cc3c11`.
- Sin modificaciones ni archivos nuevos en `backend`. Sin commits, merges, resets, cambios de rama ni cambios en los contratos HTTP.
- Revisión visual de escritorio/tablet/móvil en ambos temas: **pendiente**, por no disponer de herramientas de navegador en esta sesión.

## Fase 6 · Reportes PDF individuales

La sección Reportes ya es funcional: reutiliza la búsqueda exacta por caja, filtros de estado/gravedad/fecha y paginación de `HistoryPage`. No calcula informes consolidados ni vuelve a analizar fotografías.

Hay botones de descarga en resultados de una inspección guardada, historial, detalle y Reportes. El flujo usa `GET /api/inspections/{id}/report`, muestra «Generando PDF…», bloquea clics repetidos, presenta los errores JSON del backend y permite reintentar. Si dos botones solicitan el mismo UUID simultáneamente, comparten una sola petición y una sola descarga.

`services/api.ts` comparte el manejo de red y errores entre respuestas JSON y PDF. Comprueba el tipo de contenido y el documento no vacío, y conserva un nombre de `Content-Disposition` solo si es seguro. `services/reportDownloads.ts` crea un enlace temporal para descargar el Blob, elimina el enlace y revoca la URL después de que el navegador inicia la descarga. `hooks/useReportDownload.ts` protege los estados al desmontar y `components/ReportDownloadButton.tsx` centraliza el botón, carga y error.

Archivos nuevos: `components/ReportDownloadButton.tsx`, `components/ReportDownloadButton.test.tsx`, `hooks/useReportDownload.ts`, `pages/ReportsPage.tsx` y `services/reportDownloads.ts`. Se actualizaron el cliente API, las rutas, menú, historial reutilizable, tabla, resultados, estilos y pruebas; `ComingSoonPage` permanece exclusivamente para Asistente IA. No se añadieron dependencias al frontend.

El PDF usa fondo blanco independiente del tema de la interfaz. Su zona predeterminada es America/Mexico_City; las fechas de React siguen siendo locales. Una inspección sin fotografía asociada puede generar su informe; si la fotografía existe en el registro pero no puede recuperarse, se muestra un error y no se descarga un PDF incompleto.

Verificación de esta fase: `npm run build` y `npm run lint` aprobados, **85 pruebas aprobadas en 7 archivos**, con respuestas simuladas y sin llamadas reales a IA. La suite completa del backend pasó con Java 21: **243 pruebas**. El contrato, arquitectura y configuración de zona están en `../backend/REPORTS.md`.

No se dispone de herramientas de navegador en esta sesión. Comprobar manualmente los cuatro accesos de descarga, el indicador de progreso, el archivo y su nombre, los errores/reintentos y el diseño en modo claro/oscuro y móvil. Solo se realizó revisión visual local del PDF rasterizado de pruebas. Permanecen fuera de alcance correo, alertas, temporizadores, decisiones, autenticación y chatbot. El producto sigue siendo un prototipo local.

## Fase 8C · Interfaz de configuración y decisiones

La interfaz integra las funcionalidades de 8A/8B. El backend y PostgreSQL siguen siendo la autoridad; no se guardan configuración, temporizadores ni decisiones en localStorage. La persistencia del tema existente se conserva. No se añaden dependencias, autenticación ni publicación.

### Configuración

La ruta `/configuracion`, accesible en el menú con el icono Settings, carga `GET /api/settings/alerts`. La tarjeta «Configuración de alertas» permite editar un único destinatario y seleccionar 60, 300, 1800, 3600, 86400 o 259200 segundos, presentados como 1 minuto, 5 minutos, 30 minutos, 1 hora, 24 horas y 3 días. Valida los campos y guarda ambos mediante PUT. Bloquea envíos repetidos, muestra carga/guardado, errores y confirmación solo tras la respuesta. Cancela la solicitud si se desmonta.

Los cambios se aplican exclusivamente a nuevas inspecciones. La pantalla explica el rechazo automático; no ofrece interruptores, credenciales ni campos de responsable/comentarios. El remitente continúa configurado mediante variables privadas del backend.

### Panel de decisión

`DecisionPanel` aparece después del resumen principal y antes de fotografía, hallazgos y recomendaciones. Integra `NotificationStatus` dentro de la misma tarjeta y conserva sus estados, fecha SMTP y aclaración sobre recepción/lectura. `WAITING_NOTIFICATION` no muestra contador ni acciones: explica que el plazo no comienza con un correo fallido o incierto.

`PENDING` presenta contador, fecha límite local con zona, barra respecto al plazo original y botones verde/rojo. Los estados terminales sustituyen contador y acciones por el resultado y sus fechas. `AUTO_REJECTED` distingue el límite original de la fecha en que el backend registró el rechazo. `NOT_REQUIRED` muestra «No requiere decisión» sin aparentar aceptación; `NOT_REGISTERED`, «Sin ciclo de decisión registrado», sin atribuir causas.

Las nuevas inspecciones conservan todos los resultados y el enlace directo al detalle guardado, acompañado de una indicación para consultar la decisión. No duplican el panel en la pantalla de análisis.

### Contador y sincronización

`useInspectionDecision` mantiene una sesión por UUID mediante un almacén local al componente y `useSyncExternalStore`. Ancla `deadlineAt` y `serverNow` del servidor a `performance.now()`, actualiza cada segundo y representa minutos, horas y días. Descuenta de forma conservadora el tiempo de ida/vuelta de la consulta; una respuesta repetida no alarga el plazo que ya estaba contando. La fecha del equipo no gobierna la decisión.

Consulta el estado cada 5 segundos mientras hay un ciclo activo y al recuperar foco o visibilidad. Serializa GET y POST, agrupa eventos durante una consulta, valida los DTO y descarta respuestas de otra sesión, otra inspección o con `serverNow` anterior. Los terminales detienen las consultas periódicas; el correo integrado también detiene su sondeo. Al desmontar se eliminan intervalos, el timeout de vencimiento y los eventos, y se aborta la solicitud pendiente.

Al llegar a cero, un timeout específico actualiza inmediatamente `00:00`, bloquea las acciones y pide el estado al backend. Muestra «Comprobando vencimiento…» hasta confirmación; no convierte localmente `PENDING` en `AUTO_REJECTED`. Si falla la conexión, conserva el último resultado confirmado y presenta el error. Recargar o reabrir consulta de nuevo el límite persistido y no reinicia el plazo.

Aceptar/rechazar utiliza una confirmación nativa sencilla: «Esta decisión es definitiva. ¿Deseas continuar?». Durante POST ambos botones quedan bloqueados; no hay cambios optimistas. HTTP 200 presenta el DTO confirmado; HTTP 409/`DECISION_CONFLICT` aplica `current` y explica el conflicto. Ante un fallo de red o una respuesta de acción que no pueda validarse, consulta el estado antes de permitir otro intento. Si esa consulta también falla, las acciones permanecen bloqueadas hasta una consulta válida.

### Historial y ampliación mínima del backend

La tabla compartida de Historial/Reportes añade «Decisión», separada del estado preliminar y gravedad. Muestra los cinco estados y las dos disponibilidades sin consultas HTTP por fila. Fotografías, PDF, filtros, paginación y enlaces se conservan. No se cambian las estadísticas del dashboard.

`InspectionSummary` añade `decisionAvailability` y `decisionStatus` (nulo sin ciclo). `InspectionRepository.findDecisionStates` obtiene los estados de los UUID de la página en una sola consulta; `InspectionQueryService.history` los combina con los resultados y reutiliza `NotificationPolicy` para distinguir ausencia de ciclo/no requerido. Hay como máximo tres consultas por página: inspecciones, COUNT cuando procede y estados agrupados; no se cargan defectos ni se accede a SMTP/Storage. Los contratos de detalle, análisis, configuración y transiciones permanecen iguales. No se cambian reglas, migraciones ni datos de inspecciones.

### Verificación de 8C

- `npm run build`: correcto.
- `npm run lint`: correcto.
- `npm test`: **136 pruebas correctas en 12 archivos**; incluye las 96 anteriores.
- Backend completo con Temurin **21.0.13.1**: **402 pruebas correctas**, sin fallos ni omisiones, incluida la comprobación de consulta agrupada sin N+1.
- `git diff --check`: correcto.

Las pruebas usan temporizadores y respuestas controlados; los fixtures se importan exclusivamente desde pruebas. No hubo llamadas reales a OpenRouter, SMTP o Storage, ni migraciones Supabase. Se mantienen intactas 007/008/009 y las etiquetas v0.4.0, v0.5.0-alpha.1 y v0.5.0-alpha.2. No se realizaron commits ni cambios de rama.

La revisión visual en navegador real de escritorio/móvil queda pendiente. Las pruebas automatizadas comprueban ambos temas y los estilos compartidos. Se conserva la limitación de 8B: H2 no valida definitivamente la concurrencia/MVCC de PostgreSQL; esta fase solo amplía las lecturas del historial y no modifica ese mecanismo.

### Prueba manual local

1. Iniciar backend y frontend con la configuración privada ya preparada; usar SMTP de captura local para pruebas que creen inspecciones y envíen alertas. Esta fase no requiere migraciones adicionales.
2. Abrir `/configuracion`, comprobar los valores actuales, cambiar destinatario/plazo, guardar y recargar. Confirmar persistencia, los seis plazos y validaciones. Los ciclos existentes deben conservar destinatario/plazo originales.
3. Abrir una inspección existente en cada estado disponible. Comprobar la tarjeta después del resumen, el correo integrado, fechas, botones y ausencia de contador en espera/terminales. Verificar claro/oscuro y anchuras móvil/escritorio.
4. En un ciclo pendiente de prueba, dejar avanzar el contador, cambiar de pestaña y regresar, recargar y comprobar que no se reinicia. En cero debe bloquear los botones y esperar confirmación del backend antes de mostrar rechazo automático.
5. En ciclos distintos de prueba, cancelar la confirmación y luego probar aceptación y rechazo. Confirmar que solo se envía una acción y el resultado persiste al recargar. Desde dos pestañas, intentar decidir el mismo ciclo y comprobar el manejo de HTTP 409.
6. Simular desconexión de red durante POST: no debe inventar un resultado ni permitir otra acción sin consultar el estado. Restaurar conexión y actualizar. Comprobar también los errores de configuración y de notificación.
7. Revisar Historial y Reportes: columna de decisión, filtros, paginación, fotos, PDF y acceso al detalle. En la pestaña de red debe haber una petición de historial por consulta, sin GET de decisión por cada fila.
8. Después de guardar una nueva inspección local de prueba, abrir el detalle desde el enlace inmediato. No insertar registros ficticios en Supabase para preparar escenarios.
