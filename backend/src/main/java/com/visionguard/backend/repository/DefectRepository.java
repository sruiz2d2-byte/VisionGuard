package com.visionguard.backend.repository;

import com.visionguard.backend.entity.DefectEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface DefectRepository extends JpaRepository<DefectEntity, UUID> {
    @Query(value = """
            select d.type as "type", count(*) as "total"
            from public.defects d join public.inspections i on i.id = d.inspection_id
            where (cast(:from as timestamp with time zone) is null or i.analyzed_at >= cast(:from as timestamp with time zone))
              and (cast(:to as timestamp with time zone) is null or i.analyzed_at <= cast(:to as timestamp with time zone))
              and (cast(:product as varchar) is null or i.product_type = cast(:product as varchar))
            group by d.type
            """, nativeQuery = true)
    List<TypeCount> countByType(@Param("from") Instant from, @Param("to") Instant to, @Param("product") String product);

    default List<TypeCount> countByType(Instant from, Instant to) { return countByType(from, to, null); }

    interface TypeCount {
        String getType();
        long getTotal();
    }
}
