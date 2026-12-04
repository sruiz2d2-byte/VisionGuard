package com.visionguard.backend.service;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.UUID;

/** Contrato explícito de filtros: coincidencia exacta, fechas con zona y límites inclusivos. */
public final class InspectionQueryParameters {
    private InspectionQueryParameters() { }

    public static UUID id(String value) {
        if (!value.matches("(?i)[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")) {
            throw invalid("INVALID_INSPECTION_ID", "El identificador debe ser un UUID válido en formato completo.");
        }
        return UUID.fromString(value);
    }

    public static Filter history(int page, int size, String boxId, String status, String severity,
                                  String from, String to) {
        if (page < 0 || size < 1 || size > 100 || (long) page * size > Integer.MAX_VALUE) {
            throw invalid("INVALID_PAGINATION", "page debe ser no negativo y size debe estar entre 1 y 100; el desplazamiento debe caber en un entero.");
        }
        if (boxId != null && (boxId.isBlank() || boxId.length() > 255
                || boxId.codePoints().anyMatch(Character::isISOControl))) {
            throw invalid("INVALID_BOX_ID", "boxId debe contener entre 1 y 255 caracteres y no admite caracteres de control.");
        }
        return new Filter(boxId == null ? null : boxId.strip(), parseEnum(status, PreliminaryStatus.class),
                parseEnum(severity, Severity.class), dates(from, to));
    }

    public static DateRange dates(String from, String to) {
        Instant start = date(from);
        Instant end = date(to);
        if (start != null && end != null && start.isAfter(end)) {
            throw invalid("INVALID_DATE_RANGE", "from debe ser anterior o igual a to.");
        }
        return new DateRange(start, end);
    }

    private static Instant date(String value) {
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ex) {
            throw invalid("INVALID_DATE", "Las fechas deben usar ISO 8601 con hora y zona, por ejemplo 2026-12-03T00:00:00Z.");
        }
    }

    private static <T extends Enum<T>> T parseEnum(String value, Class<T> type) {
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ex) {
            throw invalid("INVALID_FILTER", "El estado o la gravedad no es válido; utiliza los valores enumerados en mayúsculas.");
        }
    }

    private static InspectionException invalid(String code, String message) {
        return new InspectionException(HttpStatus.BAD_REQUEST, code, message);
    }

    public record DateRange(Instant from, Instant to) { }
    public record Filter(String boxId, PreliminaryStatus preliminaryStatus, Severity estimatedSeverity,
                         DateRange dates) { }
}
