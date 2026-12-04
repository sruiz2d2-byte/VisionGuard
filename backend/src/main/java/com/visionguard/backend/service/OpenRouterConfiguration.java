package com.visionguard.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:inspection-defaults.properties")
public class OpenRouterConfiguration {

    @Bean
    RestClient openRouterRestClient(
            @Value("${openrouter.api-key:${openrouter.api.key:${OPENROUTER_API_KEY:}}}") String apiKey,
            @Value("${openrouter.base-url:${openrouter.base.url:${openrouter.api-url:${openrouter.api.url:https://openrouter.ai/api/v1}}}}")
            String baseUrl,
            @Value("${openrouter.connect-timeout:10s}") String connectTimeout,
            @Value("${openrouter.read-timeout:60s}") String readTimeout) {
        if (apiKey.isBlank()) {
            throw new IllegalStateException("Falta configurar la clave de OpenRouter mediante el entorno.");
        }
        var httpClient = HttpClient.newBuilder()
                .connectTimeout(DurationStyle.detectAndParse(connectTimeout))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(DurationStyle.detectAndParse(readTimeout));
        return RestClient.builder()
                // Se acepta tanto la URL base como la URL completa del endpoint existente.
                .baseUrl(baseUrl.replaceAll("/+$", "").replaceFirst("/chat/completions$", ""))
                .requestFactory(factory)
                .defaultHeaders(headers -> headers.setBearerAuth(apiKey))
                .defaultHeader("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .build();
    }

    @Bean
    Clock inspectionClock() {
        return Clock.systemUTC();
    }
}
