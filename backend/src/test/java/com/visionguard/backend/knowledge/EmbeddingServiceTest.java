package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class EmbeddingServiceTest {
    private MockRestServiceServer server; private EmbeddingService service;
    @BeforeEach void setup() {
        var builder=RestClient.builder().baseUrl("https://openrouter.test/api/v1"); server=MockRestServiceServer.bindTo(builder).build();
        service=new EmbeddingService(RagTestSupport.settings(),new RagOpenRouterClient(builder.build()));
    }
    @Test void usesRealEmbeddingsEndpointAndReordersIndexedBatchResults() {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings")).andExpect(jsonPath("$.model").value("openai/text-embedding-3-small"))
                .andExpect(jsonPath("$.dimensions").value(3)).andExpect(jsonPath("$.encoding_format").value("float"))
                .andRespond(withSuccess("{\"data\":[{\"index\":1,\"embedding\":[0,1,0]},{\"index\":0,\"embedding\":[1,0,0]}]}",MediaType.APPLICATION_JSON));
        var vectors=service.embed(List.of("Texto A","Texto B"));
        assertThat(vectors.getFirst()).containsExactly(1,0,0); assertThat(vectors.get(1)).containsExactly(0,1,0); server.verify();
    }
    @ParameterizedTest @ValueSource(strings={"openai/text-embedding-3-small","text-embedding-3-small"})
    void acceptsOpenAiModelIdWithOrWithoutRouterNamespace(String responseModel) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withSuccess("{\"model\":\""+responseModel+"\",\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",MediaType.APPLICATION_JSON));
        assertThat(service.embed(List.of("Texto sintético")).getFirst()).containsExactly(1,2,3);
        server.verify();
    }
    @Test void acceptsNativeModelIdWith1536Dimensions() {
        var settings=RagTestSupport.settings(Map.of("embedding-dimensions",1536));
        var builder=RestClient.builder().baseUrl("https://openrouter.test/api/v1");
        var realSizeServer=MockRestServiceServer.bindTo(builder).build();
        var realSizeService=new EmbeddingService(settings,new RagOpenRouterClient(builder.build()));
        var vector=new float[1536]; vector[0]=1;
        String body=RagOpenRouterClient.JSON.writeValueAsString(Map.of("model","text-embedding-3-small",
                "data",List.of(Map.of("index",0,"embedding",vector))));
        realSizeServer.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andExpect(method(org.springframework.http.HttpMethod.POST))
                .andExpect(jsonPath("$.model").value("openai/text-embedding-3-small"))
                .andExpect(jsonPath("$.dimensions").value(1536))
                .andExpect(jsonPath("$.input[0]").value("Texto sintético"))
                .andRespond(withSuccess(body,MediaType.APPLICATION_JSON));
        assertThat(realSizeService.embed(List.of("Texto sintético")).getFirst()).containsExactly(vector);
        realSizeServer.verify();
    }
    @ParameterizedTest @ValueSource(strings={"{}","{\"data\":[]}","{\"data\":[{\"index\":0,\"embedding\":[1,2]}]}",
            "{\"data\":[{\"index\":0,\"embedding\":[0,0,0]}]}","{\"data\":[{\"index\":0,\"embedding\":[1,\"2\",3]}]}",
            "{\"data\":[{\"index\":1,\"embedding\":[1,2,3]}]}","{\"data\":[{\"index\":0,\"embedding\":[1e100,2,3]}]}",
            "{\"model\":\"different/model\",\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",
            "{\"model\":\"text-embedding-3-large\",\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",
            "{\"model\":\"other/text-embedding-3-small\",\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",
            "{\"model\":12,\"data\":[{\"index\":0,\"embedding\":[1,2,3]}]}",
            "{\"data\":[{\"index\":0,\"embedding\":\"PRIVATE_BASE64\"}]}",
            "{\"data\":[{\"index\":0}]}",
            "{\"data\":[{\"index\":4294967296,\"embedding\":[1,2,3]}]}"})
    void invalidVectorsAreNeverAccepted(String json) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings")).andRespond(withSuccess(json,MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->service.embed(List.of("Texto"))).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,
                e->assertThat(e.code()).isEqualTo("RAG_INVALID_RESPONSE")); server.verify();
    }
    @Test @org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
    void dimensionFailureLogsOnlyCountsAndReason(org.springframework.boot.test.system.CapturedOutput output) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withSuccess("{\"data\":[{\"index\":0,\"embedding\":[0.123456789,0.987654321]}],\"private\":\"PRIVATE_RESPONSE\"}",MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->service.embed(List.of("PRIVATE_PDF"))).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        assertThat(output.getAll()).contains("expected=3 actual=2","reason=EMBEDDING_DIMENSION_MISMATCH")
                .doesNotContain("PRIVATE_RESPONSE","PRIVATE_PDF","0.123456789","0.987654321");
        server.verify();
    }
    @Test void duplicateIndexesAreRejectedEvenWithCorrectBatchSize() {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings"))
                .andRespond(withSuccess("{\"data\":[{\"index\":0,\"embedding\":[1,2,3]},{\"index\":0,\"embedding\":[1,2,3]}]}",MediaType.APPLICATION_JSON));
        assertThatThrownBy(()->service.embed(List.of("A","B"))).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        server.verify();
    }
    @Test void rejectsDuplicatesAndEmptyOrExcessiveInputs() {
        for (List<String> inputs:List.of(List.<String>of(),List.of(""),List.of("x".repeat(4001)),Collections.nCopies(9,"Texto")))
            assertThatThrownBy(()->service.embed(inputs)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
        server.verify();
    }
    @Test void providerErrorsTimeoutsAndMalformedBodiesAreControlled() {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings")).andRespond(withException(new java.net.SocketTimeoutException("secret host")));
        assertThatThrownBy(()->service.embed(List.of("Texto"))).hasMessageNotContaining("secret host").isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_PROVIDER_TIMEOUT")); server.verify();
    }
    @ParameterizedTest @ValueSource(ints={401,402,404,429,500,503,504}) void httpErrorsDoNotExposeSecrets(int code) {
        server.expect(requestTo("https://openrouter.test/api/v1/embeddings")).andRespond(withStatus(org.springframework.http.HttpStatusCode.valueOf(code)).body("SECRET_KEY jdbc:private"));
        assertThatThrownBy(()->service.embed(List.of("Texto"))).hasMessageNotContaining("SECRET_KEY").hasMessageNotContaining("jdbc:"); server.verify();
    }
    @Test void finiteDimensionAndZeroVectorChecksAlsoProtectPersistence() {
        for (float[] vector:List.of(new float[]{1,2},new float[]{Float.NaN,1,2},new float[]{Float.POSITIVE_INFINITY,1,2},new float[]{0,0,0}))
            assertThatThrownBy(()->EmbeddingService.vectorLiteral(vector,3)).isInstanceOf(com.visionguard.backend.service.InspectionException.class);
    }
    @Test void disabledRagCannotCallProvider() {
        var disabled=new EmbeddingService(RagTestSupport.settings(Map.of("enabled",false)),new RagOpenRouterClient(RestClient.create()));
        assertThatThrownBy(()->disabled.embed(List.of("Texto"))).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_DISABLED"));
    }
    @Test void missingModelAndOversizeUtf8InputsAreRejectedWithoutProviderConsumption() {
        var client=new RagOpenRouterClient(RestClient.create());
        var unconfigured=new EmbeddingService(RagTestSupport.settings(Map.of("embedding-model","")),client);
        assertThatThrownBy(()->unconfigured.embed(List.of("Texto"))).isInstanceOfSatisfying(com.visionguard.backend.service.InspectionException.class,e->assertThat(e.code()).isEqualTo("RAG_MODEL_NOT_CONFIGURED"));
        assertThatThrownBy(()->service.embed(List.of("漢".repeat(3000)))).hasMessageContaining("límites"); server.verify();
    }
}
