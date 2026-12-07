package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.net.URI;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

/** Browser fixtures are fully synthetic. No account state or live portal request is used. */
@EnabledIfSystemProperty(named="monitor.browser-tests",matches="true")
class PortalBrowserTest {
    private final ObjectMapper mapper=new ObjectMapper();
    private void withPage(java.util.function.Consumer<Page> test) {
        try(var p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            var b=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))) {
            test.accept(b.newPage());
        }
    }
    private static void json(Route r,String body){r.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(body));}
    private static void html(Route r,String script){r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html><body>虚构采集测试<script>"+script+"</script></body></html>"));}

    @Test void alibabaReadOnlyPostPaginationIncludesCurrentAndEnded() {
        withPage(page->{
            AtomicInteger paginated=new AtomicInteger();
            page.route("**/personal/applications",r->html(r,"for(const end of ['N','Y']) fetch('/application/applies',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({isEnd:end,page:1,pageSize:1})});"));
            page.route("**/application/applies",r->{
                try {
                    var query=mapper.readTree(r.request().postData());boolean ended=query.path("isEnd").asText().equals("Y");int number=query.path("page").asInt();
                    if(number==2)paginated.incrementAndGet();
                    int id=ended?301:100+number;
                    json(r,"{\"success\":true,\"content\":{\"datas\":[{\"id\":"+id+",\"position\":\"虚构岗位\",\"status\":\""+(ended?"已结束":"面试中")+"\",\"flows\":[{\"type\":\"INTERVIEW\",\"name\":\"面试\",\"status\":\""+(ended?"FAILED":"PROCESS")+"\"}]}],\"totalCount\":"+(ended?1:2)+",\"currentPage\":"+number+"}}");
                }catch(Exception e){r.abort();}
            });
            var result=new AlibabaAdapter(mapper,new AlibabaParser()).collect(page);
            assertThat(result.complete()).isTrue();assertThat(result.observations()).hasSize(3);
            assertThat(result.observations().stream().filter(Observation::monitorEligible).count()).isEqualTo(2);
            assertThat(paginated.get()).isEqualTo(1);
        });
    }

    @Test void kuaishouReadOnlyGetPaginationUsesNextPage() {
        withPage(page->{
            AtomicInteger paginated=new AtomicInteger();
            page.route("**/recruit/campus/e/",r->html(r,"fetch('/recruit/campus/e/api/v1/apply/record/list?pageNum=1&pageSize=1')"));
            page.route("**/api/v1/apply/record/list?*",r->{
                boolean second=URI.create(r.request().url()).getQuery().contains("pageNum=2");if(second)paginated.incrementAndGet();
                json(r,"{\"code\":0,\"result\":{\"list\":[{\"applyCode\":\"fixture-"+(second?2:1)+"\",\"applyPositionName\":\"虚构岗位\",\"applyStageCode\":\"面试\",\"ifArchive\":"+second+"}],\"total\":2,\"pageNum\":"+(second?2:1)+"}}");
            });
            var result=new KuaishouAdapter(mapper,new KuaishouParser()).collect(page);
            assertThat(result.observations()).hasSize(2);assertThat(paginated.get()).isEqualTo(1);
        });
    }

    @Test void kuaishouCanVerifyAndCheckAgainWhileAlreadyOnTheApplicationRoute() {
        withPage(page->{
            AtomicInteger requests=new AtomicInteger();
            page.route("**/recruit/campus/e/",r->html(r,"fetch('/recruit/campus/e/api/v1/apply/record/list?pageNum=1&pageSize=20')"));
            page.route("**/api/v1/apply/record/list?*",r->{requests.incrementAndGet();json(r,"{\"code\":0,\"result\":{\"list\":[],\"total\":0,\"pageNum\":1}}");});
            var adapter=new KuaishouAdapter(mapper,new KuaishouParser());
            assertThat(adapter.collect(page).complete()).isTrue();
            assertThat(adapter.collect(page).complete()).isTrue();
            assertThat(requests.get()).isEqualTo(2);
        });
    }

    @Test void huaweiWaitsForBothGroupsInsteadOfCountingDuplicateRequests() {
        withPage(page->{
            page.route("**/cn/personal-center?*",r->html(r,"""
              const query=statusType=>fetch('/api/apig/channelhw/process/getApplicationProfileProcess',{
                method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({statusType,recruitType:'CR'})
              });
              query(1);query(1);setTimeout(()=>query(0),100);
              """));
            page.route("**/process/getApplicationProfileProcess",r->json(r,"{\"status\":\"SUCCESS\",\"data\":null}"));
            var result=new HuaweiAdapter(mapper,new HuaweiParser()).collect(page);
            assertThat(result.complete()).isTrue();assertThat(result.observations()).isEmpty();
        });
    }

    @Test void huaweiAssociatesDetailsByApplicationIdRatherThanResponseOrder() {
        withPage(page->{
            page.route("**/cn/personal-center?*",r->html(r,"""
              for(const statusType of [1,0])fetch('/api/apig/channelhw/process/getApplicationProfileProcess',{
                method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({statusType,recruitType:'CR'})
              }).then(r=>r.json()).then(result=>{for(const row of result.data)fetch('/api/apig/channelhw/process/getProcessStatusForCR',{
                method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({applicationProfileId:row.applicationProfileId,recruitType:'CR'})
              })});
              """));
            page.route("**/process/getApplicationProfileProcess",r->{
                try{boolean ended=mapper.readTree(r.request().postData()).path("statusType").asInt()==0;
                    json(r,"{\"status\":\"SUCCESS\",\"data\":[{\"applicationProfileId\":"+(ended?402:401)+",\"positionExternalName\":\"虚构岗位\",\"applicationStatus\":\""+(ended?"10":"5")+"\"}]}");
                }catch(Exception e){r.abort();}
            });
            page.route("**/process/getProcessStatusForCR",r->{
                try{boolean ended=mapper.readTree(r.request().postData()).path("applicationProfileId").asInt()==402;
                    json(r,"{\"status\":\"SUCCESS\",\"data\":[{\"processName\":\"面试\",\"processCode\":\"INTERVIEW\",\"processStatus\":"+(ended?0:2)+",\"processStatusName\":\""+(ended?"未通过":"进行中")+"\"}]}");
                }catch(Exception e){r.abort();}
            });
            var result=new HuaweiAdapter(mapper,new HuaweiParser()).collect(page);
            assertThat(result.observations()).hasSize(2);
            assertThat(result.observations().stream().filter(r->r.sourceId().equals("401")).findFirst().orElseThrow().result()).isEqualTo("IN_PROGRESS");
            assertThat(result.observations().stream().filter(r->r.sourceId().equals("402")).findFirst().orElseThrow().result()).isEqualTo("FAILED");
        });
    }
}
