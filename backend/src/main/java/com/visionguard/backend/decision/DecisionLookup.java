package com.visionguard.backend.decision;

import java.time.Instant;

public record DecisionLookup(Availability availability, InspectionDecision decision, Instant serverNow) {
    public enum Availability { REGISTERED, NOT_REQUIRED, NOT_REGISTERED }
}
