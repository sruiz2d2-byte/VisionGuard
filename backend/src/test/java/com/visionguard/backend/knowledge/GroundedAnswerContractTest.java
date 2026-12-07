package com.visionguard.backend.knowledge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;
class GroundedAnswerContractTest {
    private static final UUID ID=UUID.fromString("10000000-0000-0000-0000-000000000001");
    private final RagOpenRouterClient provider=mock(RagOpenRouterClient.class);
    private final GroundedAnswerService service=new GroundedAnswerService(provider,"test/chat");
    private Evidence evidence(String text) { return new Evidence(UUID.randomUUID(),"Synthetic.pdf",ID,2,2,text,.9); }
    private String selection(UUID id) { return RagOpenRouterClient.JSON.writeValueAsString(Map.of("insufficient",false,"chunkIds",List.of(id))); }
    private String review(UUID id,boolean relevant,boolean direct,boolean complete) {
        return RagOpenRouterClient.JSON.writeValueAsString(Map.of("sufficient",true,"assessments",List.of(
                Map.of("chunkId",id,"relevant",relevant,"directSupport",direct,"completeContext",complete))));
    }
    @ParameterizedTest @ValueSource(strings={
        "No aceptar roturas mayores a 12 mm sin revisión manual. Excepción: carga inferior a 5 kg.",
        "Las roturas de 12 mm o menos no implican rechazo automático.",
        "Se requiere revisión a 12.5 mm, no a 12 mm; conservar la unidad mm.",
        "Texto anterior.\nNo aceptar sin revisión.\nCondiciones posteriores."})
    void backendPublishesOnlyCompleteOriginalTextWithNegationsLimitsAndUnits(String text) {
        var e=evidence(text);
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),ID));
        var result=service.answer("¿Qué exige el manual?",List.of(e));
        assertThat(result.sources()).hasSize(1);
        assertThat(result.sources().getFirst().excerpt()).isEqualTo(text);
        assertThat(result.sources().getFirst().documentId()).isEqualTo(e.documentId());
        assertThat(result.sources().getFirst().pageStart()).isEqualTo(2);
        assertThat(result.answer()).contains(text,"Synthetic.pdf","[1]").hasSizeLessThan(500);
        verify(provider,times(2)).completion(anyMap());
    }
    @ParameterizedTest @ValueSource(strings={"related","indirect","incomplete"})
    void aRetrievedValidIdIsInsufficientWithoutDirectCompleteRelevantSupport(String failure) {
        when(provider.completion(anyMap())).thenReturn(selection(ID),
                review(ID,!failure.equals("related"),!failure.equals("indirect"),!failure.equals("incomplete")));
        var result=service.answer("¿Qué umbral requiere revisión?",List.of(evidence("Las roturas son un tipo de defecto. No se especifican umbrales.")));
        assertThat(result.answer()).isEqualTo(GroundedAnswerService.NO_EVIDENCE);
        assertThat(result.sources()).isEmpty();
    }
    @ParameterizedTest @ValueSource(strings={
        "{}", "null", "[]", "not-json",
        "{\"insufficient\":\"false\",\"chunkIds\":[]}",
        "{\"insufficient\":false,\"chunkIds\":null}",
        "{\"insufficient\":false,\"chunkIds\":[\"invented\"]}",
        "{\"insufficient\":false,\"chunkIds\":[],\"explanation\":\"Paráfrasis: aceptar todo\"}",
        "{\"insufficient\":false,\"claims\":[{\"chunkId\":\"10000000-0000-0000-0000-000000000001\",\"quote\":\"Paráfrasis inventada\"}]}"})
    void malformedOrLegacyGenerativeContractsCannotPublishParaphrases(String response) {
        when(provider.completion(anyMap())).thenReturn(response);
        assertThatThrownBy(()->service.answer("Consulta",List.of(evidence("Criterio original verificable."))))
                .isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        verify(provider,times(1)).completion(anyMap());
    }
    @Test void inventedIdCannotTriggerAssessment() {
        when(provider.completion(anyMap())).thenReturn(selection(UUID.randomUUID()));
        assertThatThrownBy(()->service.answer("Consulta",List.of(evidence("Criterio original.")))).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        verify(provider,times(1)).completion(anyMap());
    }
    @ParameterizedTest @ValueSource(strings={
        "{\"sufficient\":true,\"assessments\":[]}",
        "{\"sufficient\":true,\"assessments\":[{\"chunkId\":\"10000000-0000-0000-0000-000000000002\",\"relevant\":true,\"directSupport\":true,\"completeContext\":true}]}",
        "{\"sufficient\":true,\"assessments\":[{\"chunkId\":\"10000000-0000-0000-0000-000000000001\",\"relevant\":true}]}",
        "not-json"})
    void missingOrForgedSupportAssessmentsAreRejected(String response) {
        when(provider.completion(anyMap())).thenReturn(selection(ID),response);
        assertThatThrownBy(()->service.answer("Consulta",List.of(evidence("Criterio original.")))).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
    }
    @Test void insufficientSelectionDoesNotInvokeAssessmentOrFabricateSources() {
        when(provider.completion(anyMap())).thenReturn("{\"insufficient\":true,\"chunkIds\":[]}");
        assertThat(service.answer("Consulta",List.of(evidence("Criterio."))).sources()).isEmpty();
        verify(provider,times(1)).completion(anyMap());
    }
    @Test void completeLongSourceIsNotCutToNineHundredCharacters() {
        String text="No aceptar sin revisión. "+"Condiciones adicionales. ".repeat(45);
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),ID));
        var result=service.answer("Consulta",List.of(evidence(text)));
        assertThat(result.sources().getFirst().excerpt()).isEqualTo(text);
        assertThat(result.answer()).contains("Ver evidencia documental","[1]").doesNotContain(text,"No aceptar sin revisión").hasSizeLessThan(300);
        verify(provider,times(2)).completion(anyMap());
    }
    @Test void conciseDocumentaryAnswerQuotesOnlyAnEntireReviewedPassage() {
        String text="Manual DEMO: las roturas mayores a 17,5 mm requieren revisión manual; no rechazo automático, salvo carga inferior a 3 kg.";
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),ID));
        var result=service.answer("¿Qué indica el manual sobre roturas?",List.of(evidence(text)));
        assertThat(result.answer()).isEqualTo("Según el documento «Synthetic.pdf»: «"+text+"» [1].");
        assertThat(result.warnings()).anyMatch(w->w.contains("DEMO") && w.contains("no acredita normas industriales"));
        verify(provider,times(2)).completion(anyMap());
    }
    @Test void aRemoteExceptionOrConditionCannotBeDroppedToProduceABriefAnswer() {
        String text="Las roturas mayores a 12 mm requieren revisión manual. "+"Otros criterios del manual. ".repeat(20)
                +"Excepción: no aplicar ese umbral a embalajes de demostración; requiere medición calibrada.";
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),ID));
        var result=service.answer("¿Qué dice de las roturas?",List.of(evidence(text)));
        assertThat(result.answer()).doesNotContain("12 mm","requieren revisión manual").contains("[1]","Ver evidencia documental");
        assertThat(result.sources().getFirst().excerpt()).isEqualTo(text);
    }
    @Test void repeatedDocumentPagesRetainAllOriginalPassagesAndReferencePositions() {
        var e=evidence("Las roturas mayores a 12 mm requieren revisión manual.");
        var second=new Evidence(e.documentId(),e.documentName(),UUID.randomUUID(),2,2,
                "No rechazar automáticamente; medir antes de decidir.",.8);
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),ID,second.chunkId()));
        var result=service.answer("Consulta",List.of(e,second));
        assertThat(result.sources()).extracting(Source::excerpt).containsExactly(e.text(),second.text());
        assertThat(result.answer()).contains("[1]","[2]",e.text(),second.text());
        verify(provider,times(2)).completion(anyMap());
    }
    @Test void manyShortPassagesUseACompactReferenceWithoutLosingAnyEvidence() {
        var selected=java.util.stream.IntStream.range(0,4).mapToObj(i->new Evidence(UUID.randomUUID(),"Manual.pdf",
                UUID.randomUUID(),i+1,i+1,"No decidir sin revisar el criterio "+i+".",.9)).toList();
        when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),
                selected.stream().map(Evidence::chunkId).toArray(UUID[]::new)));
        var result=service.answer("Consulta",selected);
        assertThat(result.answer()).contains("[1] [2] [3] [4]","Ver evidencia documental").hasSizeLessThan(300);
        assertThat(result.sources()).extracting(Source::excerpt).containsExactlyElementsOf(selected.stream().map(Evidence::text).toList());
    }
    @Test void emptyRetrievalDoesNotCallTheProviderOrInventDocumentEvidence() {
        var result=service.answer("Consulta",List.of());
        assertThat(result.answer()).isEqualTo(GroundedAnswerService.NO_EVIDENCE);
        assertThat(result.sources()).isEmpty();
        verifyNoInteractions(provider);
    }
}
