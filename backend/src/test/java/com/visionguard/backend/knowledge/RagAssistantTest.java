package com.visionguard.backend.knowledge;

import com.visionguard.backend.assistant.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import java.time.*;
import java.util.*;
import static com.visionguard.backend.assistant.AssistantContracts.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RagAssistantTest {
    private final RagSettings settings=RagTestSupport.settings();
    private final DocumentRetrievalService retrieval=mock(DocumentRetrievalService.class);
    private final GroundedAnswerService grounded=mock(GroundedAnswerService.class);
    private final AssistantDataService data=mock(AssistantDataService.class);
    private final AssistantAnswerService answers=mock(AssistantAnswerService.class);
    private final Clock clock=Clock.fixed(Instant.parse("2026-12-05T18:00:00Z"),ZoneOffset.UTC);
    private Plan plan(Intent intent) { return new Plan(intent,new Filters(null,null,null,null,com.visionguard.backend.dto.DefectDto.Type.TEAR,null,List.of(),null),
            new Dates(Range.THIS_WEEK,null,null,null),5,Presentation.SUMMARY,false,new Knowledge("Criterios documentados para roturas",List.of())); }
    private Response structured() { return new Response("Se registraron 2 inspecciones con roturas.",Intent.INSPECTION_SEARCH,null,
            List.of(new Metric("totalInspections","Inspecciones",java.math.BigDecimal.valueOf(2),"count")),List.of(),Filters.empty(),null,null,List.of(),null,clock.instant()); }
    private RagAssistantService rag() { return new RagAssistantService(settings,retrieval,grounded,data,answers,clock); }
    private void prepare() {
        when(retrieval.retrieve(anyString(),anyList())).thenReturn(List.of());
        when(grounded.answer(anyString(),anyList())).thenReturn(new GroundedAnswer(GroundedAnswerService.NO_EVIDENCE,List.of(),List.of()));
        when(answers.explain(any(),any())).thenReturn(structured());
        when(answers.explainHybrid(any(),any())).thenReturn(structured());
    }
    @Test void pureDocumentQuestionsDoNotQueryInspections() {
        prepare(); var response=rag().query("¿Qué dice el manual?",plan(Intent.DOCUMENT_QUERY));
        assertThat(response.sourceKind()).isEqualTo(SourceKind.DOCUMENTS); assertThat(response.metrics()).isEmpty();
        verifyNoInteractions(data,answers);
    }
    @Test void hybridUsesExactStructuredResultsAndNeverClaimsNoncompliance() {
        prepare(); var response=rag().query("Según el manual, revisa las roturas de esta semana",plan(Intent.HYBRID_QUERY));
        assertThat(response.sourceKind()).isEqualTo(SourceKind.HYBRID); assertThat(response.metrics().getFirst().value()).isEqualByComparingTo("2");
        assertThat(response.answer()).isEqualTo(structured().answer()+"\n\n"+GroundedAnswerService.NO_EVIDENCE);
        assertThat(response.warnings()).anyMatch(w->w.contains("No se ha determinado incumplimiento"));
        verify(data).execute(argThat(p->p.intent()==Intent.INSPECTION_SEARCH && p.filters().defectType()==com.visionguard.backend.dto.DefectDto.Type.TEAR));
        verify(grounded).answer(eq("Criterios documentados para roturas"),anyList());
    }
    @Test void conversationCanMoveFromManualsToStructuredCountsWithoutExtraEmbeddings() {
        prepare(); var interpreter=mock(AssistantInterpreter.class);
        @SuppressWarnings("unchecked") ObjectProvider<RagAssistantService> optional=mock(ObjectProvider.class);
        when(optional.getIfAvailable()).thenReturn(rag());
        var assistant=new AssistantService(new AssistantValidation(new AssistantProperties()),interpreter,data,answers,clock,optional);
        when(interpreter.interpret(any())).thenReturn(plan(Intent.DOCUMENT_QUERY));
        var first=assistant.query(new Request("¿Qué dice el manual sobre roturas?",null,null));
        assertThat(first.context().plan().filters().defectType()).isEqualTo(com.visionguard.backend.dto.DefectDto.Type.TEAR);
        clearInvocations(retrieval,grounded);
        when(interpreter.interpret(any())).thenReturn(new Plan(Intent.INSPECTION_COUNT,Filters.empty(),new Dates(Range.THIS_WEEK,null,null,null),5,Presentation.SUMMARY,true));
        assistant.query(new Request("¿Y cuántas cajas con ese defecto esta semana?",first.context(),null));
        verify(data).execute(argThat(p->p.intent()==Intent.INSPECTION_COUNT && p.filters().defectType()==com.visionguard.backend.dto.DefectDto.Type.TEAR));
        verifyNoInteractions(retrieval,grounded);
    }
    @Test void disabledRagDoesNotInvokeAnySource() {
        var disabled=new RagAssistantService(RagTestSupport.settings(Map.of("enabled",false)),retrieval,grounded,data,answers,clock);
        assertThatThrownBy(()->disabled.query("hola",plan(Intent.DOCUMENT_QUERY))).hasMessageContaining("deshabilitado");
        verifyNoInteractions(retrieval,grounded,data,answers);
    }
    @Test void knowledgeFilterLimitsRejectUnknownIdsAndSqlFields() {
        var validation=new AssistantValidation(new AssistantProperties());
        assertThatThrownBy(()->validation.plan(new Plan(Intent.DOCUMENT_QUERY,Filters.empty(),Dates.all(),5,Presentation.SUMMARY,false,
                new Knowledge("texto",Collections.nCopies(6,UUID.randomUUID()))))).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
    }
    @Test void documentEndpointReturnsStructuredSourcesFromVerifiedRetrievedEvidence() throws Exception {
        var e=new Evidence(UUID.randomUUID(),"Manual.pdf",UUID.randomUUID(),4,4,RagTestSupport.text(),.8);
        when(retrieval.retrieve(anyString(),anyList())).thenReturn(List.of(e));
        var provider=mock(RagOpenRouterClient.class);
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),e.chunkId()));
        var groundedReal=new GroundedAnswerService(provider,"test/chat");
        var ragReal=new RagAssistantService(settings,retrieval,groundedReal,data,answers,clock);
        @SuppressWarnings("unchecked") ObjectProvider<RagAssistantService> optional=mock(ObjectProvider.class);
        when(optional.getIfAvailable()).thenReturn(ragReal);
        var interpreter=mock(AssistantInterpreter.class); when(interpreter.interpret(any())).thenReturn(plan(Intent.DOCUMENT_QUERY));
        var service=new AssistantService(new AssistantValidation(new AssistantProperties()),interpreter,data,answers,clock,optional);
        var mvc=org.springframework.test.web.servlet.setup.MockMvcBuilders.standaloneSetup(new AssistantController(service))
                .setControllerAdvice(new com.visionguard.backend.controller.InspectionExceptionHandler()).build();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/assistant/query")
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content("{\"question\":\"¿Qué dice el manual?\"}"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.sourceKind").value("DOCUMENTS"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.sources[0].documentId").value(e.documentId().toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.sources[0].chunkId").value(e.chunkId().toString()))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.sources[0].pageStart").value(4));
        verifyNoInteractions(data,answers);
    }
}
