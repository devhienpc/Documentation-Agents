package com.example.docsportal.ingestion;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Component
class AnalysisJobWorker {

    private static final Logger log = LoggerFactory.getLogger(AnalysisJobWorker.class);

    private final AnalysisRunRepository runs;
    private final AnalysisJobService analysis;
    private final TransactionTemplate claimTransaction;
    private final TransactionTemplate processing;
    private final boolean enabled;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(task ->
            new Thread(task, "project-analysis"));

    AnalysisJobWorker(
            AnalysisRunRepository runs, AnalysisJobService analysis, PlatformTransactionManager transactions,
            @Value("${app.analysis.worker-enabled:true}") boolean enabled
    ) {
        this.runs = runs;
        this.analysis = analysis;
        this.enabled = enabled;
        claimTransaction = new TransactionTemplate(transactions);
        processing = new TransactionTemplate(transactions);
        processing.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
    }

    @EventListener(ApplicationReadyEvent.class)
    void start() {
        if (enabled) {
            worker.scheduleWithFixedDelay(this::tick, 0, 500, TimeUnit.MILLISECONDS);
        }
    }

    @PreDestroy
    void stop() {
        worker.shutdownNow();
        try {
            worker.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private void tick() {
        try {
            runNext();
        } catch (RuntimeException ex) {
            if (!worker.isShutdown()) {
                log.error("Không thể xử lý hàng đợi phân tích", ex);
            }
        }
    }

    boolean runNext() {
        for (AnalysisRunRepository.Ticket ticket : runs.pending()) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            Boolean handled = claimTransaction.execute(tx -> {
                if (!runs.tryClaim(ticket.projectId())) {
                    return false;
                }
                // Khóa giữ trên bảng riêng. Các bước vẫn commit tiến trình cho API đọc.
                return processing.execute(work -> runs.findActive(ticket).map(run -> {
                    analysis.process(run);
                    return true;
                }).orElse(false));
            });
            if (Boolean.TRUE.equals(handled)) {
                return true;
            }
        }
        return false;
    }
}
