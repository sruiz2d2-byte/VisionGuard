# VisionGuard — fase 10, objetivo v0.7.0

RAG y gestión de manuales PDF integrados en el asistente existente. La implementación se desarrolla en `feature/rag`, sin commits, migraciones ejecutadas, buckets creados ni consumo real de OpenRouter. RAG está **deshabilitado por defecto**. Las inspecciones, decisiones, notificaciones, PDF de reportes, dashboard y las 13 consultas de la fase 9 siguen funcionando sin tablas documentales.

## 1. Arquitectura y flujo de carga

`KnowledgeController → KnowledgeDocumentService → PdfTextProcessor → KnowledgeRepository / DocumentStorage / EmbeddingService`.

1. El usuario selecciona y confirma un PDF en `/documentos`; no hay cargas automáticas.
2. Se valida nombre, extensión, tamaño leído y firma real `%PDF-`. El MIME del navegador no se usa como prueba.
3. Se calcula SHA-256, se comprueba duplicidad y PDFBox valida/extrae el texto por página. Esta validación ocurre **antes de reservar Storage**, para evitar originales corruptos o sin texto almacenados innecesariamente.
4. Se registra PROCESSING con ruta `visionguard/<UUID>.pdf` y token de procesamiento. Una restricción UNIQUE de hash resuelve también cargas duplicadas concurrentes.
5. Se carga el original en el bucket privado configurado, sin sobrescritura, y se confirma su disponibilidad en el catálogo.
6. Se generan embeddings por lotes limitados. Solo al completar todos los lotes se reemplazan los fragmentos y se publica READY en una transacción.
7. Los errores posteriores al registro dejan FAILED con código diagnóstico controlado; no se guardan cuerpos privados del proveedor. El original confirmado se conserva para reintentar.

Los endpoints de carga y reintento son síncronos. GET permite observar PROCESSING desde otra solicitud. No hay cola ilimitada, tarea recurrente ni planificador nuevo. Si se cierra el navegador, el servidor puede terminar una operación ya recibida: actualizar la lista antes de volver a cargar.

## 2. Extracción y fragmentación

Se reutiliza **Apache PDFBox 3.0.8**, sin dependencias nuevas y sin OCR. Se rechazan PDFs vacíos, corruptos, cifrados/protegidos, sin texto útil, con demasiadas páginas, demasiado texto o demasiados fragmentos.

La extracción conserva el número físico de página del PDF, comenzando en 1. No interpreta la numeración impresa dentro del manual. Normaliza espacios y saltos de línea, manteniendo párrafos, números, unidades, identificadores y umbrales.

Los fragmentos se generan **dentro de cada página**, por defecto hasta 1200 caracteres y con 180 de superposición. Se prefieren límites de párrafo o palabra cuando es posible. `pageStart` y `pageEnd` son verificables y normalmente iguales. Las tablas complejas, columnas y órdenes de lectura dependen de PDFBox; comprobar siempre el original.

El tamaño del archivo, texto de salida, páginas y fragmentos están limitados. La extracción usa un pool acotado, sin cola, con cancelación por timeout y comprobaciones durante la escritura del texto. PDFBox funciona dentro de la JVM: estos controles **no constituyen aislamiento duro de CPU/memoria para PDFs hostiles**. Antes de admitir archivos públicos se recomienda un proceso/contenedor de extracción con límites del sistema operativo. Un parser que no responda a una interrupción puede ocupar su trabajador hasta terminar; no se crean trabajadores sin límite.

## 3. Embeddings y costes

Opción predeterminada: **`openai/text-embedding-3-small`**, solicitando **1536 dimensiones** a `POST /api/v1/embeddings` de OpenRouter. Se reutilizan URL y credenciales existentes mediante `openRouterRestClient`; no se utiliza el endpoint de chat para fabricar vectores. El transporte RAG tiene tiempos y tamaños propios y se comparte entre embeddings y selección de evidencia.

La [referencia oficial de embeddings](https://openrouter.ai/docs/api/api-reference/embeddings/submit-an-embedding-request) documenta este modelo y el parámetro de 1536 dimensiones. La [ficha del modelo](https://openrouter.ai/openai/text-embedding-3-small), consultada el **5 de diciembre de 2026**, muestra **USD 0.02 por millón de tokens de entrada** y contexto de aproximadamente 8K. No es gratuito. Precio, disponibilidad, acceso de la cuenta y costes de la respuesta de chat pueden cambiar; comprobarlos antes de habilitarlo.

Cada lote valida número de resultados, índices únicos, orden, dimensión exacta, valores numéricos finitos, norma no nula y modelo devuelto cuando esté presente. Entrada: hasta 4000 caracteres y 8000 bytes UTF-8 por texto; lotes de hasta 8 por defecto y 32000 bytes UTF-8 en total. El indexador divide los lotes para respetar el presupuesto de bytes. La respuesta se limita antes de deserializarla. Los errores HTTP, de formato, autenticación, cuota y timeout no se convierten en búsquedas ficticias.

Documentos y preguntas usan **la misma configuración** de modelo/dimensión. `openrouter/free` puede seguir siendo el modelo de chat; no se considera un modelo de embeddings. El modelo de chat se usa para interpretar la pregunta y seleccionar pasajes relevantes; no se exige JSON Schema nativo. Si incumple el contrato, se devuelve error controlado.

## 4. Configuración

Los valores siguientes pueden configurarse como variables de entorno. No modificar ni publicar claves privadas:

| Variable | Predeterminado |
| --- | --- |
| `RAG_ENABLED` | `false` |
| `RAG_EMBEDDING_MODEL` | `openai/text-embedding-3-small` |
| `RAG_EMBEDDING_DIMENSIONS` | `1536` |
| `RAG_STORAGE_BUCKET` | `quality-manuals` |
| `RAG_MAX_DOCUMENT_SIZE` | `5MB` |
| `RAG_MAX_DOCUMENT_PAGES` | `150` |
| `RAG_CHUNK_SIZE` | `1200` caracteres |
| `RAG_CHUNK_OVERLAP` | `180` caracteres |
| `RAG_SEARCH_TOP_K` | `5` |
| `RAG_MIN_SIMILARITY` | `0.4` |

En propiedades Spring se admite el prefijo `visionguard.rag.*` (por ejemplo, `visionguard.rag.search-top-k=5`). Límites adicionales configurables:

| Propiedad | Predeterminado |
| --- | --- |
| `max-chunks` | 500 por documento |
| `max-extracted-characters` | 500000 por documento; hasta 40000 de salida por página |
| `embedding-batch-size` | 8; máximo absoluto 16 |
| `max-context-characters` | 9000 para la pregunta y evidencia serializada seleccionada |
| `extraction-timeout` | 20s |
| `processing-timeout` | 120s, comprobado entre fases y lotes |
| `provider-timeout` | 15s para embeddings; conexión 5s |
| `grounding-timeout` | 35s para selección documental; configurable de 100ms a 60s |
| `grounding-model` | Hereda `openrouter.model` si no se configura `RAG_GROUNDING_MODEL` |
| `max-concurrent-processing` | 2, también limita descargas de originales |
| `max-concurrent-queries` | 4 solicitudes RAG |

Las llamadas externas que estén en curso conservan su timeout de transporte; el límite de procesamiento es cooperativo entre fases. Los queries SQL documentales tienen timeout de 5s por sentencia y transacciones de 8–10s. La UI aborta consultas del asistente a los 150s y operaciones documentales a los 180s. Cambiar límites largos exige revisar también estos valores del cliente.

El límite multipart existente sigue en 5MB por archivo y 6MB por solicitud, coherente con el valor predeterminado RAG. Si se aumenta `RAG_MAX_DOCUMENT_SIZE`, ajustar también `SPRING_SERVLET_MULTIPART_MAX_FILE_SIZE` y `SPRING_SERVLET_MULTIPART_MAX_REQUEST_SIZE`, así como el bucket. La validación independiente de fotografías conserva su límite existente.

## 5. Supabase: preparación manual exacta

**Nada de esta sección fue ejecutado sobre Supabase durante la implementación.** Mantener RAG deshabilitado hasta completar la preparación.

### A. Revisar pgvector y aplicar SQL

En el SQL Editor del proyecto correcto, comprobar primero:

```sql
select current_user;
select e.extname,e.extversion,n.nspname as extension_schema
from pg_extension e join pg_namespace n on n.oid=e.extnamespace
where e.extname='vector';
```

Abrir `backend/sql/010_quality_documents_rag.sql`, revisarlo y ejecutar **el archivo completo manualmente**. Crea `vector` en el esquema `extensions` si no existe, `quality_documents`, `quality_document_chunks`, restricciones, índices del catálogo y RLS. No altera tablas de inspección o decisión.

Esta implementación usa explícitamente `extensions.vector`, `extensions.vector_dims`, `extensions.vector_norm` y `OPERATOR(extensions.<=>)`. Si `vector` ya está instalado en otro esquema, la migración aborta sin moverlo ni alterar datos. Coordinar una configuración compatible con el administrador antes de continuar; no mover una extensión compartida sin revisar aplicaciones dependientes. No basta con habilitarla en otro esquema y continuar.

La columna usa `vector` con dimensiones verificadas por fila, en coherencia con la [documentación de pgvector](https://github.com/pgvector/pgvector#can-i-store-vectors-with-different-dimensions-in-the-same-column). Cada fragmento tiene modelo/dimensión y FK compuesta al documento. No se evalúan distancias entre generaciones incompatibles. No hay índice HNSW: para una colección pequeña se usa búsqueda exacta por coseno, evitando configuración y memoria innecesarias.

### B. Permisos del rol JDBC

Las tablas tienen RLS y no otorgan acceso a `PUBLIC`, `anon` o `authenticated`. Con un rol propietario/BYPASSRLS, como la conexión administrativa habitual, comprobar sus permisos. Con un rol JDBC restringido, sustituir **`visionguard_backend` por el rol real dedicado al servidor** y ejecutar manualmente:

```sql
grant usage on schema public,extensions to visionguard_backend;
grant select,insert,update,delete on public.quality_documents,public.quality_document_chunks to visionguard_backend;
create policy quality_documents_backend on public.quality_documents
  for all to visionguard_backend using (true) with check (true);
create policy quality_chunks_backend on public.quality_document_chunks
  for all to visionguard_backend using (true) with check (true);
```

Estas políticas son exclusivamente para un rol secreto del backend, nunca para usuarios del navegador. No conceder acceso a las tablas documentales a `anon`/`authenticated`. No se cambian permisos existentes de inspecciones o decisiones. Para uso público será necesario aislamiento por usuario/organización.

### C. Crear el bucket privado

En Supabase Dashboard → Storage → New bucket:

1. Nombre/ID: **`quality-manuals`**, o el configurado en `RAG_STORAGE_BUCKET`.
2. Mantener **Public bucket desactivado**.
3. Tamaño máximo de archivo: **5 MB**, coherente con el backend.
4. Tipo MIME permitido: **`application/pdf`**.
5. Guardar. No crear políticas públicas de lectura o subida para este bucket.

El backend utiliza la configuración privada de Storage ya existente (`supabase.url`, `supabase.secret-key`). No poner la clave en variables Vite ni en PostgreSQL. Los originales se abren mediante el backend, sin URLs públicas permanentes. [Referencia de buckets privados y restricciones](https://supabase.com/docs/guides/storage/buckets/creating-buckets).

### D. Habilitar la aplicación

En la configuración local de ejecución de Spring, usando la clave de OpenRouter ya existente:

```text
RAG_ENABLED=true
RAG_EMBEDDING_MODEL=openai/text-embedding-3-small
RAG_EMBEDDING_DIMENSIONS=1536
RAG_STORAGE_BUCKET=quality-manuals
```

Reiniciar Spring con Java 21. No hay comprobación de pago ni conexión RAG durante el arranque. Un proveedor/modelo no disponible produce error al realizar la operación, sin simular embeddings.

## 6. Recuperación semántica y respuestas

`AssistantInterpreter → plan validado → RagAssistantService → DocumentRetrievalService → EmbeddingService → KnowledgeRepository.search → GroundedAnswerService`.

Solo DOCUMENT_QUERY e HYBRID_QUERY activan RAG. Las 13 intenciones estructuradas y `/overview` no generan embeddings ni consultan tablas documentales. Se permite filtrar hasta cinco UUID de documento.

Se comprueba si hay documentos READY compatibles antes de generar el embedding de la pregunta. La consulta usa parámetros JDBC para vector, modelo, dimensión, umbral, IDs y límite. Una CTE MATERIALIZED filtra modelo, dimensión y estado **antes** de calcular `1 - distancia coseno`. Todos los cálculos vectoriales ocurren en PostgreSQL; no se cargan los documentos en memoria para comparar vectores.

Se recuperan como máximo `2 × topK` candidatos y se entregan hasta `topK`, eliminando texto idéntico por documento y respetando el presupuesto de contexto. El umbral inicial 0.4 es una heurística ajustable, **no un valor calibrado ni prueba de pertinencia**. Es necesario validarlo con manuales y preguntas reales en español; aumentar el umbral puede perder evidencia, disminuirlo puede introducir pasajes irrelevantes.

El grounding utiliza dos contratos cerrados. Selección: `{"insufficient":false,"chunkIds":["UUID recuperado"]}`. Solo se admiten IDs recuperados, únicos y máximo cuatro, sin citas ni explicaciones generadas.

Auditoría independiente: `{"sufficient":true,"assessments":[{"chunkId":"UUID seleccionado","relevant":true,"directSupport":true,"completeContext":true}]}`. Recibe la pregunta y los textos originales seleccionados, sin justificaciones del selector. Debe cubrir exactamente todos los IDs una vez. Todos los indicadores deben ser true: pertinencia, respaldo directo y contexto completo con negaciones, excepciones, umbrales y unidades. Un ID válido o la mera similitud temática no bastan. Un respaldo insuficiente devuelve NO_EVIDENCE sin fuentes.

Spring construye las citas con el texto completo y metadatos del snapshot autorizado de PostgreSQL/pgvector ya recuperado por DocumentRetrievalService. No relee entre selección y publicación, evitando carreras con reindexación. No copia ni normaliza texto del modelo: el modelo no devuelve citas. Máximo 4000 caracteres por fuente y 8000 seleccionados en total; si se excede se declara insuficiencia sin cortar condiciones. El frontend valida el nuevo máximo de 4000.

No se publican afirmaciones generativas adicionales. La evaluación semántica sigue siendo probabilística, puede equivocarse y requiere revisión humana; no constituye prueba formal de pertinencia ni de incumplimiento. La procedencia y literalidad son verificadas por el backend. Errores, JSON malformado, truncamiento, IDs inventados y auditorías incompletas se rechazan sin fabricar respuestas ni reintentar.

Los logs RAG_GROUNDING_PHASE distinguen selection y assessment. RAG_GROUNDING_VALIDATION informa VERIFIED o insuficiencia. Solo se registran motivos constantes y conteos, nunca preguntas, documentos, respuestas privadas ni IDs de citas.

## 7. Consultas híbridas y contexto

HYBRID_QUERY aplica los filtros/fechas validados a la operación autorizada INSPECTION_SEARCH y obtiene cifras y tarjetas reales mediante los servicios de fase 9. Después recupera manuales. El modelo documental **no recibe las cifras ni descripciones de inspecciones** para reescribirlas: el backend combina ambos resultados en bloques «Datos de inspecciones» y «Evidencia documental».

Los registros se presentan como posibles casos para revisión humana. No se determina incumplimiento si faltan medidas, evidencias o aplicabilidad, y no se cambia ninguna decisión.

El contexto de versión 1 incorpora opcionalmente `plan.knowledge={query,documentIds}` y conserva filtros de defectos. Una consulta documental sobre roturas puede continuar con un conteo estructurado de «ese defecto» sin generar nuevos embeddings. Los campos nuevos son opcionales para clientes anteriores; los resultados numéricos del navegador no son fuente de verdad. El chat permanece en `/asistente`, con sus gráficas, métricas, tarjetas y conversación en memoria.

En un seguimiento documental o híbrido sin nueva `knowledge`, se conserva solo el alcance `documentIds` del contexto y se busca con la pregunta actual. No se reutiliza el texto de la pregunta anterior. Los filtros y fechas se heredan según las reglas de fase 9; una pregunta independiente con `followUp:false` conserva exclusivamente su nuevo plan.

El intérprete normaliza únicamente campos opcionales ausentes: filtros escalares a `null`, `decisions` a `[]`, `dates.days/from/to` a `null`, `knowledge` a `null` y `knowledge.documentIds` a `[]`. Siguen siendo obligatorios `intent`, los objetos `filters`/`dates`, `dates.range`, `limit`, `presentation`, `followUp` y, cuando hay `knowledge`, su `query`. Los valores explícitos se validan sin coerción; se rechazan campos desconocidos, SQL, operaciones desconocidas, UUID inválidos, claves duplicadas, límites y fechas incompatibles. El contrato enviado al navegador sigue siendo completo.

`ASSISTANT_INVALID_PLAN` se genera en `AssistantInterpreter`, antes de cualquier SELECT o consulta RAG. Los logs incluyen solo motivos constantes (`PLAN_SHAPE`, `PLAN_JSON`, `UNKNOWN_FIELD`, `PLAN_CONTRACT`, `PLAN_VALIDATION`, etc.), sin pregunta, plan, valores rechazados ni mensajes internos del proveedor. El mensaje genérico por sí solo no permite determinar retrospectivamente qué campo falló.

`AssistantHybridIntegrationTest` usa la pregunta exacta «¿Cuántas inspecciones con roturas tuvimos esta semana y qué indica nuestro manual de calidad sobre este defecto?», tanto en conversación nueva como después de una consulta documental. El intérprete HTTP y el verificador de citas son reales; los SELECT se ejecutan sobre H2 aislado, y el índice documental y los proveedores están simulados. Comprueba conteos sin duplicar inspecciones con varios defectos, gravedad global/individual, fechas locales, resultados vacíos, citas de página 2, las 13 operaciones originales y planes malformados. Compara las tablas antes y después para detectar escrituras. Estas pruebas no sustituyen la validación del despliegue real en PostgreSQL/pgvector.

### Tokens, etapas y timeouts

Una consulta híbrida realiza hasta cuatro llamadas externas: interpretación, embeddings, selección de IDs y auditoría de respaldo. Cada llamada de grounding usa 1800 tokens y el modelo configurado. No se reescriben estadísticas. La auditoría es una llamada adicional deliberada con coste, no un reintento; se omite si no hay selección válida.

Las dos llamadas de chat envían `stream:false` y `Accept: application/json`. Una respuesta SSE inesperada se rechaza con el motivo `UNEXPECTED_STREAM`. Un registro de OpenRouter que indique `Streaming:true` requiere correlacionar el ID y la versión desplegada; no demuestra que el código actual haya solicitado streaming ni identifica por sí solo la etapa.

`finish_reason=length` indica un límite de generación; HTTP 200 no significa que el JSON esté completo. El intérprete devuelve `ASSISTANT_PROVIDER_TRUNCATED`; la selección documental devuelve `RAG_PROVIDER_TRUNCATED`, ambos HTTP 502. No se completan llaves ni se acepta la parte disponible. JSON incompleto sin esa señal se rechaza como JSON inválido (`PLAN_JSON`, `ENVELOPE_JSON` o `GROUNDING_JSON`), sin afirmar que el motivo haya sido el límite de tokens. Un plan completo que viola el contrato sigue rechazándose mediante las validaciones existentes.

Los presupuestos externos suman 25s + 15s + 35s + 35s = 110s. Añadir hasta 15s de transacción estadística y las lecturas del índice (5s por sentencia). La UI espera hasta 150s. No es un plazo global garantizado y debe revisarse si se amplían límites. Cada llamada conserva su timeout; no se ha cambiado automáticamente el modelo.

Para IntelliJ: Run → Edit Configurations → configuración Spring Boot/Application del backend → Environment variables. Añadir `RAG_GROUNDING_TIMEOUT=35s` y `RAG_GROUNDING_MODEL=<ID exacto del modelo>`, y reiniciar el backend. Por ejemplo, `RAG_GROUNDING_MODEL=openai/gpt-5.4-mini` fija el candidato de pago discutido para grounding; no se activa por defecto. `RAG_GROUNDING_MODEL=openrouter/free` mantiene explícitamente el router gratuito, sin fijar un modelo concreto. Alternativamente usar Program arguments: `--visionguard.rag.grounding-model=<ID> --visionguard.rag.grounding-timeout=35s`; los argumentos prevalecen sobre el entorno. No es necesario cambiar la clave existente. El intérprete sigue usando `visionguard.assistant.model` y embeddings `RAG_EMBEDDING_MODEL`.

Los logs `RAG_CALL_END` registran `requestedModel`, `stage`, `timeoutMs`, `elapsedMs`, `outcome` y `queryId`. `AI_PROVIDER_RESPONSE` añade `resolvedModel` si el proveedor lo devuelve, usando caracteres y longitud restringidos. En un timeout sin respuesta solo se conoce el modelo solicitado: no se inventa qué modelo eligió `openrouter/free`. Nunca se registran fragmentos, vectores, preguntas ni credenciales. No hay reintentos automáticos.

Para reducir la variabilidad conviene evaluar y fijar un modelo específico para el intérprete mediante `visionguard.assistant.model`, conservando los validadores. Por ejemplo, los argumentos `--visionguard.assistant.model=openai/gpt-5.4-mini --visionguard.assistant.max-tokens=2048` seleccionan un candidato de pago solo para interpretar planes; no cambian el modelo visual, el selector documental ni los embeddings. Esta configuración no se activa automáticamente. `openrouter/free` selecciona entre modelos disponibles, y un solo fallo no demuestra la tasa de cumplimiento de uno de ellos. Elevar tokens reduce el riesgo del corte observado, pero no garantiza que un modelo siga el contrato. La adopción de JSON Schema nativo requeriría comprobar compatibilidad de modelo y proveedor; este cambio mantiene el protocolo actual y todas las validaciones locales.

Referencias oficiales: [finalización y errores](https://github.com/OpenRouterTeam/docs/blob/main/api_reference/errors-and-debugging.mdx), [router gratuito](https://openrouter.ai/docs/guides/routing/routers/free-router), [salida estructurada](https://openrouter.ai/docs/guides/features/structured-outputs) y [modelo candidato](https://openrouter.ai/openai/gpt-5.4-mini).

## 8. Endpoints y contrato de citas

| Método y ruta | Acción |
| --- | --- |
| GET `/api/knowledge/capabilities` | Disponibilidad y límites; no accede a tablas ni proveedores |
| POST `/api/knowledge/documents` | Campo multipart `file`; valida, guarda e indexa; 201 al completar |
| GET `/api/knowledge/documents?page=0&size=20` | Catálogo paginado, máximo 50 por página |
| GET `/api/knowledge/documents/{id}` | Metadatos públicos controlados, sin ruta ni bucket interno |
| GET `/api/knowledge/documents/{id}/file` | PDF autenticado desde Storage, `application/pdf`, `no-store`, `nosniff` |
| POST `/api/knowledge/documents/{id}/retry` | Reintento/reindexación explícita del original |
| DELETE `/api/knowledge/documents/{id}` | Limpieza controlada del original y fragmentos; 204 |
| POST `/api/assistant/query` | Conservado; admite DOCUMENT_QUERY e HYBRID_QUERY y nuevas fuentes |
| GET `/api/assistant/overview` | Conservado; resumen estructurado sin RAG |

Extensión aditiva de la respuesta del chat:

```typescript
{
  // Los campos de fase 9 se mantienen.
  sourceKind: 'INSPECTIONS' | 'DOCUMENTS' | 'HYBRID' | 'NONE',
  sources: [{
    documentId: string,       // UUID real recuperado
    documentName: string,     // Nombre del catálogo
    chunkId: string,          // UUID real recuperado
    pageStart: number,        // Página física de PDFBox, desde 1
    pageEnd: number,
    excerpt: string,          // Pasaje literal verificado
    sourceType: 'QUALITY_MANUAL'
  }]
}
```

Los enlaces se construyen exclusivamente como `/api/knowledge/documents/<UUID>/file#page=<n>`. React valida IDs/páginas, abre el original y muestra la página como alternativa si el visor no respeta `#page`. No acepta URLs del modelo, no interpreta HTML y mantiene el texto documental como dato no confiable.

## 9. Reintento, eliminación y reindexación

- FAILED: reintentar desde la lista. La descarga comprueba firma, tamaño y SHA-256 del original. Si una carga tuvo resultado incierto, el reintento intenta recuperar el objeto exacto gestionado y confirmar su disponibilidad.
- PROCESSING activo: otro reintento o eliminación devuelve 409, evitando costes duplicados. Si el proceso quedó abandonado, se puede recuperar una vez superado `processing-timeout + 60s`; usar «Recuperar procesamiento» y actualizar el estado. Un token reemplazado nunca puede publicar resultados.
- READY: `/retry` permite reindexación explícita. Cuando cambia modelo o dimensión, la UI muestra incompatibilidad y el botón Reindexar; las búsquedas excluyen la generación anterior. Si cambia fragmentación sin cambiar modelo, invocar `/retry` explícitamente para los documentos afectados.
- DELETING: el documento queda fuera de búsquedas antes de llamar a Storage. Si falla Storage o la eliminación final de PostgreSQL, se conserva el registro para «Reintentar eliminación». Solo se elimina `visionguard/<UUID>.pdf` de un documento gestionado, nunca una ruta recibida del cliente. Tras confirmar Storage, la FK elimina fragmentos al borrar la fila.
- Un fallo de base de datos puede impedir guardar el diagnóstico y dejar PROCESSING recuperable. No se pueden garantizar transacciones atómicas entre Storage y PostgreSQL; las filas y rutas persistentes permiten recuperación. Si Storage falla de modo incierto, eliminar el documento vuelve a intentar limpiar su ruta exacta.
- Las citas históricas pueden dejar de abrirse después de eliminar un documento. El contenido del chat sigue siendo una instantánea; un 404 no se transforma en un enlace público alternativo.

Para cambiar modelo: detener nuevas cargas, configurar el nuevo modelo/dimensión, reiniciar y reindexar explícitamente cada documento. El tipo vectorial admite la nueva dimensión dentro de los límites (máximo 4096); no se mezclan generaciones ni se convierten vectores antiguos. La selección de un modelo diferente requiere comprobar que su proveedor admita los parámetros solicitados. No se descarga ni entrena un modelo local.

## 10. Errores habituales

| Código | Acción |
| --- | --- |
| RAG_DISABLED | Completar configuración manual y habilitar RAG |
| RAG_MODEL_NOT_CONFIGURED | Configurar un modelo de embeddings real |
| KNOWLEDGE_DATABASE_UNAVAILABLE | Revisar migración, esquema vector y permisos JDBC |
| INVALID_QUALITY_PDF | PDF corrupto/protegido/sin texto o con límites excedidos; no hay OCR |
| QUALITY_PDF_TOO_LARGE | Revisar límites de aplicación, multipart y bucket |
| DUPLICATE_DOCUMENT | Revisar documento existente; no volver a consumir embeddings por una carga repetida |
| RAG_PROVIDER_UNAVAILABLE / RAG_PROVIDER_TIMEOUT | Revisar modelo, crédito, acceso y disponibilidad; reintento manual |
| ASSISTANT_PROVIDER_TRUNCATED / RAG_PROVIDER_TRUNCATED | Salida cortada por límite de tokens; revisar modelo y presupuesto de la etapa, sin aceptar JSON parcial |
| RAG_INVALID_RESPONSE | Proveedor devolvió vector/cita inválida; no se publican resultados ficticios |
| DOCUMENT_STORAGE_ERROR / DOCUMENT_STORAGE_TIMEOUT | Revisar bucket privado, clave del servidor, límites y conectividad |
| DOCUMENT_ORIGINAL_MISSING | Recuperar el original desde la fuente, eliminar el registro y volver a subirlo |
| DOCUMENT_BUSY / RAG_BUSY | Esperar o recuperar un procesamiento abandonado; no hay cola ilimitada |

Las respuestas de error no incluyen cuerpos del proveedor, claves, conexiones JDBC o configuración SMTP.

## 11. Pruebas automatizadas y revisión visual

Se generan PDFs locales de prueba y se simulan Storage, embeddings y respuestas de OpenRouter. H2 comprueba metadatos, transacciones, recuperación, sustitución atómica y cascadas. El dominio `extensions.vector` de la fixture H2 es **solo texto**: no verifica vectores ni operadores. `VectorSqlContractTest` comprueba SQL cerrado y parámetros JDBC, no similitud matemática.

No hay daemon Docker accesible en este entorno; no se ejecutó PostgreSQL con pgvector aislado. La migración real, operadores, permisos y recuperación semántica sobre PostgreSQL requieren la prueba manual siguiente. No se ha declarado que H2 sustituya esa verificación.

```powershell
# JAVA_HOME debe apuntar a Java 21.
cd backend
.\mvnw.cmd test
cd ../frontend
npm run build
npm run lint
npm test
cd ..
git diff --check
```

En este equipo se utiliza la caché Maven local existente bajo `backend/target/email-maven-repository`, su mirror de archivos `target/email-test-settings.xml` y permisos de lectura ampliados para JAR. No se cambió configuración global de Maven/Git ni se descargaron modelos. Resultados definitivos e inventario se entregan en el reporte final de la sesión.

Resultados finales de implementación:

- **Backend: 557 pruebas**, sin fallos, errores ni pruebas omitidas, ejecutadas con Java 21. Son 68 casos más que los 489 de la fase 9, incluyendo las nuevas intenciones y el plan antiguo sin `knowledge`.
- **Frontend: 193 pruebas en 17 archivos**, todas correctas; 31 casos nuevos de documentos, API y citas.
- `npm run build`, `npm run lint` y comprobación de diferencias: correctos. No hay dependencias nuevas ni advertencias de tamaño de chunks en el build final.
- Revisión visual ejecutada en Edge headless sobre localhost con API y documentos sintéticos: catálogo, estados, confirmación de eliminación, respuesta híbrida y fuentes; temas claro/oscuro y vista móvil de 390 px sin desbordamiento horizontal.
- Se abrió un PDF sintético de ocho páginas con las cabeceras de seguridad del endpoint y `#page=3`; el visor mostró la página 3 y el pasaje citado correcto. No se abrió ningún manual real ni se contactó con Storage real.
- Capturas y pruebas visuales auxiliares: `target/rag-documents-light.png`, `rag-documents-dark.png`, `rag-documents-mobile.png`, `rag-delete-confirmation.png`, `rag-hybrid-light.png`, `rag-hybrid-dark.png` y `rag-pdf-viewer.png`.

## 12. Primera prueba manual real

Estas acciones **quedan a cargo del usuario** y pueden consumir crédito de OpenRouter:

1. Completar la sección 5 (migración manual, permisos y bucket privado). Confirmar que las dos tablas nuevas están vacías y con RLS.
2. Configurar las cuatro variables de habilitación/modelo/dimensión/bucket y la clave privada ya usada por OpenRouter.
3. Para la revisión, arrancar Spring con Java 21 y los argumentos existentes `--visionguard.alerts.enabled=false --visionguard.decisions.poll-delay-ms=86400000`. Retrasan el planificador de decisiones 24 horas; detener esta instancia al terminar, antes de ese plazo.
4. Ejecutar `npm run dev` en frontend. Abrir `/documentos`, seleccionar un **PDF propio con texto extraíble y criterios conocidos**, y confirmar «Cargar e indexar». Comprobar READY, páginas y modelo.
5. Verificar en SQL Editor, solo lectura:

```sql
select id,original_name,status,page_count,embedding_model,embedding_dimensions,error_code
from public.quality_documents order by uploaded_at desc;
select document_id,chunk_number,page_start,page_end,extensions.vector_dims(embedding) as dimensions
from public.quality_document_chunks order by document_id,chunk_number limit 20;
```

6. Abrir `/asistente` y preguntar por un criterio que conste en ese PDF. Abrir cada fuente y contrastar texto y página con el original. Preguntar algo ausente y verificar ausencia de evidencia, sin contenido inventado.
7. Preguntar por un defecto del manual y después «¿Y cuántas cajas con ese defecto detectamos esta semana?». Verificar filtros, cifras de inspecciones y ausencia de citas documentales fabricadas en el conteo.
8. Formular una pregunta híbrida que combine criterios del manual con inspecciones reales. Contrastar las tarjetas y comprobar la advertencia de revisión humana, sin cambios en decisiones.
9. Subir el mismo PDF otra vez: debe devolver DUPLICATE_DOCUMENT sin otra carga/indexación. Probar otro documento distinto para verificar fuentes independientes.
10. Si se desea probar reindexación, hacerlo explícitamente con el botón o `/retry`. Esta operación consume embeddings nuevamente. No mezclar manualmente vectores de modelos distintos.
11. Eliminar un documento de prueba desde `/documentos`, confirmar y comprobar desaparición del original y sus fragmentos. Esta acción es manual y explícita; no afecta inspecciones.
12. Deshabilitar RAG y reiniciar para verificar que el resumen y las consultas de inspecciones siguen funcionando sin documentos.

## 13. Seguridad y límites conocidos

Prototipo **local**, sin autenticación/autorización documental por usuario ni multitenencia. Antes de uso público hacen falta identidad, permisos por organización, cuotas persistentes, rate limiting, límites globales entre instancias, revisión de privacidad del proveedor y aislamiento de extracción. Los semáforos actuales limitan una instancia, no un clúster.

El texto se envía al proveedor configurado para generar embeddings y seleccionar evidencia; el bucket privado no implica procesamiento completamente local. La UI informa de este envío y posibles costes antes de cargar.

No hay OCR, extracción especializada de tablas, reranking, actualización automática, caché de embeddings, versionado documental, auditoría empresarial ni certificación automática de cumplimiento. Las recomendaciones y citas no sustituyen revisión humana. No se modifican inspecciones, decisiones, destinatarios, correos o configuraciones desde el chat.

## 14. Archivos auxiliares

No incluir en Git `backend/target/`, `frontend/dist/`, `frontend/node_modules/`, los logs `rag-*.log`, capturas/perfiles de Edge ni scripts temporales de revisión. Las fixtures bajo `src/test/` sí son parte de las pruebas y no se importan desde la aplicación de producción. No se agregan configuraciones con secretos ni PDFs reales al repositorio.

## 15. Inventario de implementación

Nuevos archivos de producción en `src/main/java/com/visionguard/backend/knowledge/`:

- `KnowledgeConfiguration`, `RagSettings`, `KnowledgeContracts`, `KnowledgeErrors`.
- `PdfTextProcessor`, `EmbeddingService`, `RagOpenRouterClient`, `DocumentStorage`.
- `KnowledgeRepository`, `KnowledgeDocumentService`, `KnowledgeController`, `KnowledgeExceptionHandler`.
- `DocumentRetrievalService`, `GroundedAnswerService`, `RagAssistantService`.

Nuevos archivos de soporte: `sql/010_quality_documents_rag.sql`, `src/main/resources/rag-defaults.properties`, este `RAG.md` y la fixture local `src/test/resources/quality-rag-metadata-test.sql`.

Pruebas en `src/test/java/com/visionguard/backend/knowledge/`: `PdfTextProcessorTest`, `EmbeddingServiceTest`, `DocumentStorageTest`, `KnowledgeLifecycleTest`, `KnowledgeConcurrencyTest`, `RetrievalAndGroundingTest`, `RagAssistantTest`, `VectorSqlContractTest` y el helper `RagTestSupport`.

Nuevos archivos frontend: `types/knowledge.ts`, `services/knowledgeApi.ts`, `services/knowledgeApi.test.ts`, `pages/DocumentsPage.tsx`, `pages/DocumentsPage.test.tsx`, `pages/documents.css`, `components/DocumentSources.test.tsx`, `test/knowledgeFixtures.ts`.

Modificaciones acotadas: contratos, validación, intérprete, enrutamiento y exclusión de operaciones documentales del servicio de datos del asistente; prueba de compatibilidad de planes antiguos; `ASSISTANT.md`; rutas y navegación React; DTO/validación HTTP y representación de fuentes del chat; timeout del proveedor React; sugerencias documentales y estilos del chat. No se cambia el servicio ni el prompt de inspección visual, el generador de reportes, las decisiones o el outbox.

## 16. Refinamiento de respuestas antes de v0.7.0

La presentación documental se construye después de las mismas dos etapas de selección y evaluación independiente de respaldo. El modelo devuelve identificadores e indicadores; nunca redacta citas. Se conserva `sources[n - 1]` como la evidencia de `[n]`, con texto original completo, documento, identificador de fragmento y páginas reales.

Para responder brevemente se citan únicamente pasajes completos ya evaluados: como máximo dos, de hasta 320 caracteres cada uno y 480 en conjunto. Son presupuestos de presentación, no umbrales de calidad. Si no caben, la respuesta remite a «Ver evidencia documental» y al PDF; no se recorta una oración ni se interpreta un umbral sin sus condiciones o excepciones. Esta elección conservadora puede requerir abrir la evidencia para leer el criterio concreto de un fragmento extenso. Los manuales DEMO o de prueba no acreditan normas industriales.

En las consultas híbridas, `AssistantAnswerService.explainHybrid` usa las mismas métricas del snapshot validado: inspecciones, identificadores de caja distintos y hallazgos individuales coincidentes con los filtros. Se conservan el periodo, filtros, métricas, registros relacionados y advertencias. Cero inspecciones y falta de evidencia documental se expresan por separado. Los conteos no determinan cumplimiento del manual. En `DEFECT_COUNT`, el número de hallazgos precede al de inspecciones.

Las fuentes visibles se agrupan por documento y rango de páginas, manteniendo todas sus referencias `[n]`. Un único `<details>` nativo, cerrado inicialmente, muestra los pasajes completos al expandir «Ver evidencia documental». Cada pasaje conserva su número y enlace al PDF con `#page=...`. No hay manejadores de red ni llamadas adicionales al abrir o cerrar el panel. El texto se renderiza escapado por React. Se reutilizan las variables de tema y el diseño móvil; no hay dependencias, migraciones, cambios de modelo ni cambios de timeouts.

Validación de este refinamiento (07-12-2026): backend **725 pruebas**, cero fallos, errores u omisiones, en modo offline con dependencias de la caché Maven; JDK 27 con compilación `release 21`. Frontend **208 pruebas en 17 archivos**. `npm run build`, `npm run lint` y `git diff --check` correctos. Las suites usan H2 y proveedores HTTP simulados; ninguna prueba llama realmente a OpenRouter o Supabase. Se mantiene la cobertura de las 13 operaciones originales, pertinencia independiente, procedencia, contratos inválidos e inyección de instrucciones.

Se comprobó además el build en Edge headless con servidor localhost y datos sintéticos: Enter expande, Espacio contrae, el árbol de accesibilidad informa del estado, los pasajes mantienen el texto literal, las referencias repetidas se agrupan y el enlace conserva su página. Se comprobaron temas claro/oscuro y ancho de 390 px sin desbordamiento, con el panel abierto y cerrado. Abrir y cerrar evidencia no genera solicitudes HTTP. Logs, script auxiliar y capturas `rag-refinement-*` permanecen en rutas ignoradas por Git. JSDOM verifica foco y activación por clic; la activación nativa por teclado se verifica en Edge.

Prueba manual del refinamiento sobre la instalación ya configurada, sin nuevas migraciones ni cargas:

1. Abrir `/asistente` y preguntar por roturas y el periodo del 28 de noviembre al 4 de diciembre de 2026. Comparar las cifras reales con inspecciones, cajas distintas y hallazgos individuales; no asumir que siguen siendo las del ejemplo.
2. Comprobar que la respuesta principal es breve, que no atribuye incumplimientos y que el criterio DEMO se identifica como documental. Si el pasaje es extenso, debe remitir a la evidencia en lugar de aislar el umbral.
3. Confirmar que el panel empieza contraído. Llegar con Tab al resumen y usar Enter/Espacio para abrir/cerrar. Revisar en Network que estas acciones no generan solicitudes.
4. Comparar cada pasaje completo y sus condiciones con el PDF. Abrir el enlace, comprobar documento y página; si el visor no salta, navegar a la página indicada. Si hay fuentes repetidas, comprobar su agrupación y numeración individual dentro del panel.
5. Repetir con un periodo sin inspecciones y con una pregunta sin respaldo documental: distinguir cero registros de falta de fuentes. Revisar ambos temas y una pantalla móvil, manteniendo la navegación a inspecciones.

Las consultas manuales reales sí pueden consumir crédito del proveedor. La verificación local no sustituye contrastar los datos y manuales reales ni revisar la precisión de la evaluación semántica.
