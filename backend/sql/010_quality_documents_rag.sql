-- Fase 10. EJECUTAR MANUALMENTE en Supabase, nunca al arrancar Spring.
-- Solo crea objetos RAG. No cambia inspections, defects ni inspection_decisions.
BEGIN;
CREATE SCHEMA IF NOT EXISTS extensions;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA extensions;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_extension e JOIN pg_namespace n ON n.oid=e.extnamespace
                 WHERE e.extname='vector' AND n.nspname='extensions') THEN
    RAISE EXCEPTION 'vector existe en otro esquema. Revisa RAG.md; no se mueve la extensión automáticamente.';
  END IF;
END $$;

CREATE TABLE public.quality_documents (
    id uuid PRIMARY KEY,
    original_name varchar(255) NOT NULL,
    storage_bucket varchar(63) NOT NULL,
    storage_path text NOT NULL UNIQUE,
    mime_type varchar(40) NOT NULL CHECK (mime_type='application/pdf'),
    size_bytes bigint NOT NULL CHECK (size_bytes>0),
    sha256 char(64) NOT NULL UNIQUE CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    page_count integer NOT NULL CHECK (page_count>0),
    status varchar(16) NOT NULL CHECK (status IN ('PROCESSING','READY','FAILED','DELETING')),
    embedding_model varchar(200) NOT NULL,
    embedding_dimensions integer NOT NULL CHECK (embedding_dimensions BETWEEN 1 AND 4096),
    original_available boolean NOT NULL DEFAULT false,
    lease_token uuid NOT NULL,
    error_code varchar(80),
    uploaded_at timestamptz NOT NULL DEFAULT current_timestamp,
    updated_at timestamptz NOT NULL DEFAULT current_timestamp,
    UNIQUE (id,embedding_model,embedding_dimensions),
    CHECK (storage_path='visionguard/' || id::text || '.pdf')
);

CREATE TABLE public.quality_document_chunks (
    id uuid PRIMARY KEY,
    document_id uuid NOT NULL,
    chunk_number integer NOT NULL CHECK (chunk_number>=0),
    page_start integer NOT NULL CHECK (page_start>=1),
    page_end integer NOT NULL CHECK (page_end>=page_start),
    content text NOT NULL CHECK (char_length(content) BETWEEN 1 AND 4000),
    embedding_model varchar(200) NOT NULL,
    embedding_dimensions integer NOT NULL,
    -- Dimension stored and checked per generation. Default model: 1536 dimensions.
    -- Unconstrained vector permits explicit reindexing to another compatible model/dimension.
    embedding extensions.vector NOT NULL,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT current_timestamp,
    UNIQUE (document_id,chunk_number),
    FOREIGN KEY (document_id,embedding_model,embedding_dimensions)
      REFERENCES public.quality_documents(id,embedding_model,embedding_dimensions) ON DELETE CASCADE,
    CHECK (extensions.vector_dims(embedding)=embedding_dimensions),
    CHECK (extensions.vector_norm(embedding)>0)
);
CREATE INDEX quality_documents_uploaded_idx ON public.quality_documents (uploaded_at DESC,id DESC);
-- UNIQUE(document_id,chunk_number) also indexes the document FK. Exact cosine search
-- is intentional for a small collection; no approximate/HNSW index is needed yet.
ALTER TABLE public.quality_documents ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.quality_document_chunks ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.quality_documents,public.quality_document_chunks FROM PUBLIC,anon,authenticated;
-- Grant only the backend JDBC role the privileges described in RAG.md.
-- No public RLS policy or public Storage bucket is created here.
COMMIT;
