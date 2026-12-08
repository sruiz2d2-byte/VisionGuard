-- H2 metadata/transaction fixture ONLY. This domain is text, NOT pgvector.
-- No semantic/cosine/operator claim is made from these tests.
CREATE SCHEMA extensions;
CREATE DOMAIN extensions.vector AS VARCHAR(200000);
CREATE TABLE public.quality_documents (
 id UUID PRIMARY KEY, original_name VARCHAR(255) NOT NULL, product_type VARCHAR(16) DEFAULT 'BOX', storage_bucket VARCHAR(63) NOT NULL,
 storage_path VARCHAR(200) NOT NULL UNIQUE, mime_type VARCHAR(40) NOT NULL, size_bytes BIGINT NOT NULL,
 sha256 VARCHAR(64) NOT NULL UNIQUE, page_count INT NOT NULL, status VARCHAR(16) NOT NULL,
 embedding_model VARCHAR(200) NOT NULL, embedding_dimensions INT NOT NULL,
 original_available BOOLEAN NOT NULL, lease_token UUID NOT NULL, error_code VARCHAR(80),
 uploaded_at TIMESTAMP WITH TIME ZONE NOT NULL, updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
 UNIQUE(id,embedding_model,embedding_dimensions)
);
CREATE TABLE public.quality_document_chunks (
 id UUID PRIMARY KEY, document_id UUID NOT NULL REFERENCES public.quality_documents(id) ON DELETE CASCADE,
 chunk_number INT NOT NULL, page_start INT NOT NULL, page_end INT NOT NULL, content TEXT NOT NULL,
 embedding_model VARCHAR(200) NOT NULL, embedding_dimensions INT NOT NULL, embedding extensions.vector NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL, UNIQUE(document_id,chunk_number)
);
