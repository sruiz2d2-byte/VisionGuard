package com.visionguard.backend.controller;

import com.visionguard.backend.decision.DecisionLookup;
import com.visionguard.backend.decision.InspectionDecisionService;
import com.visionguard.backend.decision.ManualDecisionRequest;
import com.visionguard.backend.decision.DecisionConflict;
import com.visionguard.backend.service.InspectionQueryParameters;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inspections")
public class InspectionDecisionController {
    private final InspectionDecisionService decisions;

    public InspectionDecisionController(InspectionDecisionService decisions) { this.decisions = decisions; }

    @PostMapping("/{id}/decision")
    public ResponseEntity<?> decide(@PathVariable String id, @RequestBody ManualDecisionRequest request) {
        var result = decisions.decide(InspectionQueryParameters.id(id), request.status());
        // El servicio confirmó la transacción antes de convertir el resultado en conflicto HTTP.
        if (result.conflict()) {
            return ResponseEntity.status(409).cacheControl(CacheControl.noStore()).body(new DecisionConflict(
                    "DECISION_CONFLICT", "La decisión no está pendiente o su plazo ya venció.",
                    result.current().serverNow(), result.current()));
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(result.current());
    }

    @GetMapping("/{id}/decision")
    public ResponseEntity<DecisionLookup> find(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(decisions.find(InspectionQueryParameters.id(id)));
    }
}
