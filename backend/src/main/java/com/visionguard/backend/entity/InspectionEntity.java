package com.visionguard.backend.entity;

import com.visionguard.backend.product.ProductType;

import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "inspections", schema = "public")
public class InspectionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    // No es una clave única: una caja puede inspeccionarse varias veces.
    @Column(name = "box_id", nullable = false, length = 255)
    private String boxId;

    @Enumerated(EnumType.STRING)
    @Column(name = "product_type", nullable = false, updatable = false, length = 16)
    private ProductType productType = ProductType.BOX;

    @JdbcTypeCode(SqlTypes.TIMESTAMP_UTC)
    @Column(name = "analyzed_at", nullable = false, columnDefinition = "timestamp with time zone")
    private Instant analyzedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "preliminary_status", nullable = false, length = 30)
    private PreliminaryStatus preliminaryStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "estimated_severity", nullable = false, length = 10)
    private Severity estimatedSeverity;

    @Column(name = "description", nullable = false, columnDefinition = "text")
    private String description;

    // List<String> se serializa como un arreglo JSON, no como texto JSON entrecomillado.
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "recommendations", nullable = false, columnDefinition = "jsonb")
    private List<String> recommendations;

    @Column(name = "image_path", columnDefinition = "text")
    private String imagePath;

    @Column(name = "ai_model", length = 255)
    private String aiModel;

    @OneToMany(mappedBy = "inspection", cascade = CascadeType.ALL,
            orphanRemoval = true, fetch = FetchType.LAZY)
    private List<DefectEntity> defects = new ArrayList<>();

    protected InspectionEntity() { }

    public InspectionEntity(String boxId, Instant analyzedAt, PreliminaryStatus preliminaryStatus,
                            Severity estimatedSeverity, String description, List<String> recommendations,
                            String aiModel, String imagePath) {
        this.boxId = boxId;
        this.analyzedAt = analyzedAt;
        this.preliminaryStatus = preliminaryStatus;
        this.estimatedSeverity = estimatedSeverity;
        this.description = description;
        this.recommendations = new ArrayList<>(recommendations);
        this.aiModel = aiModel;
        this.imagePath = imagePath;
    }

    public InspectionEntity(String boxId, Instant analyzedAt, PreliminaryStatus preliminaryStatus,
                            Severity estimatedSeverity, String description, List<String> recommendations,
                            String aiModel, String imagePath, ProductType productType) {
        this(boxId, analyzedAt, preliminaryStatus, estimatedSeverity, description, recommendations, aiModel, imagePath);
        this.productType = java.util.Objects.requireNonNull(productType);
    }
    public ProductType getProductType() { return productType; }

    /** Mantiene sincronizados ambos lados de la relación antes de guardar por cascada. */
    public void addDefect(DefectEntity defect) {
        if (!productType.defects().contains(defect.getType())) {
            throw new IllegalArgumentException("Defecto incompatible con el producto.");
        }
        if (defect.getInspection() != null && defect.getInspection() != this) {
            throw new IllegalArgumentException("El defecto ya pertenece a otra inspección.");
        }
        if (!defects.contains(defect)) {
            defects.add(defect);
            defect.setInspection(this);
        }
    }

    public void removeDefect(DefectEntity defect) {
        if (defects.remove(defect)) {
            defect.setInspection(null);
        }
    }

    public UUID getId() { return id; }
    public String getBoxId() { return boxId; }
    public Instant getAnalyzedAt() { return analyzedAt; }
    public PreliminaryStatus getPreliminaryStatus() { return preliminaryStatus; }
    public Severity getEstimatedSeverity() { return estimatedSeverity; }
    public String getDescription() { return description; }
    public List<String> getRecommendations() { return Collections.unmodifiableList(recommendations); }
    public String getImagePath() { return imagePath; }
    public String getAiModel() { return aiModel; }
    public List<DefectEntity> getDefects() { return Collections.unmodifiableList(defects); }
}
