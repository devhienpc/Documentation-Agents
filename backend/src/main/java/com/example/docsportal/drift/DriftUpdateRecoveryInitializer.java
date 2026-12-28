package com.example.docsportal.drift;

import com.example.docsportal.domain.DriftUpdateRepository;
import com.example.docsportal.domain.DriftUpdateRepository.UpdateJob;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Phục hồi trạng thái bị kẹt UPDATING khi Backend khởi động lại.
 * Phối hợp với DriftUpdateRepository (phần phục hồi của Vy):
 * - Tìm các analysis_jobs cập nhật drift còn kẹt ở trạng thái 'processing'.
 * - Đánh dấu thất bại với mã lỗi INTERRUPTED_BY_RESTART, hoàn nguyên cảnh báo về OPEN,
 *   xóa update_job_id và giữ nguyên toàn bộ tài liệu / snapshot cũ.
 * - Dọn các cảnh báo mồ côi kẹt UPDATING không còn job processing tương ứng và các project kẹt 'processing'.
 */
@Component
@Order(3)
public class DriftUpdateRecoveryInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DriftUpdateRecoveryInitializer.class);
    public static final String CODE_INTERRUPTED_BY_RESTART = "INTERRUPTED_BY_RESTART";

    private final DriftUpdateRepository driftUpdateRepository;
    private final boolean enabled;

    public DriftUpdateRecoveryInitializer(
            DriftUpdateRepository driftUpdateRepository,
            @Value("${drift.recovery.enabled:true}") boolean enabled
    ) {
        this.driftUpdateRepository = driftUpdateRepository;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            return;
        }
        recoverStuckUpdates();
    }

    @Transactional
    public int recoverStuckUpdates() {
        List<UpdateJob> stuckJobs = driftUpdateRepository.findProcessingJobs();
        int recoveredJobs = 0;

        for (UpdateJob job : stuckJobs) {
            String message = "Tiến trình cập nhật bị gián đoạn khi máy chủ khởi động lại (job_id="
                    + job.jobId()
                    + "). Cảnh báo đã được đưa về OPEN và dữ liệu cũ được giữ nguyên, vui lòng bấm Cập nhật lại.";
            driftUpdateRepository.markJobFailed(job, CODE_INTERRUPTED_BY_RESTART, message);
            driftUpdateRepository.restoreProjectReadyIfNoActiveJobs(job.projectId());
            recoveredJobs++;
            log.warn("Đã phục hồi job cập nhật bị kẹt khi khởi động lại: projectId={}, jobId={}, commitSha={}",
                    job.projectId(), job.jobId(), job.commitSha());
        }

        int orphanAlerts = driftUpdateRepository.resetOrphanUpdatingAlerts();
        int stuckProjects = driftUpdateRepository.resetStuckProcessingProjects();

        if (recoveredJobs > 0 || orphanAlerts > 0 || stuckProjects > 0) {
            log.info("Hoàn tất phục hồi trạng thái Doc-Drift sau khởi động: jobs={}, orphanAlerts={}, projects={}",
                    recoveredJobs, orphanAlerts, stuckProjects);
        }
        return recoveredJobs + orphanAlerts;
    }
}
