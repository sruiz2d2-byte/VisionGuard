package com.visionguard.backend.knowledge;

import com.visionguard.backend.product.ProductType;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.*;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import static com.visionguard.backend.knowledge.KnowledgeContracts.*;

@Repository
@Transactional(readOnly=true,timeout=8)
public class KnowledgeRepository {
    private final NamedParameterJdbcTemplate jdbc; private final RagSettings settings;
    public KnowledgeRepository(javax.sql.DataSource dataSource,RagSettings settings) {
        var template=new JdbcTemplate(dataSource); template.setQueryTimeout(5); template.setMaxRows(100);
        jdbc=new NamedParameterJdbcTemplate(template); this.settings=settings;
    }
    public DocumentPage list(int page,int size) {
        if (page<0 || page>10000 || size<1 || size>50) throw KnowledgeErrors.error(400,"INVALID_DOCUMENT_PAGE","La página o su tamaño no son válidos.");
        var rows=jdbc.query("select * from public.quality_documents order by uploaded_at desc,id desc limit :size offset :offset",
                Map.of("size",size,"offset",(long)page*size), mapper());
        long total=Objects.requireNonNull(jdbc.queryForObject("select count(*) from public.quality_documents",Map.of(),Long.class));
        return new DocumentPage(rows.stream().map(StoredDocument::metadata).toList(),page,size,total);
    }
    public StoredDocument find(UUID id) {
        return jdbc.query("select * from public.quality_documents where id=:id",Map.of("id",id),mapper()).stream().findFirst().orElseThrow(KnowledgeErrors::missing);
    }
    public boolean duplicate(String hash) {
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from public.quality_documents where sha256=:hash)",Map.of("hash",hash),Boolean.class));
    }
    @Transactional(timeout=8)
    public void create(UUID id,UUID token,PdfTextProcessor.ValidatedPdf pdf,int pages) {
        create(id, token, pdf, pages, DocumentProduct.BOX);
    }
    @Transactional(timeout=8)
    public void create(UUID id, UUID token, PdfTextProcessor.ValidatedPdf pdf, int pages, DocumentProduct product) {
        java.util.Objects.requireNonNull(product);
        jdbc.update("""
            insert into public.quality_documents(id,original_name,storage_bucket,storage_path,mime_type,size_bytes,sha256,page_count,
              status,embedding_model,embedding_dimensions,original_available,lease_token,uploaded_at,updated_at,product_type)
            values(:id,:name,:bucket,:path,'application/pdf',:bytes,:hash,:pages,'PROCESSING',:model,:dimensions,false,:token,current_timestamp,current_timestamp,:product)
            """,new MapSqlParameterSource().addValue("id",id).addValue("token",token).addValue("name",pdf.name())
                .addValue("product",product.name()).addValue("bucket",settings.bucket()).addValue("path",path(id)).addValue("bytes",pdf.bytes().length)
                .addValue("hash",pdf.hash()).addValue("pages",pages).addValue("model",settings.embeddingModel()).addValue("dimensions",settings.embeddingDimensions()));
    }
    public static String path(UUID id) { return "visionguard/"+id+".pdf"; }
    @Transactional(timeout=8)
    public void originalAvailable(UUID id,UUID token) {
        if (jdbc.update("update public.quality_documents set original_available=true,updated_at=current_timestamp where id=:id and lease_token=:token and status='PROCESSING'",
                Map.of("id",id,"token",token))!=1) throw KnowledgeErrors.conflict();
    }
    @Transactional(timeout=8)
    public UUID claim(UUID id,boolean deleting) {
        var token=UUID.randomUUID();
        // Stale claims can be recovered after the processing bound plus a safety margin.
        String allowed=deleting?"status in ('READY','FAILED','DELETING')":"status in ('READY','FAILED')";
        int changed=jdbc.update("update public.quality_documents set status=:state,lease_token=:token,error_code=null,updated_at=current_timestamp where id=:id and ("
                +allowed+" or (status='PROCESSING' and updated_at < current_timestamp - cast(:seconds as bigint) * interval '1' second))",
                Map.of("id",id,"token",token,"state",deleting?"DELETING":"PROCESSING","seconds",settings.processingTimeout().toSeconds()+60));
        if (changed!=1) { find(id); throw KnowledgeErrors.conflict(); }
        return token;
    }
    @Transactional(timeout=10)
    public void publish(UUID id,UUID token,ExtractedPdf pdf,List<float[]> vectors) {
        if (pdf.chunks().size()!=vectors.size() || vectors.isEmpty() || vectors.size()>settings.maxChunks()) throw RagOpenRouterClient.invalid();
        // Row lock + token prevent publication from a stale/replaced request.
        var owns=jdbc.queryForList("select id from public.quality_documents where id=:id and lease_token=:token and status='PROCESSING' for update",Map.of("id",id,"token",token));
        if (owns.isEmpty()) throw KnowledgeErrors.conflict();
        jdbc.update("delete from public.quality_document_chunks where document_id=:id",Map.of("id",id));
        jdbc.update("update public.quality_documents set embedding_model=:model,embedding_dimensions=:dimensions,page_count=:pages where id=:id",
                Map.of("model",settings.embeddingModel(),"dimensions",settings.embeddingDimensions(),"pages",pdf.pageCount(),"id",id));
        var batch=new MapSqlParameterSource[vectors.size()];
        for (int i=0;i<batch.length;i++) {
            var c=pdf.chunks().get(i);
            if (c.number()!=i || c.pageStart()<1 || c.pageEnd()>pdf.pageCount() || c.pageEnd()<c.pageStart() || c.text().length()>4000 || c.text().isBlank()) throw RagOpenRouterClient.invalid();
            batch[i]=new MapSqlParameterSource().addValue("id",UUID.randomUUID()).addValue("doc",id).addValue("number",c.number())
                    .addValue("start",c.pageStart()).addValue("end",c.pageEnd()).addValue("text",c.text())
                    .addValue("vector",EmbeddingService.vectorLiteral(vectors.get(i),settings.embeddingDimensions()))
                    .addValue("model",settings.embeddingModel()).addValue("dimensions",settings.embeddingDimensions());
        }
        jdbc.batchUpdate("""
            insert into public.quality_document_chunks(id,document_id,chunk_number,page_start,page_end,content,embedding_model,embedding_dimensions,embedding,created_at)
            values(:id,:doc,:number,:start,:end,:text,:model,:dimensions,cast(:vector as extensions.vector),current_timestamp)
            """,batch);
        jdbc.update("update public.quality_documents set status='READY',error_code=null,updated_at=current_timestamp where id=:id and lease_token=:token",Map.of("id",id,"token",token));
    }
    @Transactional(timeout=8)
    public void failed(UUID id,UUID token,String code,boolean deleting) {
        String safe=code!=null && code.matches("[A-Z0-9_]{1,80}")?code:"DOCUMENT_PROCESSING_FAILED";
        jdbc.update("update public.quality_documents set status=:status,error_code=:code,updated_at=current_timestamp where id=:id and lease_token=:token",
                Map.of("status",deleting?"DELETING":"FAILED","code",safe,"id",id,"token",token));
    }
    @Transactional(timeout=8)
    public void remove(UUID id,UUID token) {
        if (jdbc.update("delete from public.quality_documents where id=:id and lease_token=:token and status='DELETING'",Map.of("id",id,"token",token))!=1)
            throw KnowledgeErrors.conflict();
    }
    @Transactional(timeout=8)
    public void classify(UUID id, DocumentProduct product) {
        if (product == null) throw KnowledgeErrors.error(400,"INVALID_DOCUMENT_PRODUCT","Selecciona BOX, USB_CABLE o GENERAL.");
        if (jdbc.update("update public.quality_documents set product_type=:product,updated_at=current_timestamp where id=:id and status in ('READY','FAILED')",
                Map.of("product",product.name(),"id",id)) != 1) { find(id); throw KnowledgeErrors.conflict(); }
    }
    public boolean hasReady(List<UUID> documents) { return hasReady(documents, ProductType.BOX); }
    public boolean hasReady(List<UUID> documents, ProductType product) {
        var params=searchParams(documents).addValue("product",product == null ? "GENERAL" : product.name());
        return Boolean.TRUE.equals(jdbc.queryForObject("select exists(select 1 from public.quality_documents d where d.status='READY' and d.embedding_model=:model and d.embedding_dimensions=:dimensions and d.product_type in (:product,'GENERAL')"
                +(documents.isEmpty()?"":" and d.id in (:documents)")+")",params,Boolean.class));
    }
    public List<Evidence> search(float[] vector,List<UUID> documents) { return search(vector, documents, ProductType.BOX); }
    public List<Evidence> search(float[] vector,List<UUID> documents, ProductType product) {
        var params=searchParams(documents).addValue("product",product == null ? "GENERAL" : product.name()).addValue("vector",EmbeddingService.vectorLiteral(vector,settings.embeddingDimensions()))
                .addValue("threshold",settings.minSimilarity()).addValue("limit",settings.searchTopK()*2);
        // Materialize compatible generations BEFORE computing cosine distance. No incompatible dimensions are evaluated.
        String sql="""
            with eligible as materialized (
              select c.*,d.original_name from public.quality_document_chunks c join public.quality_documents d on d.id=c.document_id
              where d.status='READY' and d.embedding_model=:model and d.embedding_dimensions=:dimensions
                and d.product_type in (:product,'GENERAL')
                and c.embedding_model=:model and c.embedding_dimensions=:dimensions
            """+(documents.isEmpty()?"":" and d.id in (:documents)")+"""
            ) select document_id,original_name,id,page_start,page_end,content,
                1-(embedding OPERATOR(extensions.<=>) cast(:vector as extensions.vector)) as similarity
              from eligible where 1-(embedding OPERATOR(extensions.<=>) cast(:vector as extensions.vector))>=:threshold
              order by embedding OPERATOR(extensions.<=>) cast(:vector as extensions.vector),id limit :limit
            """;
        return jdbc.query(sql,params,(rs,n)->new Evidence(rs.getObject("document_id",UUID.class),rs.getString("original_name"),rs.getObject("id",UUID.class),
                rs.getInt("page_start"),rs.getInt("page_end"),rs.getString("content"),rs.getDouble("similarity")));
    }
    private MapSqlParameterSource searchParams(List<UUID> documents) {
        if (documents==null || documents.size()>5 || documents.stream().anyMatch(Objects::isNull)) throw KnowledgeErrors.error(400,"INVALID_DOCUMENT_FILTER","El filtro de documentos no es válido.");
        return new MapSqlParameterSource().addValue("model",settings.embeddingModel()).addValue("dimensions",settings.embeddingDimensions()).addValue("documents",documents);
    }
    private RowMapper<StoredDocument> mapper() { return (rs,n)->new StoredDocument(metadata(rs),rs.getString("storage_bucket"),rs.getString("storage_path"),rs.getString("sha256")); }
    private Document metadata(ResultSet rs) throws SQLException {
        String model=rs.getString("embedding_model"); int dimensions=rs.getInt("embedding_dimensions");
        return new Document(rs.getObject("id",UUID.class),rs.getString("original_name"),rs.getString("mime_type"),rs.getLong("size_bytes"),rs.getInt("page_count"),
                Status.valueOf(rs.getString("status")),model,dimensions,rs.getObject("uploaded_at",OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at",OffsetDateTime.class).toInstant(),rs.getString("error_code"),rs.getBoolean("original_available"),
                model.equals(settings.embeddingModel()) && dimensions==settings.embeddingDimensions(),
                rs.getString("product_type") == null ? null : DocumentProduct.valueOf(rs.getString("product_type")));
    }
}
