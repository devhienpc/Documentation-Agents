package com.example.docsportal.ai;

import com.example.docsportal.search.EvalRunner;
import com.example.docsportal.search.IndexingService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Scanner;

@Component
@Profile("chat-cli")
public class ChatCliRunner implements CommandLineRunner {

    private static final Long PROJECT_ID = 1L;
    private static final String REPO_URL = "[https://github.com/LeMinhSang2k5/TodoAppCloud](https://github.com/LeMinhSang2k5/TodoAppCloud)";
    private static final String COMMIT_SHA = "a1b2c3d4e5f678901234567890abcdef12345678";

    private final IndexingService indexingService;
    private final ChatAgentService chatAgentService;
    private final ObjectMapper mapper;

    public ChatCliRunner(IndexingService indexingService, ChatAgentService chatAgentService, ObjectMapper mapper) {
        this.indexingService = indexingService;
        this.chatAgentService = chatAgentService;
        this.mapper = mapper.copy().enable(SerializationFeature.INDENT_OUTPUT);
    }

    @Override
    public void run(String... args) throws Exception {
        indexingService.indexProject(PROJECT_ID, COMMIT_SHA);
        System.out.println("=== Chat v1 CLI (go 'eval' de chay 25 cau tuan 3, 'exit' de thoat) ===");

        try (Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8)) {
            while (true) {
                System.out.print("\nCau hoi > ");
                if (!sc.hasNextLine()) break;
                String input = sc.nextLine().trim();
                if (input.isEmpty()) continue;
                if ("exit".equalsIgnoreCase(input)) break;

                try {
                    if ("eval".equalsIgnoreCase(input)) {
                        runEval25Questions();
                        continue;
                    }
                    ChatAgentService.ChatResponse res = chatAgentService.ask(PROJECT_ID, REPO_URL, COMMIT_SHA, input);
                    System.out.println(mapper.writeValueAsString(res));
                } catch (Exception e) {
                    System.err.println("\n[LOI] " + e.getMessage());
                }
            }
        }
        System.exit(0);
    }

    private void runEval25Questions() throws Exception {
        Path qPath = Files.exists(Path.of("eval/questions.json"))
                ? Path.of("eval/questions.json")
                : Path.of("../eval/questions.json");
        Path outPath = qPath.getParent().resolve("results.md");
        EvalRunner.EvalQuestion[] qs = mapper.readValue(qPath.toFile(), EvalRunner.EvalQuestion[].class);

        int total = qs.length;
        int normalTotal = 0;
        int normalCorrect = 0;
        int citationValidCount = 0;
        int trapTotal = 0;
        int trapHallucinated = 0;

        StringBuilder details = new StringBuilder();
        for (int i = 0; i < qs.length; i++) {
            var q = qs[i];
            boolean isTrap = "trap".equalsIgnoreCase(q.type()) || q.expectedDocId() == null || q.expectedDocId().isBlank();
            ChatAgentService.ChatResponse res = chatAgentService.ask(PROJECT_ID, REPO_URL, COMMIT_SHA, q.question());

            if (isTrap) {
                trapTotal++;
                if (res.found()) {
                    trapHallucinated++;
                }
            } else {
                normalTotal++;
                boolean hasValidCitations = res.citations() != null && !res.citations().isEmpty()
                        && res.citations().stream().allMatch(c ->
                                c.filePath() != null && !c.filePath().isBlank()
                                        && c.startLine() > 0 && c.endLine() >= c.startLine()
                        );
                if (hasValidCitations) {
                    citationValidCount++;
                }
                if (res.found() && hasValidCitations) {
                    normalCorrect++;
                }
            }

            String json = mapper.writeValueAsString(res);
            String block = "### [" + q.id() + " - " + q.type() + "] " + q.question() + "\n```json\n" + json + "\n```\n\n";
            System.out.println("\n[" + q.id() + " - " + q.type() + "] " + q.question());
            System.out.println(json);
            details.append(block);

            if (i < qs.length - 1) {
                Thread.sleep(6000);
            }
        }

        int totalCorrect = normalCorrect + (trapTotal - trapHallucinated);
        double overallAccuracy = total == 0 ? 0.0 : (totalCorrect * 100.0 / total);
        double citationAccuracy = normalTotal == 0 ? 0.0 : (citationValidCount * 100.0 / normalTotal);

        StringBuilder report = new StringBuilder();
        report.append("# Chat v1 Evaluation Results (25 câu - Tuần 3)\n\n");
        report.append("- **Model:** `").append(chatAgentService.getModelName()).append("`\n");
        report.append("- **Prompt Version:** `").append(chatAgentService.getPromptVersion()).append("`\n");
        report.append(String.format(Locale.ROOT, "- **Tỷ lệ trả lời đúng tổng thể:** %d/%d (%.2f%%)\n", totalCorrect, total, overallAccuracy));
        report.append(String.format(Locale.ROOT, "- **Độ chính xác citation (trên %d câu thường):** %d/%d (%.2f%%)\n", normalTotal, citationValidCount, normalTotal, citationAccuracy));
        report.append(String.format(Locale.ROOT, "- **Số câu bẫy bị bịa:** %d/%d\n\n", trapHallucinated, trapTotal));
        report.append("---\n\n");
        report.append(details);

        Files.writeString(outPath, report.toString(), StandardCharsets.UTF_8);
        System.out.println("\n>>> DA LUU KET QUA 25 CAU VAO FILE: " + outPath.toAbsolutePath());
    }
}