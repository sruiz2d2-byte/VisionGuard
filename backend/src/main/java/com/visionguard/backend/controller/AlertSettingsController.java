package com.visionguard.backend.controller;

import com.visionguard.backend.settings.AlertSettings;
import com.visionguard.backend.settings.AlertSettingsService;
import com.visionguard.backend.settings.AlertSettingsUpdate;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/settings/alerts")
public class AlertSettingsController {
    private final AlertSettingsService settings;

    public AlertSettingsController(AlertSettingsService settings) { this.settings = settings; }

    @GetMapping
    public ResponseEntity<AlertSettings> current() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings.current());
    }

    @PutMapping
    public ResponseEntity<AlertSettings> update(@RequestBody AlertSettingsUpdate request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(settings.update(request));
    }
}
