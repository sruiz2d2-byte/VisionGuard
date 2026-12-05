package com.visionguard.backend.notification;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import org.springframework.stereotype.Component;

@Component
public class NotificationPolicy {
    public boolean requiresAlert(PreliminaryStatus status, Severity severity) {
        return status == PreliminaryStatus.DEFECTS_DETECTED || status == PreliminaryStatus.NOT_EVALUABLE
                || severity == Severity.UNKNOWN;
    }
}
