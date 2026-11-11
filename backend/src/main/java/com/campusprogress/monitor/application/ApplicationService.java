package com.campusprogress.monitor.application;

import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.persistence.Database;
import org.springframework.stereotype.Service;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import static com.campusprogress.monitor.persistence.Database.*;

@Service
public class ApplicationService {
    private final Database db;
    public ApplicationService(Database db){this.db=db;}
    public int apply(String platform,String checkId,CollectionBatch batch) {
        return db.tx.execute(status -> {
            boolean baseline=((Number)db.one("SELECT initial_sync_completed FROM platforms WHERE id=?",platform).get("initial_sync_completed")).intValue()==0;
            int changed=0;long at=now();Set<String> seen=new HashSet<>();
            for(Observation observation:batch.observations()) {
                seen.add(observation.sourceId());
                var old=db.find("SELECT * FROM applications WHERE platform_id=? AND source_application_id=?",platform,observation.sourceId());
                if(old!=null && "STOPPED".equals(old.get("monitoring_status")))continue;
                // 小红书未开始的志愿即使有投递时间，也不属于当前监控范围。
                // 旧版已导入的条目退出监控，但不伪造失败、不删除原有历史。
                if(!observation.monitorEligible() && !observation.ended()) {
                    if(old!=null)db.jdbc.update("UPDATE applications SET monitor_eligible=0 WHERE id=?",old.get("id"));
                    continue;
                }
                if(old!=null && ((Number)old.get("monitor_eligible")).intValue()==0 && observation.ended())continue;
                if(old==null && (!observation.submitted()||!observation.monitorEligible()||observation.ended()))continue;
                if(old!=null)db.jdbc.update("UPDATE applications SET monitor_eligible=1 WHERE id=?",old.get("id"));
                var snapshot=observation.snapshot();String json=db.json(snapshot), fingerprint=fingerprint(snapshot);
                if(old!=null && "UNKNOWN".equals(old.get("stage")) && !"UNKNOWN".equals(snapshot.get("stage")) && sameSourceWithResolvedStage(snapshot,old.get("current_snapshot_json"))) {
                    // Resolving our own stage classification is not a change on the recruiting site.
                    db.jdbc.update("UPDATE applications SET stage=?,fingerprint=?,current_snapshot_json=?,last_observed_at=?,verification_state=? WHERE id=?",snapshot.get("stage"),fingerprint,json,at,verification(observation),old.get("id"));
                    continue;
                }
                if(old!=null && fingerprint.equals(old.get("fingerprint"))) {
                    db.jdbc.update("UPDATE applications SET last_observed_at=?,verification_state=? WHERE id=?",at,verification(observation),old.get("id"));
                    continue;
                }
                String appId=old==null?id():old.get("id").toString();int version=old==null?1:((Number)old.get("version")).intValue()+1;
                String monitor=observation.ended()?"STOPPED":"MONITORING";
                Object ended=observation.ended()?at:null;
                if(old==null) {
                    db.jdbc.update("INSERT INTO applications(id,platform_id,source_application_id,company,position,recruitment_batch,detail_url,raw_status,recruitment_status,stage,round,monitoring_status,stop_reason,verification_state,version,fingerprint,current_snapshot_json,first_seen_at,last_observed_at,last_changed_at,ended_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        appId,platform,observation.sourceId(),observation.company(),observation.position(),observation.batch(),observation.detailUrl(),snapshot.get("rawStatus"),observation.result(),snapshot.get("stage"),snapshot.get("round"),monitor,observation.ended()?observation.result():null,verification(observation),version,fingerprint,json,at,at,null,ended);
                } else {
                    db.jdbc.update("UPDATE applications SET company=?,position=?,recruitment_batch=?,detail_url=?,raw_status=?,recruitment_status=?,stage=?,round=?,monitoring_status=?,stop_reason=?,verification_state=?,version=?,fingerprint=?,current_snapshot_json=?,last_observed_at=?,last_changed_at=?,ended_at=? WHERE id=?",
                        observation.company(),observation.position(),observation.batch(),observation.detailUrl(),snapshot.get("rawStatus"),observation.result(),snapshot.get("stage"),snapshot.get("round"),monitor,observation.ended()?observation.result():null,verification(observation),version,fingerprint,json,at,at,ended,appId);
                }
                db.jdbc.update("INSERT INTO application_observations(id,application_id,check_run_id,application_version,fingerprint,snapshot_json,observed_at,source_updated_at) VALUES(?,?,?,?,?,?,?,?)",id(),appId,checkId,version,fingerprint,json,at,null);
                // 已有记录的变化，即使初次完整同步尚未完成，也不可吞掉最终结果。
                if(old!=null || !baseline) {
                    String type=old==null?"NEW_APPLICATION":observation.result().equals("FAILED")?"APPLICATION_FAILED":observation.ended()?"APPLICATION_ENDED":observation.result().equals("OFFERED")?"OFFER_CHANGED":"PROGRESS_CHANGED";
                    Object before=old==null?null:db.parse(old.get("current_snapshot_json"));
                    var fields=new ArrayList<String>();
                    if(before instanceof Map<?,?> previous)for(String key:snapshot.keySet())if(!key.equals("sourceUpdatedAt")&&!Objects.equals(previous.get(key),snapshot.get(key)))fields.add(key);
                    String title=observation.company()+" · "+observation.position();
                    String summary=old==null?"新发现投递："+snapshot.get("rawStatus"):
                        Objects.equals(old.get("raw_status"),snapshot.get("rawStatus"))?"流程节点或安排有更新，当前："+snapshot.get("rawStatus"):
                        old.get("raw_status")+" → "+snapshot.get("rawStatus");
                    event(platform,appId,checkId,version,type,before,snapshot,fields,title,summary,appId+":"+version,at);
                    changed++;
                }
            }
            if(batch.complete()) {
                for(var a:db.jdbc.queryForList("SELECT id,source_application_id FROM applications WHERE platform_id=? AND monitoring_status='MONITORING' AND monitor_eligible=1",platform))
                    if(!seen.contains(a.get("source_application_id").toString()))db.jdbc.update("UPDATE applications SET verification_state='MISSING' WHERE id=?",a.get("id"));
                db.jdbc.update("UPDATE platforms SET initial_sync_completed=1 WHERE id=?",platform);
            }
            return changed;
        });
    }
    private String verification(Observation o){return o.result().equals("UNKNOWN") || "UNKNOWN".equals(o.snapshot().get("stage"))?"UNMAPPED":"CURRENT";}
    private boolean sameSourceWithResolvedStage(Map<String,Object> snapshot,Object previousJson){
        var before=db.mapper.convertValue(db.parse(previousJson),Map.class);
        var previous=new HashMap<>(before);var current=new HashMap<>(snapshot);
        for(String key:List.of("stage","sourceUpdatedAt")){previous.remove(key);current.remove(key);}
        return previous.equals(current);
    }
    public void event(String platform,String appId,String checkId,Integer version,String type,Object before,Object after,List<String> fields,String title,String summary,String dedup,long at) {
        String eventId=id();
        db.jdbc.update("INSERT INTO change_events(id,platform_id,application_id,check_run_id,application_version,type,before_json,after_json,changed_fields_json,title,summary,occurred_at,dedup_key) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",eventId,platform,appId,checkId,version,type,before==null?null:db.json(before),after==null?null:db.json(after),db.json(fields),title,summary,at,dedup);
        db.jdbc.update("INSERT INTO notification_deliveries(id,event_id,channel,status,next_attempt_at,created_at) VALUES(?,?,'MACOS','PENDING',?,?)",id(),eventId,at,at);
    }
    public void attention(String platform,String checkId,String code,String message) {
        db.tx.executeWithoutResult(tx->{
            var p=db.one("SELECT * FROM platforms WHERE id=?",platform);
            if(!Objects.equals(code,p.get("last_error_code")))event(platform,null,checkId,null,"PLATFORM_ATTENTION",null,null,List.of(),p.get("display_name")+"需要处理",message,"attention:"+platform+":"+id(),now());
            db.jdbc.update("UPDATE platforms SET last_error_code=?,check_health='ERROR',updated_at=? WHERE id=?",code,now(),platform);
        });
    }
    public String fingerprint(Map<String,Object> snapshot) {
        var comparable=new TreeMap<>(snapshot);comparable.remove("sourceUpdatedAt");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(db.json(comparable).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception e){throw new IllegalStateException(e);}
    }
}
