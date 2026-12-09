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
import java.util.Scanner;

@Component
@Profile("chat-cli")
public class ChatCliRunner implements CommandLineRunner {

    private static final Long PROJECT_ID = 1L;
    private static final String REPO_URL = "https://github.com/LeMinhSang2k5/TodoAppCloud";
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
        System.out.println("=== Chat v1 CLI (go 'eval' de chay 15 cau tuan 1, 'exit' de thoat) ===");

        try (Scanner sc = new Scanner(System.in, StandardCharsets.UTF_8)) {
            while (true) {
                System.out.print("\nCau hoi > ");
                if (!sc.hasNextLine()) break;
                String input = sc.nextLine().trim();
                if (input.isEmpty()) continue;
                if ("exit".equalsIgnoreCase(input)) break;

                try {
                    if ("eval".equalsIgnoreCase(input)) {
                        Path qPath = Files.exists(Path.of("eval/questions.json"))
                                ? Path.of("eval/questions.json")
                                : Path.of("../eval/questions.json");
                        Path outPath = qPath.getParent().resolve("results.md");
                        EvalRunner.EvalQuestion[] qs = mapper.readValue(qPath.toFile(), EvalRunner.EvalQuestion[].class);

                        StringBuilder sb = new StringBuilder("# Chat v1 Evaluation Results\n\n");
                        for (int i = 0; i < qs.length; i++) {
                            var q = qs[i];
                            ChatAgentService.ChatResponse res = chatAgentService.ask(PROJECT_ID, REPO_URL, COMMIT_SHA, q.question());
                            String json = mapper.writeValueAsString(res);
                            String block = "### [" + q.id() + " - " + q.type() + "] " + q.question() + "\n```json\n" + json + "\n```\n\n";
                            System.out.println("\n[" + q.id() + " - " + q.type() + "] " + q.question());
                            System.out.println(json);
                            sb.append(block);

                            if (i < qs.length - 1) {
                                Thread.sleep(10000); // Nghỉ 10s giữa mỗi câu để không vượt 15 req/phút
                            }
                        }
                        Files.writeString(outPath, sb.toString(), StandardCharsets.UTF_8);
                        System.out.println("\n>>> DA LUU KET QUA VAO FILE: " + outPath.toAbsolutePath());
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
}