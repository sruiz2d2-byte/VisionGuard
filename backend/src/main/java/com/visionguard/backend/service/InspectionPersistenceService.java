package com.visionguard.backend.service;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.AnalysisResult;
import com.visionguard.backend.entity.DefectEntity;
import com.visionguard.backend.entity.InspectionEntity;
import com.visionguard.backend.repository.InspectionRepository;
import com.visionguard.backend.notification.NotificationOutbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class InspectionPersistenceService {
    private final InspectionRepository inspections;
    private final NotificationOutbox notifications;

    public InspectionPersistenceService(InspectionRepository inspections, NotificationOutbox notifications) {
        this.inspections = inspections;
        this.notifications = notifications;
    }

    /** La llamada externa ya terminó al entrar en esta transacción. */
    @Transactional
    public UUID save(String boxId, Instant analyzedAt, AnalysisResult analysis, String aiModel, String imagePath) {
        return save(boxId, analyzedAt, analysis, aiModel, imagePath, ProductType.BOX);
    }

    @Transactional
    public UUID save(String boxId, Instant analyzedAt, AnalysisResult analysis, String aiModel, String imagePath,
                     ProductType productType) {
        java.util.Objects.requireNonNull(productType).validate(analysis);
        var inspection = new InspectionEntity(boxId, analyzedAt, analysis.preliminaryStatus(),
                analysis.estimatedSeverity(), analysis.description(), analysis.recommendations(), aiModel, imagePath, productType);
        for (var defect : analysis.defects()) {
            inspection.addDefect(new DefectEntity(defect.type(), defect.estimatedSeverity(),
                    defect.approximateLocation(), defect.description()));
        }
        // Fuerza los INSERT dentro de la transacción; el proxy confirma antes de devolver el UUID.
        var saved = inspections.saveAndFlush(inspection);
        notifications.enqueue(saved);
        return saved.getId();
    }
}
