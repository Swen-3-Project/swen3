package com.swen3.batch;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;
import org.xml.sax.SAXException;

@Component
public class AccessLogImport {
    private static final Logger log = LoggerFactory.getLogger(AccessLogImport.class);
    private final AccessLogRepository repository;
    private final Path inbox;
    private final Path archive;
    private final Path errors;
    private final String pattern;

    public AccessLogImport(AccessLogRepository repository, @Value("${batch.inbox}") Path inbox,
            @Value("${batch.archive}") Path archive, @Value("${batch.errors}") Path errors,
            @Value("${batch.pattern}") String pattern) {
        this.repository = repository;
        this.inbox = inbox;
        this.archive = archive;
        this.errors = errors;
        this.pattern = pattern;
    }

    @Scheduled(cron = "${batch.cron}", zone = "${batch.zone}")
    public void run() throws IOException {
        Files.createDirectories(inbox);
        Files.createDirectories(archive);
        Files.createDirectories(errors);
        try (var files = Files.newDirectoryStream(inbox, pattern)) {
            for (Path file : files) {
                if (!Files.isRegularFile(file)) continue;
                try {
                    importFile(file);
                } catch (IOException | DataAccessException | TransactionException ex) {
                    log.error("Could not process {}, will retry next run", file.getFileName(), ex);
                }
            }
        }
    }

    private void importFile(Path file) throws IOException {
        int inserted;
        try {
            inserted = repository.save(AccessLogParser.read(file));
        } catch (SAXException ex) {
            log.warn("Invalid XML in {}: {}", file.getFileName(), ex.getMessage());
            move(file, errors);
            return;
        }
        move(file, archive);
        log.info("Archived {}, inserted {} new access events", file.getFileName(), inserted);
    }

    private void move(Path file, Path directory) throws IOException {
        try {
            Files.move(file, directory.resolve(file.getFileName()));
        } catch (FileAlreadyExistsException ex) {
            Files.move(file, directory.resolve(UUID.randomUUID() + "-" + file.getFileName()));
        }
    }
}
