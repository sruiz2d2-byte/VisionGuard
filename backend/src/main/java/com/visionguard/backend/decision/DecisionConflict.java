package com.visionguard.backend.decision;

import java.time.Instant;

public record DecisionConflict(String code, String message, Instant timestamp, DecisionLookup current) { }
