package com.visionguard.backend.assistant;

import com.visionguard.backend.product.ProductType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.*;
import static com.visionguard.backend.assistant.AssistantContracts.*;

/** Only constant SELECT templates and bound values. No model-controlled SQL identifiers. */
@Repository
public class AssistantReadRepository {
    // Mirrors NotificationPolicy for historical inspections with no decision cycle.
    static final String DECISION = """
        coalesce(d.status, case when i.preliminary_status in ('DEFECTS_DETECTED','NOT_EVALUABLE')
          or i.estimated_severity = 'UNKNOWN' then 'NOT_REGISTERED' else 'NOT_REQUIRED' end)
        """;
    private static final String BASE = " from public.inspections i left join public.inspection_decisions d on d.inspection_id = i.id ";
    private final NamedParameterJdbcTemplate jdbc;
    private final AssistantProperties limits;
    private final JsonMapper mapper = JsonMapper.builder().build();
    public AssistantReadRepository(DataSource source, AssistantProperties limits) {
        var template = new JdbcTemplate(source);
        template.setQueryTimeout(Math.max(1, (int) limits.getQueryTimeout().toSeconds()));
        template.setMaxRows(Math.max(100, limits.getMaxChartPoints() + 1));
        jdbc = new NamedParameterJdbcTemplate(template);
        this.limits = limits;
    }
    public record Snapshot(Map<String, BigDecimal> metrics, List<Point> statuses, List<Point> severities,
                           List<Point> defects, List<Point> decisions, List<Point> daily,
                           List<RelatedInspection> related) { }
    private record Query(String where, MapSqlParameterSource params) { }

    public Snapshot read(Plan plan, Period period, boolean includeRelated) {
        Query q = filter(plan.filters(), period);
        var values = jdbc.queryForMap("""
            select count(*) as total, count(distinct (i.product_type || ':' || i.box_id)) as boxes,
              coalesce(sum(case when i.preliminary_status='DEFECTS_DETECTED' then 1 else 0 end),0) as damaged,
              coalesce(sum(case when i.preliminary_status<>'NOT_EVALUABLE' then 1 else 0 end),0) as evaluable,
              coalesce(sum(case when i.preliminary_status='NOT_EVALUABLE' then 1 else 0 end),0) as unevaluable,
              coalesce(sum(case when i.estimated_severity='HIGH' then 1 else 0 end),0) as high,
              coalesce(sum(case when d.status='PENDING' then 1 else 0 end),0) as pending,
              coalesce(sum(case when d.status='AUTO_REJECTED' then 1 else 0 end),0) as autorejected,
              coalesce(sum(case when d.status='PENDING' and d.deadline_at <= current_timestamp then 1 else 0 end),0) as expired
            """ + BASE + q.where(), q.params());
        var metrics = new LinkedHashMap<String, BigDecimal>();
        for (var pair : Map.of("totalInspections", "total", "distinctBoxes", "boxes", "defectiveInspections", "damaged",
                "evaluableInspections", "evaluable", "notEvaluable", "unevaluable", "highSeverity", "high",
                "pendingDecisions", "pending", "autoRejected", "autorejected", "expiredDecisions", "expired").entrySet()) {
            metrics.put(pair.getKey(), new BigDecimal(values.get(pair.getValue()).toString()));
        }
        if (metrics.get("evaluableInspections").signum() > 0) metrics.put("defectivePercentage",
                metrics.get("defectiveInspections").multiply(BigDecimal.valueOf(100))
                        .divide(metrics.get("evaluableInspections"), 2, RoundingMode.HALF_UP));
        var defects = grouped("df.type", " join public.defects df on df.inspection_id=i.id ", q, defectMatch(plan.filters()));
        metrics.put("totalDefects", BigDecimal.valueOf(defects.stream().mapToLong(Point::value).sum()));
        if (plan.intent() == Intent.PRODUCT_COMPARISON) {
            for (var product : ProductType.values()) {
                var f = plan.filters();
                var scoped = new Filters(f.boxId(), f.inspectionId(), f.status(), f.severity(), f.defectType(), f.defectSeverity(), f.decisions(), f.expired(), product);
                var counts = grouped("i.preliminary_status", "", filter(scoped, period), "");
                long total = counts.stream().mapToLong(Point::value).sum();
                long evaluable = counts.stream().filter(c -> !c.key().equals("NOT_EVALUABLE")).mapToLong(Point::value).sum();
                long damaged = counts.stream().filter(c -> c.key().equals("DEFECTS_DETECTED")).mapToLong(Point::value).sum();
                metrics.put("product_" + product.name(), BigDecimal.valueOf(total));
                metrics.put("defective_" + product.name(), BigDecimal.valueOf(damaged));
                if (evaluable > 0) metrics.put("percentage_" + product.name(), BigDecimal.valueOf(damaged * 100).divide(BigDecimal.valueOf(evaluable), 2, RoundingMode.HALF_UP));
            }
        }
        List<Point> daily = List.of();
        if (plan.presentation() == Presentation.TREND && period.from() != null && java.time.temporal.ChronoUnit.DAYS.between(
                period.from().atZone(AssistantPeriods.ZONE).toLocalDate(),
                period.toExclusive().atZone(AssistantPeriods.ZONE).toLocalDate()) < limits.getMaxChartPoints()) {
            daily = grouped("cast(i.analyzed_at at time zone 'America/Mexico_City' as date)", "", q, "");
        }
        return new Snapshot(Collections.unmodifiableMap(metrics), plan.intent() == Intent.INSPECTION_STATUS_BREAKDOWN ? grouped("i.preliminary_status", "", q, "") : List.of(),
                plan.intent() == Intent.SEVERITY_BREAKDOWN ? grouped("i.estimated_severity", "", q, "") : List.of(), defects,
                plan.intent().name().startsWith("DECISION") || plan.intent() == Intent.QUALITY_OVERVIEW ? grouped(DECISION, "", q, "") : List.of(), daily,
                includeRelated ? related(q, plan.limit()) : List.of());
    }
    private List<Point> grouped(String column, String join, Query q, String extra) {
        // column/join/extra are exclusively backend constants; values remain JDBC parameters.
        return jdbc.query("select " + column + " as bucket, count(*) as total" + BASE + join + q.where() + extra
                + " group by " + column + " order by " + column, q.params(),
                (rs, row) -> new Point(rs.getString("bucket"), rs.getString("bucket"), rs.getLong("total")));
    }
    private String defectMatch(Filters f) {
        return (f.defectType() == null ? "" : " and df.type=:defectType")
                + (f.defectSeverity() == null ? "" : " and df.estimated_severity=:defectSeverity");
    }
    private Query filter(Filters f, Period period) {
        var p = new MapSqlParameterSource();
        var where = new StringBuilder(" where i.analyzed_at < :until");
        p.addValue("until", OffsetDateTime.ofInstant(period.toExclusive(), ZoneOffset.UTC));
        if (period.from() != null) {
            where.append(" and i.analyzed_at >= :since");
            p.addValue("since", OffsetDateTime.ofInstant(period.from(), ZoneOffset.UTC));
        }
        if (f.productType() != null) { where.append(" and i.product_type=:productType"); p.addValue("productType", f.productType().name()); }
        if (f.boxId() != null) { where.append(" and i.box_id=:boxId"); p.addValue("boxId", f.boxId()); }
        if (f.inspectionId() != null) { where.append(" and i.id=:id"); p.addValue("id", f.inspectionId()); }
        if (f.status() != null) { where.append(" and i.preliminary_status=:status"); p.addValue("status", f.status().name()); }
        if (f.severity() != null) { where.append(" and i.estimated_severity=:severity"); p.addValue("severity", f.severity().name()); }
        if (f.defectType() != null || f.defectSeverity() != null) {
            where.append(" and exists(select 1 from public.defects df where df.inspection_id=i.id")
                    .append(defectMatch(f)).append(")");
            if (f.defectType() != null) p.addValue("defectType", f.defectType().name());
            if (f.defectSeverity() != null) p.addValue("defectSeverity", f.defectSeverity().name());
        }
        if (!f.decisions().isEmpty()) {
            where.append(" and ").append(DECISION).append(" in (:decisions)");
            p.addValue("decisions", f.decisions().stream().map(Enum::name).toList());
        }
        if (Boolean.TRUE.equals(f.expired())) where.append(" and d.status='PENDING' and d.deadline_at<=current_timestamp");
        if (Boolean.FALSE.equals(f.expired())) where.append(" and d.status='PENDING' and d.deadline_at>current_timestamp");
        return new Query(where.toString(), p);
    }
    private List<RelatedInspection> related(Query q, int limit) {
        q.params().addValue("maxRows", limit);
        var rows = jdbc.query("select i.id, i.box_id, i.product_type, i.analyzed_at, i.preliminary_status, i.estimated_severity, "
                + "substring(i.description,1,800) as description, i.recommendations, " + DECISION + " as decision"
                + BASE + q.where() + " order by i.analyzed_at desc, i.id desc limit :maxRows", q.params(),
                (rs, row) -> new RelatedInspection(rs.getObject("id", UUID.class), rs.getString("box_id"),
                        rs.getObject("analyzed_at", OffsetDateTime.class).toInstant(),
                        com.visionguard.backend.dto.AnalysisResult.PreliminaryStatus.valueOf(rs.getString("preliminary_status")),
                        com.visionguard.backend.dto.AnalysisResult.Severity.valueOf(rs.getString("estimated_severity")),
                        Decision.valueOf(rs.getString("decision")), List.of(), rs.getString("description"),
                        recommendations(rs.getString("recommendations")), ProductType.valueOf(rs.getString("product_type"))));
        if (rows.isEmpty()) return rows;
        var types = new HashMap<UUID, List<com.visionguard.backend.dto.DefectDto.Type>>();
        jdbc.query("select distinct inspection_id, type from public.defects where inspection_id in (:ids)",
                Map.of("ids", rows.stream().map(RelatedInspection::inspectionId).toList()), rs -> {
                    types.computeIfAbsent(rs.getObject("inspection_id", UUID.class), k -> new ArrayList<>())
                            .add(com.visionguard.backend.dto.DefectDto.Type.valueOf(rs.getString("type")));
                });
        return rows.stream().map(r -> new RelatedInspection(r.inspectionId(), r.boxId(), r.analyzedAt(),
                r.preliminaryStatus(), r.estimatedSeverity(), r.decision(), List.copyOf(types.getOrDefault(r.inspectionId(), List.of())),
                r.description(), r.recommendations(), r.productType())).toList();
    }
    private List<String> recommendations(String json) {
        if (json == null || json.length() > 12000) return List.of();
        var node = mapper.readTree(json);
        if (node.isString()) node = mapper.readTree(node.asString()); // H2 JSON fixtures.
        if (!node.isArray()) return List.of();
        var result = new ArrayList<String>();
        for (var item : node) if (item.isString() && result.size() < 3)
            result.add(item.asString().substring(0, Math.min(500, item.asString().length())));
        return List.copyOf(result);
    }
}
