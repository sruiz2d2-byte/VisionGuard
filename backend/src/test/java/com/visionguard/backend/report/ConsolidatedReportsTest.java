package com.visionguard.backend.report;

import com.visionguard.backend.controller.ConsolidatedReportController;
import com.visionguard.backend.controller.InspectionExceptionHandler;
import com.visionguard.backend.notification.NotificationPolicy;
import com.visionguard.backend.service.ConsolidatedReportService;
import com.visionguard.backend.service.InspectionException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.visionguard.backend.product.ProductType.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Solo H2 local, sin contexto de producción, red, Storage ni OpenRouter. */
@SpringJUnitConfig(ConsolidatedReportsTest.LocalConfiguration.class)
class ConsolidatedReportsTest {
    private static final Instant NOW = Instant.parse("2026-12-07T18:00:00Z");
    @Autowired JdbcTemplate jdbc;
    @Autowired ConsolidatedReportRepository repository;
    @Autowired ConsolidatedReportService service;
    private MockMvc mvc;

    @BeforeEach void prepare() {
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        mvc = MockMvcBuilders.standaloneSetup(new ConsolidatedReportController(service))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test void aggregatesEachInspectionOnceAndEveryDefectAndPreservesRealDecisions() throws Exception {
        seed();
        var data = read(null, "ALL", null, null);
        assertThat(data.summary()).isEqualTo(new ConsolidatedReportData.Summary(6, 4, 1, 1, 7, 1, 2, 1, 2, 1));
        var bytes = pdf("{\"period\":\"ALL\"}");
        if (Boolean.getBoolean("visionguard.report.preview")) {
            var folder = java.nio.file.Path.of("target/consolidated-preview");
            java.nio.file.Files.createDirectories(folder);
            java.nio.file.Files.write(folder.resolve("consolidated.pdf"), bytes);
            try (var document = Loader.loadPDF(bytes)) {
                var renderer = new org.apache.pdfbox.rendering.PDFRenderer(document);
                for (int i = 0; i < document.getNumberOfPages(); i++)
                    javax.imageio.ImageIO.write(renderer.renderImageWithDPI(i, 110), "png", folder.resolve("page-" + (i + 1) + ".png").toFile());
            }
        }
        var text = text(bytes);
        assertThat(text).contains("Informe consolidado de calidad", "Sin decisión registrada", "Aceptada", "Rechazada automáticamente",
                "Pendiente de decisión", "Esperando", "notificación", "No evaluable", "America/Mexico_City", "07/12/2026 12:00:00",
                "Abolladura × 2", "Rotura", "Conector dañado", "no equivale a una aceptación", "no constituye una certificación industrial oficial");
        assertThat(jdbc.queryForObject("select count(*) from public.inspections", Integer.class)).isEqualTo(6);
        assertThat(jdbc.queryForObject("select count(*) from public.defects", Integer.class)).isEqualTo(7);
        assertThat(jdbc.queryForObject("select count(*) from public.inspection_decisions", Integer.class)).isEqualTo(5);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @ParameterizedTest @CsvSource({"BOX,3,4", "USB_CABLE,3,3"})
    void filtersEverySectionByProduct(String product, int inspections, int defects) throws Exception {
        seed();
        var data = read(product, "ALL", null, null);
        assertThat(data.inspections()).hasSize(inspections).allSatisfy(row -> assertThat(row.productType().name()).isEqualTo(product));
        assertThat(data.defects()).hasSize(defects).allSatisfy(row -> assertThat(row.productType().name()).isEqualTo(product));
        var text = text(pdf("{\"period\":\"ALL\",\"productType\":\"" + product + "\"}"));
        if (product.equals("BOX")) assertThat(text).contains("Abolladura").doesNotContain("Conector dañado", "Cable USB");
        else assertThat(text).contains("Conector dañado").doesNotContain("Abolladura", "Caja de cartón");
    }

    @Test void customDatesIncludeLastMicrosecondOfMexicoDayAndExcludeBothNeighbors() throws Exception {
        seed();
        var data = read(null, "CUSTOM", "2026-12-07", "2026-12-07");
        assertThat(data.inspections()).extracting(ConsolidatedReportData.Inspection::productId).containsExactly("USB-REJECTED", "CAJA-LIMPIA");
        assertThat(data.summary()).isEqualTo(new ConsolidatedReportData.Summary(2, 1, 1, 0, 2, 0, 1, 0, 0, 1));
        assertThat(text(pdf("{\"period\":\"CUSTOM\",\"from\":\"2026-12-07\",\"to\":\"2026-12-07\"}")))
                .contains("07/12/2026 al 07/12/2026", "07/12/2026 23:59:59").doesNotContain("CAJA-ACEPTADA", "USB-NO-EVALUABLE");
    }

    @Test void lastThirtyDaysUseThirtyCompleteCalendarDaysInMexico() {
        seed();
        var selection = request(null, "LAST_30_DAYS", null, null).selection(NOW);
        assertThat(selection.fromInclusive()).isEqualTo(Instant.parse("2026-11-08T06:00:00Z"));
        assertThat(selection.toExclusive()).isEqualTo(Instant.parse("2026-12-08T06:00:00Z"));
        assertThat(repository.read(selection).inspections()).extracting(ConsolidatedReportData.Inspection::productId)
                .containsExactly("USB-REJECTED", "CAJA-LIMPIA", "CAJA-ACEPTADA", "CAJA-ESPERA");
    }

    @ParameterizedTest @ValueSource(strings = {
            "{}", "{\"period\":\"CUSTOM\"}", "{\"period\":\"CUSTOM\",\"from\":\"2026-12-07\"}",
            "{\"period\":\"CUSTOM\",\"from\":\"2026-12-08\",\"to\":\"2026-12-07\"}",
            "{\"period\":\"CUSTOM\",\"from\":\"2026-02-30\",\"to\":\"2026-12-07\"}",
            "{\"period\":\"ALL\",\"from\":\"2026-12-07\"}", "{\"period\":\"UNKNOWN\"}",
            "{\"period\":\"ALL\",\"productType\":\"OTHER\"}", "{\"period\":\"ALL\",\"includeCharts\":{}}", "null", ""
    })
    void rejectsInvalidRequests(String json) throws Exception {
        mvc.perform(post("/api/reports/consolidated").contentType(MediaType.APPLICATION_JSON).content(json)
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest()).andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.message").isString());
    }

    @Test void noMatchesReturnsClearJsonErrorInsteadOfEmptyPdf() throws Exception {
        mvc.perform(post("/api/reports/consolidated").contentType(MediaType.APPLICATION_JSON).content("{\"period\":\"ALL\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_NO_INSPECTIONS"));
        seed();
        mvc.perform(post("/api/reports/consolidated").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"period\":\"CUSTOM\",\"from\":\"2000-01-01\",\"to\":\"2000-01-01\"}"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("REPORT_NO_INSPECTIONS"));
    }

    @ParameterizedTest @CsvSource({"false,true", "true,false", "false,false", "true,true"})
    void contentOptionsReallyControlPdfSections(boolean charts, boolean details) throws Exception {
        seed();
        var text = text(pdf("{\"period\":\"ALL\",\"includeCharts\":" + charts + ",\"includeDetails\":" + details + "}"));
        assertThat(text.contains("Distribución de defectos")).isEqualTo(charts);
        assertThat(text.contains("Detalle de inspecciones")).isEqualTo(details);
        assertThat(text.contains("CAJA-ACEPTADA")).isEqualTo(details);
        assertThat(text).contains("Total de defectos detectados", "Resumen ejecutivo", "Notas y limitaciones");
    }

    @Test void deterministicOrderUsesUuidWhenInspectionDatesMatch() {
        var first = insert("A", "BOX", "2026-12-07T10:00:00Z", "NO_VISIBLE_DEFECTS", "NONE", null);
        var second = insert("B", "BOX", "2026-12-07T10:00:00Z", "NO_VISIBLE_DEFECTS", "NONE", null);
        var expected = jdbc.query("select id from public.inspections order by analyzed_at desc, id desc", (rs, i) -> rs.getObject(1, UUID.class));
        assertThat(read(null, "ALL", null, null).inspections()).extracting(ConsolidatedReportData.Inspection::id).containsExactlyElementsOf(expected);
        assertThat(expected).containsExactlyInAnyOrder(first, second);
    }

    @Test void longIdentifiersAndManyRowsPaginateWithoutCuttingTextAndRepeatHeaders() throws Exception {
        String longId = "CAJA-ñ-ÁRBOL-" + "ABCDEFGHIJKLMN".repeat(16);
        for (int i = 0; i < 90; i++) insert(i == 0 ? longId : "CAJA-" + i, "BOX", "2026-12-07T10:00:00Z", "NOT_EVALUABLE", "UNKNOWN", null);
        try (var document = Loader.loadPDF(pdf("{\"period\":\"ALL\"}"))) {
            assertThat(document.getNumberOfPages()).isGreaterThan(4);
            int tablePages = 0;
            for (int i = 1; i <= document.getNumberOfPages(); i++) {
                var stripper = new PDFTextStripper(); stripper.setStartPage(i); stripper.setEndPage(i);
                var page = stripper.getText(document);
                assertThat(page).contains("VisionGuard", "Página " + i + " de " + document.getNumberOfPages());
                if (page.contains("Identificador")) tablePages++;
            }
            assertThat(tablePages).isGreaterThan(2);
            var bounds = new PDFTextStripper() {
                @Override protected void processTextPosition(TextPosition p) {
                    assertThat(p.getXDirAdj()).isGreaterThanOrEqualTo(41f);
                    assertThat(p.getXDirAdj() + p.getWidthDirAdj()).isLessThanOrEqualTo(PDRectangle.A4.getWidth() - 40);
                    assertThat(p.getYDirAdj()).isBetween(35f, PDRectangle.A4.getHeight() - 30);
                    super.processTextPosition(p);
                }
            };
            assertThat(bounds.getText(document)).contains("CAJA-ñ-");
            assertThat(document.getDocumentCatalog().getLanguage()).isEqualTo("es-MX");
            for (var name : document.getPage(0).getResources().getFontNames())
                assertThat(document.getPage(0).getResources().getFont(name).isEmbedded()).isTrue();
        }
    }

    @Test void excessiveInspectionCountFailsExplicitlyInsteadOfTruncating() {
        var batch = IntStream.rangeClosed(0, ConsolidatedReportRepository.MAX_INSPECTIONS)
                .mapToObj(i -> new Object[] {UUID.randomUUID(), "CAJA-" + i, Timestamp.from(NOW)}).toList();
        jdbc.batchUpdate("insert into public.inspections (id,box_id,analyzed_at,preliminary_status,estimated_severity,description,recommendations) "
                + "values (?,?,?,'NO_VISIBLE_DEFECTS','NONE','Registro','[]')", batch);
        assertThatThrownBy(() -> read(null, "ALL", null, null)).isInstanceOfSatisfying(InspectionException.class,
                error -> assertThat(error.code()).isEqualTo("REPORT_TOO_LARGE"));
    }

    @Test void excessiveDefectCountFailsEvenWhenChartsAndDetailsAreDisabled() {
        var id = insert("CAJA-MUCHOS-DEFECTOS", "BOX", "2026-12-07T10:00:00Z", "DEFECTS_DETECTED", "HIGH", null);
        var batch = IntStream.rangeClosed(0, ConsolidatedReportRepository.MAX_DEFECTS)
                .mapToObj(i -> new Object[] {UUID.randomUUID(), id}).toList();
        jdbc.batchUpdate("insert into public.defects (id,inspection_id,type,estimated_severity,approximate_location,description) "
                + "values (?,?,'DENT','HIGH','Ubicación','Descripción')", batch);
        var selection = new ConsolidatedReportRequest(null, ConsolidatedReportRequest.Period.ALL, null, null, false, false).selection(NOW);
        assertThatThrownBy(() -> repository.read(selection)).isInstanceOfSatisfying(InspectionException.class,
                error -> assertThat(error.code()).isEqualTo("REPORT_TOO_LARGE"));
    }

    private byte[] pdf(String json) throws Exception {
        var result = mvc.perform(post("/api/reports/consolidated").contentType(MediaType.APPLICATION_JSON).content(json)
                        .accept(MediaType.APPLICATION_PDF, MediaType.APPLICATION_JSON))
                .andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("VisionGuard_Reporte_")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(result, 0, 5, java.nio.charset.StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        return result;
    }

    private String text(byte[] bytes) throws Exception {
        try (var document = Loader.loadPDF(bytes)) { return new PDFTextStripper().getText(document).replaceAll("\\s+", " "); }
    }
    private ConsolidatedReportRequest request(String product, String period, String from, String to) {
        return new ConsolidatedReportRequest(product == null ? null : valueOf(product), ConsolidatedReportRequest.Period.valueOf(period),
                from == null ? null : LocalDate.parse(from), to == null ? null : LocalDate.parse(to), null, null);
    }
    private ConsolidatedReportData read(String product, String period, String from, String to) { return repository.read(request(product, period, from, to).selection(NOW)); }

    private void seed() {
        var accepted = insert("CAJA-ACEPTADA", "BOX", "2026-12-07T05:59:59Z", "DEFECTS_DETECTED", "HIGH", "ACCEPTED");
        defect(accepted, "DENT"); defect(accepted, "DENT"); defect(accepted, "TEAR");
        insert("CAJA-LIMPIA", "BOX", "2026-12-07T06:00:00Z", "NO_VISIBLE_DEFECTS", "NONE", null);
        var rejected = insert("USB-REJECTED", "USB_CABLE", "2026-12-08T05:59:59.999999Z", "DEFECTS_DETECTED", "HIGH", "REJECTED");
        defect(rejected, "CONNECTOR_DAMAGE"); defect(rejected, "INSULATION_DAMAGE");
        insert("USB-NO-EVALUABLE", "USB_CABLE", "2026-12-08T06:00:00Z", "NOT_EVALUABLE", "UNKNOWN", "PENDING");
        var waiting = insert("CAJA-ESPERA", "BOX", "2026-11-08T06:00:00Z", "DEFECTS_DETECTED", "MEDIUM", "WAITING_NOTIFICATION");
        defect(waiting, "LABEL_ISSUE");
        var auto = insert("USB-AUTO", "USB_CABLE", "2026-11-08T05:59:59Z", "DEFECTS_DETECTED", "HIGH", "AUTO_REJECTED");
        defect(auto, "CABLE_CUT");
    }
    private UUID insert(String productId, String product, String at, String status, String severity, String decision) {
        var id = UUID.randomUUID();
        jdbc.update("insert into public.inspections (id,box_id,product_type,analyzed_at,preliminary_status,estimated_severity,description,recommendations) values (?,?,?,?,?,?,?,?)",
                id, productId, product, Timestamp.from(Instant.parse(at)), status, severity, "Registro", "[]");
        if (decision != null) jdbc.update("insert into public.inspection_decisions (inspection_id,status) values (?,?)", id, decision);
        return id;
    }
    private void defect(UUID id, String type) {
        jdbc.update("insert into public.defects (id,inspection_id,type,estimated_severity,approximate_location,description) values (?,?,?,'HIGH','Ubicación','Descripción')", UUID.randomUUID(), id, type);
    }

    @Configuration(proxyBeanMethods = false) @EnableTransactionManagement
    @Import({ConsolidatedReportRepository.class, ConsolidatedReportService.class, ConsolidatedPdfRenderer.class, NotificationPolicy.class})
    static class LocalConfiguration {
        @Bean(destroyMethod = "shutdown") EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("consolidated-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
                    .addScript("classpath:inspection-persistence-test.sql").addScript("classpath:inspection-query-decisions-test.sql").build();
        }
        @Bean JdbcTemplate jdbcTemplate(EmbeddedDatabase dataSource) { return new JdbcTemplate(dataSource); }
        @Bean PlatformTransactionManager transactionManager(EmbeddedDatabase dataSource) { return new DataSourceTransactionManager(dataSource); }
        @Bean Clock clock() { return Clock.fixed(NOW, ZoneOffset.UTC); }
    }
}
