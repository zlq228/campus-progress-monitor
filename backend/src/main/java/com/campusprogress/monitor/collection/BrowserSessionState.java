package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.options.SameSiteAttribute;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;

/** Keep session cookies across our own context restarts. Server expiry is unchanged. */
final class BrowserSessionState {
    private static final ObjectMapper mapper=new ObjectMapper();
    private BrowserSessionState(){}
    static void restore(BrowserContext context,Path file){
        if(!Files.exists(file))return;
        try {
            List<Cookie> cookies=new ArrayList<>();
            var saved=mapper.readTree(Files.readString(file));
            if(!saved.isArray())throw new IllegalArgumentException();
            for(var row:saved){
                if(!row.path("name").isTextual()||!row.path("value").isTextual()||!row.path("domain").isTextual()||!row.path("path").isTextual())throw new IllegalArgumentException();
                // Only session cookies belong in this file; do not rewrite persistent expirations.
                if(row.path("expires").asDouble(0)!=-1)continue;
                Cookie cookie=new Cookie(row.path("name").asText(),row.path("value").asText()).setDomain(row.path("domain").asText()).setPath(row.path("path").asText()).setExpires(-1);
                cookie.setHttpOnly(row.path("httpOnly").asBoolean()).setSecure(row.path("secure").asBoolean());
                if(row.hasNonNull("sameSite"))cookie.setSameSite(SameSiteAttribute.valueOf(row.path("sameSite").asText().toUpperCase(Locale.ROOT)));
                if(row.hasNonNull("partitionKey"))cookie.setPartitionKey(row.path("partitionKey").asText());
                cookies.add(cookie);
            }
            if(!cookies.isEmpty())context.addCookies(cookies);
        }catch(Exception e){throw new CollectionException("PROFILE_ERROR","本机保存的会话信息无法恢复，请重新连接平台；已有投递记录保留。");}
    }
    static void save(BrowserContext context,Path file){
        Path temp=null;
        try {
            var cookies=context.cookies().stream().filter(cookie->cookie.expires!=null&&cookie.expires<0).toList();
            Files.createDirectories(file.getParent());
            temp=Files.createTempFile(file.getParent(),"session-",".tmp");
            try{Files.setPosixFilePermissions(temp,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){}
            Files.writeString(temp,mapper.writeValueAsString(cookies));
            try{Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
        }catch(Exception e){throw new CollectionException("PROFILE_ERROR","无法保存本机浏览器会话，请检查数据目录权限；已有投递记录保留。");}
        finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(Exception ignored){}}
    }
}
