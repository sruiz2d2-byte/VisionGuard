package com.visionguard.backend.decision;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class DecisionScheduler {
    private static final Logger LOG = LoggerFactory.getLogger(DecisionScheduler.class);
    private final InspectionDecisionService decisions;
    private final DecisionProcessingProperties settings;

    public DecisionScheduler(InspectionDecisionService decisions, DecisionProcessingProperties settings) {
        this.decisions = decisions;
        this.settings = settings;
    }

    @Scheduled(fixedDelayString = "${visionguard.decisions.poll-delay-ms:1000}",
            initialDelayString = "${visionguard.decisions.poll-delay-ms:1000}", scheduler = "decisionTaskScheduler")
    @Transactional(propagation = Propagation.NEVER)
    public void process() {
        try {
            decisions.recoverSent(settings.batchSize());
        } catch (RuntimeException ex) {
            LOG.error("DECISION_RECOVERY_FAILED");
        }
        try {
            decisions.expirePending(settings.batchSize());
        } catch (RuntimeException ex) {
            LOG.error("DECISION_EXPIRATION_FAILED");
        }
    }
}
