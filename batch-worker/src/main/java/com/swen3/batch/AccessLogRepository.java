package com.swen3.batch;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AccessLogRepository {
    private final JdbcTemplate db;

    public AccessLogRepository(JdbcTemplate db) {
        this.db = db;
    }

    @Transactional
    public int save(List<AccessLogParser.Entry> entries) {
        int inserted = 0;
        for (var entry : entries) {
            inserted += db.update("""
                    INSERT INTO access_log_entries (source_system, event_id, document_ref, accessed_at, action)
                    VALUES (?, ?, ?, ?, ?) ON CONFLICT (source_system, event_id) DO NOTHING
                    """, entry.source(), entry.id(), entry.documentRef(), entry.at(), entry.action());
        }
        return inserted;
    }
}
