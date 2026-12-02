CREATE TABLE access_log_entries (
    source_system TEXT NOT NULL,
    event_id TEXT NOT NULL,
    document_ref TEXT NOT NULL,
    accessed_at TIMESTAMPTZ NOT NULL,
    action TEXT NOT NULL CHECK (action IN ('VIEW', 'DOWNLOAD')),
    PRIMARY KEY (source_system, event_id)
);
