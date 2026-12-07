package com.visionguard.backend.assistant;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.time.Duration;

@Component
@ConfigurationProperties(prefix = "visionguard.assistant")
public class AssistantProperties {
    private int maxQuestionLength = 2000;
    private int maxHistoryMessages = 12;
    private int maxRelatedInspections = 10;
    private int maxChartPoints = 62;
    private int maxRangeDays = 3660;
    private int maxTokens = 2048;
    private Duration readTimeout = Duration.ofSeconds(25);
    private Duration queryTimeout = Duration.ofSeconds(8);
    public int getMaxQuestionLength() { return maxQuestionLength; }
    public void setMaxQuestionLength(int v) { maxQuestionLength = bounded(v, 100, 8000); }
    public int getMaxHistoryMessages() { return maxHistoryMessages; }
    public void setMaxHistoryMessages(int v) { maxHistoryMessages = bounded(v, 0, 20); }
    public int getMaxRelatedInspections() { return maxRelatedInspections; }
    public void setMaxRelatedInspections(int v) { maxRelatedInspections = bounded(v, 1, 20); }
    public int getMaxChartPoints() { return maxChartPoints; }
    public void setMaxChartPoints(int v) { maxChartPoints = bounded(v, 7, 366); }
    public int getMaxRangeDays() { return maxRangeDays; }
    public void setMaxRangeDays(int v) { maxRangeDays = bounded(v, 31, 3660); }
    public int getMaxTokens() { return maxTokens; }
    public void setMaxTokens(int v) { maxTokens = bounded(v, 300, 2500); }
    public Duration getReadTimeout() { return readTimeout; }
    public void setReadTimeout(Duration v) { readTimeout = duration(v, 60); }
    public Duration getQueryTimeout() { return queryTimeout; }
    public void setQueryTimeout(Duration v) { queryTimeout = duration(v, 20); }
    private int bounded(int v, int min, int max) {
        if (v < min || v > max) throw new IllegalArgumentException("Límite del asistente fuera de rango.");
        return v;
    }
    private Duration duration(Duration v, int max) {
        if (v == null || v.toMillis() < 100 || v.compareTo(Duration.ofSeconds(max)) > 0)
            throw new IllegalArgumentException("Tiempo del asistente fuera de rango.");
        return v;
    }
}
