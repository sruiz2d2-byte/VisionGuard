package com.visionguard.backend.report;

import com.visionguard.backend.decision.DecisionStatus;
import com.visionguard.backend.dto.DefectDto.Type;
import com.visionguard.backend.notification.NotificationPolicy;
import com.visionguard.backend.product.ProductType;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Component
public class ConsolidatedPdfRenderer {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss", Locale.forLanguageTag("es-MX"))
            .withZone(ConsolidatedReportRequest.ZONE);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private final NotificationPolicy policy;

    public ConsolidatedPdfRenderer(NotificationPolicy policy) { this.policy = policy; }

    public byte[] render(ConsolidatedReportData data, ConsolidatedReportRequest.Selection selection, Instant now) throws IOException {
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            var metadata = document.getDocumentInformation();
            metadata.setTitle("Informe consolidado de calidad · VisionGuard");
            metadata.setAuthor("VisionGuard");
            metadata.setCreationDate(GregorianCalendar.from(now.atZone(ConsolidatedReportRequest.ZONE)));
            document.getDocumentCatalog().setLanguage("es-MX");
            try (var pdf = new PdfReportDocument(document)) {
                pdf.title("Informe consolidado de calidad");
                pdf.paragraph("Generado: " + DATE.format(now) + " · America/Mexico_City");
                pdf.paragraph("Productos: " + (selection.productType() == null
                        ? "Todos los productos (cajas de cartón y cables USB)" : selection.productType().label()));
                pdf.paragraph("Periodo: " + (selection.period() == ConsolidatedReportRequest.Period.ALL ? "Todo el historial"
                        : (selection.period() == ConsolidatedReportRequest.Period.LAST_30_DAYS ? "Últimos 30 días · " : "")
                        + DAY.format(selection.from()) + " al " + DAY.format(selection.to()) + " (ambos días incluidos)"));
                pdf.paragraph("Inspecciones incluidas: " + data.inspections().size(), PdfReportDocument.NAVY, true);

                var totals = data.summary();
                pdf.section("Resumen ejecutivo", 180);
                pdf.consolidatedTable(List.of("Indicador", "Cantidad"), new float[] {.8f, .2f}, List.of(
                        List.of("Total de inspecciones", "" + totals.total()),
                        List.of("Inspecciones con defectos (estado preliminar)", "" + totals.withDefects()),
                        List.of("Inspecciones sin defectos visibles (estado preliminar)", "" + totals.withoutDefects()),
                        List.of("Inspecciones no evaluables", "" + totals.notEvaluable()),
                        List.of("Total de defectos detectados", "" + totals.defects()),
                        List.of("Decisiones aceptadas", "" + totals.accepted()),
                        List.of("Decisiones rechazadas (manuales y automáticas)", "" + totals.rejected()),
                        List.of("De las rechazadas: automáticas", "" + totals.autoRejected()),
                        List.of("Decisiones pendientes (incluye espera de notificación)", "" + totals.pending()),
                        List.of("Sin decisión registrada", "" + totals.withoutDecision())));
                pdf.paragraph("El resultado preliminar describe el hallazgo visual; la gravedad estima su severidad. "
                        + "La decisión final corresponde exclusivamente al estado de calidad registrado. "
                        + "La ausencia de defectos visibles no equivale a una aceptación. "
                        + "Sin decisión registrada incluye los casos que no requieren decisión según el flujo actual y los casos sin registro.");
                pdf.paragraph("Cada inspección se cuenta una sola vez. Cada defecto registrado se cuenta individualmente, incluso si comparte categoría con otro.");

                if (selection.includeCharts()) distribution(pdf, data, selection);
                if (selection.includeDetails()) details(pdf, data);

                pdf.section("Notas y limitaciones", 100);
                pdf.paragraph("Este informe consolida los resultados y las decisiones almacenados en PostgreSQL al momento de la consulta. "
                        + "No se reanalizaron fotografías. Las decisiones pueden cambiar después de generar el documento.");
                pdf.paragraph("La inspección visual asistida por IA depende de la calidad, el ángulo y la cobertura de las fotografías. "
                        + "Puede omitir defectos internos o no visibles. Los casos no evaluables requieren nueva evidencia o revisión humana; "
                        + "no se consideran productos sin defectos. Este informe no constituye una certificación industrial oficial ni sustituye la revisión humana cuando corresponda.");
                if (data.inspections().stream().anyMatch(row -> row.productType() == ProductType.USB_CABLE))
                    pdf.paragraph("Cables USB: la evaluación es exclusivamente visual; no verifica carga, transferencia de datos, continuidad ni cumplimiento eléctrico.");
                pdf.finish();
            }
            document.save(output);
            return output.toByteArray();
        }
    }

    private void distribution(PdfReportDocument pdf, ConsolidatedReportData data, ConsolidatedReportRequest.Selection selection) throws IOException {
        pdf.section("Distribución de defectos", 230);
        pdf.paragraph("Cantidad de hallazgos por categoría y producto. La escala de cada gráfica corresponde al máximo de su producto.");
        for (var product : ProductType.values()) {
            if (selection.productType() != null && selection.productType() != product) continue;
            if (data.inspections().stream().noneMatch(row -> row.productType() == product)) continue;
            var counts = new EnumMap<Type, Long>(Type.class);
            for (var type : Type.values()) if (product.defects().contains(type)) counts.put(type, 0L);
            data.defects().stream().filter(d -> d.productType() == product).forEach(d -> counts.merge(d.type(), 1L, Long::sum));
            long max = counts.values().stream().mapToLong(Long::longValue).max().orElse(0);
            pdf.section(product.label(), counts.size() * 26);
            for (var entry : counts.entrySet()) pdf.defectBar(ReportLabels.defect(entry.getKey()), entry.getValue(), max,
                    product == ProductType.BOX ? PdfReportDocument.BLUE : new Color(13, 148, 136));
        }
    }

    private void details(PdfReportDocument pdf, ConsolidatedReportData data) throws IOException {
        Map<UUID, List<ConsolidatedReportData.Defect>> defects = data.defects().stream()
                .collect(Collectors.groupingBy(ConsolidatedReportData.Defect::inspectionId));
        var rows = new ArrayList<List<String>>();
        for (var row : data.inspections()) {
            var counts = new EnumMap<Type, Long>(Type.class);
            defects.getOrDefault(row.id(), List.of()).forEach(d -> counts.merge(d.type(), 1L, Long::sum));
            var findings = counts.entrySet().stream().map(e -> ReportLabels.defect(e.getKey()) + " × " + e.getValue())
                    .collect(Collectors.joining("\n"));
            rows.add(List.of(row.productId(), row.productType().label(), DATE.format(row.analyzedAt()), ReportLabels.status(row.status()),
                    ReportLabels.severity(row.severity()), findings.isEmpty() ? "0 registrados" : findings, decision(row)));
        }
        pdf.section("Detalle de inspecciones", 100);
        pdf.paragraph("Orden: fecha de inspección descendente; en empates, UUID descendente. Fechas en America/Mexico_City.");
        pdf.consolidatedTable(List.of("Identificador de producto", "Tipo de producto", "Fecha de inspección", "Resultado preliminar", "Gravedad", "Defectos detectados", "Decisión de calidad"),
                new float[] {.16f, .11f, .13f, .15f, .12f, .17f, .16f}, rows);
    }

    private String decision(ConsolidatedReportData.Inspection row) {
        DecisionStatus state = row.decision();
        if (state == null) return policy.requiresAlert(row.status(), row.severity()) ? "Sin decisión registrada" : "No requerida (sin decisión registrada)";
        return switch (state) {
            case ACCEPTED -> "Aceptada";
            case REJECTED -> "Rechazada";
            case AUTO_REJECTED -> "Rechazada automáticamente";
            case PENDING -> "Pendiente de decisión";
            case WAITING_NOTIFICATION -> "Esperando notificación";
        };
    }
}
