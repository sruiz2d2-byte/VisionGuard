package com.visionguard.backend.report;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.ZoneId;

@Component
public class ReportSettings {
    private final ZoneId zone;

    public ReportSettings(@Value("${visionguard.reports.zone:America/Mexico_City}") String zone) {
        this.zone = ZoneId.of(zone);
    }

    public ZoneId zone() { return zone; }
}
