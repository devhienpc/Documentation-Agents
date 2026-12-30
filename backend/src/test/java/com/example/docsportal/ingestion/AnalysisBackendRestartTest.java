package com.example.docsportal.ingestion;

import com.example.docsportal.DocsPortalApplication;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named = "analysis.mock21.tests", matches = "true")
class AnalysisBackendRestartTest {

    private static final Pattern PORT = Pattern.compile("listening on http://localhost:(\\d+)");

    @ParameterizedTest
    @CsvSource({
            "429,RATE_LIMITED,Thử lại sau thời gian chờ được cung cấp",
            "503,GROUP21_UNAVAILABLE,Dịch vụ phân tích tạm thời không khả dụng"
    })
    void restartsApplicationAndPersistsUpstreamRetryFailure(int httpStatus, String code, String message)
            throws Exception {
        var process = new ProcessBuilder("node", "server.js")
                .directory(Path.of("..", "mock-2.1").toFile())
                .redirectErrorStream(true);
        process.environment().put("MOCK_PORT", "0");
        process.environment().put("MOCK_API_KEY", "analysis-restart-test-key");
        process.environment().put("MOCK_JOB_HTTP_FAILURE", String.valueOf(httpStatus));
        process.environment().put("MOCK_JOB_PROCESSING_POLLS", "1");
        process.environment().put("MOCK_JOB_RETRY_AFTER", "0");
        Process mock = process.start();
        StringBuffer log = new StringBuffer();
        Thread reader = Thread.ofVirtual().start(() -> {
            try (var lines = new BufferedReader(new InputStreamReader(mock.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    log.append(line).append('\n');
                }
            } catch (IOException ex) {
                log.append(ex);
            }
        });
        try {
            int port = await(() -> {
                var match = PORT.matcher(log.toString());
                return match.find() ? Integer.parseInt(match.group(1)) : null;
            });
            String database = "jdbc:h2:mem:restart_" + UUID.randomUUID() + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";
            AnalysisStatus initial;
            String upstreamId;
            try (var first = boot(database, port, 60_000)) {
                AnalysisJobService jobs = first.getBean(AnalysisJobService.class);
                initial = jobs.enqueue("https://github.com/example/restart", "restart", "main");
                await(() -> {
                    var current = jobs.status(initial.projectId(), initial.jobId());
                    assertNotEquals("failed", current.status(), current.errorMessage());
                    return current.progressPercent() == 20 ? current : null;
                });
                upstreamId = first.getBean(AnalysisRunRepository.class)
                        .find(initial.projectId(), initial.jobId()).orElseThrow().upstreamJobId();
                assertNotNull(upstreamId);
            }

            try (var restarted = boot(database, port, 5)) {
                AnalysisJobService jobs = restarted.getBean(AnalysisJobService.class);
                AnalysisStatus failed = await(() -> {
                    var current = jobs.status(initial.projectId(), initial.jobId());
                    return "failed".equals(current.status()) ? current : null;
                });
                assertEquals(initial.jobId(), failed.jobId());
                assertEquals(code, failed.errorCode());
                assertEquals(message, failed.errorMessage());
                assertEquals(upstreamId, restarted.getBean(AnalysisRunRepository.class)
                        .find(initial.projectId(), initial.jobId()).orElseThrow().upstreamJobId());
            }
            String output = log.toString();
            assertEquals(1, output.lines().filter(line -> line.contains("Analyze request:")).count());
            assertEquals(4, output.lines().filter(line ->
                    line.equals("Mock job " + upstreamId + " HTTP " + httpStatus)).count());
        } finally {
            mock.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
            reader.join(5_000);
        }
    }

    private ConfigurableApplicationContext boot(String database, int port, int interval) {
        return new SpringApplicationBuilder(DocsPortalApplication.class)
                .profiles("test")
                .run("--server.port=0", "--spring.datasource.url=" + database,
                        "--drift.monitor.enabled=false", "--security.bootstrap-admin.enabled=false",
                        "--embedding.provider=fake", "--group21.base-url=http://127.0.0.1:" + port,
                        "--group21.api-key=analysis-restart-test-key", "--group21.poll-interval-ms=" + interval,
                        "--group21.poll-timeout-ms=120000");
    }

    private static <T> T await(Supplier<T> condition) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        do {
            T result = condition.get();
            if (result != null) return result;
            Thread.sleep(25);
        } while (Instant.now().isBefore(deadline));
        throw new AssertionError("Timed out waiting for analysis test state");
    }
}
