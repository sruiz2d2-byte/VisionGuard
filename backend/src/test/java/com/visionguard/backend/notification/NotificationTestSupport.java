package com.visionguard.backend.notification;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.HashMap;
import java.util.Map;

final class NotificationTestSupport {
    static AlertProperties settings(Map<String, Object> overrides) {
        var values = new HashMap<String, Object>(Map.of(
                "visionguard.alerts.enabled", true,
                "visionguard.alerts.from", "alerts@visionguard.test",
                "visionguard.alerts.to", "reviewer@visionguard.test",
                "visionguard.alerts.smtp.host", "smtp.visionguard.test",
                "visionguard.alerts.smtp.username", "test-user",
                "visionguard.alerts.smtp.password", "test-password"));
        overrides.forEach((key, value) -> values.put("visionguard.alerts." + key, value));
        return new Binder(new MapConfigurationPropertySource(values))
                .bind("visionguard.alerts", Bindable.of(AlertProperties.class)).get();
    }

    static AlertProperties settings() { return settings(Map.of()); }
}
