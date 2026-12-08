# VisionGuard 0.8.0 — inspección multiproducto (fase 11)

## Arquitectura y compatibilidad

Se amplía el mismo backend Spring, la pantalla Nueva inspección y el asistente `/asistente`.
`ProductType` define los perfiles cerrados BOX y USB_CABLE y sus categorías permitidas.
El tipo se fija al crear una inspección; no existe endpoint de reclasificación de inspecciones.
La entidad lo mapea como enum STRING y columna no actualizable. PostgreSQL añade un trigger
que también impide cambiarlo mediante SQL. Los resultados, detalle y PDF usan el tipo almacenado.

Se conservan `inspections`, `defects`, sus UUID, relaciones, fotografías privadas, decisiones,
notificaciones y rutas HTTP. `box_id` y `boxId` siguen siendo el identificador de cualquier producto:
son nombres históricos conservados deliberadamente. Las respuestas añaden `productId` como alias
con el mismo valor y `productType`. Un identificador puede repetirse en varias inspecciones y
entre productos; no es una clave única. La métrica histórica `distinctBoxes` conserva su clave JSON
pero cuenta pares (producto, identificador), y se presenta como identificadores de producto distintos.

El POST anterior, sin tipo, sigue creando BOX. Los constructores y métodos internos anteriores
mantienen BOX. GET historial/stats sin tipo consulta ambos productos; antes de cargar USB produce
los mismos resultados históricos. Un GET detalle con parámetros adicionales no reclasifica el registro.
Los filtros admiten solo BOX/USB_CABLE: GENERAL no es un producto inspeccionable.

Para agregar otro producto habrá que ampliar el enum cerrado, su perfil visual, categorías,
validaciones SQL, etiquetas y pruebas; no hace falta otro backend, pantalla ni chatbot.

## Perfiles y límites visuales

| Producto | Categorías estables |
| --- | --- |
| BOX | DENT, TEAR, DEFORMATION, OPEN_PACKAGING, LABEL_ISSUE |
| USB_CABLE | INSULATION_DAMAGE, EXPOSED_WIRES, CONNECTOR_DAMAGE, STRAIN_RELIEF_DAMAGE, VISIBLE_CORROSION, CABLE_CUT |

| Categoría USB | Evidencia visible |
| --- | --- |
| INSULATION_DAMAGE | Aislamiento exterior deteriorado o roto |
| EXPOSED_WIRES | Conductores internos visibles |
| CONNECTOR_DAMAGE | Conector físicamente deformado o dañado |
| STRAIN_RELIEF_DAMAGE | Daño en la unión del cable y conector |
| VISIBLE_CORROSION | Corrosión u oxidación visible |
| CABLE_CUT | Corte o rotura del cable distinguible en la fotografía |

OpenRouter usa el mismo cliente, modelo configurado, límites, validación estricta JSON y manejo
de errores. Cada solicitud recibe el prompt y esquema de categorías de su producto. BOX conserva
su prompt. USB admite USB-A, USB-C y micro-USB sin selector de variante. Se valida la pertenencia
de categorías después de deserializar, antes de Storage y al persistir; la entidad y PostgreSQL
vuelven a impedir categorías cruzadas. Categorías desconocidas se rechazan.

Se conservan estados, gravedad y temporizadores. NO_VISIBLE_DEFECTS significa ausencia de daño
visible, con lista vacía y NONE. NOT_EVALUABLE significa evidencia insuficiente, lista USB vacía y
UNKNOWN; solicita otra foto o revisión humana. El perfil USB exige que UNKNOWN prevalezca sobre
las demás gravedades y que no se duplique un mismo daño.

Una fotografía **no prueba carga, transmisión de datos, continuidad eléctrica, funcionamiento del
conector ni conformidad normativa**. No permite medidas sin referencia fiable ni evaluar partes
ocultas. Los prompts prohíben tales afirmaciones y los reportes USB recuerdan ese alcance.
La corrección semántica del texto del modelo requiere revisión humana; la validación de categorías
no demuestra que el hallazgo visual exista realmente.

## PostgreSQL: preparación y ejecución manual

Archivo: `sql/011_multi_product_inspections.sql`. No hay Flyway ni ejecución automática nueva.
Aplicar solo después de revisar 007–010 y disponer de un respaldo. **La implementación y sus
pruebas no ejecutan esta migración en Supabase ni modifican datos reales.**

Se revisaron las entidades JPA (categorías como STRING en `defects.type`, máximo 30 caracteres),
consultas nativas de estadísticas, decisiones, outbox y migraciones versionadas. El repositorio no
incluye el DDL anterior a 007; el catálogo PostgreSQL real debe inspeccionarse con el preflight del
script. No se presupone el nombre de un CHECK histórico.

1. Detener temporalmente escrituras y procesos de análisis del entorno de demostración.
2. Registrar conteos de inspections/defects y comprobar UUID, fotos y decisiones de algunas cajas.
3. Ejecutar primero los SELECT de preflight del encabezado y revisar restricciones y tipo SQL real.
4. Revisar el script completo. Si `defects.type` es enum/domain o tiene un CHECK combinado,
   el script aborta: adaptar esa restricción tras revisar el catálogo, sin eliminar datos ni cambiar
   reglas de severidad/decisión. No continuar parcialmente después de un error; hacer ROLLBACK.
5. Ejecutar el script como una transacción en el editor SQL de Supabase con un rol autorizado.
6. Ejecutar sus SELECT finales: todos los históricos deben ser BOX, conteos anteriores iguales,
   y cero categorías cruzadas. Revisar clasificación del manual DEMO, que debe ser BOX.
7. Iniciar backend 0.8.0 y frontend correspondiente juntos. Abrir historial y detalle histórico.

Cambios: product_type en inspections (NOT NULL, DEFAULT BOX), CHECK de productos, índice por
producto/fecha/UUID, ampliación de categorías existentes, índice tipo/inspección, triggers de
inmutabilidad y coherencia defecto/producto. El script reemplaza únicamente listas CHECK de
categorías conocidas; conserva restricciones de estados y gravedades. No reconstruye tablas.
Los fallos revierten la transacción completa. El script se ejecuta una vez, no es idempotente.

quality_documents añade product_type (BOX, USB_CABLE, GENERAL o NULL), índice producto/estado.
Todos los manuales previos se clasifican BOX porque la versión anterior solo inspeccionaba cajas;
el contenido, PDF, chunks, embeddings e identificadores de citas no se modifican. Revisar esta
clasificación manualmente si se hubieran cargado documentos ajenos a ese dominio.
NULL significa sin clasificación: se excluye de recuperación para todos los productos.

No se alteran políticas RLS, roles, buckets ni credenciales. No revertir eliminando columnas tras
haber creado USB: restaurar software/datos requiere un plan que preserve esos registros.

## API y frontend

- POST `/api/inspections/analyze`: multipart `boxId`, `image`, `productType` opcional (default BOX).
- GET `/api/inspections`: filtro productType opcional, junto a búsqueda exacta, estado, gravedad,
  fechas y paginación existentes.
- GET `/api/inspections/stats`: productType y fechas opcionales; filtra todas las agregaciones,
  defectos y evolución diaria. Sin tipo conserva estadísticas globales.
- GET detalle: añade productType/productId; conserva boxId y los demás campos.
- POST `/api/knowledge/documents`: añade productType BOX/USB_CABLE/GENERAL (default BOX para
  clientes antiguos). La interfaz siempre muestra la selección.
- PATCH `/api/knowledge/documents/{id}/classification`: JSON `{"productType":"USB_CABLE"}`.
  Solo READY/FAILED; no reindexa ni hace llamadas a OpenRouter. NULL o valores desconocidos: error.

Se reutilizan componentes y estilos de tema claro/oscuro y diseños adaptables. El selector en
Nueva inspección cambia categorías y advertencias, sin crear páginas distintas. Resultados,
historial, detalle y registros relacionados del asistente muestran producto e identificador.
Historial/Reportes mantienen el filtro en la URL al paginar. Dashboard filtra indicadores,
gráficas y recientes; evolución conserva el producto incluso con su propio periodo rápido.
Los defectos se mantienen en categorías separadas. Un filtro BOX no muestra categorías USB y
viceversa; global muestra ambas sin fusionar tipos ni interpretar su frecuencia como equivalencia.
El porcentaje usa inspecciones evaluables como denominador y excluye NOT_EVALUABLE.

## PDF, alertas y decisiones

Se usa el mismo generador PDF. El identificador incluye el nombre del producto; BOX mantiene
la disposición existente. USB tiene etiquetas de defectos y aviso visual específico. El servicio
incluye el estado de decisión consultado y su hora cuando está disponible el servicio de decisiones;
la decisión puede cambiar después de generar el documento. No se vuelve a analizar la imagen.

Los correos identifican producto e identificador tanto en asunto como en texto/HTML. Se conservan
escape HTML, adjunto privado, outbox, política por estado/gravedad, captura de configuración,
plazos, locks, tokens y restricciones contra duplicados. El reloj de la base y el inicio del plazo
tras aceptación SMTP mantienen su comportamiento. USB no introduce otro ciclo ni otro worker.

## Asistente y RAG

Se preservan las 13 operaciones estructuradas, sus validaciones y SELECT parametrizados; el
modelo no puede generar ni ejecutar SQL libre. `filters.productType` es BOX, USB_CABLE o null.
Las consultas independientes sin producto cubren ambos y lo explicitan. En seguimientos se
hereda el producto con los filtros previos. Cambiar explícitamente producto elimina el filtro de
defecto anterior si no se indica otro; no se permite conservar una categoría incompatible.
PRODUCT_COMPARISON añade comparación de productos en el mismo periodo, con conteos y porcentajes
por producto. PERIOD_COMPARISON conserva comparación temporal. Sin evaluables no se inventa porcentaje.

Preguntas de demostración:

- ¿Cuántas cajas inspeccionamos hoy?
- ¿Cuántos cables USB inspeccionamos esta semana?
- ¿Cuál es el defecto más frecuente en cables USB?
- ¿Cuántos cables tenían el conector dañado?
- ¿Cuántos cables USB fueron rechazados automáticamente?
- Compara las inspecciones de cajas y cables.
- Muéstrame los últimos cinco cables defectuosos.
- ¿Qué porcentaje de cables presentó daños visibles?
- ¿Cuántos cables USB tuvieron defectos? → ¿Cuántos de esos fueron rechazados?

La gestión documental selecciona o corrige la clasificación. GENERAL se reserva para documentos
que realmente aplican a ambos productos. BOX recupera BOX+GENERAL, USB recupera USB_CABLE+GENERAL;
una categoría exclusiva también permite inferir el producto (TEAR→BOX, aislamiento→USB).
Una pregunta documental sin producto ni categoría inequívoca solo recupera GENERAL y lo explicita. Para criterios propios
de un producto, especificarlo. Un UUID documental explícito tampoco evita el filtro de producto.
Un documento sin clasificación, incompatible o en proceso no aporta evidencia.

La comprobación de disponibilidad precede al embedding: si no hay manual compatible no se consume
OpenRouter para recuperar/generar evidencia. Se distingue falta de manual de falta de pasajes
suficientes. Se conserva evaluación independiente, procedencia, citas por UUID/página, fragmentos
completos dentro del panel expandible y presentación resumida. Una consulta híbrida consulta los
datos reales y la documentación adecuada de forma independiente; no infiere incumplimiento ni
modifica decisiones. No se añade otra llamada al intérprete ni otro chatbot.

## Configuración y pruebas reales controladas

No hay claves ni modelos nuevos obligatorios. Mantener la configuración existente de OpenRouter,
Storage privado, SMTP, RAG, embeddings y pgvector. Aplicar 011 antes de usar los binarios nuevos.
Para empezar la demostración sin efectos, deshabilitar alertas con `visionguard.alerts.enabled=false`
en un entorno de prueba separado. Para probar correo, usar un servidor SMTP local de captura o
cuenta/buzón de prueba autorizado; nunca apuntar la prueba automatizada al SMTP real.

Procedimiento manual posterior a la revisión y ejecución de la migración:

1. Crear una inspección BOX con foto conocida y comparar categorías, resultado y recomendaciones
   con el comportamiento anterior; abrir también una caja histórica y comprobar evidencia/UUID.
2. Elegir USB y analizar fotografías propias de cables en buen estado y con aislamiento/conector
   visiblemente dañado; cubrir USB-A, USB-C y micro-USB. Incluir foto borrosa, ajena a un cable o
   con evidencia insuficiente para comprobar NOT_EVALUABLE. Verificar que no certifica funcionamiento.
3. Abrir resultados, historial y detalle. Comprobar filtro BOX, USB y todos; verificar paginación,
   búsqueda exacta, gráficas, fechas, porcentajes y evolución con un periodo rápido diferente.
4. Descargar PDF de ambos productos y uno histórico. Verificar etiquetas, foto, producto y decisión.
5. Con SMTP de captura y configuración explícita de prueba, inspeccionar USB defectuoso. Comprobar
   un correo y un ciclo; aceptar uno, rechazar otro y dejar vencer otro. Recargar y confirmar que
   no reaparecen correos ni decisiones duplicadas. Restaurar configuración de demostración acordada.
6. Ejecutar las preguntas anteriores y contrastar conteos contra el historial filtrado. Probar el
   seguimiento «de esos» y luego una pregunta independiente sobre cajas o ambos productos.
7. Sin manual USB, pedir criterios USB y confirmar aviso de ausencia sin citas de cajas.
8. Cargar un PDF USB de prueba con texto extraíble, sin secretos, seleccionando USB_CABLE.
   Preguntar por aislamiento y contrastar UUID/página y texto completo de cada cita con el PDF.
9. Preguntar «¿Cuántos cables tuvieron daños en el aislamiento y qué indica nuestro manual sobre
   ese defecto?». Contrastar datos y evidencia por separado. El manual DEMO no acredita una norma.
10. Repetir consulta BOX con su manual y una pregunta híbrida de cajas. Probar tema oscuro y móvil.

Estas pruebas reales consumen las APIs configuradas y crean datos; realizarlas solo después de
la revisión, en el entorno de prueba elegido. No se hicieron durante esta implementación.

## Validación automatizada y limitaciones

Java 21: suite Maven completa. Frontend: `npm test`, `npm run lint`, `npm run build`.
Además: `git diff --check`. Los resultados finales se registran en la entrega.
Las pruebas usan H2/JPA/JDBC y mocks HTTP/OpenRouter, Storage y JavaMailSender. La prueba de
migración ejecuta únicamente el ALTER aditivo de producto sobre filas H2 históricas y revisa el
contrato del script; **no ejecuta los triggers PL/pgSQL ni demuestra compatibilidad PostgreSQL real**.
El contrato de búsqueda verifica SQL y parámetros, no simula la matemática de pgvector.
Ninguna prueba demuestra precisión visual con fotografías reales.

La interpretación lingüística y el respaldo semántico siguen dependiendo del modelo y requieren
revisión humana. No hay OCR de PDFs escaneados ni verificación eléctrica. Clasificar manuales
incorrectamente puede aportar criterios inadecuados; GENERAL no debe usarse como atajo. Antes
de desplegar, revisar restricciones SQL reales no versionadas en el repositorio y validar 011 en
una copia PostgreSQL/pgvector. La aplicación conserva sus límites actuales de autenticación y
alcance local; esta fase no modifica ese diseño.

## Resultados de esta implementación (7 de diciembre de 2026)

| Comprobación | Resultado |
| --- | --- |
| Suite backend completa, Maven 3.10.2, Java 21.0.13.1 | 794 pruebas, 0 fallos, 0 errores, 0 omitidas; salida 0 |
| `npm test` | 219 pruebas en 18 archivos; salida 0 |
| `npm run lint` | Aprobado; salida 0 |
| `npm run build` | TypeScript y Vite aprobados; salida 0 |
| `git diff --check` | Sin errores; salida 0 |
| Navegador local con API sintética | Nueva inspección, dashboard, historial, detalle y documentos; claro/oscuro y escritorio/390 px |
| PDF local | BOX conserva sus pruebas; USB renderiza seis categorías y ambos estados vacíos |

Los informes de pruebas backend están en `target/surefire-reports`; los artefactos PDF/PNG locales
están en `target/multi-product-report-preview` y `target/multi-product-ui-preview`, excluidos de Git.
No son fotografías analizadas por un proveedor real. Se corrigió el desbordamiento horizontal del
input de fotografía oculto durante la comprobación visual. Se usó exclusivamente la caché local
de dependencias Maven; las pruebas no invocaron OpenRouter, Storage, SMTP ni PostgreSQL reales.

Estado Git al finalizar: rama `feature/multi-product-inspection`, HEAD `7217f72` conservado,
81 archivos rastreados modificados y 8 archivos nuevos sin rastrear. Sin cambios preparados en
el índice, commits, cambios de rama, merges, resets, rebases, tags ni push. No se aplicó 011.

## Inventario de archivos de esta fase

Archivos nuevos (sin rastrear hasta que el usuario decida agregarlos):

- `backend/MULTI_PRODUCT.md`
- `backend/sql/011_multi_product_inspections.sql`
- `backend/src/main/java/com/visionguard/backend/product/ProductType.java`
- `backend/src/test/java/com/visionguard/backend/product/MultiProductMigrationContractTest.java`
- `backend/src/test/java/com/visionguard/backend/product/ProductProfilesTest.java`
- `frontend/src/components/ProductSelect.tsx`
- `frontend/src/services/multiProduct.test.ts`
- `frontend/src/utils/products.ts`

Archivos existentes modificados:

- `backend/pom.xml`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantAnswerService.java`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantContracts.java`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantInterpreter.java`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantReadRepository.java`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantService.java`
- `backend/src/main/java/com/visionguard/backend/assistant/AssistantValidation.java`
- `backend/src/main/java/com/visionguard/backend/controller/InspectionController.java`
- `backend/src/main/java/com/visionguard/backend/controller/InspectionQueryController.java`
- `backend/src/main/java/com/visionguard/backend/dto/DefectDto.java`
- `backend/src/main/java/com/visionguard/backend/dto/InspectionDetail.java`
- `backend/src/main/java/com/visionguard/backend/dto/InspectionResponse.java`
- `backend/src/main/java/com/visionguard/backend/dto/InspectionSummary.java`
- `backend/src/main/java/com/visionguard/backend/entity/InspectionEntity.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/DocumentRetrievalService.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/KnowledgeContracts.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/KnowledgeController.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/KnowledgeDocumentService.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/KnowledgeRepository.java`
- `backend/src/main/java/com/visionguard/backend/knowledge/RagAssistantService.java`
- `backend/src/main/java/com/visionguard/backend/notification/NotificationMailService.java`
- `backend/src/main/java/com/visionguard/backend/report/InspectionPdfRenderer.java`
- `backend/src/main/java/com/visionguard/backend/report/ReportLabels.java`
- `backend/src/main/java/com/visionguard/backend/report/ReportSummaryCards.java`
- `backend/src/main/java/com/visionguard/backend/repository/DefectRepository.java`
- `backend/src/main/java/com/visionguard/backend/repository/InspectionRepository.java`
- `backend/src/main/java/com/visionguard/backend/service/InspectionPersistenceService.java`
- `backend/src/main/java/com/visionguard/backend/service/InspectionQueryService.java`
- `backend/src/main/java/com/visionguard/backend/service/InspectionReportService.java`
- `backend/src/main/java/com/visionguard/backend/service/InspectionService.java`
- `backend/src/main/java/com/visionguard/backend/service/OpenRouterService.java`
- `backend/src/test/java/com/visionguard/backend/assistant/AssistantHybridIntegrationTest.java`
- `backend/src/test/java/com/visionguard/backend/assistant/AssistantIntegrationTest.java`
- `backend/src/test/java/com/visionguard/backend/assistant/AssistantInterpreterTest.java`
- `backend/src/test/java/com/visionguard/backend/knowledge/KnowledgeLifecycleTest.java`
- `backend/src/test/java/com/visionguard/backend/knowledge/RagAssistantTest.java`
- `backend/src/test/java/com/visionguard/backend/knowledge/RetrievalAndGroundingTest.java`
- `backend/src/test/java/com/visionguard/backend/knowledge/VectorSqlContractTest.java`
- `backend/src/test/java/com/visionguard/backend/notification/InspectionDecisionIntegrationTest.java`
- `backend/src/test/java/com/visionguard/backend/notification/NotificationMailServiceTest.java`
- `backend/src/test/java/com/visionguard/backend/report/InspectionPdfRendererTest.java`
- `backend/src/test/java/com/visionguard/backend/report/ReportSummaryCardsTest.java`
- `backend/src/test/java/com/visionguard/backend/service/InspectionPersistenceServiceTest.java`
- `backend/src/test/java/com/visionguard/backend/service/InspectionQueriesTest.java`
- `backend/src/test/java/com/visionguard/backend/service/InspectionReportServiceTest.java`
- `backend/src/test/java/com/visionguard/backend/service/OpenRouterServiceTest.java`
- `backend/src/test/resources/inspection-persistence-test.sql`
- `backend/src/test/resources/quality-rag-metadata-test.sql`
- `frontend/package-lock.json`
- `frontend/package.json`
- `frontend/src/components/AnalysisProvider.tsx`
- `frontend/src/components/AssistantResult.tsx`
- `frontend/src/components/DashboardCharts.tsx`
- `frontend/src/components/EvolutionChart.tsx`
- `frontend/src/components/InspectionImage.tsx`
- `frontend/src/components/InspectionResults.tsx`
- `frontend/src/components/InspectionTable.tsx`
- `frontend/src/components/PhotoModal.tsx`
- `frontend/src/components/ReportDownloadButton.test.tsx`
- `frontend/src/components/ReportDownloadButton.tsx`
- `frontend/src/components/ui-refinement.test.tsx`
- `frontend/src/hooks/analysisContext.ts`
- `frontend/src/index.css`
- `frontend/src/layouts/AppLayout.tsx`
- `frontend/src/pages/AssistantPage.tsx`
- `frontend/src/pages/DashboardPage.tsx`
- `frontend/src/pages/DetailPage.tsx`
- `frontend/src/pages/DocumentsPage.test.tsx`
- `frontend/src/pages/DocumentsPage.tsx`
- `frontend/src/pages/HistoryPage.tsx`
- `frontend/src/pages/NewInspectionPage.tsx`
- `frontend/src/pages/workflows.test.tsx`
- `frontend/src/services/api.ts`
- `frontend/src/services/assistantApi.ts`
- `frontend/src/services/knowledgeApi.ts`
- `frontend/src/test/fixtures.ts`
- `frontend/src/types/assistant.ts`
- `frontend/src/types/inspection.ts`
- `frontend/src/types/knowledge.ts`
- `frontend/src/utils/labels.ts`
- `frontend/src/utils/validation.ts`
