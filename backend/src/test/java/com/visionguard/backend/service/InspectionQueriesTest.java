package com.visionguard.backend.service;

import com.visionguard.backend.controller.InspectionExceptionHandler;
import com.visionguard.backend.controller.InspectionQueryController;
import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.InspectionImage;
import com.visionguard.backend.entity.DefectEntity;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.repository.DefectRepository;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.support.TestImages;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Endpoints reales sobre repositorios JPA y H2 locales. Storage es siempre un mock. */
@SpringJUnitConfig(InspectionQueriesTest.LocalConfiguration.class)
class InspectionQueriesTest {
    private static final String PATH = "dd696f27-0263-4b5a-9002-e12fbd17cac1.png";
    @Autowired private InspectionQueryService queries;
    @Autowired private InspectionImageService images;
    @Autowired private InspectionRepository repository;
    @Autowired private SupabaseStorageService storage;
    @Autowired private DataSource dataSource;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private PlatformTransactionManager transactionManager;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        var jdbc = new JdbcTemplate(dataSource);
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        reset(storage);
        mvc = MockMvcBuilders.standaloneSetup(new InspectionQueryController(queries, images))
                .setControllerAdvice(new InspectionExceptionHandler()).build();
    }

    @Test
    void listsSummariesWithDefaultPaginationWithoutNPlusOne() throws Exception {
        seed();
        var statistics = statistics();
        statistics.clear();
        mvc.perform(get("/api/inspections"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content.length()").value(4))
                .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(20))
                .andExpect(jsonPath("$.totalElements").value(4)).andExpect(jsonPath("$.totalPages").value(1))
                .andExpect(jsonPath("$.first").value(true)).andExpect(jsonPath("$.last").value(true))
                .andExpect(jsonPath("$.content[0].boxId").value("BOX-C"))
                .andExpect(jsonPath("$.content[0].imagePath").value(PATH))
                .andExpect(jsonPath("$.content[0].aiModel").value("provider/vision"))
                .andExpect(jsonPath("$.content[0].defects").doesNotExist());
        assertThat(statistics.getPrepareStatementCount()).isLessThanOrEqualTo(3);
        assertThat(statistics.getCollectionFetchCount()).isZero();
        verifyNoInteractions(storage);
    }

    @Test
    void usesStableSecondaryOrderAndDatabasePagination() throws Exception {
        var time = Instant.parse("2026-12-03T12:00:00Z");
        var ids = List.of(save("TIE-A", time, AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS,
                        AnalysisResult.Severity.NONE, PATH),
                save("TIE-B", time, AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS, AnalysisResult.Severity.NONE, PATH),
                save("TIE-C", time, AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS, AnalysisResult.Severity.NONE, PATH));
        var expected = ids.stream().map(UUID::toString).sorted(Comparator.reverseOrder()).toList();
        statistics().clear();
        mvc.perform(get("/api/inspections").param("size", "2"))
                .andExpect(jsonPath("$.content[0].inspectionId").value(expected.get(0)))
                .andExpect(jsonPath("$.content[1].inspectionId").value(expected.get(1)))
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.last").value(false));
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(3);
        mvc.perform(get("/api/inspections").param("size", "2").param("page", "1"))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].inspectionId").value(expected.get(2)))
                .andExpect(jsonPath("$.first").value(false)).andExpect(jsonPath("$.last").value(true));
    }

    @Test
    void combinesAllFiltersWithInclusiveTimeBounds() throws Exception {
        var ids = seed();
        mvc.perform(get("/api/inspections").param("boxId", "BOX-A").param("preliminaryStatus", "DEFECTS_DETECTED")
                        .param("estimatedSeverity", "HIGH").param("from", "2026-12-02T23:30:00Z")
                        .param("to", "2026-12-03T01:30:00+02:00"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].inspectionId").value(ids.getFirst().toString()));
    }

    @ParameterizedTest
    @CsvSource({"boxId,BOX-A,2", "boxId,BOX,0", "preliminaryStatus,NOT_EVALUABLE,1",
            "estimatedSeverity,HIGH,1", "from,2026-12-04T01:00:00Z,1", "to,2026-12-02T23:30:00Z,1"})
    void supportsEachOptionalFilter(String name, String value, int expected) throws Exception {
        seed();
        mvc.perform(get("/api/inspections").param(name, value)).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(expected));
    }

    @Test
    void handlesEmptyAndOutOfRangePagesAndMaximumSize() throws Exception {
        mvc.perform(get("/api/inspections").param("size", "100"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalPages").value(0)).andExpect(jsonPath("$.totalElements").value(0));
        seed();
        mvc.perform(get("/api/inspections").param("page", "9").param("size", "2"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.content").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(4)).andExpect(jsonPath("$.last").value(true));
    }

    @ParameterizedTest
    @CsvSource({"page,-1", "page,abc", "page,999999999999999999999", "page,2147483647",
            "size,0", "size,-1", "size,101", "size,1.5", "preliminaryStatus,APPROVED",
            "preliminaryStatus,''", "estimatedSeverity,SEVERE", "estimatedSeverity,''",
            "boxId,''", "boxId,'  '", "from,2026-12-03", "from,invalid", "to,2026-12-03T00:00:00",
            "to,''"})
    void rejectsInvalidHistoryParameters(String name, String value) throws Exception {
        mvc.perform(get("/api/inspections").param(name, value)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").isString()).andExpect(jsonPath("$.message").isString())
                .andExpect(jsonPath("$.timestamp").isString());
        verifyNoInteractions(storage);
    }

    @Test
    void rejectsLongBoxIdControlCharactersAndReversedDateRange() throws Exception {
        mvc.perform(get("/api/inspections").param("boxId", "X".repeat(256))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/inspections").param("boxId", "BOX\nA")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/inspections").param("from", "2026-12-04T00:00:00Z")
                .param("to", "2026-12-03T00:00:00Z")).andExpect(status().isBadRequest());
    }

    @Test
    void detailContainsAllFieldsAndDefectsInOneQuery() throws Exception {
        var id = seed().getFirst();
        statistics().clear();
        mvc.perform(get("/api/inspections/" + id)).andExpect(status().isOk())
                .andExpect(jsonPath("$.inspectionId").value(id.toString())).andExpect(jsonPath("$.boxId").value("BOX-A"))
                .andExpect(jsonPath("$.analyzedAt").value("2026-12-02T23:30:00Z"))
                .andExpect(jsonPath("$.preliminaryStatus").value("DEFECTS_DETECTED"))
                .andExpect(jsonPath("$.estimatedSeverity").value("HIGH"))
                .andExpect(jsonPath("$.description").value("Descripción completa."))
                .andExpect(jsonPath("$.recommendations[0]").value("Revisión manual."))
                .andExpect(jsonPath("$.imagePath").value(PATH)).andExpect(jsonPath("$.aiModel").value("provider/vision"))
                .andExpect(jsonPath("$.defects.length()").value(2))
                .andExpect(jsonPath("$.defects[0].approximateLocation").isString())
                .andExpect(jsonPath("$.defects[0].description").isString())
                .andExpect(jsonPath("$.defects[0].estimatedSeverity").isString());
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad-id", "1-1-1-1-1", "00000000-0000-0000-0000-00000000000g"})
    void validatesCanonicalUuidForDetailAndImage(String id) throws Exception {
        mvc.perform(get("/api/inspections/" + id)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INSPECTION_ID"));
        mvc.perform(get("/api/inspections/" + id + "/image")).andExpect(status().isBadRequest());
        verifyNoInteractions(storage);
    }

    @Test
    void missingInspectionAndMissingImageReturn404WithoutStorageCalls() throws Exception {
        var missing = UUID.randomUUID();
        mvc.perform(get("/api/inspections/" + missing)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("INSPECTION_NOT_FOUND"));
        mvc.perform(get("/api/inspections/" + missing + "/image")).andExpect(status().isNotFound());
        var noImage = save("NO-IMAGE", Instant.now(), AnalysisResult.PreliminaryStatus.NOT_EVALUABLE,
                AnalysisResult.Severity.UNKNOWN, null);
        mvc.perform(get("/api/inspections/" + noImage + "/image")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("IMAGE_NOT_FOUND"));
        verifyNoInteractions(storage);
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void imageUsesStoredPathAndDownloadsOutsideDatabaseTransaction(String format) throws Exception {
        var id = seed().getFirst();
        var file = TestImages.image(format);
        when(storage.download(PATH)).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return new InspectionImage(file.getBytes(), file.getContentType());
        });
        mvc.perform(get("/api/inspections/" + id + "/image").param("path", "../arbitrary.png"))
                .andExpect(status().isOk()).andExpect(content().bytes(file.getBytes()))
                .andExpect(content().contentType(file.getContentType()))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        verify(storage).download(PATH);
        verifyNoMoreInteractions(storage);
    }

    @Test
    void imageRejectsTransactionalCallerBeforeStorage() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> images.download(UUID.randomUUID())))
                .isInstanceOf(org.springframework.transaction.IllegalTransactionStateException.class);
        verifyNoInteractions(storage);
    }

    @ParameterizedTest
    @CsvSource({"404,IMAGE_NOT_FOUND", "502,STORAGE_ACCESS_DENIED", "503,STORAGE_CONNECTION_ERROR", "504,STORAGE_TIMEOUT"})
    void imageReturnsControlledProviderErrors(int statusCode, String code) throws Exception {
        var id = seed().getFirst();
        when(storage.download(PATH)).thenThrow(new InspectionException(HttpStatus.valueOf(statusCode), code, "Error controlado."));
        mvc.perform(get("/api/inspections/" + id + "/image")).andExpect(status().is(statusCode))
                .andExpect(jsonPath("$.code").value(code)).andExpect(jsonPath("$.timestamp").isString());
    }

    @Test
    void statsAggregateWithoutMultiplyingInspectionCountsByDefects() throws Exception {
        seed();
        statistics().clear();
        mvc.perform(get("/api/inspections/stats")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInspections").value(4)).andExpect(jsonPath("$.noVisibleDefects").value(1))
                .andExpect(jsonPath("$.defectsDetected").value(2)).andExpect(jsonPath("$.notEvaluable").value(1))
                .andExpect(jsonPath("$.totalDefects").value(3)).andExpect(jsonPath("$.defectivePercentage").value(66.67))
                .andExpect(jsonPath("$.inspectionsBySeverity.HIGH").value(1))
                .andExpect(jsonPath("$.inspectionsBySeverity.MEDIUM").value(1))
                .andExpect(jsonPath("$.inspectionsBySeverity.LOW").value(0))
                .andExpect(jsonPath("$.inspectionsBySeverity.UNKNOWN").value(1))
                .andExpect(jsonPath("$.inspectionsBySeverity.NONE").value(1))
                .andExpect(jsonPath("$.defectsByType.DENT").value(1)).andExpect(jsonPath("$.defectsByType.TEAR").value(1))
                .andExpect(jsonPath("$.defectsByType.LABEL_ISSUE").value(1))
                .andExpect(jsonPath("$.defectsByType.DEFORMATION").value(0))
                .andExpect(jsonPath("$.defectsByType.OPEN_PACKAGING").value(0))
                .andExpect(jsonPath("$.dailyEvolution[0].date").value("2026-12-02"))
                .andExpect(jsonPath("$.dailyEvolution[0].totalInspections").value(1))
                .andExpect(jsonPath("$.dailyEvolution[1].totalInspections").value(2))
                .andExpect(jsonPath("$.dailyEvolution[2].date").value("2026-12-04"));
        assertThat(statistics().getPrepareStatementCount()).isEqualTo(3);
        assertThat(statistics().getEntityLoadCount()).isZero();
        verifyNoInteractions(storage);
    }

    @Test
    void statsApplySameInclusiveDateFilterToInspectionsDefectsAndDays() throws Exception {
        seed();
        mvc.perform(get("/api/inspections/stats").param("from", "2026-12-03T00:00:00Z")
                        .param("to", "2026-12-03T23:59:59Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalInspections").value(2))
                .andExpect(jsonPath("$.noVisibleDefects").value(1)).andExpect(jsonPath("$.notEvaluable").value(1))
                .andExpect(jsonPath("$.defectsDetected").value(0)).andExpect(jsonPath("$.totalDefects").value(0))
                .andExpect(jsonPath("$.defectivePercentage").value(0))
                .andExpect(jsonPath("$.dailyEvolution.length()").value(1));
        mvc.perform(get("/api/inspections/stats").param("from", "2026-12-03T01:30:00+02:00")
                        .param("to", "2026-12-02T23:30:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalInspections").value(1))
                .andExpect(jsonPath("$.totalDefects").value(2)).andExpect(jsonPath("$.defectivePercentage").value(100));
    }

    @Test
    void statsHandleNoRowsAndOnlyUnevaluableRowsWithoutDivisionByZero() throws Exception {
        mvc.perform(get("/api/inspections/stats")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInspections").value(0)).andExpect(jsonPath("$.totalDefects").value(0))
                .andExpect(jsonPath("$.defectivePercentage").value(0)).andExpect(jsonPath("$.dailyEvolution").isEmpty())
                .andExpect(jsonPath("$.inspectionsBySeverity.NONE").value(0)).andExpect(jsonPath("$.defectsByType.TEAR").value(0));
        save("UNEVALUABLE", Instant.parse("2026-12-03T00:00:00Z"), AnalysisResult.PreliminaryStatus.NOT_EVALUABLE,
                AnalysisResult.Severity.UNKNOWN, null);
        mvc.perform(get("/api/inspections/stats")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalInspections").value(1)).andExpect(jsonPath("$.defectivePercentage").value(0));
    }

    @Test
    void dailyEvolutionUsesUtcInsteadOfSessionTimeZone() throws Exception {
        save("UTC-BOUNDARY", Instant.parse("2026-12-03T00:30:00Z"), AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS,
                AnalysisResult.Severity.NONE, PATH);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            // JdbcTemplate y JPA comparten esta conexión transaccional durante la prueba.
            var jdbc = new JdbcTemplate(dataSource);
            jdbc.execute("set time zone '-06:00'");
            try {
                assertThat(queries.stats(null, null).dailyEvolution().getFirst().date())
                        .isEqualTo(java.time.LocalDate.of(2026, 12, 3));
            } finally {
                jdbc.execute("set time zone 'UTC'");
            }
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"2026-12-03", "not-a-date", ""})
    void validatesStatsDates(String date) throws Exception {
        mvc.perform(get("/api/inspections/stats").param("from", date)).andExpect(status().isBadRequest());
    }

    @Test
    void validatesStatsDateOrder() throws Exception {
        mvc.perform(get("/api/inspections/stats").param("from", "2026-12-04T00:00:00Z")
                .param("to", "2026-12-03T00:00:00Z")).andExpect(status().isBadRequest());
    }

    private List<UUID> seed() {
        return List.of(save("BOX-A", Instant.parse("2026-12-02T23:30:00Z"), AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED,
                        AnalysisResult.Severity.HIGH, PATH),
                save("BOX-A", Instant.parse("2026-12-03T10:00:00Z"), AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS,
                        AnalysisResult.Severity.NONE, PATH),
                save("BOX-B", Instant.parse("2026-12-03T12:00:00Z"), AnalysisResult.PreliminaryStatus.NOT_EVALUABLE,
                        AnalysisResult.Severity.UNKNOWN, null),
                save("BOX-C", Instant.parse("2026-12-04T01:00:00Z"), AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED,
                        AnalysisResult.Severity.MEDIUM, PATH));
    }

    private UUID save(String boxId, Instant at, AnalysisResult.PreliminaryStatus status, AnalysisResult.Severity severity, String path) {
        var entity = new InspectionEntity(boxId, at, status, severity, "Descripción completa.",
                List.of("Revisión manual."), "provider/vision", path);
        if (severity == AnalysisResult.Severity.HIGH) {
            entity.addDefect(new DefectEntity(DefectDto.Type.DENT, AnalysisResult.Severity.LOW, "Esquina", "Abolladura."));
            entity.addDefect(new DefectEntity(DefectDto.Type.TEAR, AnalysisResult.Severity.HIGH, "Lateral", "Rotura."));
        } else if (severity == AnalysisResult.Severity.MEDIUM) {
            entity.addDefect(new DefectEntity(DefectDto.Type.LABEL_ISSUE, severity, "Frente", "Etiqueta dañada."));
        }
        return repository.saveAndFlush(entity).getId();
    }

    private org.hibernate.stat.Statistics statistics() {
        return entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    @Test
    void decisionSummariesAreLoadedOnceForTheWholePageWithoutChangingAiResults() {
        var jdbc = new JdbcTemplate(dataSource);
        var time = Instant.parse("2026-12-03T12:00:00Z");
        for (var decision : com.visionguard.backend.decision.DecisionStatus.values()) {
            var id = save(decision.name(), time, AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED, AnalysisResult.Severity.HIGH, PATH);
            jdbc.update("insert into public.inspection_decisions (inspection_id, status) values (?, ?)", id, decision.name());
        }
        save("CLEAN", time, AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS, AnalysisResult.Severity.NONE, PATH);
        save("HISTORICAL", time, AnalysisResult.PreliminaryStatus.NOT_EVALUABLE, AnalysisResult.Severity.UNKNOWN, PATH);
        statistics().clear();
        var result = queries.history(0, 20, null, null, null, null, null);
        assertThat(result.content()).hasSize(7);
        assertThat(result.content().stream().filter(row -> row.decisionStatus() != null))
                .allSatisfy(row -> {
                    assertThat(row.decisionAvailability()).isEqualTo(com.visionguard.backend.decision.DecisionLookup.Availability.REGISTERED);
                    assertThat(row.preliminaryStatus()).isEqualTo(AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED);
                });
        assertThat(result.content().stream().filter(row -> row.boxId().equals("CLEAN")).findFirst().orElseThrow().decisionAvailability())
                .isEqualTo(com.visionguard.backend.decision.DecisionLookup.Availability.NOT_REQUIRED);
        assertThat(result.content().stream().filter(row -> row.boxId().equals("HISTORICAL")).findFirst().orElseThrow().decisionAvailability())
                .isEqualTo(com.visionguard.backend.decision.DecisionLookup.Availability.NOT_REGISTERED);
        assertThat(statistics().getPrepareStatementCount()).isLessThanOrEqualTo(3);
        assertThat(statistics().getCollectionFetchCount()).isZero();
    }

    @TestConfiguration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = {InspectionRepository.class, DefectRepository.class})
    @Import({InspectionQueryService.class, InspectionImageService.class, com.visionguard.backend.notification.NotificationPolicy.class})
    static class LocalConfiguration {
        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("visionguard-queries-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
                    .addScript("classpath:inspection-persistence-test.sql")
                    .addScript("classpath:inspection-query-decisions-test.sql").build();
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setPackagesToScan(InspectionEntity.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none", "hibernate.generate_statistics", true));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) { return new JpaTransactionManager(factory); }

        @Bean
        SupabaseStorageService supabaseStorageService() { return mock(SupabaseStorageService.class); }
    }

    @Test void usbHistoryDetailAndAggregatesUseStoredProductWhileGlobalCountsIncludeBoth() throws Exception {
        seed();
        var usb = new InspectionEntity("BOX-A", Instant.parse("2026-12-03T12:00:00Z"),
                AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED, AnalysisResult.Severity.HIGH, "Conector deformado",
                List.of("Revisión humana"), "mock/vision", PATH, com.visionguard.backend.product.ProductType.USB_CABLE);
        usb.addDefect(new DefectEntity(DefectDto.Type.CONNECTOR_DAMAGE, AnalysisResult.Severity.HIGH,"Conector","Deformación visible"));
        var id = repository.saveAndFlush(usb).getId();
        mvc.perform(get("/api/inspections").param("productType","USB_CABLE").param("boxId","BOX-A"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].productType").value("USB_CABLE"))
                .andExpect(jsonPath("$.content[0].productId").value("BOX-A"));
        // Request productType cannot replace the stored identity in detail.
        mvc.perform(get("/api/inspections/{id}",id).param("productType","BOX"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.productType").value("USB_CABLE"))
                .andExpect(jsonPath("$.defects[0].type").value("CONNECTOR_DAMAGE"));
        assertThat(queries.stats(null,null).totalInspections()).isEqualTo(5);
        var onlyUsb = queries.stats(null,null,"USB_CABLE");
        assertThat(onlyUsb.totalInspections()).isEqualTo(1);
        assertThat(onlyUsb.totalDefects()).isEqualTo(1);
        assertThat(onlyUsb.defectsByType()).containsEntry(DefectDto.Type.CONNECTOR_DAMAGE,1L).doesNotContainKey(DefectDto.Type.TEAR);
        assertThat(onlyUsb.dailyEvolution()).singleElement().extracting(d -> d.totalInspections()).isEqualTo(1L);
        assertThat(queries.stats(null,null,"BOX").totalInspections()).isEqualTo(4);
        mvc.perform(get("/api/inspections/stats").param("productType","GENERAL")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/inspections").param("productType","usb")).andExpect(status().isBadRequest());
    }

}
