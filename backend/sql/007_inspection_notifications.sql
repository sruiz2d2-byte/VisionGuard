-- Ejecutar MANUALMENTE en Supabase antes de habilitar las alertas.
-- No actualiza inspecciones existentes ni genera notificaciones retroactivas.
BEGIN;

CREATE TABLE public.inspection_notifications (
    id uuid PRIMARY KEY,
    inspection_id uuid NOT NULL REFERENCES public.inspections(id),
    recipient varchar(320) NOT NULL,
    status varchar(16) NOT NULL DEFAULT 'PENDING',
    created_at timestamp with time zone NOT NULL,
    last_attempt_at timestamp with time zone,
    sent_at timestamp with time zone,
    attempts integer NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    error_code varchar(40),
    next_attempt_at timestamp with time zone,
    claim_token uuid,
    CONSTRAINT inspection_notifications_initial_unique UNIQUE (inspection_id),
    CONSTRAINT inspection_notifications_status CHECK (status IN ('PENDING','SENDING','SENT','FAILED','UNCERTAIN')),
    CONSTRAINT inspection_notifications_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL)),
    CONSTRAINT inspection_notifications_claim CHECK ((status = 'SENDING') = (claim_token IS NOT NULL)),
    CONSTRAINT inspection_notifications_attempt CHECK (status <> 'SENDING' OR last_attempt_at IS NOT NULL),
    CONSTRAINT inspection_notifications_retry CHECK (next_attempt_at IS NULL OR status = 'FAILED'),
    CONSTRAINT inspection_notifications_error CHECK (error_code IS NULL OR error_code IN
        ('PDF_TEMPORARY','PDF_FAILED','MESSAGE_FAILED','SMTP_CONNECT_FAILED','SMTP_AUTH_FAILED','SMTP_UNCERTAIN','INTERRUPTED'))
);

CREATE INDEX inspection_notifications_pending_idx ON public.inspection_notifications (created_at, id)
    WHERE status = 'PENDING';
CREATE INDEX inspection_notifications_retry_idx ON public.inspection_notifications (next_attempt_at)
    WHERE status = 'FAILED' AND next_attempt_at IS NOT NULL;
CREATE INDEX inspection_notifications_sending_idx ON public.inspection_notifications (last_attempt_at)
    WHERE status = 'SENDING';

ALTER TABLE public.inspection_notifications ENABLE ROW LEVEL SECURITY;
REVOKE ALL ON public.inspection_notifications FROM anon, authenticated;
-- Sin políticas públicas. El backend usa su conexión JDBC privada con un rol adecuado.
-- Si DB_USER es un rol restringido, el administrador debe conceder permisos y una
-- política exclusiva para ese rol, sin dar acceso a anon/authenticated ni desactivar RLS.

COMMIT;
