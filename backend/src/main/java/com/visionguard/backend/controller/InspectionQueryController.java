package com.visionguard.backend.controller;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.*;
import com.visionguard.backend.service.InspectionImageService;
import com.visionguard.backend.service.InspectionQueryParameters;
import com.visionguard.backend.service.InspectionQueryService;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/** Prototipo local; estos endpoints todavía no incorporan autenticación ni autorización. */
@RestController
@RequestMapping("/api/inspections")
public class InspectionQueryController {
    private final InspectionQueryService queries;
    private final InspectionImageService images;

    public InspectionQueryController(InspectionQueryService queries, InspectionImageService images) {
        this.queries = queries;
        this.images = images;
    }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public InspectionPageResponse history(@RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         @RequestParam(required = false) String boxId,
                                         @RequestParam(required = false) String preliminaryStatus,
                                         @RequestParam(required = false) String estimatedSeverity,
                                         @RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @RequestParam(required = false) String productType) {
        ProductType.parse(productType);
        return productType == null ? queries.history(page, size, boxId, preliminaryStatus, estimatedSeverity, from, to)
                : queries.history(page, size, boxId, preliminaryStatus, estimatedSeverity, from, to, productType);
    }

    @GetMapping(value = "/stats", produces = MediaType.APPLICATION_JSON_VALUE)
    public InspectionStatsResponse stats(@RequestParam(required = false) String from,
                                         @RequestParam(required = false) String to,
                                         @RequestParam(required = false) String productType) {
        ProductType.parse(productType);
        return productType == null ? queries.stats(from, to) : queries.stats(from, to, productType);
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public InspectionDetail detail(@PathVariable String id) {
        return queries.detail(InspectionQueryParameters.id(id));
    }

    @GetMapping("/{id}/image")
    public ResponseEntity<byte[]> image(@PathVariable String id) {
        var image = images.download(InspectionQueryParameters.id(id));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(image.contentType()))
                .contentLength(image.bytes().length).cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff").body(image.bytes());
    }
}
