package com.visionguard.backend.decision;

public enum DecisionStatus {
    WAITING_NOTIFICATION, PENDING, ACCEPTED, REJECTED, AUTO_REJECTED;

    public boolean isTerminal() {
        return this == ACCEPTED || this == REJECTED || this == AUTO_REJECTED;
    }
}
