package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.support.TestImages;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class OpenRouterServiceTest {
    static final String CLEAN = """
            {"preliminaryStatus":"NO_VISIBLE_DEFECTS","defects":[],"estimatedSeverity":"NONE",
             "description":"No se observan defectos en la cara visible.",
             "recommendations":["Revisar las caras ocultas de la caja."]}
            """;
    private static ValidatorFactory validators;
    private final JsonMapper mapper = JsonMapper.builder().build();
    private MockRestServiceServer server;
    private OpenRouterService service;
    private ImageValidationService.ValidatedImage image;

    @BeforeAll static void createValidator() { validators = Validation.buildDefaultValidatorFactory(); }
    @AfterAll static void closeValidator() { validators.close(); }

    @BeforeEach
    void setUp() throws IOException {
        var builder = RestClient.builder().baseUrl("https://openrouter.test/api/v1")
                .defaultHeaders(headers -> headers.setBearerAuth("unit-test-token"));
        server = MockRestServiceServer.bindTo(builder).build();
        service = new OpenRouterService(builder.build(), validators.getValidator(), "openrouter/free");
        image = new ImageValidationService().validate(TestImages.image("png"));
    }

    @AfterEach void verifyRequests() { server.verify(); }

    @Test
    void sendsMultimodalRequestWithSchemaAndReadsCleanResult() {
        String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(image.bytes());
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer unit-test-token"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.model").value("openrouter/free"))
                .andExpect(jsonPath("$.stream").value(false))
                .andExpect(jsonPath("$.provider.require_parameters").value(true))
                .andExpect(jsonPath("$.response_format.type").value("json_schema"))
                .andExpect(jsonPath("$.response_format.json_schema.strict").value(true))
                .andExpect(jsonPath("$.response_format.json_schema.schema.additionalProperties").value(false))
                .andExpect(jsonPath("$.messages[0].role").value("system"))
                .andExpect(jsonPath("$.messages[1].content[1].image_url.url").value(dataUrl))
                .andRespond(withSuccess(envelope(CLEAN, "stop"), MediaType.APPLICATION_JSON));
        var result = service.analyze(image);
        assertThat(result.analysis().preliminaryStatus()).isEqualTo(AnalysisResult.PreliminaryStatus.NO_VISIBLE_DEFECTS);
        assertThat(result.analysis().defects()).isEmpty();
        assertThat(result.analysis().estimatedSeverity()).isEqualTo(AnalysisResult.Severity.NONE);
        assertThat(result.aiModel()).isNull();
    }

    @Test
    void supportsEveryRequiredDefectType() {
        var defects = List.of("DENT", "TEAR", "DEFORMATION", "OPEN_PACKAGING", "LABEL_ISSUE").stream()
                .map(type -> Map.of("type", type, "estimatedSeverity", "MEDIUM",
                        "approximateLocation", "Esquina superior izquierda", "description", "Daño visible."))
                .toList();
        String analysis = mapper.writeValueAsString(Map.of("preliminaryStatus", "DEFECTS_DETECTED",
                "defects", defects, "estimatedSeverity", "MEDIUM", "description", "Daños visibles.",
                "recommendations", List.of("Revisar manualmente la caja.")));
        respond(analysis);
        assertThat(service.analyze(image).analysis().defects()).hasSize(5);
    }

    @Test
    void acceptsUnevaluablePhotoWithoutApprovingIt() {
        respond(CLEAN.replace("NO_VISIBLE_DEFECTS", "NOT_EVALUABLE").replace("NONE", "UNKNOWN"));
        assertThat(service.analyze(image).analysis().preliminaryStatus())
                .isEqualTo(AnalysisResult.PreliminaryStatus.NOT_EVALUABLE);
    }

    @Test
    void capturesActualModelFromProviderEnvelopeInsteadOfConfiguredRouter() {
        String response = mapper.writeValueAsString(Map.of("model", "provider/actual-vision-model",
                "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", CLEAN)))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertThat(service.analyze(image).aiModel()).isEqualTo("provider/actual-vision-model");
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "123", "\"\"", "\"   \""})
    void leavesUnavailableModelNullWithoutFallingBackToConfiguredRouter(String modelValue) {
        String response = "{\"model\":" + modelValue + "," + envelope(CLEAN, "stop").substring(1);
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertThat(service.analyze(image).aiModel()).isNull();
    }

    @Test
    void rejectsModelMetadataThatCannotFitDatabaseColumn() {
        String response = mapper.writeValueAsString(Map.of("model", "X".repeat(256),
                "choices", List.of(Map.of("finish_reason", "stop", "message", Map.of("content", CLEAN)))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not JSON", "{}", "null", "[]", "{\"choices\":[]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":null}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":[]}}]}",
            "{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\" \"}}]}"})
    void rejectsMalformedEnvelope(String body) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"length", "content_filter", "error", "tool_calls"})
    void rejectsTruncationRefusalAndUnexpectedFinishReasons(String finishReason) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(envelope(CLEAN, finishReason), MediaType.APPLICATION_JSON));
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"not JSON", "null", "{}", "[]", "```json\n{}\n```"})
    void rejectsInvalidAnalysis(String analysis) {
        respond(analysis);
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    @Test
    void rejectsInvalidEnumMissingFieldBlankDescriptionAndEmptyRecommendations() {
        var invalid = List.of(
                CLEAN.replace("NO_VISIBLE_DEFECTS", "APPROVED"),
                CLEAN.replace("\"defects\":[],", ""),
                CLEAN.replace("No se observan defectos en la cara visible.", " "),
                CLEAN.replace("[\"Revisar las caras ocultas de la caja.\"]", "[]"),
                CLEAN.replace("\"NONE\"", "2"),
                CLEAN.replace("\"NONE\"", "null"),
                CLEAN.replace("\"defects\":[]", "\"defects\":[null]"),
                CLEAN.replace("\"defects\":[]", "\"defects\":[],\"extra\":true"));
        invalid.forEach(this::respond);
        invalid.forEach(ignored -> assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY));
    }

    @Test
    void rejectsInconsistentStateAndSeverityAndDefectDetails() {
        var invalid = List.of(CLEAN.replace("NONE", "HIGH"),
                CLEAN.replace("NO_VISIBLE_DEFECTS", "DEFECTS_DETECTED"),
                CLEAN.replace("NO_VISIBLE_DEFECTS", "NOT_EVALUABLE"),
                CLEAN.replace("\"defects\":[]", """
                        "defects":[{"type":"TEAR","estimatedSeverity":"HIGH",
                        "approximateLocation":"Frente","description":"Rotura visible"}]
                        """),
                CLEAN.replace("\"defects\":[]", """
                        "defects":[{"type":"DENT","estimatedSeverity":"LOW",
                        "approximateLocation":" ","description":"Abolladura"}]
                        """));
        invalid.forEach(this::respond);
        invalid.forEach(ignored -> assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY));
    }

    @ParameterizedTest
    @CsvSource({"429,AI_RATE_LIMITED,429", "401,AI_AUTHENTICATION_ERROR,502",
            "403,AI_AUTHENTICATION_ERROR,502", "402,AI_UNAVAILABLE,503", "503,AI_UNAVAILABLE,503",
            "408,AI_TIMEOUT,504", "504,AI_TIMEOUT,504", "500,AI_PROVIDER_ERROR,502",
            "400,AI_PROVIDER_ERROR,502", "404,AI_PROVIDER_ERROR,502"})
    void mapsHttpErrorsWithoutExposingProviderBody(int upstream, String code, int downstream) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.valueOf(upstream)).body("private-provider-details"));
        assertError(code, HttpStatus.valueOf(downstream));
    }

    @Test
    void detectsErrorInsideSuccessfulHttpResponse() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess("{\"error\":{\"code\":429,\"message\":\"private-provider-details\"}}",
                        MediaType.APPLICATION_JSON));
        assertError("AI_RATE_LIMITED", HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void retainsValidRetryAfter() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "30"));
        assertThatThrownBy(() -> service.analyze(image)).isInstanceOfSatisfying(InspectionException.class,
                ex -> assertThat(ex.retryAfter()).isEqualTo("30"));
    }

    @Test
    void discardsInvalidRetryAfter() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).header("Retry-After", "private-provider-details"));
        assertThatThrownBy(() -> service.analyze(image)).isInstanceOfSatisfying(InspectionException.class,
                ex -> assertThat(ex.retryAfter()).isNull());
    }

    @Test
    void mapsConnectionFailure() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new IOException("private-provider-details")));
        assertError("AI_CONNECTION_ERROR", HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void mapsTimeout() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new SocketTimeoutException("private-provider-details")));
        assertError("AI_TIMEOUT", HttpStatus.GATEWAY_TIMEOUT);
    }

    @Test
    void rejectsOversizedProviderResponse() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(" ".repeat(256 * 1024 + 1), MediaType.APPLICATION_JSON));
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    @Test
    void rejectsTrailingContentAndDuplicateFields() {
        respond(CLEAN + " {}");
        respond(CLEAN.replace("\"defects\":[]", "\"defects\":[],\"defects\":[]"));
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
        assertError("AI_INVALID_RESPONSE", HttpStatus.BAD_GATEWAY);
    }

    private void respond(String analysis) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(envelope(analysis, "stop"), MediaType.APPLICATION_JSON));
    }

    private String envelope(String analysis, String finishReason) {
        return mapper.writeValueAsString(Map.of("choices", List.of(Map.of("finish_reason", finishReason,
                "message", Map.of("role", "assistant", "content", analysis)))));
    }

    private void assertError(String code, HttpStatus status) {
        assertThatThrownBy(() -> service.analyze(image)).isInstanceOfSatisfying(InspectionException.class, ex -> {
            assertThat(ex.code()).isEqualTo(code);
            assertThat(ex.status()).isEqualTo(status);
            assertThat(ex.getMessage()).doesNotContain("private-provider-details", "unit-test-token");
        });
    }

    @ParameterizedTest
    @ValueSource(strings={"INSULATION_DAMAGE","EXPOSED_WIRES","CONNECTOR_DAMAGE","STRAIN_RELIEF_DAMAGE","VISIBLE_CORROSION","CABLE_CUT"})
    void usbProfileHasClosedSchemaAndPhysicalOnlyInstructions(String type) {
        String analysis = mapper.writeValueAsString(Map.of("preliminaryStatus","DEFECTS_DETECTED","estimatedSeverity","HIGH",
                "description","Daño visible", "recommendations",List.of("Revisar manualmente"),
                "defects",List.of(Map.of("type",type,"estimatedSeverity","HIGH","approximateLocation","Cable","description","Daño físico visible"))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(request -> {
                    var payload=mapper.readTree(((org.springframework.mock.http.client.MockClientHttpRequest)request).getBodyAsString());
                    String prompt=payload.path("messages").path(0).path("content").asString();
                    assertThat(prompt).contains("USB-A", "USB-C", "micro-USB", "No afirmes que transmite datos", "NOT_EVALUABLE");
                    assertThat(payload.path("response_format").path("json_schema").path("schema").toString())
                            .contains(type).doesNotContain("DENT","TEAR","LABEL_ISSUE");
                }).andRespond(withSuccess(envelope(analysis,"stop"),MediaType.APPLICATION_JSON));
        assertThat(service.analyze(image,com.visionguard.backend.product.ProductType.USB_CABLE).analysis().defects())
                .singleElement().extracting(d -> d.type().name()).isEqualTo(type);
    }
    @ParameterizedTest @ValueSource(strings={"NO_VISIBLE_DEFECTS","NOT_EVALUABLE"})
    void usbAcceptsCleanAndInsufficientEvidenceWithoutElectricalConclusions(String status) {
        respond(CLEAN.replace("NO_VISIBLE_DEFECTS",status).replace("NONE",status.equals("NOT_EVALUABLE")?"UNKNOWN":"NONE"));
        var result=service.analyze(image,com.visionguard.backend.product.ProductType.USB_CABLE).analysis();
        assertThat(result.defects()).isEmpty();
        assertThat(result.preliminaryStatus().name()).isEqualTo(status);
    }
    @Test void usbRejectsBoxCategoryFromProvider() {
        respond(mapper.writeValueAsString(Map.of("preliminaryStatus","DEFECTS_DETECTED","estimatedSeverity","HIGH",
                "description","Daño", "recommendations",List.of("Revisión"),"defects",List.of(Map.of("type","TEAR",
                "estimatedSeverity","HIGH","approximateLocation","Cable","description","Daño")))));
        assertThatThrownBy(() -> service.analyze(image,com.visionguard.backend.product.ProductType.USB_CABLE))
                .isInstanceOfSatisfying(InspectionException.class,e -> assertThat(e.code()).isEqualTo("AI_INVALID_RESPONSE"));
    }

}
