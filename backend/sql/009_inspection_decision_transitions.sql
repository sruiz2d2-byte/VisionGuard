-- Ejecutar MANUALMENTE después de 008. No cambia registros ni crea ciclos.
BEGIN;
ALTER TABLE public.inspection_decisions
    ADD CONSTRAINT inspection_decisions_manual_before_deadline CHECK (
        status NOT IN ('ACCEPTED', 'REJECTED') OR decided_at < deadline_at
    );
-- RLS y permisos privados existentes se conservan. El rol JDBC requiere UPDATE
-- sobre inspection_decisions y su política privada equivalente, además de SELECT/INSERT.
COMMIT;
