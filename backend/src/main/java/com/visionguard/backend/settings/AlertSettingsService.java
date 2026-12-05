package com.visionguard.backend.settings;

import com.visionguard.backend.notification.AlertProperties;
import com.visionguard.backend.service.InspectionException;
import jakarta.mail.internet.InternetAddress;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.Set;

@Service
public class AlertSettingsService {
    private static final Set<Integer> TIMEOUTS = Set.of(60, 300, 1800, 3600, 86400, 259200);
    private final JdbcTemplate jdbc;
    private final AlertProperties defaults;
    private final Clock clock;

    public AlertSettingsService(JdbcTemplate jdbc, AlertProperties defaults, Clock clock) {
        this.jdbc = jdbc;
        this.defaults = defaults;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public AlertSettings current() {
        var result = jdbc.query("select recipient, response_timeout_seconds from public.alert_settings where id = 1",
                (rs, row) -> new AlertSettings(rs.getString(1), rs.getInt(2)));
        return result.isEmpty() ? new AlertSettings(defaults.to(), 60) : result.getFirst();
    }

    /** Una única lectura captura destinatario y plazo coherentes para la nueva inspección. */
    @Transactional(readOnly = true)
    public AlertSettings forNewInspection() {
        var settings = current();
        if (!validRecipient(settings.recipient()) || !TIMEOUTS.contains(settings.responseTimeoutSeconds())) {
            throw new InspectionException(HttpStatus.SERVICE_UNAVAILABLE, "ALERT_SETTINGS_NOT_CONFIGURED",
                    "Configura un destinatario válido antes de crear alertas automáticas.");
        }
        return settings;
    }

    @Transactional
    public AlertSettings update(AlertSettingsUpdate request) {
        int timeout;
        try {
            timeout = request.responseTimeoutSeconds().intValueExact();
        } catch (ArithmeticException | NullPointerException ex) {
            throw invalid();
        }
        String recipient = request.recipient() == null ? null : request.recipient().strip();
        if (!validRecipient(recipient) || !TIMEOUTS.contains(timeout)) throw invalid();
        var now = Timestamp.from(clock.instant());
        // Seguro también para dos primeros PUT concurrentes; no hay un singleton ficticio en la migración.
        jdbc.update("""
                insert into public.alert_settings (id, recipient, response_timeout_seconds, updated_at)
                values (1, ?, ?, ?) on conflict do nothing
                """, recipient, timeout, now);
        jdbc.update("""
                update public.alert_settings set recipient = ?, response_timeout_seconds = ?, updated_at = ? where id = 1
                """, recipient, timeout, now);
        return new AlertSettings(recipient, timeout);
    }

    private static boolean validRecipient(String value) {
        try {
            if (value == null || value.isBlank() || value.length() > 320
                    || value.codePoints().anyMatch(Character::isISOControl)) return false;
            var addresses = InternetAddress.parse(value, true);
            if (addresses.length != 1 || addresses[0].getPersonal() != null || addresses[0].isGroup()) return false;
            addresses[0].validate();
            return value.equals(addresses[0].getAddress()) && value.contains("@");
        } catch (Exception ex) {
            return false;
        }
    }

    private static InspectionException invalid() {
        return new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_ALERT_SETTINGS",
                "Indica un único correo válido y un plazo de 60, 300, 1800, 3600, 86400 o 259200 segundos.");
    }
}
