# Asistente de control de calidad — fase 9

La fase 10 amplía este mismo asistente con manuales PDF y consultas DOCUMENT_QUERY/HYBRID_QUERY. Ver [RAG.md](RAG.md) para configuración, migración manual, seguridad y pruebas. Las 13 consultas estructuradas y `/overview` conservan su comportamiento y no necesitan RAG habilitado. La respuesta añade opcionalmente `sources` y `sourceKind`; el contexto admite `plan.knowledge`. Las referencias a RAG como funcionalidad futura más abajo describen el estado histórico de la fase 9.

Implementación integrada en `feature/ai-assistant`. No requiere migraciones, tablas adicionales, cambios de RLS ni nuevas dependencias. Reutiliza `inspections`, `defects` e `inspection_decisions`. No modifica el análisis visual, sus prompts, Storage, PDF, SMTP, outbox ni decisiones.

## Arquitectura

`AssistantController → AssistantService → AssistantInterpreter (OpenRouter) → validación de Plan → AssistantDataService → AssistantReadRepository → AssistantAnswerService → React`.

- **AssistantContracts**: contrato cerrado de solicitudes, planes, contexto y respuestas estructuradas.
- **AssistantProperties / AssistantValidation**: límites configurables y validación del navegador y del proveedor.
- **AssistantInterpreter**: prompt de interpretación independiente del prompt visual. Usa el cliente existente con las mismas credenciales; `visionguard.assistant.model` permite fijar su modelo sin alterar el análisis visual. Si no se configura, conserva `openrouter.model`. Tiene transporte y timeout propios. Envía texto, preguntas recientes acotadas y contexto estructurado; nunca fotografías, listas de registros ni resultados históricos del asistente. No exige JSON Schema nativo, por lo que admite `openrouter/free` cuando el modelo elegido sigue el contrato. Valida JSON, duplicados, campos desconocidos, tipos, enums y restricciones semánticas. Un JSON inválido no ejecuta consultas.
- **AssistantPeriods**: fechas naturales en `America/Mexico_City`, semanas de lunes a domingo y rangos `[from, toExclusive)`.
- **AssistantDataService**: transacción corta, de solo lectura, `REPEATABLE_READ`, máximo 15 s. La llamada al proveedor ocurre antes de abrirla.
- **AssistantReadRepository**: únicamente plantillas `SELECT` constantes y parámetros JDBC. `EXISTS` evita multiplicar inspecciones con varios defectos; los hallazgos se cuentan en una agregación separada. Gráficas y agrupaciones adicionales se consultan solo cuando se necesitan. Las tarjetas usan una consulta limitada y una consulta conjunta de tipos de defecto, sin N+1 y sin imágenes.
- **AssistantAnswerService**: explicación determinista en español. Todas las cifras provienen de agregaciones de la base de datos. No se realiza una segunda llamada generativa para redactar, evitando cifras inventadas, costes adicionales e instrucciones incrustadas en textos históricos. Consejos orientativos mediante reglas por categorías observadas.

El repositorio no recibe SQL, nombres de tabla/columna ni URLs del modelo. No hay herramientas de escritura ni acceso a servicios de aceptación/rechazo, correo o Storage.

## Catálogo

| Intención | Operación |
| --- | --- |
| INSPECTION_COUNT | Inspecciones, identificadores de caja distintos, evaluables y porcentaje |
| INSPECTION_SEARCH | Registros más recientes que cumplen los filtros |
| INSPECTION_DETAIL | Detalle por UUID o identificador de caja; una caja puede tener varias inspecciones |
| INSPECTION_STATUS_BREAKDOWN | Distribución de estado preliminar |
| SEVERITY_BREAKDOWN | Distribución de gravedad global, incluido UNKNOWN |
| DEFECT_COUNT | Hallazgos individuales y número de inspecciones que los contienen |
| DEFECT_TYPE_BREAKDOWN | Frecuencia de DENT, TEAR, DEFORMATION, OPEN_PACKAGING y LABEL_ISSUE |
| DEFECT_SEARCH | Inspecciones con los hallazgos solicitados |
| DECISION_COUNT | Conteos por filtros del ciclo de calidad |
| DECISION_BREAKDOWN | Distribución de decisiones y disponibilidad histórica |
| DECISION_SEARCH | Registros con el estado de decisión solicitado |
| PERIOD_COMPARISON | Conteos actuales y anteriores, variación y tipos con mayor aumento absoluto |
| QUALITY_OVERVIEW | Resumen conjunto, hallazgos predominantes y comparación cuando procede |
| CLARIFICATION / OUT_OF_SCOPE | Solicitud de precisión o explicación del alcance; sin consultar la base |

Filtros combinables: `boxId` exacto (máximo 255 caracteres), `inspectionId` UUID, `status`, gravedad global `severity`, `defectType`, gravedad individual `defectSeverity`, conjunto `decisions` y `expired`.

El filtro de gravedad de un defecto se aplica al mismo hallazgo que el tipo. El total de defectos cuenta hallazgos coincidentes; el total de inspecciones cuenta registros que contienen al menos uno. `distinctBoxes` cuenta identificadores diferentes, no certifica unidades físicas distintas.

`defectivePercentage = defectiveInspections / evaluableInspections × 100`. Todos los filtros se aplican al numerador y denominador. NOT_EVALUABLE se excluye del denominador, conservando el criterio del dashboard. Sin evaluables, la métrica se omite y se explica la ausencia; no se presenta como 0 %.

Decisiones: WAITING_NOTIFICATION, PENDING, ACCEPTED, REJECTED (manual), AUTO_REJECTED, NOT_REQUIRED y NOT_REGISTERED. Para históricos sin ciclo se reproduce `NotificationPolicy`: alertables → NOT_REGISTERED; el resto → NOT_REQUIRED. Nunca se infiere ACCEPTED. Vencido significa PENDING con `deadline_at <= current_timestamp` del reloj de PostgreSQL. WAITING_NOTIFICATION no tiene temporizador activo. Las consultas de decisiones usan **fecha de inspección**, no fecha de decisión.

## API

### POST /api/assistant/query

```json
{
  "question": "¿Cuántas inspecciones tuvieron gravedad alta esta semana?",
  "context": null,
  "history": []
}
```

La respuesta contiene:

| Campo | Contenido |
| --- | --- |
| answer | Explicación en español construida por el backend |
| intent | Intención validada |
| metrics | `{key, label, value, unit}`; cifras calculadas, sin estimaciones |
| visualization | `null` o `{type: bar/donut/line, title, points: [{key,label,value}]}` |
| relatedInspections | UUID real, caja, fecha, estado, gravedad, decisión, tipos de defecto y textos históricos acotados |
| appliedFilters | Filtros efectivamente usados |
| period | Inicio, fin exclusivo, descripción española y zona horaria |
| context | `{version:1, plan:...}` sin resultados numéricos |
| warnings | Alcance, ausencia de evidencia, límites y bases cero |
| comparison | Periodo anterior, métricas exactas y variación porcentual o `null` |
| generatedAt | Instante de cálculo |

Sin SQL, URLs arbitrarias, claves ni detalles internos de proveedores en las respuestas. `Cache-Control: no-store`.

### GET /api/assistant/overview

Calcula los últimos siete días naturales incluyendo el día actual hasta el momento de la consulta. Devuelve el mismo contrato con QUALITY_OVERVIEW y comparación anterior. No llama a OpenRouter, no usa caché ni genera trabajos recurrentes. React permite actualizarlo manualmente y muestra cuándo se calculó.

### Fechas y comparación

Rangos permitidos: ALL_TIME, TODAY, YESTERDAY, THIS_WEEK, LAST_WEEK, THIS_MONTH, LAST_MONTH, LAST_DAYS y CUSTOM. CUSTOM recibe fechas ISO inclusivas de calendario. El backend convierte los límites a instantes; los periodos actuales terminan en el momento de consulta, sin incluir registros futuros.

THIS_WEEK se compara con el mismo tiempo transcurrido de la semana anterior. THIS_MONTH usa el mismo tiempo transcurrido del mes anterior, limitado a su duración real si es más corto; en ese caso se advierte la diferencia. Los demás rangos acotados se comparan con el intervalo inmediatamente anterior de igual duración. El periodo exacto anterior se incluye en la respuesta.

Sin inspecciones anteriores no se afirma una tendencia. Con cero defectos anteriores no se calcula un porcentaje de aumento. Las comparaciones no implican causalidad ni significación estadística. La evolución exige al menos dos días con registros y muestra exclusivamente agregaciones reales por día local; no rellena huecos ni períodos extensos con puntos inventados.

## Contexto

El frontend guarda hasta 60 mensajes **solo en memoria**, en `AssistantProvider`, por encima de las rutas. Navegar a otra sección conserva la conversación; recargar React la elimina. No usa PostgreSQL, localStorage ni sessionStorage para el chat.

El navegador devuelve el último `context` en cada consulta. Si el intérprete indica `followUp:true`, Spring hereda los filtros omitidos y el periodo previo y vuelve a consultar la base. Los filtros explícitos reemplazan los heredados. Para eliminar filtros se interpreta una consulta completa con `followUp:false`. Ante referencias sin contexto o sin identificador suficiente se pide aclaración. El contexto siempre se considera no confiable y se valida nuevamente. No se aceptan resultados del navegador como evidencia.

`history` es opcional: se admiten únicamente roles user/assistant y contenido acotado. El cliente actual prefiere enviar solo contexto estructurado. Si otro cliente envía historial, solo se mandan al proveedor las últimas tres preguntas de usuario; las cifras del texto del asistente se excluyen.

## React

`/asistente` reemplaza la pantalla «Próximamente»; menú y rutas existentes se conservan. `AssistantPage` carga de forma diferida y muestra bienvenida, seis preguntas que envían consultas reales, resumen inicial, chat, estados de carga/error, reintento manual y Nueva conversación.

Enter envía, Shift+Enter agrega línea, se respeta la composición IME. Un bloqueo inmediato evita envíos simultáneos. Las solicitudes se abortan al reiniciar o desmontar el proveedor; al desmontar la página se aborta el resumen. Los controladores y temporizadores se liberan y las respuestas de conversaciones anteriores se descartan. El límite del cliente es ahora 150s para admitir el flujo híbrido.

`AssistantResult` representa métricas, filtros, periodos, comparaciones, gráficas Recharts y tarjetas con ruta `/inspecciones/:id`. Los UUID se validan en la capa HTTP del frontend; nunca se usa una URL del modelo. Los textos se renderizan como texto React, sin HTML ni Markdown ejecutable. Las tarjetas no descargan fotografías. Las gráficas tienen colores estables, variables de los temas existentes y datos textuales accesibles.

## Configuración y errores

Valores por defecto, configurables con `visionguard.assistant.*` sin cambiar credenciales:

| Propiedad | Predeterminado |
| --- | --- |
| max-question-length | 2000 caracteres |
| max-history-messages | 12 (cada mensaje limitado por max-question-length) |
| max-related-inspections | 10; máximo absoluto 20 |
| max-chart-points | 62; máximo absoluto 366 |
| max-range-days | 3660 para rangos explícitos; ALL_TIME permite agregación histórica |
| model | Hereda openrouter.model; admite un modelo dedicado al intérprete |
| max-tokens | 2048; rango permitido 300–2500 (antes 1200) |
| read-timeout | 25s para OpenRouter; conexión 5s |
| query-timeout | 8s por sentencia; transacción completa limitada a 15s |

El cliente React limita preguntas a 2000 caracteres y aborta la operación completa a los 150s. Este plazo no es el timeout de una llamada individual. Si se cambian límites del servidor, conviene mantener coherente el de la UI. La entrada al proveedor está acotada por pregunta, contexto, tres preguntas históricas y presupuesto de salida. Respuestas del proveedor: máximo 32 KiB; JSON del plan: máximo 8000 caracteres. Tarjetas: descripción de hasta 800 caracteres y tres recomendaciones de hasta 500.

Errores de validación: 400. Plan malformado: 502. `finish_reason=length`: 502 `ASSISTANT_PROVIDER_TRUNCATED`, incluso si el contenido parece JSON válido. Un JSON incompleto con `stop` conserva `ASSISTANT_INVALID_PLAN` y el motivo `PLAN_JSON`. Timeout identificado por la causa o por agotamiento del plazo de transporte: 504 `ASSISTANT_PROVIDER_TIMEOUT`. Un fallo de conexión antes del plazo no se etiqueta como timeout: usa `ASSISTANT_PROVIDER_ERROR`. Modelo no disponible: 503. Límite del proveedor: 429. Otros errores del proveedor: 502. Errores de acceso a datos usan el manejador existente con mensaje controlado 503. No hay reintento automático ni éxito simulado cuando falla el proveedor. El resumen determinista puede seguir funcionando durante una indisponibilidad de OpenRouter.

Cada consulta recibe un `queryId` generado en el backend. Los logs correlacionan las etapas `interpreter`, `embeddings` y `grounding`, el tiempo total y los metadatos seguros disponibles: HTTP, ID de generación con formato acotado, motivo de finalización de una lista cerrada, límite solicitado, tokens consumidos y duración. Nunca registran mensajes del proveedor, preguntas, documentos, planes ni credenciales. Los IDs permiten contrastar las llamadas con OpenRouter; un registro histórico sin correlación no demuestra el origen de un timeout de toda la operación.

## Pruebas y primera prueba real

Pruebas automatizadas: H2 local en modo PostgreSQL, reloj fijo, OpenRouter simulado con MockRestServiceServer/Mockito y API React simulada. No se usan servicios de Supabase, correos ni tokens reales.

```powershell
# Con JAVA_HOME apuntando a Java 21:
cd backend
.\mvnw.cmd test
cd ../frontend
npm run build
npm run lint
npm test
cd ..
git diff --check
```

En este equipo, Maven necesita acceso ampliado de lectura a algunos JAR existentes. Para las verificaciones se usa la distribución Maven ya instalada, Java 21 en `.jdks/temurin-21.0.13.1`, `target/email-test-settings.xml` (mirror exclusivamente de archivos locales) y `target/email-maven-repository`. Esos recursos temporales ya existían y no se agregan a Git. No se modifica configuración global de Git: el directorio seguro se indica mediante `git -c safe.directory=...` en cada comando.

Resultados finales de esta sesión:

- Backend completo: **489 pruebas, 0 fallos, 0 errores, 0 omitidas**, Java 21. Incluye **87 nuevas pruebas del asistente** (30 de integración, 48 de interpretación/proveedor y 9 de fechas).
- Frontend completo: **162 pruebas en 14 archivos**, todas correctas; incluye **26 nuevas pruebas del asistente**.
- `npm run build` y `npm run lint`: correctos. El asistente tiene su propio chunk diferido; la compilación final no presenta advertencias de tamaño de chunks.
- Revisión visual real en Edge headless con servidor localhost y API simulada: bienvenida y resumen, chat con gráfica y tarjeta, tema claro/oscuro y ancho móvil de 390 px. Sin desbordamiento horizontal en la vista móvil. Capturas locales en `target/assistant-welcome-light.png`, `target/assistant-chat-light.png`, `target/assistant-chat-dark.png` y `target/assistant-chat-mobile.png`.
- No se consultaron OpenRouter ni Supabase reales, no se enviaron correos y no se ejecutaron migraciones. `HEAD` permanece en `1f8e890` y la rama en `feature/ai-assistant`.

Primera prueba real, **manual y pendiente de ejecutar con los servicios reales**:

1. Inicia el backend con Java 21 y las variables privadas habituales ya configuradas. No necesitas migraciones ni introducir datos. Para esta revisión, usa los argumentos existentes `--visionguard.alerts.enabled=false --visionguard.decisions.poll-delay-ms=86400000`: desactivan los envíos y retrasan el primer ciclo del planificador de decisiones 24 horas. Detén esta instancia al terminar la revisión, antes de ese plazo. El asistente no invoca esos procesos.
2. Inicia `npm run dev` en frontend y abre `/asistente`. El resumen inicial realiza únicamente lecturas de la base.
3. Pregunta «¿Cuántas inspecciones hicimos esta semana?» y compara total/porcentaje con los registros y el periodo local mostrado. Esta consulta sí consume una llamada real al proveedor.
4. Pregunta «Muéstrame las inspecciones con gravedad alta esta semana» y después «¿Y cuántas de esas fueron rechazadas?». Verifica que se mantengan gravedad y fechas.
5. Busca un identificador que exista en tu historial, abre su tarjeta y contrasta los defectos y la decisión con el detalle real.
6. Prueba un identificador inexistente y una solicitud de escritura; deben producir ausencia de resultados o explicación de alcance, sin cambios.

## Límites conocidos y fase 10

- La precisión semántica de la pregunta depende del modelo elegido por OpenRouter. El contrato y el cálculo se validan estrictamente, pero conviene revisar filtros y periodo visibles. Modelos que incumplan el formato devuelven error claro; no se cambia silenciosamente de modelo.
- Las consultas SQL se verifican con H2 en modo PostgreSQL, sin ejecutar contra Supabase en las pruebas. Falta la comprobación manual de lectura en PostgreSQL real con la configuración del usuario.
- Los consejos provienen de reglas orientativas, no de políticas o manuales de la empresa. No se consultan fotografías, documentos, embeddings ni pgvector.
- Los gráficos diarios se omiten para rangos sin límites o superiores al máximo de puntos. Se solicita un periodo acotado; no se trunca una serie simulando completitud.
- El resumen es una instantánea bajo demanda; no se actualiza en segundo plano. La fecha de cálculo es visible.
- Antes de un despliegue público se requieren autenticación, autorización por usuario/organización, controles de uso y límites de concurrencia en el perímetro. La configuración actual mantiene el alcance del prototipo local; no aporta aislamiento multitenant.
- La separación entre intérprete, catálogo de datos y explicación permite agregar una fuente documental y referencias a documento/página en fase 10 en el mismo chat. No se ha implementado RAG ni se han creado estructuras para documentos.

## Archivos

Nuevos en backend: `assistant/AssistantContracts`, `AssistantProperties`, `AssistantValidation`, `AssistantPeriods`, `AssistantInterpreter`, `AssistantReadRepository`, `AssistantDataService`, `AssistantAnswerService`, `AssistantService`, `AssistantController`; sus tres clases de pruebas; `assistant-decisions-test.sql` exclusivo de H2; este documento.

Nuevos en frontend: `types/assistant.ts`, `services/assistantApi.ts` y pruebas, `hooks/assistantContext.ts`, `components/AssistantProvider.tsx`, `components/AssistantResult.tsx`, `pages/AssistantPage.tsx`, sus pruebas, `pages/assistant.css`, `test/assistantFixtures.ts`.

Modificados: `frontend/src/App.tsx`, `layouts/AppLayout.tsx` y `services/api.ts`. Los demás módulos existentes se conservan. No se realizan commits, merges, resets, cambios de rama, etiquetas ni despliegues.
