-- Proyección local para probar el historial. La integridad completa se prueba
-- por separado con las definiciones reales de 007/008/009 en las pruebas del outbox.
CREATE TABLE public.inspection_decisions (
    inspection_id UUID PRIMARY KEY,
    status VARCHAR(24) NOT NULL
);
