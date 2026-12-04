# Informes individuales de inspección · Fase 6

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

## Reutilización futura

Un futuro servicio de correo podrá llamar al generador fuera de una transacción:

```java
InspectionReport report = inspectionReportService.generate(inspectionId);
byte[] attachment = report.bytes();
String attachmentName = report.filename();
```

La generación no depende de una respuesta HTTP. No se implementaron envío de correo, destinatarios, plazos, alertas, revisión humana, decisiones ni tareas programadas. Cualquier fase posterior debe invocar el generador después de confirmar la persistencia y mantener SMTP separado de la transacción de datos.

## Pruebas y verificación

Suite completa ejecutada con Temurin **21.0.13.1**, usando ajustes Maven aislados y H2/servicios externos simulados: **243 pruebas aprobadas** (217 existentes y 26 nuevas).

Las nuevas pruebas cubren PDF válido, metadatos, A4, fuentes incrustadas, fechas, todos los estados y gravedad desconocida, fotografías ausentes, JPG/PNG, Unicode, textos largos y múltiples páginas, encabezados repetidos, límites de texto, errores de almacenamiento/generación, UUID inexistente, nombres y encabezados HTTP, y ausencia de transacción durante Storage y renderizado.

Para ejecutar en PowerShell con Java 21 ya instalado:

```powershell
$env:JAVA_HOME = 'C:/Users/Lenovo/.jdks/temurin-21.0.13.1'
.\mvnw.cmd test
```

Durante esta implementación se usó además `-s target/report-test-settings.xml`, con ajustes vacíos de Maven, para no leer configuraciones privadas. No se usó el Java 27 predeterminado del equipo.

Se rasterizaron y revisaron visualmente las dos páginas de un PDF de prueba. Los artefactos opcionales de revisión se generan solo con `-Dvisionguard.report.preview=true` en `target/report-preview`, nunca desde el endpoint. No se ejecutaron análisis reales con OpenRouter ni se verificó una descarga de datos reales en navegador.

Verificación manual recomendada: descargar un informe desde resultados, historial, detalle y Reportes; abrirlo con un lector PDF; comprobar estados, fotografía, fechas, nombres, acentos, recomendaciones y paginación. Probar también una inspección antigua sin foto y un fallo controlado de recuperación. El frontend conserva los temas y los demás filtros.
