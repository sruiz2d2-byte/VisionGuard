package com.visionguard.backend.decision;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("visionguard.decisions")
public record DecisionProcessingProperties(@DefaultValue("1000") long pollDelayMs, @DefaultValue("100") int batchSize) {
    public DecisionProcessingProperties {
        if (pollDelayMs < 100 || batchSize < 1 || batchSize > 1000) {
            throw new IllegalArgumentException("Configuración de procesamiento de decisiones inválida.");
        }
    }
}
