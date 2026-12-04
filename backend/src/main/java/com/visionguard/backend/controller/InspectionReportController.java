package com.visionguard.backend.controller;

import com.visionguard.backend.service.InspectionQueryParameters;
import com.visionguard.backend.service.InspectionReportService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/inspections")
public class InspectionReportController {
    private final InspectionReportService reports;

    public InspectionReportController(InspectionReportService reports) { this.reports = reports; }

    @GetMapping("/{id}/report")
    public ResponseEntity<byte[]> download(@PathVariable String id) {
        var report = reports.generate(InspectionQueryParameters.id(id));
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(report.bytes().length)
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(report.filename()).build().toString())
                .body(report.bytes());
    }
}
