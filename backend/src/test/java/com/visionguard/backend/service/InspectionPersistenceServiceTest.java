package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.dto.DefectDto;
import com.visionguard.backend.dto.OpenRouterAnalysis;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.repository.DefectRepository;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.support.TestImages;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabase;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** Contexto JPA explícito: no arranca BackendApplication ni carga application.properties. */
@SpringJUnitConfig(InspectionPersistenceServiceTest.LocalJpaConfiguration.class)
class InspectionPersistenceServiceTest {
    private static final Instant ANALYZED_AT = Instant.parse("2026-12-03T18:00:00.123456Z");
    private static final String IMAGE_PATH = "dd696f27-0263-4b5a-9002-e12fbd17cac1.png";
    @Autowired private InspectionPersistenceService persistence;
    @Autowired private InspectionService inspections;
    @Autowired private InspectionRepository inspectionRepository;
    @Autowired private DefectRepository defectRepository;
    @Autowired private OpenRouterService openRouter;
    @Autowired private SupabaseStorageService storage;
    @Autowired private DataSource dataSource;
    @Autowired private EntityManagerFactory entityManagerFactory;
    @Autowired private PlatformTransactionManager transactionManager;
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetLocalDatabaseAndMocks() {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        reset(openRouter, storage);
        when(storage.upload(any())).thenReturn(IMAGE_PATH);
    }

    @Test
    void savesAndReadsUuidTimestampJsonArrayAndBothSidesOfAssociation() {
        var analysis = damaged();
        UUID id = persistence.save("BOX-123", ANALYZED_AT, analysis, "provider/actual-vision", IMAGE_PATH);

        assertThat(id).isNotNull();
        assertThat(inspectionRepository.count()).isEqualTo(1);
        assertThat(defectRepository.count()).isEqualTo(2);
        assertThat(entityManagerFactory.getProperties().get("hibernate.hbm2ddl.auto")).isEqualTo("none");
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var saved = inspectionRepository.findById(id).orElseThrow();
            assertThat(saved.getBoxId()).isEqualTo("BOX-123");
            assertThat(saved.getAnalyzedAt()).isEqualTo(ANALYZED_AT);
            assertThat(saved.getPreliminaryStatus()).isEqualTo(analysis.preliminaryStatus());
            assertThat(saved.getEstimatedSeverity()).isEqualTo(analysis.estimatedSeverity());
            assertThat(saved.getDescription()).isEqualTo(analysis.description());
            assertThat(saved.getRecommendations()).containsExactlyElementsOf(analysis.recommendations());
            assertThat(saved.getAiModel()).isEqualTo("provider/actual-vision");
            assertThat(saved.getImagePath()).isEqualTo(IMAGE_PATH);
            assertThat(saved.getDefects()).hasSize(2).allSatisfy(defect -> {
                assertThat(defect.getId()).isNotNull();
                assertThat(defect.getInspection()).isSameAs(saved);
            });
            assertThat(saved.getDefects()).extracting(defect -> defect.getType())
                    .containsExactlyInAnyOrder(DefectDto.Type.DENT, DefectDto.Type.TEAR);
        });
        String storedJson = jdbc.queryForObject(
                "select recommendations from public.inspections where id = ?", String.class, id);
        var parsed = JsonMapper.builder().build().readTree(storedJson);
        assertThat(parsed.isArray()).isTrue();
        assertThat(parsed.path(0).asString()).isEqualTo(analysis.recommendations().getFirst());
        assertThat(parsed.path(1).asString()).isEqualTo(analysis.recommendations().get(1));
    }

    @ParameterizedTest
    @EnumSource(value = AnalysisResult.PreliminaryStatus.class, names = {"NO_VISIBLE_DEFECTS", "NOT_EVALUABLE"})
    void storesSuccessfulAnalysesWithoutDefectsAndLeavesOptionalColumnsNull(AnalysisResult.PreliminaryStatus status) {
        var analysis = new AnalysisResult(status, List.of(), status == AnalysisResult.PreliminaryStatus.NOT_EVALUABLE
                ? AnalysisResult.Severity.UNKNOWN : AnalysisResult.Severity.NONE,
                "Resultado preliminar.", List.of("Revisar manualmente."));
        UUID id = persistence.save("BOX-123", ANALYZED_AT, analysis, null, null);
        var saved = inspectionRepository.findById(id).orElseThrow();
        assertThat(saved.getPreliminaryStatus()).isEqualTo(status);
        assertThat(saved.getAiModel()).isNull();
        assertThat(saved.getImagePath()).isNull();
        assertThat(defectRepository.count()).isZero();
    }

    @Test
    void sameBoxCanHaveMultipleIndependentInspections() {
        UUID first = persistence.save("REPEATED-BOX", ANALYZED_AT, damaged(), null, null);
        UUID second = persistence.save("REPEATED-BOX", ANALYZED_AT.plusSeconds(1), damaged(), null, null);
        assertThat(first).isNotEqualTo(second);
        assertThat(inspectionRepository.count()).isEqualTo(2);
        assertThat(defectRepository.count()).isEqualTo(4);
    }

    @Test
    void rollsBackParentAndAllChildrenWhenOneDefectViolatesDatabaseConstraint() {
        // Restricción temporal exclusivamente local para forzar un error real durante los INSERT.
        jdbc.execute("alter table public.defects add constraint local_test_reject_tear check (type <> 'TEAR')");
        try {
            assertThatThrownBy(() -> persistence.save("ROLLBACK-BOX", ANALYZED_AT, damaged(), null, null))
                    .isInstanceOf(RuntimeException.class);
            assertThat(inspectionRepository.count()).isZero();
            assertThat(defectRepository.count()).isZero();
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        } finally {
            jdbc.execute("alter table public.defects drop constraint local_test_reject_tear");
        }
    }

    @Test
    void externalCallRunsWithoutTransactionAndResponseRefersToCommittedInspection() throws Exception {
        when(openRouter.analyze(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(inspectionRepository.count()).isZero();
            return new OpenRouterAnalysis(damaged(), "provider/actual-vision");
        });
        when(storage.upload(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(inspectionRepository.count()).isZero();
            return IMAGE_PATH;
        });
        var response = inspections.analyze("BOX-123", TestImages.image("png"));
        var stored = inspectionRepository.findById(response.inspectionId()).orElseThrow();
        assertThat(stored.getAiModel()).isEqualTo("provider/actual-vision");
        assertThat(stored.getAnalyzedAt()).isEqualTo(response.analyzedAt());
        assertThat(stored.getImagePath()).isEqualTo(response.imagePath()).isEqualTo(IMAGE_PATH);
        assertThat(defectRepository.count()).isEqualTo(2);
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
    }

    @ParameterizedTest
    @EnumSource(value = AnalysisResult.PreliminaryStatus.class, names = {"NO_VISIBLE_DEFECTS", "NOT_EVALUABLE"})
    void successfulInspectionsWithoutDefectsStillStoreTheirPhoto(AnalysisResult.PreliminaryStatus status)
            throws Exception {
        var analysis = new AnalysisResult(status, List.of(), status == AnalysisResult.PreliminaryStatus.NOT_EVALUABLE
                ? AnalysisResult.Severity.UNKNOWN : AnalysisResult.Severity.NONE,
                "Resultado preliminar.", List.of("Revisar manualmente."));
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(analysis, null));
        var response = inspections.analyze("BOX-123", TestImages.image("png"));
        var stored = inspectionRepository.findById(response.inspectionId()).orElseThrow();
        assertThat(stored.getImagePath()).isEqualTo(IMAGE_PATH).isEqualTo(response.imagePath());
        assertThat(stored.getPreliminaryStatus()).isEqualTo(status);
        assertThat(defectRepository.count()).isZero();
        verify(storage).upload(any());
        verify(storage, never()).delete(any());
    }

    @Test
    void compensatesAfterRealDatabaseRollbackWithNoTransactionDuringDeletion() throws Exception {
        when(openRouter.analyze(any())).thenReturn(new OpenRouterAnalysis(damaged(), null));
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(inspectionRepository.count()).isZero();
            assertThat(defectRepository.count()).isZero();
            return null;
        }).when(storage).delete(IMAGE_PATH);
        jdbc.execute("alter table public.defects add constraint local_test_reject_tear check (type <> 'TEAR')");
        try {
            assertThatThrownBy(() -> inspections.analyze("ROLLBACK-BOX", TestImages.image("png")))
                    .isInstanceOfSatisfying(InspectionException.class,
                            ex -> assertThat(ex.code()).isEqualTo("INSPECTION_PERSISTENCE_ERROR"));
            verify(storage).delete(IMAGE_PATH);
            assertThat(inspectionRepository.count()).isZero();
            assertThat(defectRepository.count()).isZero();
        } finally {
            jdbc.execute("alter table public.defects drop constraint local_test_reject_tear");
        }
    }

    @Test
    void rejectsTransactionalCallerBeforeCallingExternalProvider() {
        assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            try {
                inspections.analyze("BOX-123", TestImages.image("png"));
            } catch (java.io.IOException ex) {
                throw new RuntimeException(ex);
            }
        })).isInstanceOf(IllegalTransactionStateException.class);
        verifyNoInteractions(openRouter, storage);
        assertThat(inspectionRepository.count()).isZero();
    }

    @Test
    void removingAnInspectionCascadesToItsDefects() {
        UUID id = persistence.save("BOX-123", ANALYZED_AT, damaged(), null, null);
        inspectionRepository.deleteById(id);
        assertThat(inspectionRepository.count()).isZero();
        assertThat(defectRepository.count()).isZero();
    }

    @Test
    void removingADefectUpdatesBothSidesAndDeletesTheOrphan() {
        UUID id = persistence.save("BOX-123", ANALYZED_AT, damaged(), null, null);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            var saved = inspectionRepository.findById(id).orElseThrow();
            var removed = saved.getDefects().getFirst();
            saved.removeDefect(removed);
            assertThat(removed.getInspection()).isNull();
            assertThat(saved.getDefects()).hasSize(1);
        });
        assertThat(defectRepository.count()).isEqualTo(1);
    }

    private AnalysisResult damaged() {
        return new AnalysisResult(AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED,
                List.of(new DefectDto(DefectDto.Type.DENT, AnalysisResult.Severity.LOW,
                                "Esquina superior", "Abolladura visible."),
                        new DefectDto(DefectDto.Type.TEAR, AnalysisResult.Severity.HIGH,
                                "Lateral derecho", "Rotura visible.")),
                AnalysisResult.Severity.HIGH, "Caja con daños visibles.",
                List.of("Separar la caja dañada.", "Revisar etiqueta \"frágil\" y contenido."));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    @EnableJpaRepositories(basePackageClasses = InspectionRepository.class)
    @Import({InspectionPersistenceService.class, InspectionService.class, ImageValidationService.class})
    static class LocalJpaConfiguration {
        @Bean(destroyMethod = "shutdown")
        EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("visionguard-" + UUID.randomUUID() + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
                    .addScript("classpath:inspection-persistence-test.sql").build();
        }

        @Bean
        LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource dataSource) {
            var factory = new LocalContainerEntityManagerFactoryBean();
            factory.setDataSource(dataSource);
            factory.setPackagesToScan(InspectionEntity.class.getPackageName());
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "none", "hibernate.show_sql", false));
            return factory;
        }

        @Bean
        PlatformTransactionManager transactionManager(EntityManagerFactory factory) {
            return new JpaTransactionManager(factory);
        }

        @Bean
        OpenRouterService openRouterService() { return mock(OpenRouterService.class); }

        @Bean
        SupabaseStorageService supabaseStorageService() { return mock(SupabaseStorageService.class); }

        @Bean
        Clock inspectionClock() { return Clock.fixed(ANALYZED_AT, ZoneOffset.UTC); }

        @Bean
        com.visionguard.backend.notification.NotificationOutbox notifications() {
            return mock(com.visionguard.backend.notification.NotificationOutbox.class);
        }
    }

    @ParameterizedTest
    @EnumSource(value = DefectDto.Type.class, names = {"INSULATION_DAMAGE","EXPOSED_WIRES","CONNECTOR_DAMAGE","STRAIN_RELIEF_DAMAGE","VISIBLE_CORROSION","CABLE_CUT"})
    void usbAnalysisPersistsWithItsProductAndOriginalIdentifier(DefectDto.Type type) throws Exception {
        var analysis = new AnalysisResult(AnalysisResult.PreliminaryStatus.DEFECTS_DETECTED,
                List.of(new DefectDto(type, AnalysisResult.Severity.HIGH, "Conector", "Daño visible")),
                AnalysisResult.Severity.HIGH, "Daño físico visible", List.of("Separar para revisión humana"));
        when(openRouter.analyze(any(), eq(com.visionguard.backend.product.ProductType.USB_CABLE)))
                .thenReturn(new OpenRouterAnalysis(analysis, "mock/vision"));
        var response = inspections.analyze("USB-001", TestImages.image("png"), com.visionguard.backend.product.ProductType.USB_CABLE);
        var saved = inspectionRepository.findDetailById(response.inspectionId()).orElseThrow();
        assertThat(saved.getProductType()).isEqualTo(com.visionguard.backend.product.ProductType.USB_CABLE);
        assertThat(response.productType()).isEqualTo(saved.getProductType());
        assertThat(response.productId()).isEqualTo("USB-001");
        assertThat(saved.getBoxId()).isEqualTo("USB-001");
        assertThat(saved.getDefects()).singleElement().extracting(d -> d.getType()).isEqualTo(type);
        verify(storage, times(1)).upload(any());
    }
    @Test void historicalInsertDefaultsToBoxWithoutChangingIdentityOrEvidence() {
        var id = UUID.randomUUID();
        jdbc.update("insert into public.inspections(id,box_id,analyzed_at,preliminary_status,estimated_severity,description,recommendations,image_path) values(?,?,?,?,?,?,? FORMAT JSON,?)",
                id,"HISTORICAL",ANALYZED_AT,"NO_VISIBLE_DEFECTS","NONE","Original","[]",IMAGE_PATH);
        var saved = inspectionRepository.findById(id).orElseThrow();
        assertThat(saved.getProductType()).isEqualTo(com.visionguard.backend.product.ProductType.BOX);
        assertThat(saved.getId()).isEqualTo(id);
        assertThat(saved.getImagePath()).isEqualTo(IMAGE_PATH);
    }
    @Test void incompatibleUsbAnalysisFailsBeforeStorageOrDatabase() throws Exception {
        when(openRouter.analyze(any(), eq(com.visionguard.backend.product.ProductType.USB_CABLE)))
                .thenReturn(new OpenRouterAnalysis(damaged(),"mock/vision"));
        assertThatThrownBy(() -> inspections.analyze("USB-1", TestImages.image("png"), com.visionguard.backend.product.ProductType.USB_CABLE))
                .isInstanceOf(InspectionException.class);
        assertThat(inspectionRepository.count()).isZero();
        verifyNoInteractions(storage);
    }

}
