package com.campusprogress.monitor.notification;

import com.campusprogress.monitor.persistence.Database;
import com.campusprogress.monitor.system.MonitorConfig;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import java.util.concurrent.TimeUnit;
import static com.campusprogress.monitor.persistence.Database.*;

@Component
public class NotificationDispatcher {
    private final Database db;
    private final MonitorConfig config;
    public NotificationDispatcher(Database db,MonitorConfig config){this.db=db;this.config=config;}
    @Scheduled(fixedDelay=5000,initialDelay=3000)
    public void dispatch() {
        if(!config.isNotificationsEnabled()) {db.jdbc.update("UPDATE notification_deliveries SET status='DISABLED' WHERE status IN ('PENDING','RETRY')");return;}
        db.jdbc.update("UPDATE notification_deliveries SET status='RETRY' WHERE status='SENDING' AND lease_until<?",now());
        var pending=db.jdbc.queryForList("SELECT d.*,e.title,e.summary FROM notification_deliveries d JOIN change_events e ON e.id=d.event_id WHERE d.status IN ('PENDING','RETRY') AND d.next_attempt_at<=? ORDER BY d.created_at LIMIT 5",now());
        for(var d:pending) {
            String id=d.get("id").toString();int attempts=((Number)d.get("attempt_count")).intValue()+1;
            if(db.jdbc.update("UPDATE notification_deliveries SET status='SENDING',attempt_count=?,lease_until=? WHERE id=? AND status IN ('PENDING','RETRY')",attempts,now()+30000,id)==0)continue;
            try {
                if(!System.getProperty("os.name").toLowerCase().contains("mac"))throw new IllegalStateException("UNSUPPORTED_OS");
                send(d.get("title").toString(),d.get("summary").toString());
                db.jdbc.update("UPDATE notification_deliveries SET status='SENT',sent_at=?,lease_until=NULL,last_error_code=NULL WHERE id=?",now(),id);
            }catch(Exception e){
                long[] delays={60000,300000,1800000};
                db.jdbc.update("UPDATE notification_deliveries SET status=?,next_attempt_at=?,lease_until=NULL,last_error_code='SYSTEM_NOTIFICATION_FAILED' WHERE id=?",attempts>=4?"FAILED":"RETRY",now()+delays[Math.min(attempts-1,2)],id);
            }
        }
    }
    public static void send(String title,String message) throws Exception {
        String script="on run argv\n display notification (item 2 of argv) with title (item 1 of argv)\nend run";
        Process p=new ProcessBuilder("/usr/bin/osascript","-e",script,title.substring(0,Math.min(title.length(),150)),message.substring(0,Math.min(message.length(),500))).redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if(!p.waitFor(8,TimeUnit.SECONDS)){p.destroyForcibly();throw new IllegalStateException("NOTIFICATION_TIMEOUT");}
        if(p.exitValue()!=0)throw new IllegalStateException("NOTIFICATION_FAILED");
    }
}
