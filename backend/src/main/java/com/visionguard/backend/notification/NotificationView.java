package com.visionguard.backend.notification;

import java.time.Instant;

/** SENT significa aceptación por SMTP, nunca recepción o lectura. No expone destinatarios ni errores. */
public record NotificationView(NotificationStatus status, Instant sentAt) { }
