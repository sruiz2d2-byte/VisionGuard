package com.visionguard.backend.controller;

import com.visionguard.backend.report.ConsolidatedReportRequest;
import com.visionguard.backend.service.ConsolidatedReportService;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reports")
public class ConsolidatedReportController {
    private final ConsolidatedReportService reports;

    public ConsolidatedReportController(ConsolidatedReportService reports) { this.reports = reports; }

    @PostMapping(value = "/consolidated", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> download(@RequestBody ConsolidatedReportRequest request) {
        var report = reports.generate(request);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).contentLength(report.bytes().length)
                .cacheControl(CacheControl.noStore()).header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(report.filename()).build().toString())
                .body(report.bytes());
    }
}
