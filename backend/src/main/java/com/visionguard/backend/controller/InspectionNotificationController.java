package com.visionguard.backend.controller;

import com.visionguard.backend.notification.NotificationOutbox;
import com.visionguard.backend.notification.NotificationView;
import com.visionguard.backend.service.InspectionQueryParameters;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/inspections")
public class InspectionNotificationController {
    private final NotificationOutbox notifications;

    public InspectionNotificationController(NotificationOutbox notifications) { this.notifications = notifications; }

    @GetMapping("/{id}/notification")
    public ResponseEntity<NotificationView> status(@PathVariable String id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(notifications.status(InspectionQueryParameters.id(id)));
    }
}
