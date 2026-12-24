package com.example.docsportal.drift;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Bật Spring Scheduling cho tác vụ cron theo dõi commit mới của các dự án trong kho.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(
        prefix = "drift.monitor",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true
)
public class DriftMonitorSchedulingConfig {
}
