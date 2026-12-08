package com.visionguard.backend.report;

import com.visionguard.backend.decision.DecisionStatus;
import com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus;
import com.visionguard.backend.dto.AnalysisResult.Severity;
import com.visionguard.backend.dto.DefectDto.Type;
import com.visionguard.backend.product.ProductType;
import com.visionguard.backend.service.InspectionException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.util.UUID;

@Repository
public class ConsolidatedReportRepository {
    // El PDF se construye en memoria: límites explícitos para evitar agotar el servidor.
    public static final int MAX_INSPECTIONS = 10_000;
    public static final int MAX_DEFECTS = 50_000;
    private final NamedParameterJdbcTemplate jdbc;

    public ConsolidatedReportRepository(JdbcTemplate jdbc) { this.jdbc = new NamedParameterJdbcTemplate(jdbc); }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 60)
    public ConsolidatedReportData read(ConsolidatedReportRequest.Selection selection) {
        var params = new MapSqlParameterSource();
        var where = new StringBuilder(" where 1=1");
        if (selection.productType() != null) {
            where.append(" and i.product_type = :product");
            params.addValue("product", selection.productType().name());
        }
        if (selection.fromInclusive() != null) {
            where.append(" and i.analyzed_at >= :from and i.analyzed_at < :to");
            params.addValue("from", Timestamp.from(selection.fromInclusive()));
            params.addValue("to", Timestamp.from(selection.toExclusive()));
        }
        var rows = jdbc.query("""
                select i.id, i.box_id, i.product_type, i.analyzed_at, i.preliminary_status, i.estimated_severity, q.status as decision
                from public.inspections i left join public.inspection_decisions q on q.inspection_id = i.id
                """ + where + " order by i.analyzed_at desc, i.id desc limit " + (MAX_INSPECTIONS + 1), params,
                (rs, index) -> new ConsolidatedReportData.Inspection(rs.getObject("id", UUID.class), rs.getString("box_id"),
                        ProductType.valueOf(rs.getString("product_type")), rs.getTimestamp("analyzed_at").toInstant(),
                        PreliminaryStatus.valueOf(rs.getString("preliminary_status")), Severity.valueOf(rs.getString("estimated_severity")),
                        rs.getString("decision") == null ? null : DecisionStatus.valueOf(rs.getString("decision"))));
        if (rows.size() > MAX_INSPECTIONS) throw limit();
        if (rows.isEmpty()) throw new InspectionException(HttpStatus.NOT_FOUND, "REPORT_NO_INSPECTIONS",
                "No hay inspecciones que coincidan con el producto y el periodo seleccionados.");
        var defects = jdbc.query("""
                select d.inspection_id, i.product_type, d.type from public.defects d
                join public.inspections i on i.id = d.inspection_id
                """ + where + " order by i.analyzed_at desc, i.id desc, d.id asc limit " + (MAX_DEFECTS + 1), params,
                (rs, index) -> new ConsolidatedReportData.Defect(rs.getObject("inspection_id", UUID.class),
                        ProductType.valueOf(rs.getString("product_type")), Type.valueOf(rs.getString("type"))));
        if (defects.size() > MAX_DEFECTS) throw limit();
        return new ConsolidatedReportData(rows, defects);
    }

    private InspectionException limit() {
        return new InspectionException(HttpStatus.UNPROCESSABLE_CONTENT, "REPORT_TOO_LARGE",
                "El reporte supera el límite de 10 000 inspecciones o 50 000 defectos para generar el PDF en memoria. "
                        + "Selecciona un periodo más corto o un solo producto. No se ha generado un reporte parcial.");
    }
}
