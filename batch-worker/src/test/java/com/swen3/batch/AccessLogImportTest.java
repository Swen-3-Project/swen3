package com.swen3.batch;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class AccessLogImportTest {
    private static final String EVENT = """
            <access id="42" documentRef="DOC-17" at="2026-12-07T08:30:00Z" action="VIEW"/>
            """;
    @TempDir Path data;
    private final AccessLogRepository repository = mock(AccessLogRepository.class);
    private Path inbox;
    private AccessLogImport importer;

    @BeforeEach
    void setUp() throws Exception {
        inbox = Files.createDirectory(data.resolve("inbox"));
        importer = new AccessLogImport(repository, inbox, data.resolve("archive"), data.resolve("errors"), "access-*.xml");
    }

    @Test
    void savesEventFieldsAndArchivesOnlyMatchingFiles() throws Exception {
        String xml = "<accessLog source='partner'>" + EVENT + "</accessLog>";
        Files.writeString(inbox.resolve("access-01.xml"), xml);
        Files.writeString(inbox.resolve("notes.xml"), xml);
        importer.run();

        verify(repository).save(List.of(new AccessLogParser.Entry("partner", "42", "DOC-17",
                OffsetDateTime.parse("2026-12-07T08:30:00Z"), "VIEW")));
        assertEquals(xml, Files.readString(data.resolve("archive/access-01.xml")));
        assertFalse(Files.exists(inbox.resolve("access-01.xml")));
        assertTrue(Files.exists(inbox.resolve("notes.xml")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<broken", "<other/>", "<accessLog/>", "<accessLog source='partner'/>",
            "<accessLog source='partner'><unexpected/></accessLog>"})
    void movesInvalidFileToErrors(String xml) throws Exception {
        Files.writeString(inbox.resolve("access-bad.xml"), xml);
        importer.run();
        verifyNoInteractions(repository);
        assertEquals(xml, Files.readString(data.resolve("errors/access-bad.xml")));
    }

    @Test
    void leavesFileInInboxOnDatabaseFailureAndPreservesEarlierArchive() throws Exception {
        Path file = inbox.resolve("access-01.xml");
        String xml = "<accessLog source='partner'>" + EVENT + "</accessLog>";
        Files.writeString(file, xml);
        when(repository.save(anyList())).thenThrow(new DataAccessResourceFailureException("DB unavailable"))
                .thenReturn(1);
        importer.run();
        assertEquals(xml, Files.readString(file));

        Path archive = data.resolve("archive");
        Files.writeString(archive.resolve("access-01.xml"), "previous import");
        importer.run();
        assertFalse(Files.exists(file));
        assertEquals("previous import", Files.readString(archive.resolve("access-01.xml")));
        try (var archived = Files.newDirectoryStream(archive, "*-access-01.xml")) {
            assertEquals(xml, Files.readString(archived.iterator().next()));
        }
    }
}
