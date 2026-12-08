package com.visionguard.backend.report;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.service.InspectionException;
import com.visionguard.backend.support.ReportTestData;
import com.visionguard.backend.support.TestImages;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static com.visionguard.backend.support.ReportTestData.*;
import static org.assertj.core.api.Assertions.*;

class InspectionPdfRendererTest {
    private final InspectionPdfRenderer renderer = new InspectionPdfRenderer();
    private final ZoneId mexico = ZoneId.of("America/Mexico_City");

    @Test
    void producesAnA4PdfWithStoredDataEmbeddedFontsSpanishDatesAndPageNumbers() throws Exception {
        var inspection = inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, null);
        var bytes = render(inspection, null);
        assertThat(new String(bytes, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        try (var document = Loader.loadPDF(bytes)) {
            assertThat(document.getPage(0).getMediaBox().getWidth()).isEqualTo(PDRectangle.A4.getWidth());
            assertThat(document.getPage(0).getMediaBox().getHeight()).isEqualTo(PDRectangle.A4.getHeight());
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("es-MX");
            var text = text(document);
            assertThat(text).contains("VisionGuard", "Informe de inspección visual", inspection.boxId(), ID.toString(),
                    "03/12/2026 20:00:00", "04/12/2026 08:30:00", "America/Mexico_City", inspection.aiModel(),
                    "Estado preliminar: Defectos detectados", "Gravedad general: Alta", "Cantidad total de defectos: 1",
                    "Rotura", "Esquina superior derecha", "Resumen visual de la inspección", "Recomendaciones", "Evaluación preliminar asistida por IA");
            assertThat(text).doesNotContain("Distribución de defectos por tipo", "Alcance y limitaciones", "No sustituye una revisión humana", "Requiere revisión humana");
            for (int i = 0; i < document.getNumberOfPages(); i++) assertThat(text).contains("Página " + (i + 1) + " de " + document.getNumberOfPages());
            for (var name : document.getPage(0).getResources().getFontNames()) assertThat(document.getPage(0).getResources().getFont(name).isEmbedded()).isTrue();
        }
    }

    @Test
    void cleanInspectionOmitsEmptyDefectTableAndChartWithoutClaimingCertification() throws Exception {
        var text = extract(render(inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null), null));
        assertThat(text).contains("Sin defectos visibles", "No se identificaron defectos visibles", "Cantidad total de defectos: 0",
                "Descripción general", "Recomendaciones", "Resumen visual de la inspección");
        assertThat(text).doesNotContain("Caja certificada", "Calidad garantizada", "Caja aprobada");
        assertThat(text).doesNotContain("Hallazgos individuales", "Distribución de defectos por tipo", "Defecto / gravedad");
    }

    @Test
    void notEvaluableIncludesRecordedReasonAndRecommendations() throws Exception {
        var data = inspection(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN, null);
        var text = extract(render(data, null));
        assertThat(text).contains("No evaluable", "Evaluación no concluyente: motivo registrado", data.description(), "No determinada", data.recommendations().getFirst());
        assertThat(text).doesNotContain("Distribución de defectos por tipo");
    }

    @Test
    void unknownSeverityPreservesExistingFindings() throws Exception {
        var text = extract(render(inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.UNKNOWN, null), null));
        assertThat(text).contains("Gravedad general: No determinada", "Gravedad: No determinada", "Rotura", "Cantidad total de defectos: 1");
        assertThat(text).doesNotContain("Gravedad general: Alta", "Gravedad general: Media");
    }

    @Test
    void oldInspectionWithoutImageAndModelIsExplicit() throws Exception {
        var original = inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null);
        var data = new InspectionDetail(ID, original.boxId(), original.analyzedAt(), original.preliminaryStatus(), original.defects(),
                original.estimatedSeverity(), original.description(), original.recommendations(), null, null);
        var text = extract(render(data, null));
        assertThat(text).contains("esta inspección no tiene una imagen asociada", "Modelo de inteligencia artificial: No registrado");
    }

    @ParameterizedTest
    @ValueSource(strings = {"jpg", "png"})
    void embedsJpgAndPngWithoutChangingTheirDimensions(String format) throws Exception {
        var file = TestImages.image(format);
        var data = inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, "private-photo." + format);
        var bytes = render(data, new InspectionImage(file.getBytes(), file.getContentType()));
        try (var document = Loader.loadPDF(bytes)) {
            int images = 0;
            for (var page : document.getPages()) for (var name : page.getResources().getXObjectNames()) {
                if (page.getResources().getXObject(name) instanceof PDImageXObject photo) {
                    images++;
                    assertThat(photo.getWidth()).isEqualTo(4);
                    assertThat(photo.getHeight()).isEqualTo(4);
                }
            }
            assertThat(images).isEqualTo(1);
            assertThat(text(document)).doesNotContain("private-photo", "Fotografía no disponible");
            // También se rasteriza: comprueba que el PDF completo es interpretable.
            var rendered = new PDFRenderer(document).renderImageWithDPI(0, 90);
            assertThat(rendered.getWidth()).isGreaterThan(500);
            if (Boolean.getBoolean("visionguard.report.preview")) {
                var directory = Path.of("target", "report-preview");
                Files.createDirectories(directory);
                Files.write(directory.resolve("inspection-" + format + ".pdf"), bytes);
                ImageIO.write(rendered, "png", directory.resolve("inspection-" + format + ".png").toFile());
                for (int i = 1; i < document.getNumberOfPages(); i++) {
                    ImageIO.write(new PDFRenderer(document).renderImageWithDPI(i, 100), "png", directory.resolve("inspection-" + format + "-page-" + (i + 1) + ".png").toFile());
                }
            }
        }
    }

    @Test
    void invalidStoredPhotoIsNeverSilentlyOmitted() {
        assertThatThrownBy(() -> render(inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, "photo.png"),
                new InspectionImage(new byte[]{1, 2, 3}, "image/png")))
                .isInstanceOfSatisfying(InspectionException.class, ex -> assertThat(ex.code()).isEqualTo("REPORT_IMAGE_UNAVAILABLE"));
    }

    @Test
    void supportsSpanishUnicodeAndExplicitCodesForUnsupportedGlyphs() throws Exception {
        var data = inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null);
        var description = "¡Atención! ¿Daño? ÁÉÍÓÚ áéíóú Ññ ü · € – Ω Ж 📦 漢";
        var special = new InspectionDetail(ID, data.boxId(), data.analyzedAt(), data.preliminaryStatus(), data.defects(),
                data.estimatedSeverity(), description, data.recommendations(), null, data.aiModel());
        assertThat(extract(render(special, null))).contains("¡Atención! ¿Daño? ÁÉÍÓÚ áéíóú Ññ ü", "€", "Ω", "Ж", "[U+1F4E6]", "[U+6F22]", "Nota tipográfica");
    }

    @Test
    void wrapsLongWordsAndSplitsLargeTableRowsAcrossPagesWithoutClippingText() throws Exception {
        var data = inspection(PreliminaryStatus.DEFECTS_DETECTED, Severity.HIGH, null);
        var defects = new ArrayList<DefectDto>();
        for (int i = 1; i <= 6; i++) defects.add(new DefectDto(DefectDto.Type.TEAR, Severity.HIGH,
                "Ubicación extensa ".repeat(30), "Hallazgo detallado número " + i + ": " + "cartón con daño visible. ".repeat(130) + " MARCADOR_FINAL_" + i));
        var longData = new InspectionDetail(ID, "CAJA".repeat(25), data.analyzedAt(), data.preliminaryStatus(), defects,
                data.estimatedSeverity(), "X".repeat(1400) + " FIN_DESCRIPCION", List.of("Revisar cuidadosamente. ".repeat(90) + " FIN_RECOMENDACION"), null,
                "proveedor/" + "modelo-largo-".repeat(30));
        try (var document = Loader.loadPDF(render(longData, null))) {
            assertThat(document.getNumberOfPages()).isGreaterThan(3).isLessThan(50);
            var allText = text(document);
            for (int i = 1; i <= 6; i++) assertThat(allText).contains("MARCADOR_FINAL_" + i);
            assertThat(allText).contains("FIN_DESCRIPCION", "FIN_RECOMENDACION");
            int tableHeaderPages = 0;
            for (int i = 1; i <= document.getNumberOfPages(); i++) {
                var stripper = new PDFTextStripper(); stripper.setStartPage(i); stripper.setEndPage(i);
                var pageText = stripper.getText(document);
                if (pageText.contains("MARCADOR_FINAL_") || pageText.contains("Hallazgo detallado")) {
                    assertThat(pageText).contains("Defecto / gravedad", "Ubicación aproximada", "Descripción");
                    tableHeaderPages++;
                }
            }
            assertThat(tableHeaderPages).isGreaterThan(1);
            var bounds = new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition position) {
                    assertThat(position.getXDirAdj()).isGreaterThanOrEqualTo(41f);
                    assertThat(position.getXDirAdj() + position.getWidthDirAdj()).isLessThanOrEqualTo(PDRectangle.A4.getWidth() - 40);
                    assertThat(position.getYDirAdj()).isBetween(35f, PDRectangle.A4.getHeight() - 30);
                    super.processTextPosition(position);
                }
            };
            bounds.getText(document);
        }
    }

    @Test
    void reportZoneIsConfigurable() throws Exception {
        var text = extract(renderer.render(inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null), null, GENERATED, ZoneId.of("UTC")));
        assertThat(text).contains("04/12/2026 02:00:00", "Zona horaria del informe: UTC");
    }

    private byte[] render(InspectionDetail data, InspectionImage image) throws IOException { return renderer.render(data, image, GENERATED, mexico); }
    private String extract(byte[] bytes) throws IOException { try (var document = Loader.loadPDF(bytes)) { return text(document); } }
    private String text(PDDocument document) throws IOException { return new PDFTextStripper().getText(document).replaceAll("\\s+", " "); }

    @Test void usbPdfUsesProductCategoriesLimitationsAndExistingQualityDecisionSnapshot() throws Exception {
        var original=inspection(PreliminaryStatus.DEFECTS_DETECTED,Severity.HIGH,null);
        var usb=new InspectionDetail(original.inspectionId(),"USB-PDF",original.analyzedAt(),original.preliminaryStatus(),
                List.of(new DefectDto(DefectDto.Type.INSULATION_DAMAGE,Severity.HIGH,"Cable","Aislamiento roto")),Severity.HIGH,
                "Daño visible",List.of("Separar para revisión"),null,"mock/vision",com.visionguard.backend.product.ProductType.USB_CABLE);
        var cycle=new com.visionguard.backend.decision.InspectionDecision(java.util.UUID.randomUUID(),usb.inspectionId(),java.util.UUID.randomUUID(),
                com.visionguard.backend.decision.DecisionStatus.AUTO_REJECTED,60,usb.analyzedAt(),usb.analyzedAt(),usb.analyzedAt().plusSeconds(60),usb.analyzedAt().plusSeconds(60));
        var decision=new com.visionguard.backend.decision.DecisionLookup(com.visionguard.backend.decision.DecisionLookup.Availability.REGISTERED,cycle,usb.analyzedAt().plusSeconds(90));
        var pdf=renderer.render(usb,null,usb.analyzedAt().plusSeconds(90),mexico,decision);
        assertThat(extract(pdf)).contains("Cable USB","USB-PDF","Aislamiento dañado","Aislamiento roto","AUTO_REJECTED","no verifica carga");
    }

}
