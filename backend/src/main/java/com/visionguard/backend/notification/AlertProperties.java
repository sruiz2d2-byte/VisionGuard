package com.visionguard.backend.notification;

import jakarta.mail.internet.InternetAddress;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.net.URI;

@ConfigurationProperties("visionguard.alerts")
public record AlertProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("") String from,
        @DefaultValue("") String to,
        @DefaultValue("VisionGuard") String senderName,
        @DefaultValue("http://localhost:5173") String frontendBaseUrl,
        @DefaultValue("10000") long pollDelayMs,
        @DefaultValue("10") int batchSize,
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("60") long retryDelaySeconds,
        @DefaultValue("600") long leaseSeconds,
        @DefaultValue Smtp smtp) {

    public AlertProperties {
        if (enabled) {
            boolean valid;
            try {
                var base = URI.create(frontendBaseUrl);
                valid = ("http".equals(base.getScheme()) || "https".equals(base.getScheme()))
                        && base.getHost() != null && base.getUserInfo() == null
                        && base.getQuery() == null && base.getFragment() == null
                        // El destinatario se resuelve/valida en AlertSettingsService: la BD prevalece sobre EMAIL_TO.
                        && mailbox(from)
                        && senderName != null && !senderName.isBlank() && !controls(senderName)
                        && smtp != null && smtp.host() != null && !smtp.host().isBlank() && !controls(smtp.host())
                        && smtp.port() > 0 && smtp.port() <= 65535
                        && (!smtp.auth() || (!smtp.username().isBlank() && !smtp.password().isBlank()))
                        && smtp.connectionTimeoutMs() > 0 && smtp.readTimeoutMs() > 0 && smtp.writeTimeoutMs() > 0
                        && pollDelayMs >= 100 && batchSize > 0 && batchSize <= 100
                        && maxAttempts > 0 && maxAttempts <= 10 && retryDelaySeconds > 0 && leaseSeconds >= 60
                        && leaseSeconds * 1000 > (long) smtp.connectionTimeoutMs() + smtp.readTimeoutMs() + smtp.writeTimeoutMs();
            } catch (RuntimeException ex) {
                valid = false;
            }
            // Nunca incorporar valores de configuración ni causas que puedan contener secretos.
            if (!valid) throw new IllegalArgumentException("Configuración de alertas inválida: revisa SMTP, direcciones, URL y tiempos.");
        }
    }

    private static boolean mailbox(String value) {
        try {
            if (value == null || value.isBlank() || controls(value)) return false;
            var addresses = InternetAddress.parse(value, true);
            if (addresses.length != 1 || addresses[0].getPersonal() != null || addresses[0].isGroup()) return false;
            addresses[0].validate();
            return value.equals(addresses[0].getAddress()) && value.contains("@");
        } catch (Exception ex) {
            return false;
        }
    }

    private static boolean controls(String value) { return value.codePoints().anyMatch(Character::isISOControl); }

    public record Smtp(@DefaultValue("") String host, @DefaultValue("587") int port,
                       @DefaultValue("") String username, @DefaultValue("") String password,
                       @DefaultValue("true") boolean auth, @DefaultValue("true") boolean starttls,
                       @DefaultValue("5000") int connectionTimeoutMs,
                       @DefaultValue("10000") int readTimeoutMs, @DefaultValue("10000") int writeTimeoutMs) { }
}
