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
            if(response.status()==401 || response.status()==403)throw new CollectionException("LOGIN_REQUIRED","小红书需要重新登录或完成官网验证。");
            if(!response.ok())throw new CollectionException("SOURCE_ERROR","小红书记录请求失败，请稍后重试。");
            return parser.parse(mapper.readTree(response.body()));
        } catch(CollectionException e){throw e;}
        catch(TimeoutError e) {
            if(!page.isClosed() && (page.url().contains("login") || page.getByText("登录",new Page.GetByTextOptions().setExact(true)).count()>0))
                throw new CollectionException("LOGIN_REQUIRED","请在专用浏览器登录小红书招聘网站。");
            throw new CollectionException("NETWORK_TIMEOUT","官网未及时返回投递记录，本次保留上次进度。");
        } catch(Exception e) {throw new CollectionException("SOURCE_ERROR","官网读取失败，本次保留上次进度；可重新登录后重试。");}
    }
}
