package com.visionguard.backend.report;

import com.visionguard.backend.product.ProductType;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public record ConsolidatedReportRequest(ProductType productType, Period period, LocalDate from, LocalDate to,
                                        Boolean includeCharts, Boolean includeDetails) {
    public static final ZoneId ZONE = ZoneId.of("America/Mexico_City");
    public enum Period { ALL, LAST_30_DAYS, CUSTOM }

    public Selection selection(Instant now) {
        if (period == null) throw invalid("Selecciona el periodo del reporte.");
        if (period != Period.CUSTOM && (from != null || to != null))
            throw invalid("Las fechas solo se admiten en el rango personalizado.");
        LocalDate start = null;
        LocalDate end = null;
        switch (period) {
            case ALL -> { }
            case LAST_30_DAYS -> {
                end = now.atZone(ZONE).toLocalDate();
                start = end.minusDays(29); // Hoy y los 29 días anteriores, completos en México.
            }
            case CUSTOM -> {
                if (from == null || to == null) throw invalid("Indica la fecha inicial y la fecha final.");
                if (from.isAfter(to)) throw invalid("La fecha inicial debe ser anterior o igual a la fecha final.");
                start = from;
                end = to;
            }
        }
        // Límites de calendario compatibles con los campos HTML y la presentación del informe.
        if (start != null && (start.getYear() < 1 || end.getYear() > 9999))
            throw invalid("Las fechas deben estar entre los años 0001 y 9999.");
        return new Selection(productType, period, start, end,
                start == null ? null : start.atStartOfDay(ZONE).toInstant(),
                end == null ? null : end.plusDays(1).atStartOfDay(ZONE).toInstant(),
                includeCharts == null || includeCharts, includeDetails == null || includeDetails);
    }

    private InspectionException invalid(String message) {
        return new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_REPORT_FILTERS", message);
    }

    public record Selection(ProductType productType, Period period, LocalDate from, LocalDate to,
                            Instant fromInclusive, Instant toExclusive, boolean includeCharts, boolean includeDetails) { }
}
