package com.visionguard.backend.decision;

/** El conflicto se convierte en HTTP después de confirmar la transacción. */
public record DecisionActionResult(boolean conflict, DecisionLookup current) { }
