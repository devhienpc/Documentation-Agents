package com.example.docsportal.code;

import com.example.docsportal.domain.SourceFileRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CodeSourceServiceTest {

    @TempDir
    private Path temp;

    @Test
    void storesCheckoutSourceWithAccurateSkipCounts() throws Exception {
        Path repo = Files.createDirectory(temp.resolve("repo"));
        Files.writeString(repo.resolve("auth.js"), "function login() {}\n");
        Files.write(repo.resolve("image.png"), new byte[]{0, 1, 2});
        Files.write(repo.resolve("large.txt"), new byte[524_289]);
        Files.createDirectory(repo.resolve(".git"));
        Files.writeString(repo.resolve(".git/config"), "ignored");
        String commitSha = "58629bb3d8713716511c1c59263c3f8c86816474";

        var ds = new DriverManagerDataSource("jdbc:h2:mem:source_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(ds);
        var jdbc = new JdbcTemplate(ds);
        var service = new CodeSourceService(temp.resolve("cache").toString(), new SourceFileRepository(jdbc));

        // Use a local checkout fixture. The production clone path calls the same ingestion method.
        var stats = service.saveDirectoryToDb(1L, commitSha, repo);

        assertEquals(3, stats.totalFiles());
        assertEquals(1, stats.savedFiles());
        assertEquals(1, stats.binaryFiles());
        assertEquals(1, stats.largeFiles());
        assertEquals(0, stats.failedFiles());
        assertEquals("auth.js", jdbc.queryForObject(
                "SELECT file_path FROM source_files WHERE project_id = 1 AND commit_sha = ?", String.class, commitSha));
    }

}
