package com.visionguard.backend.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

@Configuration(proxyBeanMethods = false)
public class SupabaseStorageConfiguration {
    @Bean
    RestClient supabaseStorageRestClient(
            @Value("${supabase.url}") String projectUrl,
            @Value("${supabase.secret-key}") String secretKey,
            @Value("${supabase.storage.connect-timeout:10s}") String connectTimeout,
            @Value("${supabase.storage.read-timeout:60s}") String readTimeout) {
        if (projectUrl.isBlank() || secretKey.isBlank()) {
            throw new IllegalStateException("Falta configurar la URL o la Secret API Key de Supabase Storage.");
        }
        Duration connect = DurationStyle.detectAndParse(connectTimeout);
        Duration read = DurationStyle.detectAndParse(readTimeout);
        if (connect.isNegative() || connect.isZero() || read.isNegative() || read.isZero()) {
            throw new IllegalStateException("Los tiempos de espera de Supabase Storage deben ser positivos.");
        }
        var httpClient = HttpClient.newBuilder().connectTimeout(connect)
                .followRedirects(HttpClient.Redirect.NEVER).build();
        var factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(read);
        // Cliente independiente: no hereda el Bearer de OpenRouter ni interpreta la clave como JWT.
        return RestClient.builder()
                .baseUrl(projectUrl.replaceAll("/+$", "") + "/storage/v1")
                .requestFactory(factory)
                .defaultHeader("apikey", secretKey)
                .build();
    }
}
