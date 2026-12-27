package com.example.docsportal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Điểm khởi chạy chính của ứng dụng Spring Boot docs-portal.
 */
@SpringBootApplication
public class DocsPortalApplication {

    private static final Logger log = LoggerFactory.getLogger(DocsPortalApplication.class);

    public static void main(String[] args) {
        SpringApplication.run(DocsPortalApplication.class, args);
        log.info("\n\nSERVER STARTED SUCCESSFULLY.\n\n");
    }
}
