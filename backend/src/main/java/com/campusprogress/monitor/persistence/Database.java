package com.campusprogress.monitor.persistence;

import com.campusprogress.monitor.system.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.sql.DataSource;

@Component
public class Database {
    public final JdbcTemplate jdbc;
    public final TransactionTemplate tx;
    public final ObjectMapper mapper;
    public Database(DataSource source, PlatformTransactionManager manager, ObjectMapper mapper, java.util.List<com.campusprogress.monitor.collection.PlatformAdapter> adapters) throws Exception {
        this.jdbc=new JdbcTemplate(source); this.tx=new TransactionTemplate(manager); this.mapper=mapper;
        jdbc.execute("CREATE TABLE IF NOT EXISTS schema_migrations(version INTEGER PRIMARY KEY,checksum TEXT NOT NULL,applied_at INTEGER NOT NULL)");
        String[] migrations={"db/V001__initial.sql","db/V002__monitor_eligibility.sql"};
        for(int index=0;index<migrations.length;index++) {
            int version=index+1;
            var resource=new ClassPathResource(migrations[index]);
            String checksum=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(resource.getContentAsByteArray()));
            var applied=jdbc.queryForList("SELECT checksum FROM schema_migrations WHERE version=?",version);
            if(applied.isEmpty()) {
                try(var c=source.getConnection()) {
                    c.setAutoCommit(false);
                    try {
                        ScriptUtils.executeSqlScript(c,resource);
                        try(var st=c.prepareStatement("INSERT INTO schema_migrations VALUES(?,?,?)")) {
                            st.setInt(1,version);st.setString(2,checksum);st.setLong(3,now());st.executeUpdate();
                        }
                        c.commit();
                    } catch(Exception e) { c.rollback();throw e; }
                }
            } else if(!checksum.equals(applied.get(0).get("checksum"))) throw new IllegalStateException("数据库迁移校验失败，请勿修改已应用的迁移文件。");
        }
        String[][] platforms={
            {"xiaohongshu","小红书","https://job.xiaohongshu.com/campus/record"},
            {"alibaba","阿里","https://campus-talent.alibaba.com/campus/position"},
            {"kuaishou","快手","https://campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply"},
            {"huawei","华为","https://career.huawei.com/cn/personal-center?pageType=myApplication&recType=CR"}};
        for(var p:platforms) jdbc.update("INSERT OR IGNORE INTO platforms(id,display_name,record_url,created_at,updated_at) VALUES(?,?,?,?,?)",p[0],p[1],p[2],now(),now());
        jdbc.update("UPDATE platforms SET availability='NOT_IMPLEMENTED',enabled=0");
        for(var adapter:adapters)jdbc.update("UPDATE platforms SET availability='AVAILABLE',enabled=1,adapter_version=?,record_url=? WHERE id=?",adapter.platformId().equals("xiaohongshu")?"xhs-record-v2":"record-v1",adapter.recordUrl(),adapter.platformId());
        jdbc.update("UPDATE check_runs SET status='INTERRUPTED',finished_at=?,error_code='PROCESS_RESTARTED',safe_error_message='程序重启，上次检查已中断' WHERE status IN ('QUEUED','RUNNING')",now());
        jdbc.update("UPDATE login_sessions SET status='EXPIRED',finished_at=?,safe_message='程序已重启，请重新打开登录' WHERE status IN ('OPENING','WAITING_USER','VERIFYING')",now());
    }
    public Map<String,Object> one(String sql,Object...args) {
        var rows=jdbc.queryForList(sql,args);
        if(rows.isEmpty()) throw new ApiException(404,"NOT_FOUND","没有找到对应记录。");
        return rows.get(0);
    }
    public Map<String,Object> find(String sql,Object...args) { var rows=jdbc.queryForList(sql,args);return rows.isEmpty()?null:rows.get(0); }
    public String json(Object value) { try{return mapper.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("无法序列化状态",e);} }
    public Object parse(Object text) { if(text==null)return null;try{return mapper.readValue(text.toString(),Object.class);}catch(Exception e){throw new IllegalStateException("存储状态无法读取",e);} }
    public static long now() { return System.currentTimeMillis(); }
    public static String id() {return UUID.randomUUID().toString();}
    public static Object time(Object value) {return value==null?null:Instant.ofEpochMilli(((Number)value).longValue()).toString();}
    public static Map<String,Object> map(Object...pairs) {var m=new LinkedHashMap<String,Object>();for(int i=0;i<pairs.length;i+=2)m.put(pairs[i].toString(),pairs[i+1]);return m;}
}
