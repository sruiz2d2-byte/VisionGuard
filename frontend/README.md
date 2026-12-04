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

Reportes y Asistente IA aparecen como «Próximamente» y no simulan operaciones. No se implementaron autenticación/autorización, revisión humana persistente, PDF, correo ni RAG. Tampoco se cambiaron RLS, el bucket privado, las credenciales o la configuración del backend. Es un prototipo local en desarrollo, no una aplicación lista para producción.

## Verificación de esta implementación

- `npm run build`: aprobado (TypeScript y Vite); dashboard separado en un chunk diferido, sin advertencia de tamaño.
- `npm run lint`: aprobado, sin errores ni advertencias.
- `npm test`: 29 pruebas aprobadas en 3 archivos, con respuestas simuladas.
- HTTP local: `/`, `/historial` y la transformación de `src/App.tsx` respondieron 200 mediante Vite en `127.0.0.1:5173`.
- El proxy se intentó contra `/api/inspections/stats`, pero el backend no estaba accesible en `127.0.0.1:8080` (`ECONNREFUSED`); no se completó una comprobación integrada con datos reales durante esta ejecución.
- No se realizó inspección visual en un navegador ni un análisis real con OpenRouter. El servidor temporal de Vite se detuvo al terminar las comprobaciones.
