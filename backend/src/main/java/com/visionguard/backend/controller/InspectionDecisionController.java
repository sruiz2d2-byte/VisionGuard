package com.visionguard.backend.controller;

import com.visionguard.backend.decision.DecisionLookup;
import com.visionguard.backend.decision.InspectionDecisionService;
import com.visionguard.backend.service.InspectionQueryParameters;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inspections")
public class InspectionDecisionController {
    private final InspectionDecisionService decisions;

    public InspectionDecisionController(InspectionDecisionService decisions) { this.decisions = decisions; }

    @GetMapping("/{id}/decision")
    public ResponseEntity<DecisionLookup> find(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(decisions.find(InspectionQueryParameters.id(id)));
    }
}
