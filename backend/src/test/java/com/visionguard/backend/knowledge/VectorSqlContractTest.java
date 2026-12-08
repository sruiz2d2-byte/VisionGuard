package com.visionguard.backend.knowledge;

import org.junit.jupiter.api.Test;
import javax.sql.DataSource;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Checks JDBC binding/SQL scope only. Does NOT execute or emulate pgvector math. */
class VectorSqlContractTest {
    @Test void vectorSearchUsesBoundValuesAndFiltersCompatibleReadyGenerationsBeforeDistance() throws Exception {
        var source=mock(DataSource.class); var connection=mock(Connection.class); var statement=mock(PreparedStatement.class); var rows=mock(ResultSet.class);
        when(source.getConnection()).thenReturn(connection); when(connection.prepareStatement(anyString())).thenReturn(statement); when(statement.executeQuery()).thenReturn(rows);
        String hostile="model'; DROP TABLE inspections; --";
        var repo=new KnowledgeRepository(source,RagTestSupport.settings(Map.of("embedding-model",hostile)));
        var id=UUID.randomUUID(); assertThat(repo.search(new float[]{1,0,0},List.of(id))).isEmpty();
        verify(connection).prepareStatement(argThat(sql->{
            assertThat(sql).contains("as materialized","d.status='READY'","d.embedding_dimensions=?","c.embedding_model=?","OPERATOR(extensions.<=>)")
                    .doesNotContain(hostile,id.toString(),"[1.0,0.0,0.0]");
            assertThat(sql.stripLeading()).startsWith("with eligible"); return true;
        }));
        verify(statement,atLeastOnce()).setString(anyInt(),eq(hostile));
        verify(statement,atLeastOnce()).setString(anyInt(),eq("[1.0,0.0,0.0]"));
    }

    @Test void usbVectorSearchBindsProductAndNeverRetrievesBoxOrUnclassifiedDocuments() throws Exception {
        var source=mock(DataSource.class); var connection=mock(Connection.class); var statement=mock(PreparedStatement.class); var rows=mock(ResultSet.class);
        when(source.getConnection()).thenReturn(connection); when(connection.prepareStatement(anyString())).thenReturn(statement); when(statement.executeQuery()).thenReturn(rows);
        var repo=new KnowledgeRepository(source,RagTestSupport.settings());
        repo.search(new float[]{1,0,0},List.of(UUID.randomUUID()),com.visionguard.backend.product.ProductType.USB_CABLE);
        verify(connection).prepareStatement(argThat(sql -> sql.contains("d.product_type in (?,'GENERAL')")
                && sql.indexOf("d.product_type") < sql.indexOf("OPERATOR(extensions.<=>)")));
        verify(statement,atLeastOnce()).setString(anyInt(),eq("USB_CABLE"));
    }

}
