package com.campusprogress.monitor.persistence;

import com.campusprogress.monitor.system.MonitorConfig;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import static com.campusprogress.monitor.persistence.Database.now;

@Component
public class DatabaseMaintenance {
    private final Database db;
    private final MonitorConfig config;
    public DatabaseMaintenance(Database db, MonitorConfig config) { this.db=db; this.config=config; }
    @Scheduled(fixedDelay=21600000,initialDelay=21600000)
    public void cleanOldOperationalRecords() {
        if(!config.isSchedulingEnabled()) return;
        long cutoff=now()-30L*24*60*60*1000;
        db.tx.executeWithoutResult(tx->{
            db.jdbc.update("DELETE FROM check_runs WHERE finished_at<? AND status NOT IN ('QUEUED','RUNNING') AND NOT EXISTS (SELECT 1 FROM application_observations o WHERE o.check_run_id=check_runs.id) AND NOT EXISTS (SELECT 1 FROM change_events e WHERE e.check_run_id=check_runs.id)",cutoff);
            db.jdbc.update("DELETE FROM login_sessions WHERE finished_at<? AND status NOT IN ('OPENING','WAITING_USER','VERIFYING')",cutoff);
        });
    }
}
