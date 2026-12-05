-- Fase 8A. Ejecutar MANUALMENTE después de 007_inspection_notifications.sql.
-- Detener nuevas escrituras de inspecciones durante el despliegue coordinado.
-- No crea ciclos retroactivos, no modifica registros existentes y no activa plazos.
BEGIN;

CREATE TABLE public.alert_settings (
    id smallint DEFAULT 1 PRIMARY KEY CHECK (id = 1),
    recipient varchar(320) NOT NULL CHECK (char_length(trim(recipient)) > 0),
    response_timeout_seconds integer NOT NULL DEFAULT 60
        CHECK (response_timeout_seconds IN (60, 300, 1800, 3600, 86400, 259200)),
    updated_at timestamp with time zone NOT NULL
);
-- Sin fila inicial: EMAIL_TO y 60 segundos se usan hasta el primer PUT válido.

-- Cambio exclusivamente de esquema: PostgreSQL exige una clave UNIQUE sobre
-- ambas columnas para la FK compuesta que verifica inspección y notificación.
ALTER TABLE public.inspection_notifications
    ADD CONSTRAINT inspection_notifications_id_inspection_unique UNIQUE (id, inspection_id);

CREATE TABLE public.inspection_decisions (
    id uuid PRIMARY KEY,
    inspection_id uuid NOT NULL UNIQUE REFERENCES public.inspections(id),
    notification_id uuid NOT NULL UNIQUE,
    status varchar(24) NOT NULL DEFAULT 'WAITING_NOTIFICATION',
    response_timeout_seconds integer NOT NULL DEFAULT 60
        CHECK (response_timeout_seconds IN (60, 300, 1800, 3600, 86400, 259200)),
    created_at timestamp with time zone NOT NULL,
    started_at timestamp with time zone,
    deadline_at timestamp with time zone,
    decided_at timestamp with time zone,
    CONSTRAINT inspection_decisions_notification_same_inspection
        FOREIGN KEY (notification_id, inspection_id)
        REFERENCES public.inspection_notifications (id, inspection_id),
    CONSTRAINT inspection_decisions_status CHECK
        (status IN ('WAITING_NOTIFICATION', 'PENDING', 'ACCEPTED', 'REJECTED', 'AUTO_REJECTED')),
    CONSTRAINT inspection_decisions_state_dates CHECK (
        (status = 'WAITING_NOTIFICATION' AND started_at IS NULL AND deadline_at IS NULL AND decided_at IS NULL)
        OR (status = 'PENDING' AND started_at IS NOT NULL AND deadline_at IS NOT NULL AND decided_at IS NULL)
        OR (status IN ('ACCEPTED', 'REJECTED', 'AUTO_REJECTED')
            AND started_at IS NOT NULL AND deadline_at IS NOT NULL AND decided_at IS NOT NULL)
    ),
    CONSTRAINT inspection_decisions_start_order CHECK (started_at IS NULL OR started_at >= created_at),
    CONSTRAINT inspection_decisions_deadline CHECK
        (deadline_at IS NULL OR deadline_at = started_at + response_timeout_seconds * INTERVAL '1' SECOND),
    CONSTRAINT inspection_decisions_decided_order CHECK (decided_at IS NULL OR decided_at >= started_at),
    CONSTRAINT inspection_decisions_expired CHECK (status <> 'AUTO_REJECTED' OR decided_at >= deadline_at)
);

CREATE INDEX inspection_decisions_pending_deadline_idx ON public.inspection_decisions (deadline_at, id)
    WHERE status = 'PENDING';
CREATE INDEX inspection_decisions_waiting_idx ON public.inspection_decisions (created_at, id)
    WHERE status = 'WAITING_NOTIFICATION';

ALTER TABLE public.alert_settings ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.inspection_decisions ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.alert_settings FROM anon, authenticated;
REVOKE ALL ON public.inspection_decisions FROM anon, authenticated;
-- No se crean políticas públicas. Ver REPORTS.md para los permisos del rol JDBC.

COMMIT;
