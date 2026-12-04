package com.visionguard.backend.entity;

import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto.Type;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.UUID;

@Entity
@Table(name = "defects", schema = "public")
public class DefectEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inspection_id", nullable = false)
    private InspectionEntity inspection;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", nullable = false, length = 30)
    private Type type;

    @Enumerated(EnumType.STRING)
    @Column(name = "estimated_severity", nullable = false, length = 10)
    private Severity estimatedSeverity;

    @Column(name = "approximate_location", nullable = false, columnDefinition = "text")
    private String approximateLocation;

    @Column(name = "description", nullable = false, columnDefinition = "text")
    private String description;

    protected DefectEntity() { }

    public DefectEntity(Type type, Severity estimatedSeverity, String approximateLocation, String description) {
        this.type = type;
        this.estimatedSeverity = estimatedSeverity;
        this.approximateLocation = approximateLocation;
        this.description = description;
    }

    // Solo InspectionEntity modifica la relación, para evitar inconsistencias entre ambos lados.
    void setInspection(InspectionEntity inspection) { this.inspection = inspection; }

    public UUID getId() { return id; }
    public InspectionEntity getInspection() { return inspection; }
    public Type getType() { return type; }
    public Severity getEstimatedSeverity() { return estimatedSeverity; }
    public String getApproximateLocation() { return approximateLocation; }
    public String getDescription() { return description; }
}
