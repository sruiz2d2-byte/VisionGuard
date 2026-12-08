package com.visionguard.backend.controller;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.InspectionResponse;
import com.visionguard.backend.service.InspectionService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/inspections")
public class InspectionController {
    private final InspectionService inspections;

    public InspectionController(InspectionService inspections) {
        this.inspections = inspections;
    }

    @PostMapping(value = "/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public InspectionResponse analyze(@RequestParam("boxId") String boxId,
                                      @RequestPart("image") MultipartFile image,
                                      @RequestParam(defaultValue = "BOX") String productType) {
        var product = ProductType.parse(productType);
        return product == ProductType.BOX ? inspections.analyze(boxId, image)
                : inspections.analyze(boxId, image, product);
    }
}
