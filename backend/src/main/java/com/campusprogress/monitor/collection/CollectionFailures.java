package com.campusprogress.monitor.collection;

import com.microsoft.playwright.*;
import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Stable, safe classifications. Never expose request URLs, credentials or exception bodies. */
public final class CollectionFailures {
    private CollectionFailures(){}
    public static CollectionException http(int status,String retryAfter){
        if(status==401)return new CollectionException("LOGIN_REQUIRED","官网登录已失效，请在专用窗口重新登录。");
        if(status==403)return new CollectionException("VERIFICATION_REQUIRED","官网拒绝本次读取，可能需要人工验证；这不一定表示登录过期，请在专用窗口查看。");
        if(status==429)return new CollectionException("RATE_LIMITED","官网暂时限制访问频率，程序将等待后重试。",retryAfter(retryAfter));
        if(status==408||status==425||status>=500)return new CollectionException("SOURCE_UNAVAILABLE","官网服务暂时不可用，原有进度保留。");
        return new CollectionException("SOURCE_ERROR","官网未成功返回投递数据，原有进度保留。");
    }
    private static long retryAfter(String value){
        if(value==null)return 0;
        try{return Math.multiplyExact(Long.parseLong(value.strip()),1000L);}catch(Exception ignored){}
        try{return Math.max(0,Duration.between(Instant.now(),ZonedDateTime.parse(value,DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()).toMillis());}catch(Exception ignored){return 0;}
    }
    public static CollectionException from(Exception exception){
        if(exception instanceof CollectionException existing)return existing;
        if(exception instanceof TimeoutError)return new CollectionException("NETWORK_TIMEOUT","官网读取超时，原有进度保留。");
        if(exception instanceof PlaywrightException){
            String message=Objects.toString(exception.getMessage(),"");
            if(message.matches("(?s).*(net::ERR_(CONNECTION_[A-Z_]+|NETWORK_[A-Z_]+|INTERNET_DISCONNECTED|NAME_NOT_RESOLVED|TIMED_OUT|EMPTY_RESPONSE|HTTP2_PROTOCOL_ERROR)|Failed to fetch|AbortError).*"))
                return new CollectionException("NETWORK_ERROR","网络连接暂时中断，原有进度保留。");
            return new CollectionException("BROWSER_ERROR","专用浏览器暂时不可用，程序将尝试重建会话。");
        }
        return new CollectionException("SOURCE_ERROR","官网读取失败，原有进度保留；请查看平台检查结果。");
    }
    public static CollectionException missingResponse(Page page){
        try{
            URI uri=URI.create(page.url());String path=Objects.toString(uri.getPath(),"").toLowerCase(Locale.ROOT);
            String host=Objects.toString(uri.getHost(),"").toLowerCase(Locale.ROOT);
            String fragment=Objects.toString(uri.getFragment(),"").toLowerCase(Locale.ROOT);
            if(path.matches(".*/(login|signin|sign-in|auth)(/.*)?")||fragment.matches("/?(campus/)?(login|signin)([/?].*)?")||host.startsWith("passport.")||host.equals("uniportal.huawei.com"))
                return new CollectionException("LOGIN_REQUIRED","官网已跳转到登录页面，请在专用窗口完成登录。");
        }catch(Exception ignored){}
        return new CollectionException("NETWORK_TIMEOUT","官网未及时返回完整投递列表，程序将自动重试，原有进度保留。");
    }
    /** At most two retries inside one logical check. A new browser context is used each time. */
    public static long retryDelay(CollectionException error,int attempt){
        if(attempt>=2)return -1;
        if(!Set.of("NETWORK_TIMEOUT","NETWORK_ERROR","SOURCE_UNAVAILABLE","RATE_LIMITED","BROWSER_ERROR").contains(error.code))return -1;
        // A long Retry-After is left to a later scheduled check, never retried early.
        if(error.retryAfterMillis>300000)return -1;
        long base=error.code.equals("RATE_LIMITED")?(attempt==0?60000:120000):(attempt==0?3000:12000);
        return Math.max(base,error.retryAfterMillis);
    }
}
