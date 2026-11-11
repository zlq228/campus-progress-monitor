package com.campusprogress.monitor.platform;

import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.application.*;
import com.campusprogress.monitor.persistence.Database;
import com.campusprogress.monitor.system.*;
import org.springframework.stereotype.Service;
import org.springframework.scheduling.annotation.Scheduled;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;

@Service
public class PlatformMonitor {
    private final Database db;
    private final BrowserWorker worker;
    private final ApplicationService applications;
    private final QueryService query;
    private final MonitorConfig config;
    private final Map<String,PlatformAdapter> adapters;
    public PlatformMonitor(Database db,BrowserWorker worker,ApplicationService applications,QueryService query,MonitorConfig config,List<PlatformAdapter> adapters){
        this.db=db;this.worker=worker;this.applications=applications;this.query=query;this.config=config;
        this.adapters=new HashMap<>();for(var adapter:adapters)this.adapters.put(adapter.platformId(),adapter);
    }
    private PlatformAdapter adapter(String platform) {
        db.one("SELECT id FROM platforms WHERE id=?",platform);
        var a=adapters.get(platform);if(a==null)throw new ApiException(409,"PLATFORM_NOT_IMPLEMENTED","该平台尚未接入。");return a;
    }
    public synchronized Map<String,Object> submit(String platform,String trigger,int attempt) {
        adapter(platform);
        var active=db.find("SELECT id,status FROM check_runs WHERE platform_id=? AND status IN ('QUEUED','RUNNING')",platform);
        if(active!=null)return map("checkRunId",active.get("id"),"status",active.get("status"));
        if(db.find("SELECT id FROM login_sessions WHERE platform_id=? AND status IN ('OPENING','WAITING_USER','VERIFYING')",platform)!=null)
            throw new ApiException(409,"PLATFORM_BUSY","该平台正在等待登录，请完成或取消后再检查。");
        var p=db.one("SELECT * FROM platforms WHERE id=?",platform);
        if(trigger.equals("MANUAL")&&p.get("last_attempt_at") instanceof Number n && now()-n.longValue()<60000)
            throw new ApiException(429,"CHECK_COOLDOWN","距离上次检查不足一分钟，请稍后重试。");
        String task=id();long created=now();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,attempt,created_at) VALUES(?,?,?,'QUEUED',?,?)",task,platform,trigger,attempt,created);
        try{worker.submit(()->run(platform,task,attempt));}catch(ApiException e){db.jdbc.update("UPDATE check_runs SET status='FAILED',finished_at=?,error_code='WORKER_BUSY' WHERE id=?",now(),task);throw e;}
        return map("checkRunId",task,"status","QUEUED");
    }
    private void run(String platform,String task,int attempt) {
        db.jdbc.update("UPDATE check_runs SET status='RUNNING',started_at=? WHERE id=?",now(),task);
        db.jdbc.update("UPDATE platforms SET last_attempt_at=? WHERE id=?",now(),platform);
        try {
            var batch=adapters.get(platform).collect(worker.page(platform,false));
            int changes=applications.apply(platform,task,batch);
            long at=now();
            db.jdbc.update("UPDATE check_runs SET status=?,finished_at=?,observed_count=?,changed_count=? WHERE id=?",batch.complete()?"SUCCEEDED":"PARTIAL",at,batch.observations().size(),changes,task);
            db.jdbc.update("UPDATE platforms SET auth_state='VALID',check_health=?,last_error_code=NULL,last_success_at=CASE WHEN ? THEN ? ELSE last_success_at END,next_check_at=?+interval_seconds*1000,updated_at=? WHERE id=?",batch.complete()?"OK":"PARTIAL",batch.complete(),at,at,at,platform);
        } catch(Exception e) {
            String code=e instanceof CollectionException ce?ce.code:e instanceof com.microsoft.playwright.PlaywrightException?"BROWSER_ERROR":"CHECK_ERROR";
            String message=e instanceof CollectionException?e.getMessage():code.equals("BROWSER_ERROR")?"浏览器启动或运行失败，请按 README 安装 Chromium 后重试。":"本机检查失败，原有进度已保留，请查看服务日志。";
            boolean login=code.equals("LOGIN_REQUIRED");
            db.jdbc.update("UPDATE check_runs SET status=?,finished_at=?,error_code=?,safe_error_message=? WHERE id=?",login?"LOGIN_REQUIRED":"FAILED",now(),code,message,task);
            applications.attention(platform,task,code,message);
            Long next=login?null:now()+(code.equals("NETWORK_TIMEOUT")&&attempt<2?(attempt==0?30000:120000):3600000);
            db.jdbc.update("UPDATE platforms SET auth_state=CASE WHEN ? THEN 'LOGIN_REQUIRED' ELSE auth_state END,next_check_at=? WHERE id=?",login,next,platform);
        } finally{worker.close(platform);}
    }
    public synchronized Map<String,Object> startLogin(String platform) {
        var adapter=adapter(platform);
        var existing=db.find("SELECT id FROM login_sessions WHERE platform_id=? AND status IN ('OPENING','WAITING_USER','VERIFYING')",platform);
        if(existing!=null)return query.login(existing.get("id").toString());
        if(db.find("SELECT id FROM check_runs WHERE platform_id=? AND status IN ('QUEUED','RUNNING')",platform)!=null)throw new ApiException(409,"PLATFORM_BUSY","请等待本次检查结束再登录。");
        String session=id();long at=now();
        db.jdbc.update("INSERT INTO login_sessions(id,platform_id,status,created_at,expires_at,safe_message) VALUES(?,?,'OPENING',?,?,'正在打开官网登录窗口')",session,platform,at,at+600000);
        try{worker.submit(()->{
            try {
                worker.close(platform);
                worker.page(platform,true).navigate(adapter.recordUrl());
                db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message='请在官网窗口完成登录，然后点击我已登录' WHERE id=? AND status='OPENING'",session);
            }catch(Exception e){loginFailed(session,platform,"官网登录窗口打开失败，请确认已安装 Chromium。",true);}
        });}catch(ApiException e){loginFailed(session,platform,"浏览器队列繁忙，请重试。",false);throw e;}
        return query.login(session);
    }
    public synchronized Map<String,Object> verify(String session) {
        var s=db.one("SELECT * FROM login_sessions WHERE id=?",session);String platform=s.get("platform_id").toString();
        if(!"WAITING_USER".equals(s.get("status")))return query.login(session);
        db.jdbc.update("UPDATE login_sessions SET status='VERIFYING',safe_message='正在验证官网身份与投递记录' WHERE id=?",session);
        try{worker.submit(()->{
            try {
                adapters.get(platform).collect(worker.page(platform,true));
                synchronized(PlatformMonitor.this) {
                    if(db.jdbc.update("UPDATE login_sessions SET status='SUCCEEDED',finished_at=?,safe_message='登录验证成功，正在检查投递' WHERE id=? AND status='VERIFYING'",now(),session)==1) {
                        db.jdbc.update("UPDATE platforms SET auth_state='VALID',next_check_at=? WHERE id=?",now(),platform);
                        submit(platform,"LOGIN_RECOVERED",0);
                    }
                }
            }catch(CollectionException e){
                db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message=? WHERE id=? AND status='VERIFYING'",e.getMessage(),session);
            }catch(Exception e){loginFailed(session,platform,"浏览器已关闭或不可用，请重新打开登录。",true);}
        });}catch(ApiException e){db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER' WHERE id=?",session);throw e;}
        return query.login(session);
    }
    public synchronized Map<String,Object> cancel(String session) {
        var s=db.one("SELECT * FROM login_sessions WHERE id=?",session);
        if(Set.of("OPENING","WAITING_USER","VERIFYING").contains(s.get("status"))) {
            db.jdbc.update("UPDATE login_sessions SET status='CANCELLED',finished_at=?,safe_message='已取消本次登录，已有登录信息保留' WHERE id=?",now(),session);
            worker.submit(()->worker.close(s.get("platform_id").toString()));
        }
        return query.login(session);
    }
    private void loginFailed(String session,String platform,String message,boolean close) {
        db.jdbc.update("UPDATE login_sessions SET status='FAILED',finished_at=?,safe_message=? WHERE id=? AND status IN ('OPENING','WAITING_USER','VERIFYING')",now(),message,session);
        if(close)worker.close(platform);
    }
    @Scheduled(fixedDelay=60000,initialDelay=10000)
    public synchronized void schedule() {
        if(!config.isSchedulingEnabled())return;
        for(var s:db.jdbc.queryForList("SELECT id,platform_id FROM login_sessions WHERE status IN ('OPENING','WAITING_USER','VERIFYING') AND expires_at<?",now())) {
            db.jdbc.update("UPDATE login_sessions SET status='EXPIRED',finished_at=?,safe_message='登录窗口已超时，可重新打开' WHERE id=?",now(),s.get("id"));
            try{worker.submit(()->worker.close(s.get("platform_id").toString()));}catch(ApiException ignored){}
        }
        for(var p:db.jdbc.queryForList("SELECT id FROM platforms WHERE enabled=1 AND availability='AVAILABLE' AND auth_state='VALID' AND (next_check_at IS NULL OR next_check_at<=?)",now())) {
            String platform=p.get("id").toString();
            var last=db.find("SELECT attempt,error_code FROM check_runs WHERE platform_id=? ORDER BY created_at DESC LIMIT 1",platform);
            int attempt=last!=null&&"NETWORK_TIMEOUT".equals(last.get("error_code"))?((Number)last.get("attempt")).intValue()+1:0;
            if(attempt>2)attempt=0;
            try{submit(platform,attempt>0?"RETRY":"SCHEDULED",attempt);}catch(ApiException ignored){}
        }
    }
}
