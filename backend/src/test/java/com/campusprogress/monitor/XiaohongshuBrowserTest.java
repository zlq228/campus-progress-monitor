package com.campusprogress.monitor;

import com.campusprogress.monitor.collection.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

@EnabledIfSystemProperty(named="monitor.browser-tests",matches="true")
class XiaohongshuBrowserTest {
    @Test void adapterReadsThePageResponseWithoutCallingAnyWriteEndpoint() {
        try(var p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            var browser=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))) {
            Page page=browser.newPage();
            // Explicit local fixture: no website data, cookies or private account requests.
            page.route("**/campus/record", r->r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html><body>本地采集测试<script>fetch('/websiterecruit/apply/record/list')</script></body></html>")));
            page.route("**/websiterecruit/apply/record/list", r->r.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody("""
                {"success":true,"data":[{"interviewId":"fixture-only","positionName":"测试岗位","statusGroup":"doing","steps":[{"stepName":"简历筛选","stepStatus":"doing"}]}]}
                """)));
            var adapter=new XiaohongshuAdapter(new ObjectMapper(),new XiaohongshuParser());
            var result=adapter.collect(page);
            assertThat(result.complete()).isTrue();
            assertThat(result.observations()).hasSize(1);
            assertThat(result.observations().get(0).sourceId()).isEqualTo("fixture-only");
            assertThat(result.observations().get(0).snapshot().get("rawStatus")).isEqualTo("简历筛选（进行中）");
        }
    }
}
