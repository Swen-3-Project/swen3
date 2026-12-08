package com.swen3.batch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.xml.sax.SAXException;

import static org.junit.jupiter.api.Assertions.*;

class AccessLogParserTest {
    @TempDir Path directory;
    private static final String EVENT = """
            <access id="42" documentRef="DOC-17" at="2026-12-07T08:30:00Z" action="VIEW"/>
            """;

    @Test
    void readsBothEventsAndTheirSource() throws Exception {
        String second = """
                <access id="43" documentRef="DOC-23" at="2026-12-07T11:00:00+01:00" action="DOWNLOAD"/>
                """;
        Path file = writeEvents(EVENT + second);
        assertEquals(List.of(
                new AccessLogParser.Entry("partner", "42", "DOC-17", OffsetDateTime.parse("2026-12-07T08:30:00Z"), "VIEW"),
                new AccessLogParser.Entry("partner", "43", "DOC-23", OffsetDateTime.parse("2026-12-07T11:00:00+01:00"), "DOWNLOAD")),
                AccessLogParser.read(file));
    }

    @ParameterizedTest
    @ValueSource(strings = {"id", "documentRef", "at", "action", "bad-time", "bad-action"})
    void rejectsWholeFileWhenSecondEventIsInvalid(String mistake) throws Exception {
        String invalid = switch (mistake) {
            case "bad-time" -> EVENT.replace("2026-12-07T08:30:00Z", "yesterday");
            case "bad-action" -> EVENT.replace("VIEW", "OTHER");
            default -> EVENT.replace(mistake + "=", "other=");
        };
        Path file = writeEvents(EVENT + invalid);
        assertThrows(SAXException.class, () -> AccessLogParser.read(file));
    }

    private Path writeEvents(String events) throws Exception {
        return Files.writeString(directory.resolve("access.xml"), "<accessLog source='partner'>" + events + "</accessLog>");
    }
}
