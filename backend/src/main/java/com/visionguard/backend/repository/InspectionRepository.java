package com.visionguard.backend.repository;

import com.visionguard.backend.entity.InspectionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface InspectionRepository extends JpaRepository<InspectionEntity, UUID>, JpaSpecificationExecutor<InspectionEntity> {
    @EntityGraph(attributePaths = "defects")
    @Query("select i from InspectionEntity i where i.id = :id")
    Optional<InspectionEntity> findDetailById(@Param("id") UUID id);

    @Query(value = """
            select preliminary_status as "preliminaryStatus", estimated_severity as "estimatedSeverity", count(*) as "total"
            from public.inspections
            where (cast(:from as timestamp with time zone) is null or analyzed_at >= cast(:from as timestamp with time zone))
              and (cast(:to as timestamp with time zone) is null or analyzed_at <= cast(:to as timestamp with time zone))
            group by preliminary_status, estimated_severity
            """, nativeQuery = true)
    List<StatusSeverityCount> countByStatusAndSeverity(@Param("from") Instant from, @Param("to") Instant to);

    @Query(value = """
            select to_char(analyzed_at at time zone 'UTC', 'YYYY-MM-DD') as "day", count(*) as "total"
            from public.inspections
            where (cast(:from as timestamp with time zone) is null or analyzed_at >= cast(:from as timestamp with time zone))
              and (cast(:to as timestamp with time zone) is null or analyzed_at <= cast(:to as timestamp with time zone))
            group by to_char(analyzed_at at time zone 'UTC', 'YYYY-MM-DD')
            order by "day"
            """, nativeQuery = true)
    List<DailyCount> countDaily(@Param("from") Instant from, @Param("to") Instant to);

    interface StatusSeverityCount {
        String getPreliminaryStatus();
        String getEstimatedSeverity();
        long getTotal();
    }

    interface DailyCount {
        String getDay();
        long getTotal();
    }
}
