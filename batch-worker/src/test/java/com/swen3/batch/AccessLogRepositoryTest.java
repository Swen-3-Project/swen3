package com.swen3.batch;

import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AccessLogRepositoryTest {
    @Test
    void countsOnlyNewEventsReportedByPostgres() {
        JdbcTemplate db = mock(JdbcTemplate.class);
        var time = OffsetDateTime.parse("2026-12-07T08:30:00Z");
        var entry = new AccessLogParser.Entry("partner", "42", "DOC-17", time, "VIEW");
        when(db.update(anyString(), eq("partner"), eq("42"), eq("DOC-17"), eq(time), eq("VIEW")))
                .thenReturn(1, 0);

        assertEquals(1, new AccessLogRepository(db).save(List.of(entry, entry)));
        verify(db, times(2)).update(anyString(), eq("partner"), eq("42"), eq("DOC-17"), eq(time), eq("VIEW"));
    }
}
