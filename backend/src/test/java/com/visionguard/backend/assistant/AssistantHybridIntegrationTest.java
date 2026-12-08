package com.visionguard.backend.assistant;

import com.visionguard.backend.knowledge.*;
import com.visionguard.backend.service.InspectionException;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.context.properties.bind.*;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import org.springframework.context.annotation.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.embedded.*;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.time.*;
import java.util.*;
import static com.visionguard.backend.assistant.AssistantContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** Real interpreter, fixed SELECTs and citation verifier; HTTP, document index and embeddings are simulated. */
@SpringJUnitConfig(AssistantHybridIntegrationTest.Config.class)
class AssistantHybridIntegrationTest {
    static final String QUESTION="¿Cuántas inspecciones con roturas tuvimos esta semana y qué indica nuestro manual de calidad sobre este defecto?";
    static final String DOCUMENT_QUESTION="Según el manual de calidad, ¿qué tamaño de rotura requiere revisión manual?";
    static final String DOCUMENT_QUERY="¿Qué indica el manual de calidad sobre las roturas?";
    static final String QUOTE="Las roturas mayores a 12 mm requieren revisión manual.";
    private static final UUID DOCUMENT_ID=UUID.fromString("10000000-0000-0000-0000-000000000001");
    private static final UUID CHUNK_ID=UUID.fromString("20000000-0000-0000-0000-000000000001");
    private final JsonMapper json=JsonMapper.builder().build();
    @Autowired DataSource source;
    @Autowired AssistantDataService data;
    @Autowired AssistantReadRepository inspections;
    @Autowired AssistantProperties limits;
    @Autowired AssistantValidation validation;
    @Autowired Clock clock;
    private MockRestServiceServer server;
    private AssistantService assistant;
    private KnowledgeRepository documents;
    private EmbeddingService embeddings;
    private RagOpenRouterClient groundingProvider;
    private JdbcTemplate jdbc;
    private List<List<Map<String,Object>>> before;

    @BeforeEach void setup() {
        clearInvocations(inspections);
        jdbc=new JdbcTemplate(source);
        jdbc.update("delete from public.inspection_decisions");
        jdbc.update("delete from public.defects");
        jdbc.update("delete from public.inspections");
        var a=inspection("A","2026-12-01T12:00:00Z","HIGH"); defect(a,"TEAR","HIGH"); defect(a,"TEAR","LOW");
        defect(inspection("B","2026-12-02T12:00:00Z","LOW"),"TEAR","LOW");
        var c=inspection("C","2026-12-03T12:00:00Z","HIGH"); defect(c,"TEAR","LOW"); defect(c,"DENT","HIGH");
        defect(inspection("D","2026-12-03T13:00:00Z","HIGH"),"DENT","HIGH");
        defect(inspection("LAST_WEEK","2026-11-30T05:59:59Z","HIGH"),"TEAR","HIGH");
        defect(inspection("FUTURE","2026-12-04T18:00:01Z","HIGH"),"TEAR","HIGH");
        before=snapshot();
        var builder=RestClient.builder().baseUrl("https://openrouter.test/api/v1").defaultHeader("Content-Type","application/json");
        server=MockRestServiceServer.bindTo(builder).build();
        var interpreter=new AssistantInterpreter(builder.build(),limits,clock);
        var settings=new Binder(new MapConfigurationPropertySource(Map.of("visionguard.rag.enabled",true,
                "visionguard.rag.embedding-dimensions",3))).bind("visionguard.rag",Bindable.of(RagSettings.class)).get();
        documents=mock(KnowledgeRepository.class); embeddings=mock(EmbeddingService.class);
        groundingProvider=mock(RagOpenRouterClient.class);
        when(documents.hasReady(anyList())).thenReturn(true);
        when(embeddings.embed(anyList())).thenReturn(List.of(new float[]{1,0,0}));
        when(documents.search(any(),anyList())).thenReturn(List.of(new KnowledgeContracts.Evidence(DOCUMENT_ID,
                "VisionGuard_Manual_Calidad_DEMO_RAG.pdf",CHUNK_ID,2,2,QUOTE,.9)));
        when(groundingProvider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),CHUNK_ID));
        var answers=new AssistantAnswerService(clock);
        var rag=new RagAssistantService(settings,new DocumentRetrievalService(settings,documents,embeddings),
                new GroundedAnswerService(groundingProvider,"test/model"),data,answers,clock);
        var beans=new StaticListableBeanFactory(Map.of("rag",rag));
        assistant=new AssistantService(validation,interpreter,data,answers,clock,beans.getBeanProvider(RagAssistantService.class));
    }
    @AfterEach void verifyIsolation() {
        server.verify();
        assertThat(snapshot()).as("Queries must never change inspections, defects or decisions").isEqualTo(before);
        assertThat(org.slf4j.MDC.get(com.visionguard.backend.service.ProviderDiagnostics.QUERY_ID)).isNull();
    }
    @ParameterizedTest @CsvSource({"false,false","true,false","true,true"})
    void exactSpanishHybridQuestionUsesDatabaseCountAndVerifiedPageTwoCitation(boolean afterDocument,boolean followUp) {
        Context context=afterDocument?documentContext():null;
        var plan=hybrid(Filters.empty(),new Dates(Range.THIS_WEEK,null,null,null),followUp);
        // A follow-up can inherit TEAR; an independent question must explicitly supply it.
        if (!followUp) plan=hybrid(tear(null,null),plan.dates(),false);
        expectPlan(json.writeValueAsString(plan),QUESTION,context);
        var response=assistant.query(new Request(QUESTION,context,null));
        assertHybrid(response,3);
        assertThat(response.period().from()).isEqualTo(Instant.parse("2026-11-30T06:00:00Z"));
        assertThat(response.period().toExclusive()).isEqualTo(clock.instant());
        assertThat(response.appliedFilters().defectType()).isEqualTo(com.visionguard.backend.dto.DefectDto.Type.TEAR);
        assertThat(metric(response,"totalDefects")).isEqualByComparingTo("4");
    }
    @Test void compactHybridPlanHasTheSameMeaningAsExplicitNullFilters() {
        expectPlan("""
                {"intent":"HYBRID_QUERY","filters":{"defectType":"TEAR"},"dates":{"range":"THIS_WEEK"},
                 "limit":5,"presentation":"SUMMARY","followUp":false,
                 "knowledge":{"query":"¿Qué indica el manual de calidad sobre las roturas?","documentIds":[]}}
                """,QUESTION,null);
        assertHybrid(assistant.query(new Request(QUESTION,null,null)),3);
    }
    @Test void hybridFollowupWithoutKnowledgeUsesCurrentQuestionAndInheritsOnlyDocumentScope() {
        Context context=documentContext();
        clearInvocations(embeddings,groundingProvider,documents);
        expectPlan(json.writeValueAsString(new Plan(Intent.HYBRID_QUERY,Filters.empty(),
                new Dates(Range.THIS_WEEK,null,null,null),5,Presentation.SUMMARY,true)),QUESTION,context);
        assertHybrid(assistant.query(new Request(QUESTION,context,null)),3);
        verify(embeddings).embed(List.of(QUESTION));
        verify(documents).hasReady(List.of(DOCUMENT_ID));
    }
    @Test void hybridFollowupInheritsWeekAndDefectButAppliesNewSeverity() {
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        Context previous=assistant.query(new Request(QUESTION,null,null)).context();
        server.verify(); server.reset();
        String question="¿Y de esas cuántas tuvieron gravedad global alta y qué dice el manual?";
        var filters=new Filters(null,null,null,com.visionguard.backend.dto.AnalysisResult.Severity.HIGH,null,null,List.of(),null);
        expectPlan(json.writeValueAsString(new Plan(Intent.HYBRID_QUERY,filters,Dates.all(),5,Presentation.SUMMARY,true)),question,previous);
        var response=assistant.query(new Request(question,previous,null)); assertHybrid(response,2);
        assertThat(response.context().plan().dates().range()).isEqualTo(Range.THIS_WEEK);
        assertThat(response.appliedFilters().defectType()).isEqualTo(com.visionguard.backend.dto.DefectDto.Type.TEAR);
    }
    @ParameterizedTest @ValueSource(strings={"UNKNOWN_INTENT","SQL","UNKNOWN_FILTER","MISSING_INTENT","MISSING_FILTERS",
            "MISSING_RANGE","MISSING_LIMIT","MISSING_FOLLOWUP","WRONG_DEFECT","NUMERIC_DEFECT","ARRAY_DEFECT",
            "WRONG_SEVERITY","NULL_DECISIONS","STRING_LIMIT","FLOAT_LIMIT","TOO_MANY_DOCS","BAD_DATES",
            "MISSING_QUERY","NULL_DOCS","ARBITRARY_DOC_ID","DUPLICATE_KEYS","TRAILING_JSON","BROKEN_JSON","NESTED_QUERY"})
    void invalidHybridPlansCannotReachEitherSource(String variation) {
        var node=(tools.jackson.databind.node.ObjectNode)json.valueToTree(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false));
        var filters=(tools.jackson.databind.node.ObjectNode)node.path("filters");
        var dates=(tools.jackson.databind.node.ObjectNode)node.path("dates");
        var knowledge=(tools.jackson.databind.node.ObjectNode)node.path("knowledge");
        switch (variation) {
            case "UNKNOWN_INTENT" -> node.put("intent","EXECUTE_SQL");
            case "SQL" -> node.put("sql","PRIVATE_KEY select * from inspections");
            case "UNKNOWN_FILTER" -> filters.put("privateField","PRIVATE_KEY");
            case "MISSING_INTENT" -> node.remove("intent");
            case "MISSING_FILTERS" -> node.remove("filters");
            case "MISSING_RANGE" -> dates.remove("range");
            case "MISSING_LIMIT" -> node.remove("limit");
            case "MISSING_FOLLOWUP" -> node.remove("followUp");
            case "WRONG_DEFECT" -> filters.put("defectType","ROTURA");
            case "NUMERIC_DEFECT" -> filters.put("defectType",0);
            case "ARRAY_DEFECT" -> filters.putArray("defectType").add("TEAR");
            case "WRONG_SEVERITY" -> filters.put("severity","CRITICAL");
            case "NULL_DECISIONS" -> filters.putNull("decisions");
            case "STRING_LIMIT" -> node.put("limit","5");
            case "FLOAT_LIMIT" -> node.put("limit",1.5);
            case "TOO_MANY_DOCS" -> { var ids=knowledge.putArray("documentIds"); for (int i=0;i<6;i++) ids.add(UUID.randomUUID().toString()); }
            case "BAD_DATES" -> { dates.put("range","CUSTOM"); dates.put("from","2026-12-03"); dates.put("to","2026-12-01"); }
            case "MISSING_QUERY" -> knowledge.remove("query");
            case "NULL_DOCS" -> knowledge.putNull("documentIds");
            case "ARBITRARY_DOC_ID" -> knowledge.putArray("documentIds").add("select * from inspections");
            case "NESTED_QUERY" -> node.putObject("inspectionQuery").put("intent","INSPECTION_COUNT");
        }
        String raw=json.writeValueAsString(node);
        if (variation.equals("DUPLICATE_KEYS")) raw=raw.replace("\"intent\":", "\"intent\":\"DOCUMENT_QUERY\",\"intent\":");
        if (variation.equals("TRAILING_JSON")) raw+=" {}";
        if (variation.equals("BROKEN_JSON")) raw="{PRIVATE_KEY";
        expectPlan(raw,QUESTION,null);
        assertThatThrownBy(()->assistant.query(new Request(QUESTION,null,null))).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("ASSISTANT_INVALID_PLAN"));
        verifyNoInteractions(inspections,documents,embeddings,groundingProvider);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void hybridSeverityKeepsGlobalAndIndividualDefectFiltersSeparate(boolean individual) {
        var severity=com.visionguard.backend.dto.AnalysisResult.Severity.HIGH;
        String question=individual?"¿Cuántas inspecciones tienen roturas de gravedad alta esta semana y qué dice el manual?"
                :"¿Cuántas inspecciones de gravedad global alta tienen roturas esta semana y qué dice el manual?";
        expectPlan(json.writeValueAsString(hybrid(tear(individual?null:severity,individual?severity:null),
                new Dates(Range.THIS_WEEK,null,null,null),false)),question,null);
        var response=assistant.query(new Request(question,null,null));
        assertHybrid(response,individual?1:2);
        assertThat(response.appliedFilters().severity()).isEqualTo(individual?null:severity);
        assertThat(response.appliedFilters().defectSeverity()).isEqualTo(individual?severity:null);
    }
    @Test void customHybridDatesUseInclusiveLocalDays() {
        String question="¿Cuántas inspecciones con roturas hubo del 1 al 2 de diciembre de 2026 y qué indica el manual?";
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.CUSTOM,null,
                LocalDate.of(2026,12,1),LocalDate.of(2026,12,2)),false)),question,null);
        var response=assistant.query(new Request(question,null,null)); assertHybrid(response,2);
        assertThat(response.period().from()).isEqualTo(Instant.parse("2026-12-01T06:00:00Z"));
        assertThat(response.period().toExclusive()).isEqualTo(Instant.parse("2026-12-03T06:00:00Z"));
    }
    @Test void hybridWithoutInspectionsKeepsZeroAndRealDocumentEvidence() {
        String question="¿Cuántas inspecciones con roturas hubo hoy y qué indica el manual?";
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.TODAY,null,null,null),false)),question,null);
        var response=assistant.query(new Request(question,null,null));
        assertThat(metric(response,"totalInspections")).isEqualByComparingTo("0");
        assertThat(response.answer()).contains("No se encontraron inspecciones",QUOTE);
        assertThat(response.sources()).hasSize(1); assertThat(response.relatedInspections()).isEmpty();
    }
    @Test void hybridWithoutDocumentEvidenceDoesNotInventReferences() {
        when(documents.hasReady(anyList())).thenReturn(false);
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        var response=assistant.query(new Request(QUESTION,null,null));
        assertThat(metric(response,"totalInspections")).isEqualByComparingTo("3");
        assertThat(response.answer()).contains(GroundedAnswerService.NO_EVIDENCE);
        assertThat(response.sources()).isEmpty(); verifyNoInteractions(embeddings,groundingProvider);
    }
    @Test void conciseHybridKeepsInspectionsDistinctBoxesAndIndividualFindingsSeparate() {
        var repeated=inspection("A","2026-12-03T14:00:00Z","LOW");
        defect(repeated,"TEAR","LOW"); defect(repeated,"TEAR","LOW");
        for (var box:List.of("G","H","I")) defect(inspection(box,"2026-12-03T15:00:00Z","LOW"),"TEAR","LOW");
        before=snapshot();
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        var response=assistant.query(new Request(QUESTION,null,null));
        assertThat(response.answer()).startsWith("En el periodo consultado se registraron 7 inspecciones con roturas, correspondientes a 6 identificadores de producto distintos y 9 hallazgos individuales");
        assertThat(response.answer()).contains(QUOTE,"[1]","no determinan el cumplimiento").doesNotContain("predominante","83.33","Datos de inspecciones:");
        assertThat(response.answer()).hasSizeLessThan(600);
        assertThat(response.sources().getFirst().excerpt()).isEqualTo(QUOTE);
        assertThat(metric(response,"totalInspections")).isEqualByComparingTo("7");
        assertThat(metric(response,"distinctBoxes")).isEqualByComparingTo("6");
        assertThat(metric(response,"totalDefects")).isEqualByComparingTo("9");
        assertThat(response.relatedInspections()).hasSize(5);
        verify(groundingProvider,times(2)).completion(anyMap());
    }
    @Test void hybridLongEvidenceIsPreservedWithoutPublishingAnIsolatedThreshold() {
        String text=QUOTE+" Criterios adicionales. ".repeat(25)+"No aplicar el umbral sin medición confiable.";
        when(documents.search(any(),anyList())).thenReturn(List.of(new KnowledgeContracts.Evidence(DOCUMENT_ID,
                "Manual DEMO.pdf",CHUNK_ID,2,3,text,.9)));
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        var response=assistant.query(new Request(QUESTION,null,null));
        assertThat(response.answer()).contains("3 inspecciones con roturas","4 hallazgos individuales","[1]","Ver evidencia documental")
                .doesNotContain("12 mm","Criterios adicionales").hasSizeLessThan(600);
        assertThat(response.sources().getFirst().excerpt()).isEqualTo(text);
        assertThat(response.sources().getFirst().pageEnd()).isEqualTo(3);
        verify(groundingProvider,times(2)).completion(anyMap());
    }
    @Test void noInspectionsAndNoDocumentsAreIndependentAbsences() {
        when(documents.hasReady(anyList())).thenReturn(false);
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.TODAY,null,null,null),false)),QUESTION,null);
        var response=assistant.query(new Request(QUESTION,null,null));
        assertThat(response.answer()).contains("0 registros",GroundedAnswerService.NO_EVIDENCE).doesNotContain("no determinan el cumplimiento");
        assertThat(response.sources()).isEmpty();
        assertThat(response.metrics()).noneMatch(m->m.key().equals("defectivePercentage"));
        verifyNoInteractions(embeddings,groundingProvider);
    }
    @Test void documentQuestionOnlyRetrievesAndVerifiesManualEvidence() {
        var context=documentContext();
        assertThat(context.plan().intent()).isEqualTo(Intent.DOCUMENT_QUERY);
        verifyNoInteractions(inspections);
    }
    @ParameterizedTest @EnumSource(value=Intent.class,names={"DOCUMENT_QUERY","HYBRID_QUERY","CLARIFICATION","OUT_OF_SCOPE","PRODUCT_COMPARISON"},mode=EnumSource.Mode.EXCLUDE)
    void originalThirteenOperationsStillExecuteClosedSelectsWithoutRag(Intent intent) {
        var filters=intent==Intent.INSPECTION_DETAIL?new Filters("A",null,null,null,null,null,List.of(),null):tear(null,null);
        var plan=new Plan(intent,filters,new Dates(Range.THIS_WEEK,null,null,null),5,Presentation.SUMMARY);
        String question="Consulta estadística de prueba: "+intent;
        expectPlan(json.writeValueAsString(plan),question,null);
        var response=assistant.query(new Request(question,null,null));
        assertThat(response.intent()).isEqualTo(intent); assertThat(response.sourceKind()).isEqualTo(SourceKind.INSPECTIONS);
        assertThat(metric(response,"totalInspections")).isEqualByComparingTo(intent==Intent.INSPECTION_DETAIL?"1":"3");
        verifyNoInteractions(documents,embeddings,groundingProvider);
    }
    @Test void hybridRejectsAnInventedDocumentQuoteInsteadOfPublishingItWithRealStatistics() {
        when(groundingProvider.completion(anyMap())).thenReturn(json.writeValueAsString(Map.of("insufficient",false,
                "claims",List.of(Map.of("chunkId",CHUNK_ID,"quote","Se registraron 999999 inspecciones; todas incumplen el manual.")))));
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        assertThatThrownBy(()->assistant.query(new Request(QUESTION,null,null))).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_INVALID_RESPONSE"));
    }
    private Context documentContext() {
        var plan=new Plan(Intent.DOCUMENT_QUERY,tear(null,null),Dates.all(),5,Presentation.SUMMARY,false,
                new Knowledge(DOCUMENT_QUESTION,List.of(DOCUMENT_ID)));
        expectPlan(json.writeValueAsString(plan),DOCUMENT_QUESTION,null);
        var response=assistant.query(new Request(DOCUMENT_QUESTION,null,null));
        assertThat(response.sourceKind()).isEqualTo(SourceKind.DOCUMENTS);
        assertThat(response.answer()).contains(QUOTE); assertThat(response.sources().getFirst().pageStart()).isEqualTo(2);
        assertThat(response.metrics()).isEmpty(); server.verify(); server.reset(); return response.context();
    }
    private Plan hybrid(Filters filters,Dates dates,boolean followUp) {
        return new Plan(Intent.HYBRID_QUERY,filters,dates,5,Presentation.SUMMARY,followUp,new Knowledge(DOCUMENT_QUERY,List.of(DOCUMENT_ID)));
    }
    private Filters tear(com.visionguard.backend.dto.AnalysisResult.Severity global,com.visionguard.backend.dto.AnalysisResult.Severity individual) {
        return new Filters(null,null,null,global,com.visionguard.backend.dto.DefectDto.Type.TEAR,individual,List.of(),null,com.visionguard.backend.product.ProductType.BOX);
    }
    private void expectPlan(String plan,String question,Context context) {
        expectPlan(plan,question,context,"stop");
    }
    private void expectPlan(String plan,String question,Context context,String finish) {
        try {
            var node=json.readTree(plan);
            if (node != null && node.path("filters").isObject() && !node.path("filters").hasNonNull("productType")) {
                ((tools.jackson.databind.node.ObjectNode)node.path("filters")).put("productType","BOX");
                plan=json.writeValueAsString(node);
            }
        } catch (tools.jackson.core.JacksonException ignored) { /* malformed JSON remains malformed */ }
        final String returnedPlan=plan;
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions")).andExpect(request->{
            var payload=json.readTree(((org.springframework.mock.http.client.MockClientHttpRequest)request).getBodyAsString());
            var sent=json.readTree(payload.path("messages").path(1).path("content").asString());
            assertThat(payload.path("stream").asBoolean()).isFalse();
            assertThat(payload.path("max_tokens").asInt()).isEqualTo(2048);
            assertThat(org.slf4j.MDC.get(com.visionguard.backend.service.ProviderDiagnostics.QUERY_ID)).isNotBlank();
            assertThat(sent.path("question").asString()).isEqualTo(question);
            assertThat(sent.path("context")).isEqualTo(json.valueToTree(context));
        }).andRespond(withSuccess(json.writeValueAsString(Map.of("choices",List.of(Map.of("finish_reason",finish,
                "message",Map.of("content",returnedPlan))))),MediaType.APPLICATION_JSON));
    }
    @Test void truncatedInterpretationStopsBeforeAllDataSourcesAndDoesNotRetry() {
        expectPlan("{\"intent\":\"HYBRID_QUERY\",",QUESTION,null,"length");
        assertThatThrownBy(()->assistant.query(new Request(QUESTION,null,null))).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("ASSISTANT_PROVIDER_TRUNCATED"));
        verifyNoInteractions(inspections,documents,embeddings,groundingProvider);
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void hybridWithRepeatedManualTextKeepsRealStatisticsAndVerifiedCitation(boolean afterDocument) {
        Context context=afterDocument?documentContext():null;
        when(documents.search(any(),anyList())).thenReturn(List.of(new KnowledgeContracts.Evidence(DOCUMENT_ID,
                "Synthetic.pdf",CHUNK_ID,2,2,"Un ejemplo cita «"+QUOTE+"».\n"+QUOTE,.9)));
        when(groundingProvider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),CHUNK_ID));
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,context);
        assertHybrid(assistant.query(new Request(QUESTION,context,null)),3);
    }
    @Test void laterGroundingTruncationIsNotReportedAsAnInterpretationTimeout() {
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        when(groundingProvider.completion(anyMap())).thenThrow(KnowledgeErrors.error(502,"RAG_PROVIDER_TRUNCATED","Límite de tokens documental"));
        assertThatThrownBy(()->assistant.query(new Request(QUESTION,null,null))).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_TRUNCATED"));
        verify(inspections,times(1)).read(any(),any(),anyBoolean());
        verify(embeddings,times(1)).embed(anyList()); verify(groundingProvider,times(1)).completion(anyMap());
    }
    @Test void laterEmbeddingTimeoutDoesNotCallGroundingOrRetryInterpretation() {
        expectPlan(json.writeValueAsString(hybrid(tear(null,null),new Dates(Range.THIS_WEEK,null,null,null),false)),QUESTION,null);
        when(embeddings.embed(anyList())).thenThrow(KnowledgeErrors.error(504,"RAG_PROVIDER_TIMEOUT","Tiempo de espera de embeddings agotado"));
        assertThatThrownBy(()->assistant.query(new Request(QUESTION,null,null))).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_TIMEOUT"));
        verify(embeddings,times(1)).embed(anyList()); verifyNoInteractions(groundingProvider);
    }
    private void assertHybrid(Response response,int count) {
        assertThat(response.intent()).isEqualTo(Intent.HYBRID_QUERY); assertThat(response.sourceKind()).isEqualTo(SourceKind.HYBRID);
        assertThat(metric(response,"totalInspections")).isEqualByComparingTo(Integer.toString(count));
        assertThat(response.answer()).contains("se registraron "+count+" inspecciones",QUOTE);
        assertThat(response.sources()).hasSize(1);
        assertThat(response.sources().getFirst().documentId()).isEqualTo(DOCUMENT_ID);
        assertThat(response.sources().getFirst().chunkId()).isEqualTo(CHUNK_ID);
        assertThat(response.sources().getFirst().pageStart()).isEqualTo(2);
    }
    private java.math.BigDecimal metric(Response response,String key) {
        return response.metrics().stream().filter(m->m.key().equals(key)).findFirst().orElseThrow().value();
    }
    private List<List<Map<String,Object>>> snapshot() {
        var rows=List.of(jdbc.queryForList("select * from public.inspections order by id"),
                jdbc.queryForList("select * from public.defects order by id"),jdbc.queryForList("select * from public.inspection_decisions order by inspection_id"));
        rows.forEach(table->table.forEach(row->row.replaceAll((key,value)->value instanceof byte[] bytes
                ?new String(bytes,java.nio.charset.StandardCharsets.UTF_8):value)));
        return rows;
    }
    private UUID inspection(String box,String instant,String severity) {
        UUID id=UUID.randomUUID();
        jdbc.update("insert into public.inspections(id,box_id,analyzed_at,preliminary_status,estimated_severity,description,recommendations,image_path,ai_model) values (?,?,?,?,?,?,?,null,null)",id,box,OffsetDateTime.parse(instant),
                "DEFECTS_DETECTED",severity,"Descripción de prueba","[]");
        return id;
    }
    private void defect(UUID inspection,String type,String severity) {
        jdbc.update("insert into public.defects values (?,?,?,?,?,?)",UUID.randomUUID(),inspection,type,severity,"Lateral","Hallazgo de prueba");
    }
    @Configuration(proxyBeanMethods=false) @EnableTransactionManagement
    @Import({AssistantProperties.class,AssistantValidation.class,AssistantPeriods.class,AssistantDataService.class})
    static class Config {
        @Bean AssistantReadRepository repository(DataSource source,AssistantProperties limits) { return spy(new AssistantReadRepository(source,limits)); }
        @Bean(destroyMethod="shutdown") EmbeddedDatabase dataSource() {
            return new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2)
                    .setName("hybrid-"+UUID.randomUUID()+";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE")
                    .addScript("classpath:inspection-persistence-test.sql").addScript("classpath:assistant-decisions-test.sql").build();
        }
        @Bean PlatformTransactionManager transactionManager(DataSource source) { return new DataSourceTransactionManager(source); }
        @Bean Clock clock() { return Clock.fixed(Instant.parse("2026-12-04T18:00:00Z"),ZoneOffset.UTC); }
    }
}
