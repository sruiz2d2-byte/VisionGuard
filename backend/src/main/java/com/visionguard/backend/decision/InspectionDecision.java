package com.visionguard.backend.decision;

import java.time.Instant;
import java.util.UUID;

public record InspectionDecision(UUID id, UUID inspectionId, UUID notificationId, DecisionStatus status,
                                 int responseTimeoutSeconds, Instant createdAt, Instant startedAt,
                                 Instant deadlineAt, Instant decidedAt) { }
