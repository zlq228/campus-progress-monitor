package com.campusprogress.monitor.system;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import java.nio.file.Path;

@Component
@ConfigurationProperties(prefix="monitor")
public class MonitorConfig {
    private String dataDir = "data";
    private boolean notificationsEnabled = true;
    private boolean schedulingEnabled = true;
    private boolean headless = true;
    public Path dataPath() { return Path.of(dataDir).toAbsolutePath().normalize(); }
    public String getDataDir() { return dataDir; }
    public void setDataDir(String v) { dataDir=v; }
    public boolean isNotificationsEnabled() { return notificationsEnabled; }
    public void setNotificationsEnabled(boolean v) { notificationsEnabled=v; }
    public boolean isSchedulingEnabled() { return schedulingEnabled; }
    public void setSchedulingEnabled(boolean v) { schedulingEnabled=v; }
    public boolean isHeadless() { return headless; }
    public void setHeadless(boolean v) { headless=v; }
}
