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
        db.jdbc.update("UPDATE check_runs SET status='RUNNING',started_at=coalesce(started_at,?),safe_error_message=NULL WHERE id=?",now(),task);
        db.jdbc.update("UPDATE platforms SET last_attempt_at=? WHERE id=?",now(),platform);
        try {
            var batch=adapters.get(platform).collect(worker.page(platform,false,adapters.get(platform).recordUrl()));
            worker.preserveSession(platform);
            completeCheck(platform,task,batch);
        } catch(Exception e) {
            CollectionException failure=CollectionFailures.from(e);
            if(!queueRetry(platform,task,attempt,null,failure))failCheck(platform,task,failure);
        } finally{worker.close(platform);}
    }
    private void completeCheck(String platform,String task,CollectionBatch batch) {
        db.tx.executeWithoutResult(tx->{
            int changes=applications.apply(platform,task,batch);long at=now();
            db.jdbc.update("UPDATE check_runs SET status=?,finished_at=?,observed_count=?,changed_count=?,error_code=NULL,safe_error_message=NULL WHERE id=?",batch.complete()?"SUCCEEDED":"PARTIAL",at,batch.observations().size(),changes,task);
            db.jdbc.update("UPDATE platforms SET auth_state='VALID',check_health=?,last_error_code=NULL,last_success_at=CASE WHEN ? THEN ? ELSE last_success_at END,next_check_at=?+interval_seconds*1000,updated_at=? WHERE id=?",batch.complete()?"OK":"PARTIAL",batch.complete(),at,at,at,platform);
        });
    }
    private synchronized boolean queueRetry(String platform,String task,int attempt,String session,CollectionException failure){
        long delay=CollectionFailures.retryDelay(failure,attempt);
        if(delay<0)return false;
        int nextAttempt=attempt+1;
        String message="读取暂未成功，将在"+(delay+999)/1000+"秒后自动重试（第"+nextAttempt+"/2次），已有进度保留。";
        db.jdbc.update("UPDATE check_runs SET status='QUEUED',attempt=?,error_code=?,safe_error_message=? WHERE id=?",nextAttempt,failure.code,message,task);
        if(session!=null)db.jdbc.update("UPDATE login_sessions SET safe_message=? WHERE id=? AND status='VERIFYING'",message,session);
        try{
            worker.defer(()->{
                synchronized(PlatformMonitor.this){
                    var current=db.find("SELECT status,attempt FROM check_runs WHERE id=?",task);
                    if(current==null||!"QUEUED".equals(current.get("status"))||((Number)current.get("attempt")).intValue()!=nextAttempt)return;
                    if(session!=null&&!"VERIFYING".equals(db.one("SELECT status FROM login_sessions WHERE id=?",session).get("status"))){interruptVerification(task);return;}
                    try{worker.submit(()->{if(session==null)run(platform,task,nextAttempt);else verifyAndCollect(session,platform,task,nextAttempt);});}
                    catch(ApiException e){
                        failCheck(platform,task,new CollectionException("WORKER_BUSY",e.getMessage()));
                        if(session!=null)db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message=? WHERE id=? AND status='VERIFYING'",e.getMessage(),session);
                    }
                }
            },delay);
            return true;
        }catch(ApiException e){return false;}
    }
    private void failCheck(String platform,String task,CollectionException failure){
        boolean login=failure.code.equals("LOGIN_REQUIRED");
        boolean manualVerification=failure.code.equals("VERIFICATION_REQUIRED");
        db.tx.executeWithoutResult(tx->{
            db.jdbc.update("UPDATE check_runs SET status=?,finished_at=?,error_code=?,safe_error_message=? WHERE id=?",login?"LOGIN_REQUIRED":"FAILED",now(),failure.code,failure.getMessage(),task);
            applications.attention(platform,task,failure.code,failure.getMessage());
            Long next=login||manualVerification?null:now()+Math.max(3600000L,failure.retryAfterMillis);
            db.jdbc.update("UPDATE platforms SET auth_state=CASE WHEN ? THEN 'LOGIN_REQUIRED' ELSE auth_state END,next_check_at=? WHERE id=?",login,next,platform);
        });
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
                worker.page(platform,true,adapter.recordUrl()).navigate(adapter.recordUrl());
                db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message='请在官网窗口完成登录，然后点击我已登录' WHERE id=? AND status='OPENING'",session);
            }catch(Exception e){loginFailed(session,platform,e instanceof CollectionException?e.getMessage():"官网登录窗口打开失败，请确认已安装MONITOR_BROWSER选择的浏览器，或按README切换浏览器。",true);}
        });}catch(ApiException e){loginFailed(session,platform,"浏览器队列繁忙，请重试。",false);throw e;}
        return query.login(session);
    }
    public synchronized Map<String,Object> verify(String session) {
        var s=db.one("SELECT * FROM login_sessions WHERE id=?",session);String platform=s.get("platform_id").toString();
        if("EXPIRED".equals(s.get("status"))){
            if(db.find("SELECT id FROM login_sessions WHERE platform_id=? AND status IN ('OPENING','WAITING_USER','VERIFYING')",platform)!=null || db.find("SELECT id FROM check_runs WHERE platform_id=? AND status IN ('QUEUED','RUNNING')",platform)!=null)
                throw new ApiException(409,"PLATFORM_BUSY","该平台已有新登录或检查任务，请使用当前任务。");
            db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',finished_at=NULL,expires_at=?,safe_message='正在继续验证已打开的官网登录窗口' WHERE id=?",now()+600000,session);
            s=db.one("SELECT * FROM login_sessions WHERE id=?",session);
        }
        if(!"WAITING_USER".equals(s.get("status")))return query.login(session);
        db.jdbc.update("UPDATE login_sessions SET status='VERIFYING',safe_message='正在验证官网身份与投递记录' WHERE id=?",session);
        String task=id();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,attempt,created_at) VALUES(?,?,'LOGIN_RECOVERED','QUEUED',0,?)",task,platform,now());
        try{worker.submit(()->verifyAndCollect(session,platform,task,0));}
        catch(ApiException e){
            db.jdbc.update("UPDATE check_runs SET status='FAILED',finished_at=?,error_code='WORKER_BUSY',safe_error_message=? WHERE id=?",now(),e.getMessage(),task);
            db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message=? WHERE id=?",e.getMessage(),session);throw e;
        }
        return query.login(session);
    }
    private void verifyAndCollect(String session,String platform,String task,int attempt) {
        synchronized(this){
            if(!"VERIFYING".equals(db.one("SELECT status FROM login_sessions WHERE id=?",session).get("status"))){interruptVerification(task);return;}
            db.jdbc.update("UPDATE check_runs SET status='RUNNING',started_at=coalesce(started_at,?),safe_error_message=NULL WHERE id=?",now(),task);
            db.jdbc.update("UPDATE platforms SET last_attempt_at=? WHERE id=?",now(),platform);
            if(attempt>0)db.jdbc.update("UPDATE login_sessions SET safe_message=? WHERE id=?", "正在自动重试官网读取（第"+attempt+"/2次），已有进度保留。",session);
        }
        boolean close=false;
        try {
            var batch=adapters.get(platform).collect(worker.page(platform,true,adapters.get(platform).recordUrl()));
            synchronized(this){
                if(!"VERIFYING".equals(db.one("SELECT status FROM login_sessions WHERE id=?",session).get("status"))){interruptVerification(task);return;}
                worker.preserveSession(platform);
                db.tx.executeWithoutResult(tx->{
                    completeCheck(platform,task,batch);
                    db.jdbc.update("UPDATE login_sessions SET status='SUCCEEDED',finished_at=?,safe_message=? WHERE id=?",now(),batch.complete()?"登录验证成功，投递进度已更新":"登录验证成功，部分进度已读取，仍需检查未完成部分",session);
                });
                close=true;
            }
        }catch(Exception e){
            synchronized(this){
                if(!"VERIFYING".equals(db.one("SELECT status FROM login_sessions WHERE id=?",session).get("status"))){interruptVerification(task);return;}
                CollectionException failure=CollectionFailures.from(e);
                if(queueRetry(platform,task,attempt,session,failure)){close=true;return;}
                failCheck(platform,task,failure);
                db.jdbc.update("UPDATE login_sessions SET status='WAITING_USER',safe_message=? WHERE id=?",failure.getMessage(),session);
            }
        }finally{if(close)worker.close(platform);}
    }
    private void interruptVerification(String task){
        db.jdbc.update("UPDATE check_runs SET status='INTERRUPTED',finished_at=?,error_code='LOGIN_CANCELLED',safe_error_message='本次登录验证已取消或过期' WHERE id=? AND status IN ('QUEUED','RUNNING')",now(),task);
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
        for(var s:db.jdbc.queryForList("SELECT id,platform_id,status FROM login_sessions WHERE status IN ('OPENING','WAITING_USER','VERIFYING') AND expires_at<?",now())) {
            if("WAITING_USER".equals(s.get("status")))
                db.jdbc.update("UPDATE login_sessions SET expires_at=?,safe_message='等待登录时间较长，官网窗口继续保留；完成后点击我已登录，或取消本次登录' WHERE id=?",now()+600000,s.get("id"));
            else
                db.jdbc.update("UPDATE login_sessions SET status='EXPIRED',finished_at=?,safe_message='登录验证已超时，官网窗口保留；完成登录后点击继续验证' WHERE id=?",now(),s.get("id"));
            // A person may still be entering a verification code. Do not close their window.
            try{worker.submit(()->worker.preserveSession(s.get("platform_id").toString()));}catch(ApiException ignored){}
        }
        for(var p:db.jdbc.queryForList("SELECT id FROM platforms WHERE enabled=1 AND availability='AVAILABLE' AND auth_state='VALID' AND coalesce(last_error_code,'')<>'VERIFICATION_REQUIRED' AND (next_check_at IS NULL OR next_check_at<=?)",now())) {
            String platform=p.get("id").toString();
            try{submit(platform,"SCHEDULED",0);}catch(ApiException ignored){}
        }
    }
}
