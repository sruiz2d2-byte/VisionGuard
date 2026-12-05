-- Only for isolated H2 assistant tests, never a production migration.
CREATE TABLE public.inspection_decisions (
    inspection_id UUID PRIMARY KEY,
    status VARCHAR(24) NOT NULL,
    deadline_at TIMESTAMP WITH TIME ZONE
);
