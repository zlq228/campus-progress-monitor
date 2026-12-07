package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitUntilState;
import org.springframework.stereotype.Component;

@Component
public class XiaohongshuAdapter implements PlatformAdapter {
    private final ObjectMapper mapper;
    private final XiaohongshuParser parser;
    public XiaohongshuAdapter(ObjectMapper mapper,XiaohongshuParser parser){this.mapper=mapper;this.parser=parser;}
    public String platformId(){return "xiaohongshu";}
    public String recordUrl(){return "https://job.xiaohongshu.com/campus/record";}
    private boolean isRecordResponse(Response response) {
        try {
            var uri=java.net.URI.create(response.url());
            return uri.getHost()!=null && uri.getHost().endsWith(".xiaohongshu.com")
                && uri.getPath().equals("/websiterecruit/apply/record/list") && response.request().method().equals("GET");
        } catch(Exception e) {return false;}
    }
    public CollectionBatch collect(Page page) {
        try {
            Response response=page.waitForResponse(r -> isRecordResponse(r),
                new Page.WaitForResponseOptions().setTimeout(25000),
                () -> page.navigate(recordUrl(),new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(35000)));
            if(!response.ok())throw CollectionFailures.http(response.status(),response.headerValue("retry-after"));
            return parser.parse(mapper.readTree(response.body()));
        } catch(CollectionException e){throw e;}
        catch(TimeoutError e) {throw CollectionFailures.missingResponse(page);}
        catch(Exception e) {throw CollectionFailures.from(e);}
    }
}
