package com.visionguard.backend.service;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.InspectionResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

@Service
public class InspectionService {
    private static final Logger LOGGER = LoggerFactory.getLogger(InspectionService.class);
    private final ImageValidationService images;
    private final OpenRouterService openRouter;
    private final Clock clock;
    private final InspectionPersistenceService persistence;
    private final SupabaseStorageService storage;

    public InspectionService(ImageValidationService images, OpenRouterService openRouter, Clock clock,
                             InspectionPersistenceService persistence, SupabaseStorageService storage) {
        this.images = images;
        this.openRouter = openRouter;
        this.clock = clock;
        this.persistence = persistence;
        this.storage = storage;
    }

    @Transactional(propagation = Propagation.NEVER)
    public InspectionResponse analyze(String boxId, MultipartFile image) {
        return analyze(boxId, image, ProductType.BOX);
    }

    @Transactional(propagation = Propagation.NEVER)
    public InspectionResponse analyze(String boxId, MultipartFile image, ProductType productType) {
        java.util.Objects.requireNonNull(productType);
        if (boxId == null || boxId.isBlank() || boxId.length() > 100
                || boxId.codePoints().anyMatch(Character::isISOControl)) {
            throw new InspectionException(HttpStatus.BAD_REQUEST, "INVALID_BOX_ID",
                    "boxId es obligatorio, admite hasta 100 caracteres y no admite caracteres de control.");
        }
        var validatedImage = images.validate(image);
        var result = productType == ProductType.BOX ? openRouter.analyze(validatedImage)
                : openRouter.analyze(validatedImage, productType);
        var analysis = result.analysis();
        productType.validate(analysis);
        var analyzedAt = Instant.now(clock);
        var imagePath = storage.upload(validatedImage);
        UUID inspectionId;
        try {
            // Incluye errores del INSERT y de la confirmación de la transacción del servicio independiente.
            inspectionId = productType == ProductType.BOX
                    ? persistence.save(boxId.strip(), analyzedAt, analysis, result.aiModel(), imagePath)
                    : persistence.save(boxId.strip(), analyzedAt, analysis, result.aiModel(), imagePath, productType);
        } catch (RuntimeException ex) {
            // El proxy transaccional ya revirtió/cerró la transacción antes de intentar la compensación.
            try {
                storage.delete(imagePath);
            } catch (RuntimeException cleanupFailure) {
                // No se registra el mensaje, la causa, el cuerpo HTTP ni el objeto de la excepción.
                LOGGER.error("STORAGE_CLEANUP_FAILED imagePath={} errorType={}",
                        imagePath, cleanupFailure.getClass().getSimpleName());
            }
            throw new InspectionException(HttpStatus.SERVICE_UNAVAILABLE, "INSPECTION_PERSISTENCE_ERROR",
                    "No se pudo confirmar el guardado de la inspección. Inténtalo más tarde.");
        }
        return new InspectionResponse(inspectionId, boxId.strip(), analyzedAt, analysis.preliminaryStatus(),
                analysis.defects(), analysis.estimatedSeverity(), analysis.description(), analysis.recommendations(), imagePath, productType);
    }
}
