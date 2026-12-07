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
import java.util.concurrent.atomic.AtomicInteger;
import static com.campusprogress.monitor.persistence.Database.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Deterministic login lifecycle tests: no real browser or credentials. */
@SpringBootTest
class LoginRecoveryTest {
    static Path data;
    static {try{data=Files.createTempDirectory("login-recovery-test-");}catch(Exception e){throw new RuntimeException(e);}}
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("monitor.data-dir",()->data.toString());r.add("monitor.notifications-enabled",()->false);r.add("monitor.scheduling-enabled",()->false);}
    @Autowired Database db;
    @Autowired ApplicationService applications;
    @Autowired QueryService query;
    @Autowired MonitorConfig config;
    BrowserWorker worker;
    Queue<Runnable> queue;
    String session;
    AtomicInteger reads;
    CollectionBatch batch;
    RuntimeException failure;
    PlatformMonitor monitor;
    @BeforeEach void reset(){
        for(String table:List.of("notification_deliveries","change_events","application_observations","applications","check_runs","login_sessions"))db.jdbc.update("DELETE FROM "+table);
        db.jdbc.update("UPDATE platforms SET initial_sync_completed=0,last_error_code='LOGIN_REQUIRED',auth_state='LOGIN_REQUIRED',check_health='ERROR',last_attempt_at=NULL,next_check_at=NULL,last_success_at=NULL");
        worker=mock(BrowserWorker.class);when(worker.page(eq("huawei"),eq(true),anyString())).thenReturn(mock(Page.class));
        queue=new ArrayDeque<>();doAnswer(call->{queue.add(call.getArgument(0));return null;}).when(worker).submit(any());
        reads=new AtomicInteger();failure=null;
        var observation=new Observation("fixture-recovered","华为","虚构测试岗位",null,"https://career.huawei.com/cn/personal-center",true,map("rawStatus","面试中","recruitmentStatus","IN_PROGRESS","stage","INTERVIEW","round",null,"arrangements",List.of(),"progressNodes",List.of(),"deadline",null,"sourceUpdatedAt",null));
        batch=new CollectionBatch(List.of(observation),true);
        var adapter=new PlatformAdapter(){public String platformId(){return "huawei";}public String recordUrl(){return "https://career.huawei.com/";}public CollectionBatch collect(Page page){
            if(failure!=null)throw failure;
            if(reads.incrementAndGet()>1)throw new CollectionException("PARSE_ERROR","虚构的重复读取失败");
            return batch;
        }};
        monitor=new PlatformMonitor(db,worker,applications,query,config,List.of(adapter));
        session=id();long at=now();
        db.jdbc.update("INSERT INTO login_sessions(id,platform_id,status,created_at,expires_at,safe_message) VALUES(?,'huawei','WAITING_USER',?,?,?)",session,at,at+600000,"虚构验证");
    }
    void execute(){while(!queue.isEmpty())queue.remove().run();}
    @Test void successfulVerificationUsesTheSameReadToSaveRecordsAndClearAttention(){
        monitor.verify(session);execute();
        assertThat(reads.get()).isEqualTo(1);
        assertThat(query.login(session).get("status")).isEqualTo("SUCCEEDED");
        var platform=db.one("SELECT * FROM platforms WHERE id='huawei'");
        assertThat(platform.get("auth_state")).isEqualTo("VALID");
        assertThat(platform.get("check_health")).isEqualTo("OK");
        assertThat(platform.get("last_error_code")).isNull();
        assertThat(platform.get("last_success_at")).isNotNull();
        assertThat(db.one("SELECT * FROM check_runs").get("status")).isEqualTo("SUCCEEDED");
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM applications",Integer.class)).isEqualTo(1);
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM change_events",Integer.class)).isZero();
    }
    @Test void failedVerificationDoesNotClearTheWarningOrReplaceKnownRecords(){
        failure=new CollectionException("PARSE_ERROR","虚构的流程字段变化");
        monitor.verify(session);execute();
        assertThat(query.login(session).get("status")).isEqualTo("WAITING_USER");
        assertThat(db.one("SELECT * FROM platforms WHERE id='huawei'").get("check_health")).isEqualTo("ERROR");
        assertThat(db.one("SELECT * FROM check_runs").get("error_code")).isEqualTo("PARSE_ERROR");
        assertThat(db.one("SELECT * FROM platforms WHERE id='huawei'").get("last_success_at")).isNull();
    }
    @Test void cancelledVerificationCannotPublishARecoveredState(){
        monitor.verify(session);monitor.cancel(session);execute();
        assertThat(query.login(session).get("status")).isEqualTo("CANCELLED");
        assertThat(db.one("SELECT * FROM platforms WHERE id='huawei'").get("check_health")).isEqualTo("ERROR");
        assertThat(db.jdbc.queryForObject("SELECT count(*) FROM applications",Integer.class)).isZero();
    }
    @Test void partialReadDoesNotPretendTheWholePlatformRecovered(){
        batch=new CollectionBatch(batch.observations(),false);monitor.verify(session);execute();
        assertThat(reads.get()).isEqualTo(1);
        assertThat(db.one("SELECT * FROM platforms WHERE id='huawei'").get("check_health")).isEqualTo("PARTIAL");
        assertThat(db.one("SELECT * FROM platforms WHERE id='huawei'").get("last_success_at")).isNull();
        assertThat(db.one("SELECT * FROM check_runs").get("status")).isEqualTo("PARTIAL");
    }
    @Test void slowManualLoginDoesNotLoseItsWindowOrAllowBackgroundChecks(){
        db.jdbc.update("UPDATE login_sessions SET expires_at=? WHERE id=?",now()-1,session);
        config.setSchedulingEnabled(true);
        try{monitor.schedule();execute();}finally{config.setSchedulingEnabled(false);}
        assertThat(query.login(session).get("status")).isEqualTo("WAITING_USER");
        verify(worker,never()).close("huawei");
        verify(worker).preserveSession("huawei");
        assertThatThrownBy(()->monitor.submit("huawei","MANUAL",0)).hasMessageContaining("正在等待登录");
        monitor.verify(session);execute();
        assertThat(query.login(session).get("status")).isEqualTo("SUCCEEDED");
    }
    @Test void anExpiredSessionCanBeContinuedWhenNoNewerTaskExists(){
        db.jdbc.update("UPDATE login_sessions SET status='EXPIRED',finished_at=? WHERE id=?",now(),session);
        monitor.verify(session);execute();
        assertThat(query.login(session).get("status")).isEqualTo("SUCCEEDED");
        assertThat(reads.get()).isEqualTo(1);
    }
}
