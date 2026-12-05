package com.visionguard.backend.notification;

import java.util.UUID;

public record NotificationClaim(UUID id, UUID inspectionId, String recipient, UUID token, int attempts) { }
