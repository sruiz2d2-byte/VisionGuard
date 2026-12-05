package com.visionguard.backend.decision;

public record DecisionLookup(Availability availability, InspectionDecision decision) {
    public enum Availability { REGISTERED, NOT_REQUIRED, NOT_REGISTERED }
}
