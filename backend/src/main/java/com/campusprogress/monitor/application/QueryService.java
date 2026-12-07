package com.campusprogress.monitor.application;

import com.campusprogress.monitor.persistence.Database;
import com.campusprogress.monitor.system.ApiException;
import org.springframework.stereotype.Service;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;

@Service
public class QueryService {
    private final Database db;
    public QueryService(Database db){this.db=db;}
    public Map<String,Object> dashboard() {
        return map("monitoringCount",count("applications WHERE monitoring_status='MONITORING' AND monitor_eligible=1"),"historyCount",count("applications WHERE monitoring_status='STOPPED'"),
            "offerCount",count("applications WHERE monitoring_status='MONITORING' AND monitor_eligible=1 AND recruitment_status='OFFERED'"),"unreadCount",count("change_events WHERE read_at IS NULL"),
            "attentionPlatformCount",count("platforms WHERE availability='AVAILABLE' AND (auth_state='LOGIN_REQUIRED' OR check_health IN ('ERROR','PARTIAL'))"));
    }
    private int count(String sql){return db.jdbc.queryForObject("SELECT COUNT(*) FROM "+sql,Integer.class);}
    public Map<String,Object> platforms() {return map("items",db.jdbc.queryForList("SELECT * FROM platforms ORDER BY CASE id WHEN 'xiaohongshu' THEN 0 WHEN 'alibaba' THEN 1 WHEN 'kuaishou' THEN 2 ELSE 3 END").stream().map(this::platform).toList());}
    private Map<String,Object> platform(Map<String,Object> p) {
        var active=db.find("SELECT id FROM check_runs WHERE platform_id=? AND status IN ('QUEUED','RUNNING')",p.get("id"));
        var login=db.find("SELECT id FROM login_sessions WHERE platform_id=? AND status IN ('OPENING','WAITING_USER','VERIFYING')",p.get("id"));
        var lastError=p.get("last_error_code")==null?null:db.find("SELECT safe_error_message FROM check_runs WHERE platform_id=? AND error_code=? ORDER BY created_at DESC LIMIT 1",p.get("id"),p.get("last_error_code"));
        return map("id",p.get("id"),"displayName",p.get("display_name"),"availability",p.get("availability"),"enabled",((Number)p.get("enabled")).intValue()==1,
            "authState",p.get("auth_state"),"checkHealth",p.get("check_health"),"intervalSeconds",p.get("interval_seconds"),"lastAttemptAt",time(p.get("last_attempt_at")),
            "lastSuccessAt",time(p.get("last_success_at")),"nextCheckAt",time(p.get("next_check_at")),"activeCheckRunId",active==null?null:active.get("id"),
            "activeLoginSessionId",login==null?null:login.get("id"),"lastErrorCode",p.get("last_error_code"),"lastErrorMessage",lastError==null?null:lastError.get("safe_error_message"));
    }
    public Map<String,Object> check(String id) {
        var r=db.one("SELECT * FROM check_runs WHERE id=?",id);
        return map("id",r.get("id"),"platformId",r.get("platform_id"),"trigger",r.get("trigger"),"status",r.get("status"),"attempt",r.get("attempt"),
            "createdAt",time(r.get("created_at")),"startedAt",time(r.get("started_at")),"finishedAt",time(r.get("finished_at")),"observedCount",r.get("observed_count"),"changedCount",r.get("changed_count"),"errorCode",r.get("error_code"),"message",r.get("safe_error_message"));
    }
    public Map<String,Object> login(String id) {
        var r=db.one("SELECT * FROM login_sessions WHERE id=?",id);
        var check=db.find("SELECT id FROM check_runs WHERE platform_id=? AND trigger='LOGIN_RECOVERED' AND created_at>=? ORDER BY created_at DESC LIMIT 1",r.get("platform_id"),r.get("created_at"));
        return map("id",r.get("id"),"platformId",r.get("platform_id"),"status",r.get("status"),"createdAt",time(r.get("created_at")),"expiresAt",time(r.get("expires_at")),"finishedAt",time(r.get("finished_at")),"message",r.get("safe_message"),"checkRunId",check==null?null:check.get("id"));
    }
    public Map<String,Object> applications(String monitoring,String platform,String q,String stage,String result,boolean unread,int page,int size) {
        List<Object> args=new ArrayList<>();StringBuilder where=new StringBuilder(" WHERE a.monitoring_status=?");args.add(monitoring);
        if("MONITORING".equals(monitoring))where.append(" AND a.monitor_eligible=1");
        if(platform!=null&&!platform.isBlank()){where.append(" AND a.platform_id=?");args.add(platform);}
        if(q!=null&&!q.isBlank()){where.append(" AND (instr(lower(coalesce(a.company,'')),lower(?))>0 OR instr(lower(coalesce(a.position,'')),lower(?))>0)");args.add(q);args.add(q);}
        if(stage!=null&&!stage.isBlank()){where.append(" AND a.stage=?");args.add(stage);}
        if(result!=null&&!result.isBlank()){where.append(" AND a.recruitment_status=?");args.add(result);}
        if(unread)where.append(" AND EXISTS (SELECT 1 FROM change_events e WHERE e.application_id=a.id AND e.read_at IS NULL)");
        int total=db.jdbc.queryForObject("SELECT COUNT(*) FROM applications a"+where,Integer.class,args.toArray());
        args.add(size);args.add((page-1)*size);
        var items=db.jdbc.queryForList("SELECT a.* FROM applications a"+where+" ORDER BY coalesce(a.last_changed_at,a.first_seen_at) DESC,a.id LIMIT ? OFFSET ?",args.toArray()).stream().map(this::application).toList();
        return map("items",items,"page",page,"pageSize",size,"total",total);
    }
    private Map<String,Object> application(Map<String,Object> a) {
        int unread=db.jdbc.queryForObject("SELECT COUNT(*) FROM change_events WHERE application_id=? AND read_at IS NULL",Integer.class,a.get("id"));
        return map("id",a.get("id"),"platformId",a.get("platform_id"),"sourceApplicationId",a.get("source_application_id"),"company",a.get("company"),"position",a.get("position"),"recruitmentBatch",a.get("recruitment_batch"),"detailUrl",a.get("detail_url"),
            "rawStatus",a.get("raw_status"),"recruitmentStatus",a.get("recruitment_status"),"stage",a.get("stage"),"round",a.get("round"),"monitoringStatus",a.get("monitoring_status"),"monitorEligible",((Number)a.get("monitor_eligible")).intValue()==1,"stopReason",a.get("stop_reason"),"verificationState",a.get("verification_state"),"version",a.get("version"),"currentSnapshot",db.parse(a.get("current_snapshot_json")),
            "firstSeenAt",time(a.get("first_seen_at")),"lastObservedAt",time(a.get("last_observed_at")),"lastChangedAt",time(a.get("last_changed_at")),"endedAt",time(a.get("ended_at")),"unreadCount",unread);
    }
    public Map<String,Object> detail(String id) {return map("application",application(db.one("SELECT * FROM applications WHERE id=?",id)),"observations",observations(id,1,20));}
    public Map<String,Object> observations(String app,int page,int size) {
        db.one("SELECT id FROM applications WHERE id=?",app);
        var rows=db.jdbc.queryForList("SELECT * FROM application_observations WHERE application_id=? ORDER BY application_version DESC LIMIT ? OFFSET ?",app,size,(page-1)*size);
        var items=rows.stream().map(o->map("id",o.get("id"),"applicationVersion",o.get("application_version"),"checkRunId",o.get("check_run_id"),"observedAt",time(o.get("observed_at")),"sourceUpdatedAt",time(o.get("source_updated_at")),"snapshot",db.parse(o.get("snapshot_json")))).toList();
        return map("items",items,"page",page,"pageSize",size,"total",db.jdbc.queryForObject("SELECT COUNT(*) FROM application_observations WHERE application_id=?",Integer.class,app));
    }
    public Map<String,Object> events(boolean unread,String platform,String app,int page,int size) {
        StringBuilder where=new StringBuilder(" WHERE 1=1");List<Object> args=new ArrayList<>();
        if(unread)where.append(" AND e.read_at IS NULL");
        if(platform!=null&&!platform.isBlank()){where.append(" AND e.platform_id=?");args.add(platform);}
        if(app!=null&&!app.isBlank()){where.append(" AND e.application_id=?");args.add(app);}
        int total=db.jdbc.queryForObject("SELECT COUNT(*) FROM change_events e"+where,Integer.class,args.toArray());
        args.add(size);args.add((page-1)*size);
        var items=db.jdbc.queryForList("SELECT e.*,d.status delivery_status FROM change_events e LEFT JOIN notification_deliveries d ON d.event_id=e.id"+where+" ORDER BY e.occurred_at DESC,e.id DESC LIMIT ? OFFSET ?",args.toArray()).stream().map(this::event).toList();
        return map("items",items,"page",page,"pageSize",size,"total",total);
    }
    private Map<String,Object> event(Map<String,Object> e) {return map("id",e.get("id"),"platformId",e.get("platform_id"),"applicationId",e.get("application_id"),"type",e.get("type"),"title",e.get("title"),"summary",e.get("summary"),"before",db.parse(e.get("before_json")),"after",db.parse(e.get("after_json")),"changedFields",db.parse(e.get("changed_fields_json")),"occurredAt",time(e.get("occurred_at")),"sourceUpdatedAt",time(e.get("source_updated_at")),"readAt",time(e.get("read_at")),"deliveryStatus",e.get("delivery_status"));}
    public Map<String,Object> read(String id) {db.one("SELECT id FROM change_events WHERE id=?",id);db.jdbc.update("UPDATE change_events SET read_at=coalesce(read_at,?) WHERE id=?",now(),id);return event(db.one("SELECT e.*,d.status delivery_status FROM change_events e LEFT JOIN notification_deliveries d ON d.event_id=e.id WHERE e.id=?",id));}
    public Map<String,Object> readAll(long cutoff) {return map("changedCount",db.jdbc.update("UPDATE change_events SET read_at=? WHERE read_at IS NULL AND occurred_at<=?",now(),cutoff));}
}
