package com.visionguard.backend.assistant;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import static com.visionguard.backend.assistant.AssistantContracts.*;

/** Provider calls happen outside this short, read-only database snapshot. */
@Service
public class AssistantDataService {
    private final AssistantReadRepository repository;
    private final AssistantPeriods periods;
    private final AssistantValidation validation;
    public AssistantDataService(AssistantReadRepository repository, AssistantPeriods periods, AssistantValidation validation) {
        this.repository = repository; this.periods = periods; this.validation = validation;
    }
    public record Data(Period period, AssistantReadRepository.Snapshot current,
                       Period previousPeriod, AssistantReadRepository.Snapshot previous) { }
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ, timeout = 15)
    public Data execute(Plan plan) {
        validation.plan(plan); // Defense in depth, including browser-supplied conversational context.
        if (plan.intent()==Intent.DOCUMENT_QUERY || plan.intent()==Intent.HYBRID_QUERY || plan.intent()==Intent.OUT_OF_SCOPE || plan.intent()==Intent.CLARIFICATION)
            throw AssistantValidation.invalid();
        if ((plan.intent() == Intent.INSPECTION_DETAIL && plan.filters().boxId() == null && plan.filters().inspectionId() == null)
                || (plan.intent() == Intent.PERIOD_COMPARISON && plan.dates().range() == Range.ALL_TIME)) throw AssistantValidation.invalid();
        var period = periods.resolve(plan.dates());
        var current = repository.read(plan, period, switch (plan.intent()) {
            case INSPECTION_SEARCH, INSPECTION_DETAIL, DEFECT_SEARCH, DECISION_SEARCH -> true;
            default -> false;
        });
        if (plan.intent() == Intent.PERIOD_COMPARISON || (plan.intent() == Intent.QUALITY_OVERVIEW && period.from() != null)) {
            var previousPeriod = periods.previous(period, plan.dates());
            return new Data(period, current, previousPeriod, repository.read(plan, previousPeriod, false));
        }
        return new Data(period, current, null, null);
    }
}
