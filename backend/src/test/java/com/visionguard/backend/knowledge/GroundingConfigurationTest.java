package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import com.visionguard.backend.service.InspectionException;
import java.time.Duration;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class GroundingConfigurationTest {
    @ParameterizedTest @ValueSource(strings={"default","environment","property"})
    void bindsGroundingModelAndTimeoutWithoutChangingEmbeddings(String mode) {
        var provider=mock(RagOpenRouterClient.class);
        var runner=new ApplicationContextRunner().withUserConfiguration(KnowledgeConfiguration.class,GroundedAnswerService.class)
                .withBean(RagOpenRouterClient.class,()->provider)
                .withPropertyValues("openrouter.model=openrouter/free","visionguard.assistant.model=independent/interpreter");
        if (mode.equals("environment")) runner=runner.withPropertyValues("RAG_GROUNDING_MODEL=pinned/chat","RAG_GROUNDING_TIMEOUT=40s");
        if (mode.equals("property")) runner=runner.withPropertyValues("visionguard.rag.grounding-model=pinned/chat","visionguard.rag.grounding-timeout=40s");
        runner.run(context->{
            assertThat(context).hasNotFailed();
            var settings=context.getBean(RagSettings.class);
            assertThat(settings.groundingTimeout()).isEqualTo(Duration.ofSeconds(mode.equals("default")?35:40));
            assertThat(settings.providerTimeout()).isEqualTo(Duration.ofSeconds(15));
            assertThat(settings.embeddingModel()).isEqualTo("openai/text-embedding-3-small");
            var evidence=new KnowledgeContracts.Evidence(UUID.randomUUID(),"Synthetic.pdf",UUID.randomUUID(),2,2,"Texto sintético verificable.",.9);
            when(provider.completion(anyMap())).thenAnswer(inv->GroundingTestResponses.response(inv.getArgument(0),evidence.chunkId()));
            var answer=context.getBean(GroundedAnswerService.class).answer("Consulta",List.of(evidence));
            assertThat(answer.sources()).hasSize(1);
            assertThat(answer.sources().getFirst().pageStart()).isEqualTo(2);
            verify(provider,times(2)).completion(argThat(payload->(mode.equals("default")?"openrouter/free":"pinned/chat").equals(payload.get("model"))));
        });
    }
    @ParameterizedTest @ValueSource(strings={"0s","-1s","61s"})
    void invalidGroundingTimeoutFailsConfiguration(String timeout) {
        assertThatThrownBy(()->RagTestSupport.settings(Map.of("grounding-timeout",timeout))).isInstanceOf(RuntimeException.class);
    }
    @Test @ExtendWith(OutputCaptureExtension.class)
    void separateTransportsHandleSuccessTimeoutTruncationAndProviderError(CapturedOutput output) {
        var embeddingBuilder=RestClient.builder().baseUrl("https://embedding.test");
        var groundingBuilder=RestClient.builder().baseUrl("https://grounding.test");
        var embeddingServer=MockRestServiceServer.bindTo(embeddingBuilder).build();
        var groundingServer=MockRestServiceServer.bindTo(groundingBuilder).build();
        var settings=RagTestSupport.settings(Map.of("grounding-timeout","35s"));
        var client=new RagOpenRouterClient(embeddingBuilder.build(),groundingBuilder.build(),settings);
        String valid=RagOpenRouterClient.JSON.writeValueAsString(Map.of("model","resolved/chat","choices",List.of(Map.of(
                "finish_reason","stop","message",Map.of("content","{\"insufficient\":true,\"claims\":[]}")))));
        embeddingServer.expect(requestTo("https://embedding.test/embeddings")).andRespond(withSuccess("{}",MediaType.APPLICATION_JSON));
        groundingServer.expect(requestTo("https://grounding.test/chat/completions")).andRespond(withSuccess(valid,MediaType.APPLICATION_JSON));
        groundingServer.expect(requestTo("https://grounding.test/chat/completions")).andRespond(withException(new java.net.http.HttpTimeoutException("PRIVATE_HOST")));
        groundingServer.expect(requestTo("https://grounding.test/chat/completions")).andRespond(withSuccess(valid.replace("stop","length"),MediaType.APPLICATION_JSON));
        groundingServer.expect(requestTo("https://grounding.test/chat/completions")).andRespond(withStatus(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE).body("PRIVATE_RESPONSE"));
        client.embeddings(Map.of("model","embedding/test"));
        var payload=Map.<String,Object>of("model","pinned/chat","stream",false,"max_tokens",1800);
        assertThat(client.completion(payload)).contains("insufficient");
        for(String code:List.of("RAG_PROVIDER_TIMEOUT","RAG_PROVIDER_TRUNCATED","RAG_PROVIDER_UNAVAILABLE"))
            assertThatThrownBy(()->client.completion(payload)).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo(code));
        assertThat(output.getAll()).contains("stage=grounding requestedModel=pinned/chat timeoutMs=35000","resolvedModel=resolved/chat",
                "stage=embeddings requestedModel=embedding/test timeoutMs=15000","outcome=TIMEOUT","finishReason=length")
                .doesNotContain("PRIVATE_HOST","PRIVATE_RESPONSE");
        groundingServer.verify(); embeddingServer.verify();
    }
}
