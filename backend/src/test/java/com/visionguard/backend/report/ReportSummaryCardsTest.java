package com.visionguard.backend.report;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionDetail;
import com.visionguard.backend.dto.InspectionImage;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.pdfparser.PDFStreamParser;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static com.visionguard.backend.support.ReportTestData.*;
import static org.assertj.core.api.Assertions.*;

class ReportSummaryCardsTest {
    private static final float WIDTH = PDRectangle.A4.getWidth() - 84;

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void keepsUniformCardsCenteredWithAtMostThreePerRow(int count) {
        var data = withTypes(count, Severity.HIGH);
        var cards = ReportSummaryCards.forInspection(data);
        var layout = ReportSummaryCards.layout(cards.size(), WIDTH);
        assertThat(cards).hasSize(count);
        assertThat(cards.stream().map(ReportSummaryCards.Card::icon)).containsExactlyElementsOf(
                Arrays.stream(DefectDto.Type.values()).limit(count).map(type -> ReportSummaryCards.Icon.valueOf(type.name())).toList());
        assertThat(cards.stream().map(ReportSummaryCards.Card::label)).containsExactlyElementsOf(
                Arrays.stream(DefectDto.Type.values()).limit(count).map(ReportLabels::defect).toList());
        var rows = layout.positions().stream().collect(Collectors.groupingBy(ReportSummaryCards.Position::offsetY, TreeMap::new, Collectors.toList()));
        assertThat(rows).hasSize((count + 2) / 3);
        for (var row : rows.values()) {
            assertThat(row).hasSizeLessThanOrEqualTo(3);
            float left = row.getFirst().x();
            float right = row.getLast().x() + ReportSummaryCards.CARD_WIDTH;
            assertThat((left + right) / 2).isCloseTo(WIDTH / 2, within(.001f));
            for (int i = 0; i < row.size(); i++) {
                assertThat(row.get(i).x()).isGreaterThanOrEqualTo(0);
                assertThat(row.get(i).x() + ReportSummaryCards.CARD_WIDTH).isLessThanOrEqualTo(WIDTH);
                if (i > 0) assertThat(row.get(i).x() - row.get(i - 1).x() - ReportSummaryCards.CARD_WIDTH).isCloseTo(ReportSummaryCards.GAP, within(.001f));
            }
        }
        assertThat(layout.height()).isEqualTo(rows.size() * ReportSummaryCards.CARD_HEIGHT + (rows.size() - 1) * ReportSummaryCards.GAP);
        assertThat(cards).allSatisfy(card -> {
            assertThat(card.background()).isEqualTo(new Color(248, 250, 252));
            assertThat(card.border()).isEqualTo(new Color(226, 232, 240));
            assertThat(card.stroke()).isEqualTo(new Color(37, 99, 235));
            assertThat(card.label()).doesNotContain("Gravedad", "%").doesNotContainPattern("[0-9]");
        });
    }

    @Test
    void deduplicatesCategoriesWithoutChangingUnknownSeverityOrIndividualFindings() throws Exception {
        var original = withTypes(2, Severity.UNKNOWN);
        var repeated = new ArrayList<>(original.defects());
        repeated.add(original.defects().getFirst());
        repeated.add(original.defects().getFirst());
        var data = copy(original, original.preliminaryStatus(), Severity.UNKNOWN, repeated, null);
        assertThat(ReportSummaryCards.forInspection(data)).hasSize(2);
        var text = reportText(data);
        assertThat(text).contains("Gravedad general: No determinada", "Gravedad: No determinada", "Cantidad total de defectos: 4");
        var summary = text.substring(text.indexOf("Resumen visual de la inspección"), text.indexOf("Recomendaciones"));
        assertThat(occurrences(summary, "Abolladura")).isEqualTo(1);
        assertThat(occurrences(summary, "Rotura")).isEqualTo(1);
        assertThat(data.defects()).hasSize(4).allSatisfy(defect -> assertThat(defect.estimatedSeverity()).isEqualTo(Severity.UNKNOWN));
    }

    @Test
    void cleanInspectionHasOneGreenCardWithoutCategoryOrCertification() throws Exception {
        var data = inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null);
        var cards = ReportSummaryCards.forInspection(data);
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.icon()).isEqualTo(ReportSummaryCards.Icon.CLEAN);
            assertThat(card.label()).isEqualTo("Sin defectos visibles");
            assertThat(card.background()).isEqualTo(new Color(240, 253, 244));
            assertThat(card.border()).isEqualTo(new Color(187, 247, 208));
            assertThat(card.stroke()).isEqualTo(new Color(22, 163, 74));
        });
        assertThat(reportText(data)).contains("Resumen visual de la inspección", "Sin defectos visibles", "Cantidad total de defectos: 0")
                .doesNotContain("Caja certificada", "Calidad garantizada", "Caja aprobada", "Defecto / gravedad");
    }

    @Test
    void notEvaluableHasOneAmberCardAndTakesPrecedenceOverSeverityAndStoredFindings() throws Exception {
        var original = withTypes(2, Severity.UNKNOWN);
        var data = copy(original, PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN, original.defects(), null);
        var cards = ReportSummaryCards.forInspection(data);
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.icon()).isEqualTo(ReportSummaryCards.Icon.NOT_EVALUABLE);
            assertThat(card.label()).isEqualTo("No evaluable");
            assertThat(card.background()).isEqualTo(new Color(255, 251, 235));
            assertThat(card.border()).isEqualTo(new Color(253, 230, 138));
            assertThat(card.stroke()).isEqualTo(new Color(217, 119, 6));
        });
        var text = reportText(data);
        assertThat(text).contains("Gravedad general: No determinada", "Ubicación 1", "Descripción 2", "Cantidad total de defectos: 2");
        var summary = text.substring(text.indexOf("Resumen visual de la inspección"), text.indexOf("Recomendaciones"));
        assertThat(summary).contains("No evaluable").doesNotContain("Abolladura", "Rotura");
    }

    @Test
    void absentCategoriesAreNotInventedForInconsistentLegacyData() throws Exception {
        var data = withTypes(0, Severity.UNKNOWN);
        assertThat(ReportSummaryCards.forInspection(data)).isEmpty();
        assertThat(reportText(data)).contains("Resumen visual de la inspección", "No hay categorías de defecto registradas.")
                .doesNotContain("Abolladura", "Rotura", "Caja aprobada");
    }

    @Test
    void everyIconIsDistinctVectorGeometryWithoutImageOrEmojiAndRendersInItsPalette() throws Exception {
        var cards = new ArrayList<>(ReportSummaryCards.forInspection(withTypes(5, Severity.HIGH)));
        cards.addAll(ReportSummaryCards.forInspection(inspection(PreliminaryStatus.NO_VISIBLE_DEFECTS, Severity.NONE, null)));
        cards.addAll(ReportSummaryCards.forInspection(inspection(PreliminaryStatus.NOT_EVALUABLE, Severity.UNKNOWN, null)));
        var geometries = new HashSet<String>();
        for (var card : cards) {
            try (var document = new PDDocument()) {
                var page = new PDPage(PDRectangle.A4); document.addPage(page);
                var labels = new ArrayList<String>();
                try (var stream = new PDPageContentStream(document, page)) {
                    ReportSummaryCards.draw(stream, 100, 700, card, (label, center, baseline) -> labels.add(label));
                }
                assertThat(labels).containsExactly(card.label());
                var operations = new PDFStreamParser(page).parse().stream().filter(Operator.class::isInstance)
                        .map(Operator.class::cast).map(Operator::getName).toList();
                assertThat(operations).contains("m", "l", "c", "S", "B").doesNotContain("Do", "Tj", "TJ");
                try (var content = page.getContents()) {
                    geometries.add(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content.readAllBytes())));
                }
                var image = new PDFRenderer(document).renderImageWithDPI(0, 144);
                int coloredPixels = 0;
                for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
                    if ((image.getRGB(x, y) & 0xffffff) == (card.stroke().getRGB() & 0xffffff)) coloredPixels++;
                }
                assertThat(coloredPixels).isGreaterThan(100);
            }
        }
        assertThat(geometries).hasSize(7);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5})
    void completeReportKeepsDetailsAndPlacesTheEntireSummaryOnOnePage(int count) throws Exception {
        var data = withTypes(count, Severity.UNKNOWN);
        try (var document = Loader.loadPDF(render(data, null))) {
            var fullText = new PDFTextStripper().getText(document).replaceAll("\\s+", " ");
            assertThat(fullText).contains(data.boxId(), ID.toString(), "03/12/2026 20:00:00", "04/12/2026 08:30:00",
                    "America/Mexico_City", data.aiModel(), "Gravedad general: No determinada", "Cantidad total de defectos: " + count,
                    data.description(), data.recommendations().getFirst());
            assertThat(fullText).doesNotContain("Distribución de defectos por tipo", "Alcance y limitaciones", "Requiere revisión humana",
                    "No sustituye una revisión humana", "No permite evaluar daños internos");
            boolean summaryFound = false;
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                var stripper = new PDFTextStripper(); stripper.setStartPage(page); stripper.setEndPage(page);
                var text = stripper.getText(document);
                assertThat(text).contains("Evaluación preliminar asistida por IA", "Página " + page + " de " + document.getNumberOfPages());
                if (text.contains("Resumen visual de la inspección")) {
                    summaryFound = true;
                    for (var card : ReportSummaryCards.forInspection(data)) assertThat(text).contains(card.label());
                }
                // El último encabezado de sección siempre tiene contenido que lo acompaña.
                var body = text.replaceAll("Evaluación preliminar asistida por IA\\s+Página \\d+ de \\d+\\s*$", "").stripTrailing();
                assertThat(body).doesNotEndWith("Resumen visual de la inspección")
                        .doesNotEndWith("Recomendaciones").doesNotEndWith("Hallazgos individuales");
            }
            assertThat(summaryFound).isTrue();
            assertTextWithinMargins(document);
        }
    }

    @Test
    void movesWholeSummaryIncludingItsTitleWhenThereIsNotEnoughSpace() throws Exception {
        try (var document = new PDDocument()) {
            try (var pdf = new PdfReportDocument(document)) {
                // Dejar espacio para un título, pero no para las dos filas completas.
                for (int i = 0; i < 30; i++) pdf.paragraph("Contenido original de la inspección.");
                pdf.visualSummary(withTypes(5, Severity.HIGH));
                pdf.finish();
            }
            assertThat(document.getNumberOfPages()).isEqualTo(2);
            var output = new ByteArrayOutputStream(); document.save(output);
            try (var saved = Loader.loadPDF(output.toByteArray())) {
                var first = new PDFTextStripper(); first.setEndPage(1);
                assertThat(first.getText(saved)).doesNotContain("Resumen visual de la inspección");
                var second = new PDFTextStripper(); second.setStartPage(2);
                assertThat(second.getText(saved)).contains("Resumen visual de la inspección", "Abolladura", "Problema de etiqueta");
            }
        }
    }

    @ParameterizedTest
    @EnumSource(PreliminaryStatus.class)
    void rasterizesReportsForTheThreeStates(PreliminaryStatus status) throws Exception {
        var severity = status == PreliminaryStatus.NO_VISIBLE_DEFECTS ? Severity.NONE : Severity.UNKNOWN;
        var original = status == PreliminaryStatus.DEFECTS_DETECTED ? withTypes(5, severity) : inspection(status, severity, null);
        var data = copy(original, status, severity, original.defects(), "test-photo.png");
        var bytes = render(data, testPhoto());
        try (var document = Loader.loadPDF(bytes)) {
            if (status != PreliminaryStatus.DEFECTS_DETECTED) {
                assertThat(document.getNumberOfPages()).as("Un informe corto no necesita una página adicional solo para una tarjeta").isEqualTo(1);
            }
            assertTextWithinMargins(document);
            var rasterizer = new PDFRenderer(document);
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                var image = rasterizer.renderImageWithDPI(page, 110);
                assertThat(image.getWidth()).isGreaterThan(800);
                if (Boolean.getBoolean("visionguard.report.preview")) {
                    var dir = Path.of("target", "report-refinement-preview"); Files.createDirectories(dir);
                    Files.write(dir.resolve(status.name() + ".pdf"), bytes);
                    ImageIO.write(image, "png", dir.resolve(status.name() + "-" + (page + 1) + ".png").toFile());
                }
            }
        }
    }

    private InspectionDetail withTypes(int count, Severity severity) {
        var data = inspection(PreliminaryStatus.DEFECTS_DETECTED, severity, null);
        var types = DefectDto.Type.values();
        var defects = new ArrayList<DefectDto>();
        for (int i = 0; i < count; i++) defects.add(new DefectDto(types[i], severity, "Ubicación " + (i + 1), "Descripción " + (i + 1)));
        return copy(data, data.preliminaryStatus(), severity, defects, null);
    }

    private InspectionDetail copy(InspectionDetail data, PreliminaryStatus status, Severity severity, List<DefectDto> defects, String path) {
        return new InspectionDetail(ID, data.boxId(), data.analyzedAt(), status, defects, severity, data.description(), data.recommendations(), path, data.aiModel());
    }

    private byte[] render(InspectionDetail data, InspectionImage photo) throws IOException {
        return new InspectionPdfRenderer().render(data, photo, GENERATED, ZoneId.of("America/Mexico_City"));
    }

    private String reportText(InspectionDetail data) throws IOException {
        try (var document = Loader.loadPDF(render(data, null))) { return new PDFTextStripper().getText(document).replaceAll("\\s+", " "); }
    }

    private void assertTextWithinMargins(PDDocument document) throws IOException {
        new PDFTextStripper() {
            @Override protected void processTextPosition(TextPosition position) {
                assertThat(position.getXDirAdj()).isGreaterThanOrEqualTo(41f);
                assertThat(position.getXDirAdj() + position.getWidthDirAdj()).isLessThanOrEqualTo(PDRectangle.A4.getWidth() - 40);
                assertThat(position.getYDirAdj()).isBetween(35f, PDRectangle.A4.getHeight() - 30);
                super.processTextPosition(position);
            }
        }.getText(document);
    }

    private int occurrences(String value, String part) { return (value.length() - value.replace(part, "").length()) / part.length(); }

    private InspectionImage testPhoto() throws IOException {
        // Evidencia sintética exclusiva de pruebas: conserva un formato panorámico sin usar datos de la aplicación.
        var image = new BufferedImage(720, 400, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(new Color(241, 245, 249)); graphics.fillRect(0, 0, 720, 400);
            graphics.setColor(new Color(191, 151, 103)); graphics.fillRect(220, 110, 280, 190);
            graphics.setColor(new Color(137, 100, 62)); graphics.drawRect(220, 110, 280, 190); graphics.drawLine(360, 110, 360, 300);
            graphics.setColor(Color.WHITE); graphics.fillRect(250, 150, 70, 45);
        } finally { graphics.dispose(); }
        var output = new ByteArrayOutputStream(); ImageIO.write(image, "png", output);
        return new InspectionImage(output.toByteArray(), "image/png");
    }

    @ParameterizedTest @EnumSource(PreliminaryStatus.class)
    void usbSummaryRendersAllSixCategoriesAndProductSpecificEmptyStateIcons(PreliminaryStatus status) throws Exception {
        var original=inspection(status,status==PreliminaryStatus.NOT_EVALUABLE?Severity.UNKNOWN:status==PreliminaryStatus.NO_VISIBLE_DEFECTS?Severity.NONE:Severity.HIGH,null);
        var defects=status==PreliminaryStatus.DEFECTS_DETECTED?com.visionguard.backend.product.ProductType.USB_CABLE.defects().stream().sorted()
                .map(type->new DefectDto(type,Severity.HIGH,"Cable","Daño visible")).toList():List.<DefectDto>of();
        var data=new InspectionDetail(original.inspectionId(),"USB-ALL",original.analyzedAt(),status,defects,original.estimatedSeverity(),
                "Evaluación visual de cable USB",List.of("Revisión humana"),null,"mock/vision",com.visionguard.backend.product.ProductType.USB_CABLE);
        var cards=ReportSummaryCards.forInspection(data);
        assertThat(cards).hasSize(status==PreliminaryStatus.DEFECTS_DETECTED?6:1);
        assertThat(ReportSummaryCards.layout(cards.size(),WIDTH).positions()).hasSize(cards.size());
        try(var document=Loader.loadPDF(render(data,null))) {
            var text=new PDFTextStripper().getText(document);
            assertThat(text).contains("Cable USB","USB-ALL");
            for(var card:cards) assertThat(text).contains(card.label());
            var output=Path.of("target/multi-product-report-preview"); Files.createDirectories(output);
            Files.write(output.resolve("usb-"+status+".pdf"),render(data,null));
            ImageIO.write(new PDFRenderer(document).renderImageWithDPI(document.getNumberOfPages()-1,96),"png",output.resolve("usb-"+status+".png").toFile());
        }
    }
}
