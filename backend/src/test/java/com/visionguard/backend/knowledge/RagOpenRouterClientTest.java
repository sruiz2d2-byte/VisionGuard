package com.visionguard.backend.knowledge;

import com.visionguard.backend.service.InspectionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import java.util.Map;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

@ExtendWith(OutputCaptureExtension.class)
class RagOpenRouterClientTest {
    private MockRestServiceServer server;
    private RagOpenRouterClient client;
    @BeforeEach void setup() {
        var builder=RestClient.builder().baseUrl("https://openrouter.test/api/v1");
        server=MockRestServiceServer.bindTo(builder).build();
        client=new RagOpenRouterClient(builder.build());
    }
    @ParameterizedTest @CsvSource({"400,503","401,503","402,503","404,503","408,504","429,429","500,503","502,503","503,503","504,504"})
    void httpErrorsKeepStatusAndCodeWithoutPrivateBody(int providerStatus,int publicStatus,CapturedOutput output) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withStatus(HttpStatusCode.valueOf(providerStatus)).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"error\":{\"code\":"+providerStatus+",\"message\":\"PRIVATE_PDF SECRET_KEY\",\"metadata\":{\"raw\":\"PRIVATE_RESPONSE\"}}}"));
        assertThatThrownBy(()->client.embeddings(Map.of("input","PRIVATE_INPUT")))
                .isInstanceOfSatisfying(InspectionException.class,e->{
                    assertThat(e.code()).isEqualTo("RAG_PROVIDER_UNAVAILABLE");
                    assertThat(e.status().value()).isEqualTo(publicStatus);
                    assertThat(e.getMessage()).doesNotContain("PRIVATE","SECRET");
                });
        assertThat(output.getAll()).contains("httpStatus="+providerStatus,"providerCode="+providerStatus)
                .doesNotContain("PRIVATE_PDF","SECRET_KEY","PRIVATE_RESPONSE","PRIVATE_INPUT");
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"{\"error\":{\"code\":429,\"message\":\"PRIVATE_PDF\"}}",
            "{\"error\":{\"code\":\"429\",\"message\":\"PRIVATE_PDF\"}}"})
    void errorInSuccessfulHttpResponseIsAProviderFailure(String body,CapturedOutput output) {
        respond(body);
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOfSatisfying(InspectionException.class,e->{
            assertThat(e.code()).isEqualTo("RAG_PROVIDER_UNAVAILABLE");
            assertThat(e.status().value()).isEqualTo(429);
        });
        assertThat(output.getAll()).contains("httpStatus=200","providerCode=429").doesNotContain("PRIVATE_PDF");
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"PRIVATE_KEY", "sk-secret-token", "line\\nbreak"})
    void arbitraryProviderCodesAreRedacted(String code,CapturedOutput output) {
        respond("{\"error\":{\"code\":\""+code+"\",\"message\":\"PRIVATE_PDF\"}}");
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOf(InspectionException.class);
        assertThat(output.getAll()).contains("providerCode=redacted").doesNotContain("PRIVATE_KEY","sk-secret-token","PRIVATE_PDF","line");
        server.verify();
    }
    @Test void knownSymbolicProviderCodeCanBeLogged(CapturedOutput output) {
        respond("{\"error\":{\"code\":\"rate_limit_exceeded\",\"message\":\"PRIVATE_PDF\"}}");
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOf(InspectionException.class);
        assertThat(output.getAll()).contains("httpStatus=200","providerCode=rate_limit_exceeded").doesNotContain("PRIVATE_PDF");
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"", "PRIVATE_INVALID_JSON", "[]", "null", "{\"data\":[],\"data\":[1]}", "{} {}"})
    void malformedSuccessRemainsInvalidWithoutLeakingBody(String body,CapturedOutput output) {
        respond(body);
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_INVALID_RESPONSE"));
        assertThat(output.getAll()).contains("httpStatus=200","reason=").doesNotContain("PRIVATE_INVALID_JSON");
        server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"PRIVATE_INVALID_JSON", "{\"error\":", "oversize"})
    void unreadableErrorBodiesPreserveHttpClassification(String body,CapturedOutput output) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withStatus(HttpStatusCode.valueOf(402)).body(body.equals("oversize")?"X".repeat(8193):body));
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_UNAVAILABLE"));
        assertThat(output.getAll()).contains("httpStatus=402","providerCode=unavailable").doesNotContain("PRIVATE_INVALID_JSON");
        server.verify();
    }
    private void respond(String body) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings")).andRespond(withSuccess(body,MediaType.APPLICATION_JSON));
    }
    @ParameterizedTest @ValueSource(strings={"{\"insufficient\":", "", "{\"insufficient\":true,\"claims\":[]}"})
    void truncatedGroundingIsNeverAcceptedAsEvidence(String partial) {
        String response=RagOpenRouterClient.JSON.writeValueAsString(Map.of("choices",java.util.List.of(Map.of(
                "finish_reason","length","message",Map.of("content",partial)))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(response,MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->client.completion(Map.of("stream",false,"max_tokens",1800)))
                .isInstanceOfSatisfying(InspectionException.class,e->{
                    assertThat(e.code()).isEqualTo("RAG_PROVIDER_TRUNCATED");
                    assertThat(e.status().value()).isEqualTo(502);
                });
        server.verify();
    }
    @Test void ragConnectionFailureIsNotMisreportedAsTimeout() {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withException(new java.net.ConnectException("PRIVATE_HOST")));
        assertThatThrownBy(()->client.embeddings(Map.of())).isInstanceOfSatisfying(InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_UNAVAILABLE"));
        server.verify();
    }
    @Test void unexpectedEventStreamIsRejected() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(header("Accept","application/json"))
                .andRespond(withSuccess("data: {}\n\ndata: [DONE]\n\n",MediaType.TEXT_EVENT_STREAM));
        assertThatThrownBy(()->client.completion(Map.of("stream",false,"max_tokens",1800)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_INVALID_RESPONSE"));
        server.verify();
    }
    @Test void actualRagReadTimeoutKeepsTimeoutClassification() {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withException(new java.net.http.HttpTimeoutException("PRIVATE_HOST")));
        assertThatThrownBy(()->client.completion(Map.of("stream",false,"max_tokens",1800)))
                .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_TIMEOUT"));
        server.verify();
    }
    @Test void unknownMetadataCannotLeakThroughDiagnostics(CapturedOutput output) {
        String body=RagOpenRouterClient.JSON.writeValueAsString(Map.of("id","PRIVATE_ID","usage",Map.of("completion_tokens","PRIVATE_USAGE"),
                "choices",java.util.List.of(Map.of("finish_reason","PRIVATE_REASON","message",Map.of("content","PRIVATE_CONTENT")))));
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(body,MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->client.completion(Map.of("stream",false,"max_tokens",1800))).isInstanceOf(InspectionException.class);
        assertThat(output.getAll()).contains("stage=grounding","generationId=unavailable","finishReason=unknown",
                "maxTokens=1800","completionTokens=-1").doesNotContain("PRIVATE_ID","PRIVATE_USAGE","PRIVATE_REASON","PRIVATE_CONTENT");
        server.verify();
    }
    @ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("rejectedCompletions")
    void successfulHttpHasSpecificCompletionFailureReasons(String body,String reason,CapturedOutput output) {
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andRespond(withSuccess(body,MediaType.APPLICATION_JSON));
        try (var ignored=org.slf4j.MDC.putCloseable(com.visionguard.backend.service.ProviderDiagnostics.QUERY_ID,"fixture-completion")) {
            assertThatThrownBy(()->client.completion(Map.of("model","test/chat","stream",false,"max_tokens",1800)))
                    .isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_INVALID_RESPONSE"));
        }
        assertThat(output.getAll()).contains("reason="+reason,"queryId=fixture-completion")
                .doesNotContain("PRIVATE_CONTENT","PRIVATE_REFUSAL","PRIVATE_FINISH","PRIVATE_ERROR");
        server.verify();
    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> rejectedCompletions() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[]}","GROUNDING_FINISH_REASON"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"PRIVATE_FINISH\",\"message\":{\"content\":\"PRIVATE_CONTENT\"}}]}","GROUNDING_FINISH_REASON"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":null}}]}","GROUNDING_CONTENT_TYPE"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":[]}}]}","GROUNDING_CONTENT_TYPE"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\" \"}}]}","GROUNDING_CONTENT_EMPTY"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"PRIVATE_CONTENT\",\"refusal\":\"PRIVATE_REFUSAL\"}}]}","GROUNDING_REFUSAL"),
                org.junit.jupiter.params.provider.Arguments.of("{\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"PRIVATE_CONTENT\"},\"error\":{\"message\":\"PRIVATE_ERROR\"}}]}","GROUNDING_CHOICE_ERROR"));
    }
}
