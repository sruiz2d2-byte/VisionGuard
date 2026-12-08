package com.visionguard.backend.product;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.embedded.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.file.*;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;

/** H2 checks additive/default compatibility only; PostgreSQL triggers require manual validation. */
class MultiProductMigrationContractTest {
    @Test void additiveProductColumnBackfillsHistoricalRowsWithoutReplacingIdentifiersOrPhotographs() throws Exception {
        var sql=Files.readString(Path.of("sql/011_multi_product_inspections.sql"));
        var db=new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).generateUniqueName(true).build();
        try {
            var jdbc=new JdbcTemplate(db);
            jdbc.execute("create table public.inspections(id uuid primary key,box_id varchar(255),image_path varchar(255))");
            var id=UUID.randomUUID(); jdbc.update("insert into public.inspections values(?,?,?)",id,"ORIGINAL","private/original.png");
            var matcher=java.util.regex.Pattern.compile("ALTER TABLE public.inspections ADD COLUMN product_type[^;]+;").matcher(sql);
            assertThat(matcher.find()).isTrue(); jdbc.execute(matcher.group());
            var row=jdbc.queryForMap("select * from public.inspections where id=?",id);
            assertThat(row).containsEntry("PRODUCT_TYPE","BOX").containsEntry("BOX_ID","ORIGINAL").containsEntry("IMAGE_PATH","private/original.png");
            assertThat(jdbc.queryForObject("select count(*) from public.inspections",Integer.class)).isEqualTo(1);
        }
        finally { db.shutdown(); }
        assertThat(sql).contains("BEGIN;","COMMIT;","pg_get_constraintdef","defects_product_validation","inspections_immutable_product")
                .doesNotContain("DROP TABLE","RENAME COLUMN","DELETE FROM","TRUNCATE");
        for(var type:com.visionguard.backend.dto.DefectDto.Type.values()) assertThat(sql).contains("'"+type.name()+"'");
    }
}
