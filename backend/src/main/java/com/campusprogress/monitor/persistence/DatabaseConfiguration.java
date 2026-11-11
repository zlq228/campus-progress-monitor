package com.campusprogress.monitor.persistence;

import com.campusprogress.monitor.system.MonitorConfig;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PreDestroy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import javax.sql.DataSource;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;

@Configuration
public class DatabaseConfiguration {
    private FileChannel lockChannel;
    private FileLock lock;
    @Bean
    public DataSource dataSource(MonitorConfig config) throws Exception {
        Files.createDirectories(config.dataPath());
        try { Files.setPosixFilePermissions(config.dataPath(), PosixFilePermissions.fromString("rwx------")); }
        catch (UnsupportedOperationException ignored) { }
        lockChannel=FileChannel.open(config.dataPath().resolve("monitor.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        lock=lockChannel.tryLock();
        if (lock==null) { lockChannel.close(); throw new IllegalStateException("数据目录已由另一个程序使用，请关闭原程序。"); }
        HikariConfig h=new HikariConfig();
        h.setJdbcUrl("jdbc:sqlite:"+config.dataPath().resolve("monitor.db"));
        h.setMaximumPoolSize(1); h.setMinimumIdle(1);
        h.setConnectionInitSql("PRAGMA foreign_keys=ON");
        h.addDataSourceProperty("busy_timeout",5000);
        h.addDataSourceProperty("journal_mode","WAL");
        return new HikariDataSource(h);
    }
    @PreDestroy public void release() throws Exception {
        if(lock!=null && lock.isValid()) lock.release();
        if(lockChannel!=null) lockChannel.close();
    }
}
