package com.visionguard.backend.assistant;

import com.visionguard.backend.product.ProductType;

import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import static com.visionguard.backend.assistant.AssistantContracts.*;

/** Deterministic explanation layer: every number and record comes from the read snapshot.
 * A future documentary source can complement this layer without acquiring database tools. */
@Service
public class AssistantAnswerService {
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("NO_VISIBLE_DEFECTS", "Sin defectos visibles"), Map.entry("DEFECTS_DETECTED", "Con defectos"),
            Map.entry("NOT_EVALUABLE", "No evaluable"), Map.entry("NONE", "Sin gravedad"), Map.entry("LOW", "Baja"),
            Map.entry("MEDIUM", "Media"), Map.entry("HIGH", "Alta"), Map.entry("UNKNOWN", "No determinada"),
            Map.entry("DENT", "Abolladura"), Map.entry("TEAR", "Rotura"), Map.entry("DEFORMATION", "Deformación"),
            Map.entry("OPEN_PACKAGING", "Embalaje abierto"), Map.entry("LABEL_ISSUE", "Problema de etiqueta"),
            Map.entry("INSULATION_DAMAGE", "Aislamiento dañado"), Map.entry("EXPOSED_WIRES", "Conductores expuestos"),
            Map.entry("CONNECTOR_DAMAGE", "Conector dañado"), Map.entry("STRAIN_RELIEF_DAMAGE", "Unión cable-conector dañada"),
            Map.entry("VISIBLE_CORROSION", "Corrosión visible"), Map.entry("CABLE_CUT", "Cable cortado"),
            Map.entry("WAITING_NOTIFICATION", "Esperando notificación"), Map.entry("PENDING", "Pendiente de decisión"),
            Map.entry("ACCEPTED", "Aceptada"), Map.entry("REJECTED", "Rechazada manualmente"),
            Map.entry("AUTO_REJECTED", "Rechazada automáticamente"), Map.entry("NOT_REQUIRED", "No requiere decisión"),
            Map.entry("NOT_REGISTERED", "Sin ciclo registrado"));
    private static final Map<String, String> METRICS = Map.ofEntries(
            Map.entry("totalInspections", "Inspecciones"), Map.entry("distinctBoxes", "Identificadores de producto distintos"),
            Map.entry("defectiveInspections", "Inspecciones con defectos"), Map.entry("evaluableInspections", "Inspecciones evaluables"),
            Map.entry("notEvaluable", "No evaluables"), Map.entry("highSeverity", "Gravedad alta"),
            Map.entry("pendingDecisions", "Decisiones pendientes"), Map.entry("autoRejected", "Rechazos automáticos"),
            Map.entry("expiredDecisions", "Plazos pendientes vencidos"), Map.entry("totalDefects", "Defectos individuales"),
            Map.entry("defectivePercentage", "Inspecciones con defectos / evaluables"));
    private static final Map<String, String> ADVICE = Map.of(
            "DENT", "Revisar la manipulación y la protección de esquinas durante el transporte.",
            "TEAR", "Revisar puntos de roce, bordes cortantes y prácticas de manipulación del cartón.",
            "DEFORMATION", "Revisar el apilamiento, las cargas y la resistencia del embalaje.",
            "OPEN_PACKAGING", "Revisar el cierre de solapas y la aplicación del sellado.",
            "LABEL_ISSUE", "Revisar la colocación, adherencia y legibilidad de las etiquetas.");
    private final Clock clock;
    public AssistantAnswerService(Clock clock) { this.clock = clock; }

    /** Compact hybrid prose from the same validated read snapshot and structured metrics. */
    public Response explainHybrid(Plan p, AssistantDataService.Data data) {
        var result=explain(p,data);
        var m=data.current().metrics();
        String answer;
        if (m.get("totalInspections").signum()==0) {
            answer="No se encontraron inspecciones con los filtros y el periodo consultados (0 registros).";
        } else {
            String defect=p.filters().defectType()==null?"":" con "+switch(p.filters().defectType()) {
                case TEAR -> "roturas";
                case DENT -> "abolladuras";
                case DEFORMATION -> "deformaciones";
                case OPEN_PACKAGING -> "embalaje abierto";
                case LABEL_ISSUE -> "problemas de etiqueta";
                default -> LABELS.get(p.filters().defectType().name());
            };
            answer="En el periodo consultado se registraron "+number(m.get("totalInspections"))+" inspecciones"+defect
                    +", correspondientes a "+number(m.get("distinctBoxes"))+" identificadores de producto distintos y "
                    +number(m.get("totalDefects"))+" hallazgos individuales"
                    +(p.filters().defectType()!=null || p.filters().defectSeverity()!=null?" que coinciden con los filtros de defecto":"")+".";
        }
        answer = answer + " Alcance: " + (p.filters().productType() == null ? "ambos productos." : p.filters().productType().label() + ".");
        return new Response(answer,result.intent(),result.visualization(),result.metrics(),result.relatedInspections(),result.appliedFilters(),
                result.period(),result.context(),result.warnings(),result.comparison(),result.generatedAt());
    }

    public Response explain(Plan p, AssistantDataService.Data data) {
        var s = data.current();
        var m = s.metrics();
        var warnings = new ArrayList<String>();
        var answer = new StringBuilder();
        long total = m.get("totalInspections").longValueExact();
        if (total == 0) answer.append("No se encontraron inspecciones con los filtros y el periodo consultados. Todavía no hay información suficiente para extraer conclusiones.");
        else {
            if (p.intent() == Intent.DEFECT_COUNT) {
                answer.append("Se contabilizaron ").append(number(m.get("totalDefects"))).append(" defectos individuales");
                if (p.filters().defectType() != null || p.filters().defectSeverity() != null)
                    answer.append(" que coinciden con los filtros de defecto");
                answer.append(" en ").append(number(m.get("totalInspections"))).append(" inspecciones de ")
                        .append(number(m.get("distinctBoxes"))).append(" identificadores de producto distintos. ");
            } else answer.append("Se registraron ").append(number(m.get("totalInspections"))).append(" inspecciones de ")
                    .append(number(m.get("distinctBoxes"))).append(" identificadores de producto distintos. ");
            if (p.intent() == Intent.DEFECT_TYPE_BREAKDOWN || p.intent() == Intent.DEFECT_SEARCH) {
                answer.append("Se contabilizaron ").append(number(m.get("totalDefects"))).append(" defectos individuales en estas inspecciones");
                if (p.filters().defectType() != null || p.filters().defectSeverity() != null)
                    answer.append(" (solo hallazgos que coinciden con el tipo y la gravedad de defecto solicitados)");
                answer.append(". ");
            } else if (p.intent().name().startsWith("DECISION")) {
                answer.append("Estados de decisión: ").append(describe(s.decisions())).append(". ");
                answer.append("Plazos pendientes vencidos: ").append(number(m.get("expiredDecisions"))).append(". ");
            } else if (p.intent() != Intent.DEFECT_COUNT) {
                answer.append(number(m.get("defectiveInspections"))).append(" inspecciones presentaron defectos. ");
                if (m.containsKey("defectivePercentage")) answer.append("Representan el ").append(number(m.get("defectivePercentage")))
                        .append(" % de ").append(number(m.get("evaluableInspections"))).append(" inspecciones evaluables; se excluye NOT_EVALUABLE del denominador. ");
                else answer.append("No hay inspecciones evaluables para calcular el porcentaje. ");
            }
            if (!s.related().isEmpty()) answer.append("Se muestran ").append(s.related().size()).append(" registros, ordenados del más reciente al más antiguo. ");
            if (p.intent() != Intent.PRODUCT_COMPARISON && s.defects().stream().anyMatch(point -> point.value() > 0)) {
                long max = s.defects().stream().mapToLong(Point::value).max().orElse(0);
                var leaders = s.defects().stream().filter(point -> point.value() == max).toList();
                answer.append("Defecto(s) predominante(s): ").append(describe(leaders)).append(" hallazgos individuales. ");
            }
        }
        if (m.get("evaluableInspections").signum() == 0) warnings.add("El porcentaje de defectos no está disponible sin inspecciones evaluables; no se representa como 0 %.");
        if (p.filters().defectType() != null || p.filters().defectSeverity() != null)
            warnings.add("El total de inspecciones cuenta registros que contienen al menos un hallazgo coincidente; los defectos individuales pueden ser varios en una misma inspección.");
        if (p.intent().name().startsWith("DECISION") || p.intent() == Intent.QUALITY_OVERVIEW)
            warnings.add("Las decisiones se filtran por la fecha de inspección. WAITING_NOTIFICATION no tiene plazo activo; NOT_REGISTERED no equivale a aceptada. Los vencimientos se calculan con el reloj de PostgreSQL.");
        if (!s.related().isEmpty() && total > s.related().size()) warnings.add("Resultados limitados a " + s.related().size() + " de " + total + " inspecciones; acota los filtros para ver otros registros.");
        Comparison comparison = comparison(data, warnings, answer);
        if (p.presentation() == Presentation.RECOMMENDATIONS) {
            if (s.defects().isEmpty()) warnings.add("Sin defectos registrados no se pueden formular recomendaciones específicas basadas en estos datos.");
            else {
                answer.append("\n\nInterpretación: los tipos más frecuentes merecen revisión; estos datos no prueban una causa.\nRecomendaciones orientativas: ");
                s.defects().stream().sorted(Comparator.comparingLong(Point::value).reversed()).limit(3)
                        .forEach(point -> answer.append(LABELS.get(point.key())).append(": ").append(ADVICE.getOrDefault(point.key(), "Revisar visualmente el cable y sus conectores; separar para evaluación humana. Una foto no verifica funcionamiento eléctrico.")).append(" "));
                answer.append("No constituyen políticas oficiales, normas ni certificaciones.");
            }
        }
        if (p.intent() == Intent.PRODUCT_COMPARISON) {
            answer.append("\nComparación por producto en el mismo periodo: ");
            for (var product : ProductType.values()) {
                answer.append(product.label()).append(": ").append(number(m.get("product_" + product.name())))
                        .append(" inspecciones, ").append(number(m.get("defective_" + product.name()))).append(" con defectos; ");
                var percentage = m.get("percentage_" + product.name());
                answer.append(percentage == null ? "porcentaje no disponible sin evaluables" : number(percentage) + " % de evaluables").append(". ");
            }
        }
        Visualization chart = chart(p, s, warnings);
        var metrics = new ArrayList<Metric>();
        for (String key : List.of("totalInspections", "distinctBoxes", "defectiveInspections", "evaluableInspections", "totalDefects",
                "defectivePercentage", "notEvaluable", "highSeverity", "pendingDecisions", "autoRejected", "expiredDecisions")) {
            if (m.containsKey(key)) metrics.add(new Metric(key, METRICS.get(key), m.get(key), key.endsWith("Percentage") ? "%" : "count"));
        }
        answer.append("\nAlcance: ").append(p.filters().productType() == null
                ? "ambos productos (cajas de cartón y cables USB)." : p.filters().productType().label() + ".");
        return new Response(answer.toString().strip(), p.intent(), chart, metrics, s.related(), p.filters(), data.period(),
                new Context(1, p), List.copyOf(warnings), comparison, clock.instant());
    }
    private Comparison comparison(AssistantDataService.Data data, List<String> warnings, StringBuilder answer) {
        if (data.previous() == null) return null;
        if (!java.time.Duration.between(data.period().from(), data.period().toExclusive()).equals(
                java.time.Duration.between(data.previousPeriod().from(), data.previousPeriod().toExclusive())))
            warnings.add("El mes anterior es más corto: la comparación se limita a su duración real. Los intervalos tienen distinta duración.");
        var previous = data.previous().metrics();
        var current = data.current().metrics();
        BigDecimal percentage = null;
        if (previous.get("totalInspections").signum() == 0) {
            warnings.add("El periodo anterior no tiene inspecciones; no hay evidencia suficiente para comparar tendencias.");
        } else {
            var before = previous.get("totalDefects");
            var after = current.get("totalDefects");
            answer.append("\nComparación: ").append(number(after)).append(" defectos individuales frente a ")
                    .append(number(before)).append(" del periodo anterior. ");
            if (before.signum() == 0) warnings.add("La base anterior de defectos es cero; no se calcula un aumento porcentual.");
            else {
                percentage = after.subtract(before).multiply(BigDecimal.valueOf(100)).divide(before, 2, RoundingMode.HALF_UP);
                answer.append("Variación en el número de defectos: ").append(number(percentage)).append(" %. ");
            }
            answer.append("Inspecciones: ").append(number(current.get("totalInspections"))).append(" frente a ")
                    .append(number(previous.get("totalInspections"))).append(". ");
            var oldTypes = new HashMap<String, Long>();
            data.previous().defects().forEach(point -> oldTypes.put(point.key(), point.value()));
            long largest = data.current().defects().stream().mapToLong(point -> point.value() - oldTypes.getOrDefault(point.key(), 0L)).max().orElse(0);
            if (largest > 0) {
                var increased = data.current().defects().stream().filter(point -> point.value() - oldTypes.getOrDefault(point.key(), 0L) == largest).toList();
                answer.append("Mayor aumento absoluto: ").append(String.join(", ", increased.stream().map(point -> LABELS.get(point.key())).toList()))
                        .append(" (+").append(largest).append(" hallazgos). ");
            }
            warnings.add("La comparación de conteos no demuestra causalidad ni significación estadística; considera también el volumen de inspecciones.");
        }
        var defects = new LinkedHashMap<String, Long>();
        data.previous().defects().forEach(point -> defects.put(point.key(), point.value()));
        return new Comparison(data.previousPeriod(), previous, Map.copyOf(defects), percentage);
    }
    private Visualization chart(Plan p, AssistantReadRepository.Snapshot s, List<String> warnings) {
        if (p.presentation() == Presentation.TREND) {
            if (s.daily().size() < 2) {
                warnings.add("No hay al menos dos días con registros en un periodo acotado dentro del límite de puntos; no se muestra ni se afirma una tendencia.");
                return null;
            }
            var format = DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("es-MX"));
            warnings.add("La evolución muestra solo días con registros, agrupados en America/Mexico_City; no se rellenan huecos.");
            return new Visualization("line", "Inspecciones por día", s.daily().stream()
                    .map(point -> new Point(point.key(), LocalDate.parse(point.key()).format(format), point.value())).toList());
        }
        List<Point> points;
        String title;
        String type = "bar";
        switch (p.intent()) {
            case PRODUCT_COMPARISON -> {
                points = java.util.Arrays.stream(ProductType.values())
                        .map(product -> new Point(product.name(), product.label(), s.metrics().get("product_" + product.name()).longValueExact())).toList();
                return new Visualization("bar", "Inspecciones por producto", points);
            }
            case DEFECT_TYPE_BREAKDOWN, QUALITY_OVERVIEW -> { points = s.defects(); title = "Defectos individuales por tipo"; }
            case INSPECTION_STATUS_BREAKDOWN -> { points = s.statuses(); title = "Inspecciones por estado preliminar"; type = "donut"; }
            case SEVERITY_BREAKDOWN -> { points = s.severities(); title = "Inspecciones por gravedad"; type = "donut"; }
            case DECISION_BREAKDOWN -> { points = s.decisions(); title = "Inspecciones por decisión"; type = "donut"; }
            default -> { return null; }
        }
        return points.isEmpty() ? null : new Visualization(type, title, points.stream()
                .map(point -> new Point(point.key(), LABELS.getOrDefault(point.key(), point.key()), point.value())).toList());
    }
    private String describe(List<Point> points) {
        return String.join(", ", points.stream().map(p -> LABELS.getOrDefault(p.key(), p.key()) + ": " + p.value()).toList());
    }
    private String number(BigDecimal value) {
        return java.text.NumberFormat.getNumberInstance(Locale.forLanguageTag("es-MX")).format(value);
    }
}
