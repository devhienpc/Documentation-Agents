package com.example.docsportal.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration
@Profile("dev-ingest")
public class DevIngestRunner {

    private static final Logger log = LoggerFactory.getLogger(DevIngestRunner.class);

    @Bean
    public CommandLineRunner runDevIngest() {
        return args -> {
            log.info("Dev ingest disabled in chat-cli profile.");
        };
    }
}