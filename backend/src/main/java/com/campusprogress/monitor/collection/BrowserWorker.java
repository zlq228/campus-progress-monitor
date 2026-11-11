package com.campusprogress.monitor.collection;

import com.campusprogress.monitor.system.MonitorConfig;
import com.campusprogress.monitor.system.ApiException;
import com.microsoft.playwright.*;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

@Component
@org.springframework.context.annotation.DependsOn("database")
public class BrowserWorker {
    private final MonitorConfig config;
    private final ThreadPoolExecutor executor=new ThreadPoolExecutor(1,1,0,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<>(16),r->{var t=new Thread(r,"browser-worker");t.setDaemon(true);return t;});
    private Playwright playwright;
    private final Map<String,BrowserContext> contexts=new HashMap<>();
    public BrowserWorker(MonitorConfig config){this.config=config;}
    public void submit(Runnable task) {
        try{executor.execute(task);}catch(RejectedExecutionException e){throw new ApiException(executor.isShutdown()?503:429,"WORKER_BUSY","采集任务繁忙或程序正在关闭，请稍后重试。");}
    }
    public Page page(String platform,boolean visible) {
        BrowserContext context=contexts.get(platform);
        if(context!=null) {
            var pages=context.pages();
            if(!pages.isEmpty()&&!pages.get(0).isClosed()) return pages.get(0);
            close(platform);
        }
        if(playwright==null)playwright=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
        var profile=config.dataPath().resolve("browser-profiles").resolve(platform);
        try{Files.createDirectories(profile);}catch(Exception e){throw new CollectionException("PROFILE_ERROR","无法创建本机浏览器配置目录。");}
        var options=new BrowserType.LaunchPersistentContextOptions()
            .setHeadless(visible?false:config.isHeadless()).setViewportSize(1280,900).setLocale("zh-CN");
        // 复用安装的浏览器程序，仍使用本项目的专用配置，不读取日常浏览器登录。
        if(Files.isExecutable(java.nio.file.Path.of("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome")))options.setChannel("chrome");
        context=playwright.chromium().launchPersistentContext(profile,options);
        context.setDefaultTimeout(12000);context.setDefaultNavigationTimeout(35000);
        contexts.put(platform,context);
        return context.pages().isEmpty()?context.newPage():context.pages().get(0);
    }
    public void close(String platform) {var c=contexts.remove(platform);if(c!=null)try{c.close();}catch(PlaywrightException ignored){}}
    @PreDestroy public void shutdown() throws Exception {
        try {
            executor.submit(()->{for(var key:new ArrayList<>(contexts.keySet()))close(key);if(playwright!=null)playwright.close();}).get(45,TimeUnit.SECONDS);
        }catch(Exception ignored){}finally{executor.shutdownNow();}
    }
}
