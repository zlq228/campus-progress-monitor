package com.campusprogress.monitor.collection;
import com.microsoft.playwright.Page;
public interface PlatformAdapter {
    String platformId();
    String recordUrl();
    CollectionBatch collect(Page page);
}
