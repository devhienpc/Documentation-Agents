package com.example.docsportal.search;

import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Vô hiệu hóa {@code runMockIngest} trong môi trường JUnit test để {@code @SpringBootTest}
 * không gọi HTTP ra ngoài (tuân thủ yêu cầu kiểm thử offline không gọi mạng).
 */
@Configuration
public class TestRunnerOverrideConfig {

    @Bean
    static BeanPostProcessor disableRunMockIngestInTests() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                if ("runMockIngest".equals(beanName) && bean instanceof CommandLineRunner) {
                    return (CommandLineRunner) args -> {
                        // Bỏ qua gọi mạng tới mock-2.1 khi chạy JUnit test
                    };
                }
                return bean;
            }
        };
    }
}
