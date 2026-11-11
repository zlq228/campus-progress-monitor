package com.campusprogress.monitor;

import com.campusprogress.monitor.application.ApplicationService;
import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.persistence.Database;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import java.nio.file.*;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;
import static org.assertj.core.api.Assertions.assertThat;

class PersistenceRestartTest {
    ConfigurableApplicationContext open(Path dir) {
        return SpringApplication.run(MonitorApplication.class,
            "--monitor.data-dir=" + dir, "--monitor.notifications-enabled=false",
            "--monitor.scheduling-enabled=false", "--spring.main.web-application-type=none",
            "--logging.level.root=ERROR", "--spring.main.banner-mode=off");
    }
    @Test void stateHistoryAndPendingNotificationSurviveRestart() throws Exception {
        Path dir=Files.createTempDirectory("monitor-restart-test-");
        String check=id();
        Observation before=new Observation("restart-id","小红书","测试岗位",null,null,true,
            map("rawStatus","一面","recruitmentStatus","IN_PROGRESS","stage","INTERVIEW","round",null,"arrangements",List.of()));
        Observation failed=new Observation("restart-id","小红书","测试岗位",null,null,true,
            map("rawStatus","一面未通过","recruitmentStatus","FAILED","stage","INTERVIEW","round",null,"arrangements",List.of()));
        try(var context=open(dir)) {
            Database db=context.getBean(Database.class);
            db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','RUNNING',?)",check,now());
            ApplicationService service=context.getBean(ApplicationService.class);
            service.apply("xiaohongshu",check,new CollectionBatch(List.of(before),true));
            service.apply("xiaohongshu",check,new CollectionBatch(List.of(failed),true));
        }
        try(var context=open(dir)) {
            Database db=context.getBean(Database.class);
            assertThat(db.one("SELECT * FROM applications").get("monitoring_status")).isEqualTo("STOPPED");
            assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM application_observations",Integer.class)).isEqualTo(2);
            assertThat(db.one("SELECT * FROM change_events").get("read_at")).isNull();
            assertThat(db.one("SELECT * FROM notification_deliveries").get("status")).isIn("PENDING","DISABLED");
            assertThat(db.one("SELECT * FROM check_runs").get("status")).isEqualTo("INTERRUPTED");
            context.getBean(ApplicationService.class).apply("xiaohongshu",check,new CollectionBatch(List.of(failed),true));
            assertThat(db.jdbc.queryForObject("SELECT COUNT(*) FROM change_events",Integer.class)).isEqualTo(1);
        }
    }
}
