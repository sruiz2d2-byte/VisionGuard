package com.visionguard.backend.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class SupabaseStorageConfigurationTest {
    @Test
    void usesExistingPropertiesWithFakeEnvironmentPlaceholdersAndNeverAddsBearer() {
        new ApplicationContextRunner()
                .withInitializer(context -> {
                    var sources = context.getEnvironment().getPropertySources();
                    sources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
                    sources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
                })
                .withUserConfiguration(SupabaseStorageConfiguration.class)
                .withPropertyValues("SUPABASE_URL=https://supabase.test/", "SUPABASE_SECRET_KEY=unit-test-secret",
                        "supabase.url=${SUPABASE_URL}", "supabase.secret-key=${SUPABASE_SECRET_KEY}")
                .run(context -> {
                    assertThat(context).hasSingleBean(RestClient.class);
                    var builder = context.getBean(RestClient.class).mutate();
                    var server = MockRestServiceServer.bindTo(builder).build();
                    server.expect(requestTo("https://supabase.test/storage/v1/object/inspection-images/test.png"))
                            .andExpect(header("apikey", "unit-test-secret"))
                            .andExpect(headerDoesNotExist(HttpHeaders.AUTHORIZATION))
                            .andRespond(withSuccess());
                    builder.build().post().uri("/object/inspection-images/test.png").retrieve().toBodilessEntity();
                    server.verify();
                });
    }

    @ParameterizedTest
    @CsvSource(value = {"'',unit-test-secret", "https://supabase.test,''"})
    void rejectsMissingConfigurationWithoutPrintingValues(String url, String key) {
        assertThatThrownBy(() -> new SupabaseStorageConfiguration()
                .supabaseStorageRestClient(url, key, "10s", "60s"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Falta configurar la URL o la Secret API Key de Supabase Storage.");
    }

    @ParameterizedTest
    @CsvSource({"0s,60s", "10s,0s", "-1s,60s", "10s,-1s"})
    void rejectsInfiniteOrNegativeTimeouts(String connect, String read) {
        assertThatThrownBy(() -> new SupabaseStorageConfiguration()
                .supabaseStorageRestClient("https://supabase.test", "unit-test-secret", connect, read))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Los tiempos de espera de Supabase Storage deben ser positivos.");
    }
}
