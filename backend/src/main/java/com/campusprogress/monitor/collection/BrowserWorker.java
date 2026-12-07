package com.campusprogress.monitor.collection;

import com.campusprogress.monitor.system.MonitorConfig;
import com.campusprogress.monitor.system.ApiException;
import com.microsoft.playwright.*;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.*;
import java.util.concurrent.*;

@Component
@org.springframework.context.annotation.DependsOn("database")
public class BrowserWorker {
    private final MonitorConfig config;
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(16),r->{var t=new Thread(r,"browser-worker");t.setDaemon(true);return t;});
    private final ScheduledExecutorService retryTimer=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"browser-retry-timer");t.setDaemon(true);return t;});
    private Playwright playwright;
    private final Map<String,BrowserContext> contexts=new HashMap<>();
    public BrowserWorker(MonitorConfig config){this.config=config;}
    public void submit(Runnable task) {
        try{executor.execute(task);}catch(RejectedExecutionException e){throw new ApiException(executor.isShutdown()?503:429,"WORKER_BUSY","采集任务繁忙或程序正在关闭，请稍后重试。");}
    }
    public void defer(Runnable callback,long delayMillis){
        try{retryTimer.schedule(callback,delayMillis,TimeUnit.MILLISECONDS);}
        catch(RejectedExecutionException e){throw new ApiException(503,"WORKER_BUSY","程序正在关闭，检查稍后恢复。");}
    }
    private Path profile(String platform) {
        Path root=config.dataPath().resolve("browser-profiles");
        // Retain the existing Chrome layout; other browsers never open that directory directly.
        return config.getBrowser().equals("chrome")?root.resolve(platform):root.resolve(config.getBrowser()).resolve(platform);
    }
    private String legacyState(String platform,Path target,String recordUrl) {
        Path source=config.dataPath().resolve("browser-profiles").resolve(platform);
        if(config.getBrowser().equals("chrome")||Files.exists(target.resolve(".initialized"))||!Files.isDirectory(source))return null;
        try(var legacy=playwright.chromium().launchPersistentContext(source,
            new BrowserType.LaunchPersistentContextOptions().setChannel("chrome").setHeadless(true))){
            BrowserSessionState.restore(legacy,source.resolve("session-cookies.json"));
            if(recordUrl!=null){
                var uri=java.net.URI.create(recordUrl);
                if(!"https".equals(uri.getScheme())||uri.getHost()==null)throw new IllegalArgumentException();
                // Persistent storage export includes visited origins only. Open a local stub at
                // the adapter's fixed origin to include its existing localStorage/IndexedDB.
                // No request is sent to the recruitment website during this transfer.
                legacy.route("**/*",route->route.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html></html>")));
                var page=legacy.pages().isEmpty()?legacy.newPage():legacy.pages().get(0);
                page.navigate("https://"+uri.getAuthority()+"/");
            }
            return legacy.storageState(new BrowserContext.StorageStateOptions().setIndexedDB(true));
        }catch(Exception e){
            throw new CollectionException("PROFILE_ERROR","原项目Chrome会话无法迁移。请确认Chrome仍已安装且专用窗口已关闭，或设置MONITOR_BROWSER=chrome继续使用原配置。已有投递记录保留。");
        }
    }
    private void initializeProfile(BrowserContext context,Path profile,String state) {
        Path transfer=null;
        try {
            if(state!=null){
                transfer=Files.createTempFile(profile,".session-transfer-",".json");
                try{Files.setPosixFilePermissions(transfer,PosixFilePermissions.fromString("rw-------"));}catch(UnsupportedOperationException ignored){}
                Files.writeString(transfer,state);
                context.setStorageState(transfer);
                BrowserSessionState.save(context,profile.resolve("session-cookies.json"));
            }
            Files.writeString(profile.resolve(".initialized"),"1");
        }catch(Exception e){throw new CollectionException("PROFILE_ERROR","无法初始化所选浏览器的专用会话，请检查数据目录权限。原浏览器配置和投递记录保留。");}
        finally{if(transfer!=null)try{Files.deleteIfExists(transfer);}catch(Exception ignored){}}
    }
    public Page page(String platform,boolean visible) {
        return page(platform,visible,null);
    }
    public Page page(String platform,boolean visible,String recordUrl) {
        BrowserContext context=contexts.get(platform);
        if(context!=null) {
            var pages=context.pages();
            if(!pages.isEmpty()&&!pages.get(0).isClosed()) return pages.get(0);
            close(platform);
        }
        if(playwright==null)playwright=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
        var profile=profile(platform);
        String state=legacyState(platform,profile,recordUrl);
        try{Files.createDirectories(profile);}catch(Exception e){throw new CollectionException("PROFILE_ERROR","无法创建本机浏览器配置目录。");}
        var options=new BrowserType.LaunchPersistentContextOptions()
            .setChannel(config.browserChannel()).setHeadless(visible?false:config.isHeadless()).setViewportSize(1280,900).setLocale("zh-CN");
        context=playwright.chromium().launchPersistentContext(profile,options);
        context.setDefaultTimeout(12000);context.setDefaultNavigationTimeout(35000);
        try{
            initializeProfile(context,profile,state);
            BrowserSessionState.restore(context,profile.resolve("session-cookies.json"));
        }
        catch(RuntimeException e){context.close();throw e;}
        contexts.put(platform,context);
        return context.pages().isEmpty()?context.newPage():context.pages().get(0);
    }
    public void preserveSession(String platform) {
        var context=contexts.get(platform);
        if(context!=null)BrowserSessionState.save(context,profile(platform).resolve("session-cookies.json"));
    }
    public void close(String platform) {
        var c=contexts.get(platform);
        if(c!=null){
            try{preserveSession(platform);}catch(RuntimeException ignored){}
            contexts.remove(platform);
            try{c.close();}catch(PlaywrightException ignored){}
        }
    }
    @PreDestroy public void shutdown() throws Exception {
        retryTimer.shutdownNow();
        try {
            executor.submit(()->{for(var key:new ArrayList<>(contexts.keySet()))close(key);if(playwright!=null)playwright.close();}).get(45,TimeUnit.SECONDS);
        }catch(Exception ignored){}finally{executor.shutdownNow();}
    }
}
