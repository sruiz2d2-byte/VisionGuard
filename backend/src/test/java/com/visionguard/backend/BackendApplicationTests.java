package com.visionguard.backend;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Contexto completo con recursos locales y valores ficticios; nunca carga application.properties.
@SpringBootTest(properties = {
        "spring.config.location=optional:classpath:/isolated-test-config/",
        "spring.datasource.url=jdbc:h2:mem:visionguard-smoke;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=none",
        "visionguard.alerts.enabled=false",
        "visionguard.decisions.poll-delay-ms=86400000",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:inspection-persistence-test.sql",
        "OPENROUTER_API_KEY=unit-test-token",
        "openrouter.api-key=unit-test-token",
        "openrouter.api.key=unit-test-token",
        "openrouter.api.url=https://openrouter.test/api/v1/chat/completions",
        "openrouter.model=openrouter/free",
        "supabase.url=https://supabase.test",
        "supabase.secret-key=unit-test-secret",
        "supabase.storage.bucket=inspection-images"
})
class BackendApplicationTests {

    @Test
    void contextLoads() {
    }

}
