package com.visionguard.backend.report;

import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.service.InspectionException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;

@Component
public class InspectionPdfRenderer {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu HH:mm:ss", Locale.forLanguageTag("es-MX"));

    public byte[] render(InspectionDetail inspection, InspectionImage image, Instant generatedAt, ZoneId zone) throws IOException {
        if (image == null && inspection.imagePath() != null && !inspection.imagePath().isBlank()) {
            throw new InspectionException(HttpStatus.BAD_GATEWAY, "REPORT_IMAGE_UNAVAILABLE", "No se pudo incorporar la fotografía guardada al reporte.");
        }
        try (var document = new PDDocument(); var output = new ByteArrayOutputStream()) {
            document.getDocumentInformation().setTitle("Informe de inspección visual · VisionGuard");
            document.getDocumentInformation().setAuthor("VisionGuard");
            document.getDocumentInformation().setSubject("Inspección " + inspection.inspectionId());
            document.getDocumentInformation().setCreationDate(GregorianCalendar.from(generatedAt.atZone(zone)));
            document.getDocumentCatalog().setLanguage("es-MX");
            try (var pdf = new PdfReportDocument(document)) {
                pdf.title("Informe de inspección visual");
                pdf.paragraph("Identificador de caja: " + inspection.boxId(), PdfReportDocument.NAVY, true);
                pdf.paragraph("UUID de inspección: " + inspection.inspectionId());
                pdf.paragraph("Fecha de inspección: " + DATE.format(inspection.analyzedAt().atZone(zone)));
                pdf.paragraph("Fecha de generación: " + DATE.format(generatedAt.atZone(zone)));
                pdf.paragraph("Zona horaria del informe: " + zone.getId());
                pdf.paragraph("Modelo de inteligencia artificial: " + (inspection.aiModel() == null || inspection.aiModel().isBlank() ? "No registrado" : inspection.aiModel()));
                var statusColor = switch (inspection.preliminaryStatus()) {
                    case NO_VISIBLE_DEFECTS -> new Color(21, 128, 61);
                    case DEFECTS_DETECTED -> new Color(185, 28, 28);
                    case NOT_EVALUABLE -> PdfReportDocument.GRAY;
                };
                pdf.paragraph("Estado preliminar: " + ReportLabels.status(inspection.preliminaryStatus()), statusColor, true);
                pdf.paragraph("Gravedad general: " + ReportLabels.severity(inspection.estimatedSeverity()), ReportLabels.severityColor(inspection.estimatedSeverity()), true);
                pdf.paragraph("Cantidad total de defectos: " + inspection.defects().size());
                pdf.section("Evidencia fotográfica", image == null ? 45 : 240);
                if (image == null) {
                    pdf.paragraph("Fotografía no disponible: esta inspección no tiene una imagen asociada.");
                } else {
                    PDImageXObject photo;
                    try { photo = PDImageXObject.createFromByteArray(document, image.bytes(), "fotografia"); }
                    catch (IOException | RuntimeException ex) {
                        throw new InspectionException(HttpStatus.BAD_GATEWAY, "REPORT_IMAGE_UNAVAILABLE",
                                "La fotografía guardada no se pudo incorporar al reporte. Inténtalo más tarde.");
                    }
                    pdf.image(photo);
                }
                pdf.section(inspection.preliminaryStatus() == com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus.NOT_EVALUABLE
                        ? "Evaluación no concluyente: motivo registrado" : "Descripción general");
                pdf.paragraph(inspection.description());
                if (inspection.defects().isEmpty()) {
                    pdf.paragraph(inspection.preliminaryStatus() == com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS
                            ? "No se identificaron defectos visibles en la fotografía analizada."
                            : "No se registraron defectos individuales. Consulta el motivo y las recomendaciones.");
                } else {
                    pdf.section("Hallazgos individuales", 100);
                    var rows = new ArrayList<List<String>>();
                    int index = 1;
                    for (var defect : inspection.defects()) {
                        var type = ReportLabels.defect(defect.type());
                        rows.add(List.of("Defecto " + index++ + " · " + type + "\nGravedad: " + ReportLabels.severity(defect.estimatedSeverity()),
                                defect.approximateLocation(), defect.description()));
                    }
                    pdf.defectTable(rows);
                }
                pdf.visualSummary(inspection);
                pdf.section("Recomendaciones");
                for (int i = 0; i < inspection.recommendations().size(); i++) pdf.paragraph((i + 1) + ". " + inspection.recommendations().get(i));
                pdf.finish();
            }
            document.save(output);
            return output.toByteArray();
        }
    }
}
