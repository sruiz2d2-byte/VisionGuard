package com.visionguard.backend.notification;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import java.util.Map;

import static org.assertj.core.api.Assertions.*;

class AlertConfigurationTest {
    @Test
    void disabledByDefaultWithoutSmtpCredentialsOrSender() {
        new ApplicationContextRunner().withUserConfiguration(AlertConfiguration.class).run(context -> {
            assertThat(context).hasNotFailed().doesNotHaveBean(JavaMailSender.class);
            assertThat(context.getBean(AlertProperties.class).enabled()).isFalse();
        });
        assertThat(NotificationTestSupport.settings(Map.of("enabled", false, "smtp.host", "", "from", "")).enabled()).isFalse();
    }

    @ParameterizedTest
    @CsvSource({"from,invalid", "smtp.host,''", "smtp.port,0",
            "smtp.password,''", "frontend-base-url,javascript:alert(1)", "frontend-base-url,https://user:password@test.example",
            "frontend-base-url,https://test.example/?query=yes", "smtp.read-timeout-ms,0", "lease-seconds,1",
            "max-attempts,0", "batch-size,0", "poll-delay-ms,1"})
    void rejectsInvalidConfigurationOnlyWhenEnabled(String key, String value) {
        assertThatThrownBy(() -> NotificationTestSupport.settings(Map.of(key, value)))
                .hasStackTraceContaining("Configuración de alertas inválida");
    }

    @Test
    void recipientIsResolvedAndValidatedByPersistentSettingsRatherThanSmtpStartup() {
        assertThat(NotificationTestSupport.settings(Map.of("to", "")).enabled()).isTrue();
        assertThat(NotificationTestSupport.settings(Map.of("to", "invalid-fallback")).enabled()).isTrue();
    }

    @Test
    void configuresProviderIndependentSenderWithoutConnecting() {
        new ApplicationContextRunner().withUserConfiguration(AlertConfiguration.class).withPropertyValues(
                "visionguard.alerts.enabled=true", "visionguard.alerts.from=alerts@visionguard.test",
                "visionguard.alerts.to=reviewer@visionguard.test", "visionguard.alerts.smtp.host=smtp.visionguard.test",
                "visionguard.alerts.smtp.username=test-user", "visionguard.alerts.smtp.password=test-password"
        ).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(JavaMailSender.class);
            var sender = (JavaMailSenderImpl) context.getBean(JavaMailSender.class);
            assertThat(sender.getPort()).isEqualTo(587);
            assertThat(sender.getJavaMailProperties()).containsEntry("mail.smtp.starttls.required", "true")
                    .containsEntry("mail.smtp.ssl.checkserveridentity", "true")
                    .containsEntry("mail.smtp.connectiontimeout", "5000").containsEntry("mail.smtp.timeout", "10000")
                    .containsEntry("mail.smtp.writetimeout", "10000").containsEntry("mail.debug", "false");
        });
    }
}
