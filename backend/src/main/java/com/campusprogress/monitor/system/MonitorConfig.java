package com.campusprogress.monitor.system;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Set;

@Component
@ConfigurationProperties(prefix="monitor")
public class MonitorConfig {
    private String dataDir = "data";
    private boolean notificationsEnabled = true;
    private boolean schedulingEnabled = true;
    private boolean headless = true;
    private String browser = "edge";
    public Path dataPath() { return Path.of(dataDir).toAbsolutePath().normalize(); }
    public String getDataDir() { return dataDir; }
    public void setDataDir(String v) { dataDir=v; }
    public boolean isNotificationsEnabled() { return notificationsEnabled; }
    public void setNotificationsEnabled(boolean v) { notificationsEnabled=v; }
    public boolean isSchedulingEnabled() { return schedulingEnabled; }
    public void setSchedulingEnabled(boolean v) { schedulingEnabled=v; }
    public boolean isHeadless() { return headless; }
    public void setHeadless(boolean v) { headless=v; }
    public String getBrowser() { return browser; }
    public void setBrowser(String value) {
        String selected=value==null?"":value.strip().toLowerCase(Locale.ROOT);
        if(!Set.of("edge","chrome","chromium").contains(selected))
            throw new IllegalArgumentException("monitor.browser / MONITOR_BROWSER 只支持 edge、chrome 或 chromium。");
        browser=selected;
    }
    public String browserChannel() { return browser.equals("edge")?"msedge":browser.equals("chrome")?"chrome":null; }
}
