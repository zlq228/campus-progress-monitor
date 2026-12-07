package com.campusprogress.monitor;

import com.campusprogress.monitor.application.*;
import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.persistence.Database;
import com.campusprogress.monitor.platform.PlatformMonitor;
import com.campusprogress.monitor.system.MonitorConfig;
import com.microsoft.playwright.Page;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.nio.file.*;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class CollectionRecoveryTest {
    static Path data;
    static {try{data=Files.createTempDirectory("collection-recovery-test-");}catch(Exception e){throw new RuntimeException(e);}}
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("monitor.data-dir",()->data.toString());r.add("monitor.notifications-enabled",()->false);r.add("monitor.scheduling-enabled",()->false);}
    @Autowired Database db;
    @Autowired ApplicationService applications;
    @Autowired QueryService query;
    @Autowired MonitorConfig config;
    BrowserWorker worker;
    PlatformMonitor monitor;
    Queue<Runnable> queued, deferred;
    List<Long> delays;
    CollectionException failure;
    CollectionBatch batch;
    @BeforeEach void reset(){
        for(String table:List.of("notification_deliveries","change_events","application_observations","applications","check_runs","login_sessions"))db.jdbc.update("DELETE FROM "+table);
        db.jdbc.update("UPDATE platforms SET initial_sync_completed=0,last_error_code=NULL,auth_state='UNKNOWN',check_health='NEVER',last_attempt_at=NULL,next_check_at=NULL,last_success_at=NULL");
        worker=mock(BrowserWorker.class);when(worker.page(eq("kuaishou"),anyBoolean(),anyString())).thenReturn(mock(Page.class));
        queued=new ArrayDeque<>();deferred=new ArrayDeque<>();delays=new ArrayList<>();
        doAnswer(call->{queued.add(call.getArgument(0));return null;}).when(worker).submit(any());
        doAnswer(call->{deferred.add(call.getArgument(0));delays.add(call.getArgument(1));return null;}).when(worker).defer(any(),anyLong());
        failure=new CollectionException("SOURCE_UNAVAILABLE","虚构的官网故障");batch=new CollectionBatch(List.of(),true);
        var adapter=new PlatformAdapter(){public String platformId(){return "kuaishou";}public String recordUrl(){return "https://campus.kuaishou.cn/";}public CollectionBatch collect(Page page){
            if(failure!=null)throw failure;return batch;
        }};
        monitor=new PlatformMonitor(db,worker,applications,query,config,List.of(adapter));
    }
    String start(){var accepted=monitor.submit("kuaishou","MANUAL",0);queued.remove().run();return accepted.get("checkRunId").toString();}
    void retry(){deferred.remove().run();queued.remove().run();}
    @Test void transientFailureRecoversWithinTheSameTaskWithoutFalseLoginWarnings(){
        String task=start();
        assertThat(query.check(task).get("status")).isEqualTo("QUEUED");
        assertThat(query.check(task).get("attempt")).isEqualTo(1);
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'").get("auth_state")).isEqualTo("UNKNOWN");
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM change_events",Integer.class)).isZero();
        assertThat(monitor.submit("kuaishou","MANUAL",0).get("checkRunId")).isEqualTo(task);
        failure=null;retry();
        assertThat(query.check(task)).containsEntry("status","SUCCEEDED").containsEntry("message",null).containsEntry("errorCode",null);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM check_runs",Integer.class)).isEqualTo(1);
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'")).containsEntry("auth_state","VALID").containsEntry("check_health","OK").containsEntry("last_error_code",null);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM change_events",Integer.class)).isZero();
        assertThat(delays).containsExactly(3000L);
        verify(worker,times(2)).close("kuaishou");
    }
    @Test void repeatedFailureStopsAfterTwoRetriesAndProducesOneWarning(){
        String task=start();retry();retry();
        assertThat(query.check(task)).containsEntry("status","FAILED").containsEntry("attempt",2).containsEntry("errorCode","SOURCE_UNAVAILABLE");
        assertThat(deferred).isEmpty();assertThat(queued).isEmpty();
        assertThat(delays).containsExactly(3000L,12000L);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM change_events WHERE type='PLATFORM_ATTENTION'",Integer.class)).isEqualTo(1);
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'").get("auth_state")).isEqualTo("UNKNOWN");
        verify(worker,times(3)).close("kuaishou");
    }
    @Test void expiredLoginStopsImmediatelyWithoutNetworkRetries(){
        failure=new CollectionException("LOGIN_REQUIRED","虚构登录过期");String task=start();
        assertThat(query.check(task).get("status")).isEqualTo("LOGIN_REQUIRED");
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'")).containsEntry("auth_state","LOGIN_REQUIRED").containsEntry("next_check_at",null);
        assertThat(deferred).isEmpty();
    }
    @Test void forbiddenReadPausesBackgroundChecksWithoutChangingKnownLoginState(){
        db.jdbc.update("UPDATE platforms SET auth_state='VALID' WHERE id='kuaishou'");
        failure=new CollectionException("VERIFICATION_REQUIRED","虚构人工验证");String task=start();
        assertThat(query.check(task)).containsEntry("status","FAILED").containsEntry("attempt",0);
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'")).containsEntry("auth_state","VALID").containsEntry("next_check_at",null);
        config.setSchedulingEnabled(true);
        try{monitor.schedule();}finally{config.setSchedulingEnabled(false);}
        assertThat(deferred).isEmpty();assertThat(queued).isEmpty();
    }
    @Test void schemaErrorsPreserveExistingProgressAndDoNotRetry(){
        batch=new CollectionBatch(List.of(new Observation("fixture-active","快手","虚构测试岗位",null,"https://campus.kuaishou.cn/",true,
            map("rawStatus","等待一面","recruitmentStatus","IN_PROGRESS","stage","INTERVIEW","round",null,"arrangements",List.of(),"progressNodes",List.of()))),true);
        failure=null;start();
        db.jdbc.update("UPDATE platforms SET last_attempt_at=NULL WHERE id='kuaishou'");
        failure=new CollectionException("PARSE_ERROR","虚构官网字段变化");String task=start();
        assertThat(query.check(task)).containsEntry("status","FAILED").containsEntry("attempt",0);
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'")).containsEntry("auth_state","VALID").containsEntry("check_health","ERROR");
        assertThat(db.one("SELECT * FROM applications").get("raw_status")).isEqualTo("等待一面");
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM application_observations",Integer.class)).isEqualTo(1);
        assertThat(deferred).isEmpty();
    }
    @Test void rateLimitedRequestsRespectTheServerWaitAndDoNotRetryLongDelaysEarly(){
        failure=new CollectionException("RATE_LIMITED","虚构限流",90000);String task=start();
        assertThat(query.check(task).get("status")).isEqualTo("QUEUED");
        assertThat(delays).containsExactly(90000L);
        failure=new CollectionException("RATE_LIMITED","虚构长时间限流",7200000);retry();
        assertThat(query.check(task).get("status")).isEqualTo("FAILED");assertThat(deferred).isEmpty();
        long next=((Number)db.one("SELECT next_check_at FROM platforms WHERE id='kuaishou'").get("next_check_at")).longValue();
        assertThat(next).isGreaterThanOrEqualTo(now()+7199000);
    }
    String login(){
        String session=id();long at=now();db.jdbc.update("INSERT INTO login_sessions(id,platform_id,status,created_at,expires_at) VALUES(?,'kuaishou','WAITING_USER',?,?)",session,at,at+600000);
        monitor.verify(session);queued.remove().run();return session;
    }
    @Test void loginVerificationAutomaticallyRecoversFromTemporaryReadFailure(){
        String session=login();assertThat(query.login(session).get("status")).isEqualTo("VERIFYING");
        failure=null;retry();
        assertThat(query.login(session).get("status")).isEqualTo("SUCCEEDED");
        assertThat(db.one("SELECT * FROM check_runs")).containsEntry("status","SUCCEEDED").containsEntry("attempt",1);
        verify(worker,times(2)).close("kuaishou");
    }
    @Test void cancellingLoginDuringRetryCannotPublishASuccessfulRecovery(){
        String session=login();monitor.cancel(session);queued.remove().run();
        failure=null;deferred.remove().run();
        assertThat(queued).isEmpty();assertThat(query.login(session).get("status")).isEqualTo("CANCELLED");
        assertThat(db.one("SELECT * FROM check_runs").get("status")).isEqualTo("INTERRUPTED");
        assertThat(db.one("SELECT * FROM platforms WHERE id='kuaishou'").get("last_success_at")).isNull();
    }
}
