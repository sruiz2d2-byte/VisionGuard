package com.visionguard.backend.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import com.visionguard.backend.support.TestImages;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenRouterConfigurationTest {
    @ParameterizedTest
    @CsvSource({
            "https://openrouter.test/api/v1,openrouter/free",
            "https://openrouter.test/api/v1/chat/completions,openrouter/free",
            "https://openrouter.test/api/v1,example/vision-test",
            "https://openrouter.test/api/v1/chat/completions,example/vision-test"
    })
    void usesExistingDottedPropertiesAndEnvironmentPlaceholder(String url, String model) throws Exception {
        var mockServer = new AtomicReference<MockRestServiceServer>();
        try (var validators = Validation.buildDefaultValidatorFactory()) {
            new ApplicationContextRunner()
                    .withInitializer(context -> {
                        // Aislar la prueba de variables y propiedades reales de la máquina.
                        var sources = context.getEnvironment().getPropertySources();
                        sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                        sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                    })
                    .withUserConfiguration(OpenRouterConfiguration.class, OpenRouterService.class)
                    .withBean(Validator.class, validators::getValidator)
                    .withBean(BeanPostProcessor.class, () -> new BeanPostProcessor() {
                        @Override
                        public Object postProcessAfterInitialization(Object bean, String beanName) {
                            if (beanName.equals("openRouterRestClient") && bean instanceof RestClient client) {
                                var builder = client.mutate();
                                mockServer.set(MockRestServiceServer.bindTo(builder).build());
                                return builder.build();
                            }
                            return bean;
                        }
                    })
                    .withPropertyValues(
                            "OPENROUTER_API_KEY=unit-test-token",
                            "openrouter.api.key=${OPENROUTER_API_KEY}",
                            "openrouter.api.url=" + url,
                            "openrouter.model=" + model)
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        String analysis = """
                                {"preliminaryStatus":"NO_VISIBLE_DEFECTS","defects":[],
                                 "estimatedSeverity":"NONE","description":"Sin defectos visibles.",
                                 "recommendations":["Revisar las otras caras de la caja."]}
                                """;
                        String response = JsonMapper.builder().build().writeValueAsString(Map.of(
                                "choices", List.of(Map.of("finish_reason", "stop",
                                        "message", Map.of("content", analysis)))));
                        mockServer.get().expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                                .andExpect(header("Authorization", "Bearer unit-test-token"))
                                .andExpect(jsonPath("$.model").value(model))
                                .andRespond(withSuccess(response, MediaType.APPLICATION_JSON));
                        var image = new ImageValidationService().validate(TestImages.image("png"));
                        assertThat(context.getBean(OpenRouterService.class).analyze(image).analysis().defects()).isEmpty();
                        mockServer.get().verify();
                    });
        }
    }

    @Test
    void configuresClientAndMultipartDefaultsWithoutLoadingApplicationProperties() {
        new ApplicationContextRunner()
                .withUserConfiguration(OpenRouterConfiguration.class)
                .withPropertyValues("openrouter.api-key=unit-test-token")
                .run(context -> {
                    assertThat(context).hasSingleBean(RestClient.class).hasSingleBean(Clock.class);
                    assertThat(context.getEnvironment().getProperty("spring.servlet.multipart.max-file-size"))
                            .isEqualTo("5MB");
                    assertThat(context.getEnvironment().getProperty("spring.servlet.multipart.max-request-size"))
                            .isEqualTo("6MB");
                });
    }

    @Test
    void existingPropertiesOverrideMultipartDefaults() {
        new ApplicationContextRunner()
                .withUserConfiguration(OpenRouterConfiguration.class)
                .withPropertyValues("openrouter.api.key=unit-test-token", "spring.servlet.multipart.max-file-size=2MB")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getEnvironment().getProperty("spring.servlet.multipart.max-file-size"))
                            .isEqualTo("2MB");
                });
    }

    @Test
    void rejectsMissingKeyWithSafeMessage() {
        assertThatThrownBy(() -> new OpenRouterConfiguration().openRouterRestClient(" ",
                "https://openrouter.test/api/v1", "10s", "60s"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Falta configurar la clave de OpenRouter mediante el entorno.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://openrouter.test/api/v1", "https://openrouter.test/api/v1/",
            "https://openrouter.test/api/v1/chat/completions", "https://openrouter.test/api/v1/chat/completions/"})
    void acceptsBaseUrlOrFullEndpointWithoutDuplicatingPath(String url) {
        var client = new OpenRouterConfiguration().openRouterRestClient("unit-test-token", url, "10s", "60s");
        var builder = client.mutate();
        var server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://openrouter.test/api/v1/chat/completions"))
                .andExpect(header("Authorization", "Bearer unit-test-token"))
                .andRespond(withSuccess());
        builder.build().post().uri("/chat/completions").retrieve().toBodilessEntity();
        server.verify();
    }
}
