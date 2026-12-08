-- Exclusivo de las bases H2 de prueba. Nunca se carga en la aplicación de producción.
CREATE TABLE public.inspections (
    id UUID PRIMARY KEY,
    box_id VARCHAR(255) NOT NULL,
    product_type VARCHAR(16) NOT NULL DEFAULT 'BOX',
    analyzed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    preliminary_status VARCHAR(30) NOT NULL,
    estimated_severity VARCHAR(10) NOT NULL,
    description TEXT NOT NULL,
    recommendations JSONB NOT NULL,
    image_path TEXT,
    ai_model VARCHAR(255)
);

CREATE TABLE public.defects (
    id UUID PRIMARY KEY,
    inspection_id UUID REFERENCES public.inspections(id) ON DELETE CASCADE,
    type VARCHAR(30) NOT NULL,
    estimated_severity VARCHAR(10) NOT NULL,
    approximate_location TEXT NOT NULL,
    description TEXT NOT NULL
);
