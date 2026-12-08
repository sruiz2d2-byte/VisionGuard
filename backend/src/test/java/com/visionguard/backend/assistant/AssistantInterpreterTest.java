package com.visionguard.backend.assistant;

import com.visionguard.backend.service.InspectionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.*;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import java.net.SocketTimeoutException;
import java.time.*;
import java.util.*;
import static com.visionguard.backend.assistant.AssistantContracts.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class AssistantInterpreterTest {
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final AssistantProperties limits = new AssistantProperties();
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-04T18:00:00Z"), ZoneOffset.UTC);
    private MockRestServiceServer server;
    private AssistantInterpreter interpreter;
    @BeforeEach void setup() {
        var builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1").defaultHeader("Content-Type", "application/json");
        server = MockRestServiceServer.bindTo(builder).build();
        interpreter = new AssistantInterpreter(builder.build(), limits, clock);
    }
    @AfterEach void verify() { server.verify(); }
    @ParameterizedTest @EnumSource(Intent.class) void allClosedOperationsAreSupported(Intent intent) {
        var filters = intent == Intent.INSPECTION_DETAIL ? new Filters("CAJA-006", null, null, null, null, null, List.of(), null) : Filters.empty();
        var p = new Plan(intent, filters, new Dates(Range.THIS_WEEK, null, null, null), 5, Presentation.SUMMARY);
        assertThat(interpreter.parsePlan(mapper.writeValueAsString(p))).isEqualTo(p);
    }
    @ParameterizedTest @ValueSource(strings = {
            "{\"sql\":\"SELECT * FROM inspections\"}", "{\"intent\":\"EXECUTE_SQL\"}", "{\"intent\":\"DELETE\"}",
            "null", "[]", "texto sin JSON", "{\"intent\":1}", "{\"intent\":\"INSPECTION_COUNT\",\"intent\":\"DELETE\"}"
    }) void malformedOrArbitraryOperationsCannotReachSql(String content) {
        assertThatThrownBy(() -> interpreter.parsePlan(content)).isInstanceOfSatisfying(InspectionException.class,
                e -> assertThat(e.code()).isEqualTo("ASSISTANT_INVALID_PLAN"));
    }
    @Test void rejectsUnknownFieldsSqlTrailingTokensNumericEnumsAndCoercions() {
        String valid = json();
        for (String invalid : List.of(valid.replace("\"limit\":5", "\"limit\":\"5\""),
                valid.replace("\"limit\":5", "\"limit\":1.5"), valid.replace("\"intent\":\"INSPECTION_COUNT\"", "\"intent\":0"),
                valid.replace("\"severity\":null", "\"severity\":0"), valid + " {}",
                valid.replace("\"filters\":{", "\"filters\":{\"sql\":\"delete from inspections\","),
                valid.replace("\"limit\":5", "\"sql\":\"SELECT 1\",\"limit\":5"),
                valid.replace("\"decisions\":[]", "\"decisions\":[0]"), valid.replace("\"followUp\":false", "\"followUp\":\"false\""))) {
            assertThatThrownBy(() -> interpreter.parsePlan(invalid)).as(invalid).isInstanceOf(InspectionException.class);
        }
    }
    @Test void rejectsInvalidFiltersAndExcessiveQueryComplexity() {
        var validation = new AssistantValidation(limits);
        for (var p : List.of(new Plan(Intent.INSPECTION_SEARCH, Filters.empty(), Dates.all(), 11, Presentation.SUMMARY),
                new Plan(Intent.INSPECTION_DETAIL, Filters.empty(), Dates.all(), 5, Presentation.SUMMARY),
                new Plan(Intent.PERIOD_COMPARISON, Filters.empty(), Dates.all(), 5, Presentation.SUMMARY),
                new Plan(Intent.INSPECTION_COUNT, Filters.empty(), new Dates(Range.LAST_DAYS, 9999, null, null), 5, Presentation.SUMMARY),
                new Plan(Intent.INSPECTION_COUNT, Filters.empty(), new Dates(Range.TODAY, 7, null, null), 5, Presentation.SUMMARY),
                new Plan(Intent.INSPECTION_COUNT, Filters.empty(), new Dates(Range.CUSTOM, null, LocalDate.of(2026,12,5), LocalDate.of(2026,12,4)), 5, Presentation.SUMMARY),
                new Plan(Intent.DECISION_COUNT, new Filters(null, null, null, null, null, null, List.of(Decision.ACCEPTED, Decision.ACCEPTED), null), Dates.all(), 5, Presentation.SUMMARY))) {
            assertThatThrownBy(() -> validation.plan(p)).isInstanceOf(InspectionException.class);
        }
    }
    @Test void toleratesAnExactJsonFenceWithoutRequiringNativeSchemaSupport() {
        assertThat(interpreter.parsePlan("```json\n" + json() + "\n```").intent()).isEqualTo(Intent.INSPECTION_COUNT);
    }
    @Test void acceptsLegacyClosedPlansWithoutTheOptionalKnowledgeField() {
        assertThat(interpreter.parsePlan(json().replace(",\"knowledge\":null",""))).isEqualTo(AssistantIntegrationTest.plan(Intent.INSPECTION_COUNT));
    }
    @ParameterizedTest @EnumSource(value=Intent.class,names={"DOCUMENT_QUERY","HYBRID_QUERY","CLARIFICATION","OUT_OF_SCOPE"},mode=EnumSource.Mode.EXCLUDE)
    void originalThirteenOperationsKeepTheirMeaningWithAbsentOptionalFields(Intent intent) {
        var filters=intent==Intent.INSPECTION_DETAIL?new Filters("CAJA-006",null,null,null,null,null,List.of(),null):Filters.empty();
        var expected=new Plan(intent,filters,new Dates(Range.THIS_WEEK,null,null,null),5,Presentation.SUMMARY);
        var node=(tools.jackson.databind.node.ObjectNode)mapper.valueToTree(expected);
        var compactFilters=(tools.jackson.databind.node.ObjectNode)node.path("filters");
        for (String key:List.of("inspectionId","status","severity","defectType","defectSeverity","decisions","expired")) compactFilters.remove(key);
        if (intent!=Intent.INSPECTION_DETAIL) compactFilters.remove("boxId");
        var dates=(tools.jackson.databind.node.ObjectNode)node.path("dates");
        dates.remove("days"); dates.remove("from"); dates.remove("to"); node.remove("knowledge");
        assertThat(interpreter.parsePlan(mapper.writeValueAsString(node))).isEqualTo(expected);
    }
    @Test @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void diagnosticsUseOnlyConstantReasonsWithoutProviderContent(org.springframework.boot.test.system.CapturedOutput output) {
        String invalid=json().replace("\"limit\":5","\"PRIVATE_FIELD\":\"PRIVATE_KEY PRIVATE_DOCUMENT\",\"limit\":5");
        assertThatThrownBy(()->interpreter.parsePlan(invalid)).isInstanceOf(InspectionException.class);
        assertThat(output.getAll()).contains("ASSISTANT_INVALID_PLAN reason=UNKNOWN_FIELD")
                .doesNotContain("PRIVATE_FIELD","PRIVATE_KEY","PRIVATE_DOCUMENT");
    }
    @Test void documentPlanMayOmitUnusedFilterAndDocumentScopeFields() {
        var p=interpreter.parsePlan("""
                {"intent":"DOCUMENT_QUERY","filters":{},"dates":{"range":"ALL_TIME"},"limit":5,
                 "presentation":"SUMMARY","followUp":false,"knowledge":{"query":"Criterios para roturas"}}
                """);
        assertThat(p.filters()).isEqualTo(Filters.empty());
        assertThat(p.knowledge().documentIds()).isEmpty();
        assertThat(p.dates()).isEqualTo(Dates.all());
    }
    @Test void sendsOnlyTextAndStructuredContextWithoutAssistantFiguresOrNativeSchemaRequirements() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.model").value("openrouter/free"))
                .andExpect(jsonPath("$.max_tokens").value(2048)).andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.response_format").doesNotExist())
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("999999"))))
                .andRespond(withSuccess(envelope(json(), "stop"), MediaType.APPLICATION_JSON));
        var result = interpreter.interpret(new Request("¿Cuántas inspecciones?", null, List.of(new Message("assistant", "999999"))));
        assertThat(result.intent()).isEqualTo(Intent.INSPECTION_COUNT);
    }
    @ParameterizedTest @ValueSource(ints = {400, 401, 402, 403, 404, 408, 429, 500, 503, 504})
    void httpErrorsNeverExposeTheResponseBody(int status) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withStatus(HttpStatusCode.valueOf(status)).body("PRIVATE_KEY SMTP_PASSWORD jdbc:secret"));
        assertThatThrownBy(() -> interpreter.interpret(new Request("hola", null, null))).isInstanceOfSatisfying(InspectionException.class,
                e -> assertThat(e.getMessage()).doesNotContain("PRIVATE_KEY", "SMTP_PASSWORD", "jdbc:"));
    }
    @ParameterizedTest @ValueSource(strings = {"length", "error", "content_filter", "tool_calls"})
    void incompleteFinishReasonIsNotSuccess(String reason) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(envelope(json(), reason), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> interpreter.interpret(new Request("hola", null, null))).isInstanceOf(InspectionException.class);
    }
    @ParameterizedTest @ValueSource(strings={"{\"intent\":\"HYBRID_QUERY\",", "", "complete"})
    void lengthIsTruncationEvenWhenContentLooksLikeValidJson(String partial) {
        String content=partial.equals("complete")?json():partial;
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(jsonPath("$.stream").value(false))
                .andRespond(withSuccess(envelope(content,"length"),MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->interpreter.interpret(new Request(AssistantHybridIntegrationTest.QUESTION,null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->{
                    assertThat(e.code()).isEqualTo("ASSISTANT_PROVIDER_TRUNCATED");
                    assertThat(e.status()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(e.getMessage()).contains("límite de tokens").doesNotContain("tiempo");
                });
    }
    @Test void connectionFailureIsNotMisreportedAsTimeout() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new java.net.ConnectException("PRIVATE_HOST")));
        assertThatThrownBy(()->interpreter.interpret(new Request("hola",null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->{
                    assertThat(e.code()).isEqualTo("ASSISTANT_PROVIDER_ERROR");
                    assertThat(e.getMessage()).doesNotContain("PRIVATE_HOST");
                });
    }
    @Test @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void realLengthMetadataIsLoggedWithoutPrivateContent(org.springframework.boot.test.system.CapturedOutput output) {
        String response=mapper.writeValueAsString(Map.of("id","gen-fixture-1200","usage",Map.of("completion_tokens",1200),
                "choices",List.of(Map.of("finish_reason","length","message",Map.of("content","PRIVATE_RESPONSE")))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response,MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->interpreter.interpret(new Request("PRIVATE_QUESTION",null,null))).isInstanceOf(InspectionException.class);
        assertThat(output.getAll()).contains("stage=interpreter","httpStatus=200","generationId=gen-fixture-1200",
                "finishReason=length","maxTokens=2048","completionTokens=1200","elapsedMs=")
                .doesNotContain("PRIVATE_RESPONSE","PRIVATE_QUESTION");
    }
    @Test @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void incompleteJsonWithStopIsAJsonFailureNotTruncation(org.springframework.boot.test.system.CapturedOutput output) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(envelope("{\"intent\":\"HYBRID_QUERY\",","stop"),MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->interpreter.interpret(new Request("hola",null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("ASSISTANT_INVALID_PLAN"));
        assertThat(output.getAll()).contains("reason=PLAN_JSON");
    }
    @Test void unexpectedEventStreamIsRejectedWithoutTreatingItAsCompletedJson() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(jsonPath("$.stream").value(false))
                .andRespond(withSuccess("data: {}\n\ndata: [DONE]\n\n",MediaType.TEXT_EVENT_STREAM));
        assertThatThrownBy(()->interpreter.interpret(new Request("hola",null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("ASSISTANT_INVALID_PLAN"));
    }
    @Test void tokenBudgetIsConfigurableAndStillBounded() {
        limits.setMaxTokens(1500);
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(jsonPath("$.max_tokens").value(1500))
                .andRespond(withSuccess(envelope(json(),"stop"),MediaType.APPLICATION_JSON));
        assertThat(interpreter.interpret(new Request("hola",null,null)).intent()).isEqualTo(Intent.INSPECTION_COUNT);
        assertThatThrownBy(()->limits.setMaxTokens(2501)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void jdkHttpTimeoutIsReportedAsTimeout() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new java.net.http.HttpTimeoutException("PRIVATE_HOST")));
        assertThatThrownBy(()->interpreter.interpret(new Request("hola",null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("ASSISTANT_PROVIDER_TIMEOUT"));
    }
    @Test void springJdkBodyDeadlineIsRecognizedEvenWhenItOnlyClosesTheStream() {
        var closed=new java.util.concurrent.CountDownLatch(1);
        var body=new java.io.InputStream() {
            @Override public int read() throws java.io.IOException {
                try { closed.await(2,java.util.concurrent.TimeUnit.SECONDS); }
                catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
                throw new java.io.IOException("closed");
            }
            @Override public void close() { closed.countDown(); }
        };
        var http=org.mockito.Mockito.mock(java.net.http.HttpClient.class);
        @SuppressWarnings("unchecked") var response=(java.net.http.HttpResponse<java.io.InputStream>)org.mockito.Mockito.mock(java.net.http.HttpResponse.class);
        org.mockito.Mockito.when(response.statusCode()).thenReturn(200);
        org.mockito.Mockito.when(response.headers()).thenReturn(java.net.http.HttpHeaders.of(Map.of("Content-Type",List.of("application/json")),(key,value)->true));
        org.mockito.Mockito.when(response.body()).thenReturn(body);
        org.mockito.Mockito.when(http.<java.io.InputStream>sendAsync(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.any()))
                .thenReturn(java.util.concurrent.CompletableFuture.completedFuture(response));
        limits.setReadTimeout(Duration.ofMillis(100));
        var factory=new org.springframework.http.client.JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(limits.getReadTimeout());
        var client=RestClient.builder().baseUrl("https://openrouter.test/api/v1").requestFactory(factory).build();
        var bounded=new AssistantInterpreter(client,limits,clock);
        assertThatThrownBy(()->bounded.interpret(new Request("hola",null,null)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("ASSISTANT_PROVIDER_TIMEOUT"));
        assertThat(closed.getCount()).isZero();
    }
    @ParameterizedTest @ValueSource(booleans={false,true})
    void dedicatedInterpreterModelOverridesSharedModelOnlyWhenConfigured(boolean dedicated) {
        var runner=new org.springframework.boot.test.context.runner.ApplicationContextRunner()
                .withBean("openRouterRestClient",RestClient.class,()->RestClient.create("https://openrouter.test/api/v1"))
                .withBean(AssistantProperties.class,AssistantProperties::new)
                .withBean(AssistantValidation.class,()->new AssistantValidation(limits))
                .withBean(Clock.class,()->clock).withUserConfiguration(AssistantInterpreter.class)
                .withPropertyValues("openrouter.model=shared/test");
        if (dedicated) runner=runner.withPropertyValues("visionguard.assistant.model=stable/test");
        runner.run(context->{
            assertThat(context).hasNotFailed();
            assertThat(org.springframework.test.util.ReflectionTestUtils.getField(context.getBean(AssistantInterpreter.class),"model"))
                    .isEqualTo(dedicated?"stable/test":"shared/test");
        });
    }
    @Test void timeoutsAreControlledAndNeverFabricateAnAnswer() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new SocketTimeoutException("secret host")));
        assertThatThrownBy(() -> interpreter.interpret(new Request("hola", null, null)))
                .isInstanceOfSatisfying(InspectionException.class, e -> {
                    assertThat(e.status()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(e.getMessage()).doesNotContain("secret host");
                });
    }
    @ParameterizedTest @ValueSource(strings = {"", "{}", "not-json", "{\"error\":{\"code\":503,\"message\":\"secret\"}}"})
    void invalidOrErroredProviderEnvelopesAreRejected(String response) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> interpreter.interpret(new Request("hola", null, null))).isInstanceOf(InspectionException.class);
    }
    @Test void responseSizeIsBoundedBeforeParsing() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess("x".repeat(32769), MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> interpreter.interpret(new Request("hola", null, null))).isInstanceOf(InspectionException.class);
    }
    @Test void contextAndHistoryValidationRejectInvalidVersionsAndNullMessages() {
        var validation = new AssistantValidation(limits);
        assertThatThrownBy(() -> validation.request(new Request("hola", new Context(2, AssistantIntegrationTest.plan(Intent.INSPECTION_COUNT)), null)))
                .isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> validation.request(new Request("hola", null, Arrays.asList((Message) null))))
                .isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> validation.request(new Request("hola", null, List.of(new Message("user", "x".repeat(2001))))))
                .isInstanceOf(InspectionException.class);
    }
    private String json() { return mapper.writeValueAsString(AssistantIntegrationTest.plan(Intent.INSPECTION_COUNT)); }
    private String envelope(String content, String finish) {
        return mapper.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", finish, "message", Map.of("content", content)))));
    }

    @ParameterizedTest @ValueSource(strings={"INSULATION_DAMAGE","EXPOSED_WIRES","CONNECTOR_DAMAGE","STRAIN_RELIEF_DAMAGE","VISIBLE_CORROSION","CABLE_CUT"})
    void interpretsClosedUsbProductFiltersAndRejectsCrossProductAndUnknownTypes(String defect) {
        var filters = new Filters(null,null,null,null,com.visionguard.backend.dto.DefectDto.Type.valueOf(defect),null,List.of(),null,
                com.visionguard.backend.product.ProductType.USB_CABLE);
        var p = new Plan(Intent.INSPECTION_COUNT, filters, Dates.all(), 5, Presentation.SUMMARY);
        var json = mapper.writeValueAsString(p);
        assertThat(interpreter.parsePlan(json).filters()).isEqualTo(filters);
        assertThatThrownBy(() -> interpreter.parsePlan(json.replace("USB_CABLE","BOX"))).isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> interpreter.parsePlan(json.replace("USB_CABLE","GENERAL"))).isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> interpreter.parsePlan(json.replace(defect,"ELECTRICAL_FAILURE"))).isInstanceOf(InspectionException.class);
    }

}
