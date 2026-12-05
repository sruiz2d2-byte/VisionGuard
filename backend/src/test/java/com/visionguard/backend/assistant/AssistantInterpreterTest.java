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
    @Test void sendsOnlyTextAndStructuredContextWithoutAssistantFiguresOrNativeSchemaRequirements() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST)).andExpect(jsonPath("$.model").value("openrouter/free"))
                .andExpect(jsonPath("$.max_tokens").value(1200)).andExpect(jsonPath("$.response_format").doesNotExist())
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
}
