package com.visionguard.backend.service;

import com.visionguard.backend.dto.InspectionImage;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class InspectionImageService {
    private final InspectionQueryService queries;
    private final SupabaseStorageService storage;

    public InspectionImageService(InspectionQueryService queries, SupabaseStorageService storage) {
        this.queries = queries;
        this.storage = storage;
    }

    @Transactional(propagation = Propagation.NEVER)
    public InspectionImage download(UUID inspectionId) {
        String path = queries.imagePath(inspectionId);
        // La transacción de lectura del servicio independiente ya terminó.
        return storage.download(path);
    }
}
