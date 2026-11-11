package com.campusprogress.monitor;

import com.campusprogress.monitor.application.*;
import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.persistence.Database;
import com.campusprogress.monitor.platform.PlatformMonitor;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.*;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class MonitorIntegrationTest {
    static Path data;
    static {try{data=Files.createTempDirectory("campus-monitor-test-");}catch(Exception e){throw new RuntimeException(e);}}
    @DynamicPropertySource static void config(DynamicPropertyRegistry r){r.add("monitor.data-dir",()->data.toString());r.add("monitor.notifications-enabled",()->false);r.add("monitor.scheduling-enabled",()->false);}
    @Autowired Database db;
    @Autowired ApplicationService applications;
    @Autowired QueryService queries;
    @Autowired XiaohongshuParser parser;
    @Autowired PlatformMonitor monitor;
    @Autowired MockMvc http;
    String check;
    @BeforeEach void reset(){
        for(String table:List.of("notification_deliveries","change_events","application_observations","applications","check_runs","login_sessions"))db.jdbc.update("DELETE FROM "+table);
        db.jdbc.update("UPDATE platforms SET initial_sync_completed=0,last_error_code=NULL,auth_state='UNKNOWN',check_health='NEVER',last_attempt_at=NULL,next_check_at=NULL");
        check=id();db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','SUCCEEDED',?)",check,now());
    }
    Observation observation(String raw,String result){return new Observation("source-1","小红书","测试岗位","测试批次","https://job.xiaohongshu.com/campus/record",true,map("rawStatus",raw,"recruitmentStatus",result,"stage","INTERVIEW","round",null,"arrangements",List.of(),"deadline",null,"sourceUpdatedAt",null));}
    void apply(Observation...rows){applications.apply("xiaohongshu",check,new CollectionBatch(List.of(rows),true));}
    int count(String table){return db.jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class);}
    @Test void baselineAndUnchangedAreSilent(){apply(observation("等待一面","IN_PROGRESS"));apply(observation("等待一面","IN_PROGRESS"));assertThat(count("applications")).isEqualTo(1);assertThat(count("application_observations")).isEqualTo(1);assertThat(count("change_events")).isZero();}
    @Test void initialFailedAndDraftAreIgnored(){
        apply(observation("未通过","FAILED"),new Observation("draft","小红书","草稿",null,null,false,observation("未提交","IN_PROGRESS").snapshot()));assertThat(count("applications")).isZero();
    }
    @Test void failureArchivesAndKeepsUnreadNotification(){
        apply(observation("二面中","IN_PROGRESS"));apply(observation("二面未通过","FAILED"));
        assertThat(db.one("SELECT * FROM applications").get("monitoring_status")).isEqualTo("STOPPED");
        assertThat(count("notification_deliveries")).isEqualTo(1);assertThat(count("change_events WHERE read_at IS NULL")).isEqualTo(1);
        apply(observation("又出现旧状态","IN_PROGRESS"));assertThat(db.one("SELECT * FROM applications").get("raw_status")).isEqualTo("二面未通过");
        assertThat((List<?>)queries.applications("STOPPED",null,null,null,null,false,1,20).get("items")).hasSize(1);
    }
    @Test void offerAndLaterChangesRemainMonitored(){apply(observation("面试中","IN_PROGRESS"));apply(observation("Offer已发","OFFERED"));apply(observation("签约时间已调整","OFFERED"));assertThat(db.one("SELECT * FROM applications").get("monitoring_status")).isEqualTo("MONITORING");assertThat(count("change_events")).isEqualTo(2);}
    @Test void returnToEarlierStateIsANewEvent(){apply(observation("一面","IN_PROGRESS"));apply(observation("二面","IN_PROGRESS"));apply(observation("一面","IN_PROGRESS"));assertThat(count("change_events")).isEqualTo(2);assertThat(count("application_observations")).isEqualTo(3);}
    @Test void missingOrPartialIsNotFailure(){apply(observation("等待结果","IN_PROGRESS"));applications.apply("xiaohongshu",check,new CollectionBatch(List.of(),false));assertThat(db.one("SELECT * FROM applications").get("verification_state")).isEqualTo("CURRENT");apply();var a=db.one("SELECT * FROM applications");assertThat(a.get("verification_state")).isEqualTo("MISSING");assertThat(a.get("monitoring_status")).isEqualTo("MONITORING");assertThat(count("change_events")).isZero();}
    @Test void withdrawalCancellationAndUnspecifiedEndArchive(){for(String result:List.of("WITHDRAWN","CANCELLED","ENDED")){reset();apply(observation("等待处理","IN_PROGRESS"));apply(observation("官网明确结束",result));assertThat(db.one("SELECT * FROM applications").get("monitoring_status")).isEqualTo("STOPPED");assertThat(db.one("SELECT * FROM change_events").get("type")).isEqualTo("APPLICATION_ENDED");}}
    @Test void sourceTimestampAloneDoesNotCreateProgressEvent(){var o=observation("面试中","IN_PROGRESS");apply(o);var snapshot=new LinkedHashMap<>(o.snapshot());snapshot.put("sourceUpdatedAt","2026-11-11T10:00:00Z");apply(new Observation(o.sourceId(),o.company(),o.position(),o.batch(),o.detailUrl(),true,snapshot));assertThat(count("change_events")).isZero();}
    @Test void alibabaEnglishStageNamesDoNotMakeAuthenticatedStatusesUnmapped()throws Exception{
        var parser=new AlibabaParser();
        for(var pair:Map.of("INTERVIEW","面试中","ENTERED","已入职").entrySet()){
            reset();
            var response=db.mapper.readTree("""
              {"success":true,"content":{"totalCount":1,"datas":[{"id":"fixture-english-stage","position":"虚构岗位","status":"%s","flows":[{"name":"%s","type":"%s","status":"PROCESS"}]}]}}
              """.formatted(pair.getValue(),pair.getKey(),pair.getKey()));
            applications.apply("alibaba",check,new CollectionBatch(parser.parse(response,false),true));
            var record=(Map<?,?>)((List<?>)queries.applications("MONITORING","alibaba",null,null,null,false,1,20).get("items")).get(0);
            assertThat(record.get("verificationState")).isEqualTo("CURRENT");
            assertThat(record.get("stage")).isEqualTo(pair.getKey().equals("INTERVIEW")?"INTERVIEW":"OFFER");
        }
    }
    @Test void resolvingUnknownStageDoesNotInventRecruitmentProgress(){
        var known=observation("面试中 · INTERVIEW","IN_PROGRESS");var unknown=new LinkedHashMap<>(known.snapshot());unknown.put("stage","UNKNOWN");
        apply(new Observation(known.sourceId(),known.company(),known.position(),known.batch(),known.detailUrl(),true,unknown));
        apply(known);
        assertThat(db.one("SELECT * FROM applications").get("verification_state")).isEqualTo("CURRENT");
        assertThat(db.one("SELECT * FROM applications").get("stage")).isEqualTo("INTERVIEW");
        assertThat(count("change_events")).isZero();
        assertThat(count("application_observations")).isEqualTo(1);
        apply(known);assertThat(count("change_events")).isZero();
    }
    @Test void transactionRollsBackStateIfEventCannotBeStored(){apply(observation("一面","IN_PROGRESS"));db.jdbc.execute("CREATE TRIGGER fail_event BEFORE INSERT ON change_events BEGIN SELECT RAISE(ABORT,'test rollback'); END");try{assertThatThrownBy(()->apply(observation("二面未通过","FAILED"))).isInstanceOf(RuntimeException.class);assertThat(db.one("SELECT * FROM applications").get("raw_status")).isEqualTo("一面");assertThat(count("application_observations")).isEqualTo(1);}finally{db.jdbc.execute("DROP TRIGGER fail_event");}}
    @Test void attentionDeduplicatesUntilRecovery(){applications.attention("xiaohongshu",check,"LOGIN_REQUIRED","需要登录");applications.attention("xiaohongshu",check,"LOGIN_REQUIRED","需要登录");assertThat(count("change_events")).isEqualTo(1);assertThat(count("applications")).isZero();}
    @Test void parserUsesOnlyCurrentNodesAndPreservesCompletedMeaning()throws Exception{
        String sample="""
          {"success":true,"data":[{"interviewId":"safe-id","positionName":"后端开发","projectName":"校园招聘","statusGroup":"doing","steps":[{"stepName":"简历筛选","stepStatus":"done"},{"stepName":"一面","stepStatus":"doing"},{"stepName":"Offer","stepStatus":"todo"}]}]}
          """;
        var o=parser.parse(db.mapper.readTree(sample)).observations().get(0);assertThat(o.result()).isEqualTo("IN_PROGRESS");assertThat(o.snapshot().get("rawStatus")).isEqualTo("一面（进行中）");
        var done=parser.parse(db.mapper.readTree(sample.replace("\"doing\"},{\"stepName\":\"Offer", "\"done\"},{\"stepName\":\"Offer"))).observations().get(0);
        assertThat(done.snapshot().get("rawStatus").toString()).contains("已完成").doesNotContain("通过");
    }
    @Test void explicitFailureInAnActiveStepDoesNotRequireOverallGroupToCatchUp()throws Exception{
        var r=db.mapper.readTree("{\"success\":true,\"data\":[{\"interviewId\":\"failure-step\",\"positionName\":\"测试岗位\",\"statusGroup\":\"doing\",\"steps\":[{\"stepName\":\"一面未通过\",\"stepStatus\":\"done\"}]}]}");
        assertThat(parser.parse(r).observations().get(0).result()).isEqualTo("FAILED");
    }
    @Test void malformedRecordAndExpiredLoginAreNotEmptySuccess()throws Exception{
        assertThatThrownBy(()->parser.parse(db.mapper.readTree("{\"success\":true,\"data\":{}}"))).isInstanceOf(CollectionException.class);
        assertThatThrownBy(()->parser.parse(db.mapper.readTree("{\"code\":-101}"))).isInstanceOf(CollectionException.class).hasMessageContaining("登录");
    }
    @Test void readAllUsesCutoffAndReadIsIdempotent(){apply(observation("一面","IN_PROGRESS"));apply(observation("二面","IN_PROGRESS"));var event=db.one("SELECT * FROM change_events");long at=((Number)event.get("occurred_at")).longValue();queries.readAll(at-1);assertThat(count("change_events WHERE read_at IS NULL")).isEqualTo(1);queries.read(event.get("id").toString());queries.read(event.get("id").toString());assertThat(count("change_events WHERE read_at IS NULL")).isZero();}
    @Test void apiAndLocalWriteProtection()throws Exception{
        http.perform(get("/api/v1/platforms")).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].availability").value("AVAILABLE")).andExpect(jsonPath("$.items[1].availability").value("AVAILABLE"));
        http.perform(post("/api/v1/platforms/alibaba/checks").contentType("application/json")).andExpect(status().isForbidden());
        http.perform(post("/api/v1/platforms/not-a-platform/checks").header("X-Monitor-Request","1").contentType("application/json")).andExpect(status().isNotFound());
        http.perform(post("/api/v1/events/read-all").header("X-Monitor-Request","1").header("Origin","https://example.com").contentType("application/json").content("{\"cutoff\":\"2026-01-01T00:00:00Z\"}")).andExpect(status().isForbidden());
        http.perform(get("/api/v1/applications?pageSize=999")).andExpect(status().isBadRequest());
    }
    @Test void activeTaskIsReused(){db.jdbc.update("UPDATE check_runs SET status='QUEUED' WHERE id=?",check);var result=monitor.submit("xiaohongshu","MANUAL",0);assertThat(result.get("checkRunId")).isEqualTo(check);assertThat(count("check_runs")).isEqualTo(1);}
    @Test void unstartedWishWithApplyTimeIsNotMonitored()throws Exception{
        var response=db.mapper.readTree("""
          {"success":true,"data":[
            {"interviewId":"active","positionName":"当前志愿","statusGroup":"doing","steps":[{"stepName":"简历筛选","stepStatus":"doing"}]},
            {"interviewId":"waiting","positionName":"未开始志愿","statusGroup":"todo","applyTime":"2026-03-30 21:00:00","steps":[{"stepName":"简历筛选","stepStatus":"doing"}]}
          ]}
          """);
        var batch=parser.parse(response);
        assertThat(batch.observations().get(1).submitted()).isTrue();
        assertThat(batch.observations().get(1).monitorEligible()).isFalse();
        applications.apply("xiaohongshu",check,batch);
        assertThat(count("applications")).isEqualTo(1);
        assertThat(db.one("SELECT * FROM applications").get("source_application_id")).isEqualTo("active");
    }
    @Test void previouslyImportedUnstartedWishLeavesMonitoringWithoutFalseFailure(){
        var active=new Observation("active","小红书","当前志愿",null,null,true,observation("筛选中","IN_PROGRESS").snapshot());
        var waiting=new Observation("waiting","小红书","未开始志愿",null,null,true,observation("筛选中","IN_PROGRESS").snapshot());
        apply(active,waiting);
        var excluded=new Observation(waiting.sourceId(),waiting.company(),waiting.position(),waiting.batch(),waiting.detailUrl(),true,false,waiting.snapshot());
        apply(active,excluded);
        assertThat(queries.dashboard().get("monitoringCount")).isEqualTo(1);
        assertThat((List<?>)queries.applications("MONITORING",null,null,null,null,false,1,20).get("items")).hasSize(1);
        assertThat(count("applications WHERE monitoring_status='STOPPED'")).isZero();
        assertThat(count("change_events")).isZero();
        assertThat(count("application_observations")).isEqualTo(2);
        // Later activation resumes the wish; never hard-code the first application forever.
        var previousActive=new Observation(active.sourceId(),active.company(),active.position(),active.batch(),active.detailUrl(),true,false,active.snapshot());
        apply(previousActive,waiting);
        assertThat(db.one("SELECT monitor_eligible FROM applications WHERE source_application_id='waiting'").get("monitor_eligible")).isEqualTo(1);
        assertThat(queries.dashboard().get("monitoringCount")).isEqualTo(1);
    }
    @Test void finishedFormerlyActiveWishStillNotifiesAndArchives()throws Exception{
        apply(observation("一面中","IN_PROGRESS"));
        var response=db.mapper.readTree("""
          {"success":true,"data":[{"interviewId":"source-1","positionName":"测试岗位","statusGroup":"finished","steps":[{"stepName":"一面未通过","stepStatus":"done"}]}]}
          """);
        applications.apply("xiaohongshu",check,parser.parse(response));
        assertThat(db.one("SELECT * FROM applications").get("monitoring_status")).isEqualTo("STOPPED");
        assertThat(db.one("SELECT * FROM change_events").get("type")).isEqualTo("APPLICATION_FAILED");
    }
    @Test void multipleActiveWishesAreNotSilentlyReducedToAnArbitraryOne()throws Exception{
        var response=db.mapper.readTree("""
          {"success":true,"data":[
            {"interviewId":"a","positionName":"岗位A","statusGroup":"doing","steps":[]},
            {"interviewId":"b","positionName":"岗位B","statusGroup":"doing","steps":[]}
          ]}
          """);
        assertThatThrownBy(()->parser.parse(response)).isInstanceOf(CollectionException.class).hasMessageContaining("多个正在进行");
    }
}
