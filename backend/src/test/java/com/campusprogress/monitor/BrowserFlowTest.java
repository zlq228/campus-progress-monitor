package com.campusprogress.monitor;

import com.campusprogress.monitor.application.ApplicationService;
import com.campusprogress.monitor.collection.*;
import com.campusprogress.monitor.persistence.Database;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.AriaRole;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.*;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.*;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** Opt-in browser test. Uses only an isolated test database, never real website credentials. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EnabledIfSystemProperty(named = "monitor.browser-tests", matches = "true")
class BrowserFlowTest {
    static Path data;
    static { try { data = Files.createTempDirectory("campus-browser-test-"); } catch (Exception e) { throw new RuntimeException(e); } }
    @DynamicPropertySource static void config(DynamicPropertyRegistry r) {
        r.add("monitor.data-dir", () -> data.toString());
        r.add("monitor.notifications-enabled", () -> false);
        r.add("monitor.scheduling-enabled", () -> false);
    }
    @Autowired Database db;
    @Autowired ApplicationService service;
    @LocalServerPort int port;
    @BeforeEach void reset(){
        for(String table:List.of("notification_deliveries","change_events","application_observations","applications","check_runs","login_sessions"))db.jdbc.update("DELETE FROM "+table);
        db.jdbc.update("UPDATE platforms SET initial_sync_completed=0,last_error_code=NULL,auth_state='UNKNOWN',check_health='NEVER',last_attempt_at=NULL,next_check_at=NULL");
    }

    Observation row(String id, String position, String raw, String result) {
        return new Observation(id,"小红书",position,"本地自动化测试", "https://job.xiaohongshu.com/campus/record", true,
            map("rawStatus",raw,"recruitmentStatus",result,"stage","INTERVIEW","round",null,"arrangements",List.of(),"sourceUpdatedAt",null,"deadline",null));
    }
    @Test void loginAndReadWarningsAreDistinctAndSuccessfulRecoveryRemovesTheBanner(){
        try(Playwright p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            Browser browser=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))){
            Page page=browser.newPage();var recovered=new java.util.concurrent.atomic.AtomicBoolean(false);
            page.route("**/api/v1/platforms",route->{
                String health=recovered.get()?"OK":"ERROR";
                String message=recovered.get()?"null":"\"流程字段暂时无法解析，保留上次进度。\"";
                String body="{\"items\":[{\"id\":\"huawei\",\"displayName\":\"华为\",\"availability\":\"AVAILABLE\",\"enabled\":true,\"authState\":\"VALID\",\"checkHealth\":\""+health+"\",\"lastSuccessAt\":null,\"nextCheckAt\":null,\"activeCheckRunId\":null,\"activeLoginSessionId\":null,\"lastErrorCode\":"+(recovered.get()?"null":"\"PARSE_ERROR\"")+",\"lastErrorMessage\":"+message+"}]}";
                route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody(body));
            });
            page.navigate("http://127.0.0.1:"+port+"/#/platforms");
            assertThat(page.locator(".platform-state strong")).hasText("已登录，但投递读取失败");
            assertThat(page.locator(".banner.warning")).containsText("已登录，但投递读取失败");
            assertThat(page.locator(".banner.warning")).containsText("流程字段暂时无法解析");
            recovered.set(true);
            assertThat(page.locator(".platform-state strong")).hasText("登录可用");
            assertThat(page.locator(".banner.warning")).hasCount(0);
            assertThat(page.locator(".attention-dot")).hasCount(0);
        }
    }
    @Test void checkingAllPlatformsReadsEveryPlatformAndRefreshesTheList() throws Exception {
        String check=id();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','SUCCEEDED',?)",check,now());
        service.apply("xiaohongshu",check,new CollectionBatch(List.of(row("all-check","虚构检查岗位","等待一面","IN_PROGRESS")),true));
        try(Playwright p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            Browser browser=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))){
            Page page=browser.newPage(new Browser.NewPageOptions().setViewportSize(1440,1000));
            List<String> submitted=new ArrayList<>(),errors=new ArrayList<>();page.onPageError(errors::add);
            var finish=new java.util.concurrent.atomic.AtomicBoolean(false);
            var retrying=new java.util.concurrent.atomic.AtomicBoolean(false);
            page.route("**/api/v1/platforms/*/checks",route->{
                String platform=java.net.URI.create(route.request().url()).getPath().split("/")[4];
                org.assertj.core.api.Assertions.assertThat(route.request().method()).isEqualTo("POST");
                org.assertj.core.api.Assertions.assertThat(route.request().headerValue("X-Monitor-Request")).isEqualTo("1");
                submitted.add(platform);
                route.fulfill(new Route.FulfillOptions().setStatus(202).setContentType("application/json").setBody("{\"checkRunId\":\"fixture-"+platform+"\",\"status\":\"QUEUED\"}"));
            });
            page.route("**/api/v1/check-runs/fixture-*",route->{
                String state=finish.get()?"SUCCEEDED":retrying.get()?"QUEUED":"RUNNING";
                route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody("{\"id\":\"fixture\",\"status\":\""+state+"\",\"attempt\":"+(retrying.get()?1:0)+",\"observedCount\":1,\"changedCount\":0,\"message\":null}"));
            });
            page.navigate("http://127.0.0.1:"+port+"/#/applications?platformId=xiaohongshu");
            assertThat(page.getByText("等待一面",new Page.GetByTextOptions().setExact(true))).isVisible();
            page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("检查所有平台").setExact(true)).click();
            assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("正在检查所有平台").setExact(true))).isDisabled();
            assertThat(page.locator(".all-checks-results li")).hasCount(4);
            assertThat(page.getByText("正在读取官网",new Page.GetByTextOptions().setExact(true))).hasCount(4);
            retrying.set(true);
            assertThat(page.getByText("等待自动重试",new Page.GetByTextOptions().setExact(true))).hasCount(4);
            page.locator("nav a[href='#/platforms']").click();
            page.locator("nav a[href='#/applications']").click();
            assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("正在检查所有平台").setExact(true))).isDisabled();
            service.apply("xiaohongshu",check,new CollectionBatch(List.of(row("all-check","虚构检查岗位","二面待安排","IN_PROGRESS")),true));
            finish.set(true);
            assertThat(page.getByText("检查结束，4/4 个平台更新成功",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.getByText("二面待安排",new Page.GetByTextOptions().setExact(true))).isVisible();
            org.assertj.core.api.Assertions.assertThat(submitted).containsExactlyInAnyOrder("xiaohongshu","alibaba","kuaishou","huawei");
            page.waitForResponse(r->r.url().contains("/api/v1/applications?"),()->page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("刷新看板")).click());
            org.assertj.core.api.Assertions.assertThat(submitted).hasSize(4);
            Files.createDirectories(Path.of("target/browser-checks"));
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/all-platform-checks-desktop.png")).setFullPage(true));
            page.setViewportSize(390,844);
            org.assertj.core.api.Assertions.assertThat(((Number)page.evaluate("document.documentElement.scrollWidth <= window.innerWidth ? 1 : 0")).intValue()).isEqualTo(1);
            page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/all-platform-checks-mobile.png")).setFullPage(true));
            org.assertj.core.api.Assertions.assertThat(errors).isEmpty();
        }
    }
    @Test void onePlatformFailureDoesNotHideOtherResultsOrClearTheList() throws Exception {
        String check=id();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','SUCCEEDED',?)",check,now());
        service.apply("xiaohongshu",check,new CollectionBatch(List.of(row("keep-old","虚构原有投递","等待结果","IN_PROGRESS")),true));
        try(Playwright p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            Browser browser=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))){
            Page page=browser.newPage();var posts=new ArrayList<String>();
            page.route("**/api/v1/platforms/*/checks",route->{
                String platform=java.net.URI.create(route.request().url()).getPath().split("/")[4];posts.add(platform);
                int status=platform.equals("alibaba")?429:platform.equals("kuaishou")?409:202;
                String body=status==429?"{\"detail\":\"距离上次检查不足一分钟，请稍后重试。\"}":status==409?"{\"detail\":\"该平台正在等待登录，请完成后再检查。\"}":"{\"checkRunId\":\"partial-"+platform+"\",\"status\":\"QUEUED\"}";
                route.fulfill(new Route.FulfillOptions().setStatus(status).setContentType("application/json").setBody(body));
            });
            page.route("**/api/v1/check-runs/partial-*",route->{
                String status=route.request().url().endsWith("huawei")?"LOGIN_REQUIRED":"SUCCEEDED";
                route.fulfill(new Route.FulfillOptions().setContentType("application/json").setBody("{\"id\":\"fixture\",\"status\":\""+status+"\",\"observedCount\":0,\"changedCount\":0,\"message\":"+(status.equals("LOGIN_REQUIRED")?"\"官网登录已失效，请重新登录。\"":"null")+"}"));
            });
            page.navigate("http://127.0.0.1:"+port+"/#/applications");
            page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("检查所有平台").setExact(true)).click();
            assertThat(page.getByText("检查结束，1/4 个平台更新成功",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.getByText("距离上次检查不足一分钟，请稍后重试。",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.getByText("官网登录已失效，请重新登录。",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.getByText("虚构原有投递",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.getByRole(AriaRole.LINK,new Page.GetByRoleOptions().setName("前往平台管理处理"))).isVisible();
            org.assertj.core.api.Assertions.assertThat(posts).hasSize(4);
        }
    }
    @Test void scrollingLoadsContinuousRowsAndRecoversWithoutDroppingExistingRows() throws Exception {
        String check=id();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','SUCCEEDED',?)",check,now());
        List<Observation> rows=new ArrayList<>();
        for(int i=1;i<=65;i++)rows.add(row("scroll-"+i,"虚构滚动岗位"+i,"等待面试","IN_PROGRESS"));
        service.apply("xiaohongshu",check,new CollectionBatch(rows,true));
        try(Playwright p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            Browser browser=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))){
            Page page=browser.newPage(new Browser.NewPageOptions().setViewportSize(1440,900));
            List<String> errors=new ArrayList<>();page.onPageError(errors::add);
            var failNext=new java.util.concurrent.atomic.AtomicBoolean(true);
            page.route("**/api/v1/applications?**",route->{
                if(route.request().url().contains("pageSize=40") && failNext.getAndSet(false))route.fulfill(new Route.FulfillOptions().setStatus(503).setContentType("application/json").setBody("{\"detail\":\"模拟后续读取失败\"}"));
                else route.resume();
            });
            page.navigate("http://127.0.0.1:"+port+"/#/applications");
            assertThat(page.locator(".application-card")).hasCount(20);
            String first=page.locator(".application-toggle").first().getAttribute("aria-controls");
            page.locator(".application-toggle").first().click();
            // A new top row must not cause a gap when extending the already loaded prefix.
            rows.add(row("scroll-new","虚构新增岗位","等待筛选","IN_PROGRESS"));
            service.apply("xiaohongshu",check,new CollectionBatch(rows,true));
            page.locator(".list-loading").scrollIntoViewIfNeeded();
            assertThat(page.getByText("模拟后续读取失败",new Page.GetByTextOptions().setExact(true))).isVisible();
            assertThat(page.locator(".application-card")).hasCount(20);
            page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("重试加载")).click();
            assertThat(page.locator(".application-card")).hasCount(40);
            assertThat(page.locator("#"+first)).isVisible();
            assertThat(page.getByText("虚构新增岗位",new Page.GetByTextOptions().setExact(true))).hasCount(1);
            page.locator(".list-loading").scrollIntoViewIfNeeded();
            assertThat(page.locator(".application-card")).hasCount(60);
            page.locator(".list-loading").scrollIntoViewIfNeeded();
            assertThat(page.locator(".application-card")).hasCount(66);
            assertThat(page.getByText("共 66 条，已全部显示",new Page.GetByTextOptions().setExact(true))).isVisible();
            var positions=page.locator(".application-position").allTextContents();
            org.assertj.core.api.Assertions.assertThat(new HashSet<>(positions)).hasSize(66);
            page.evaluate("window.scrollTo(0,0)");
            page.waitForResponse(r->r.url().contains("/api/v1/applications?"),()->page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("刷新看板")).click());
            assertThat(page.locator(".application-card")).hasCount(66);
            assertThat(page.locator("#"+first)).isVisible();
            assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("下一页"))).hasCount(0);
            page.getByPlaceholder("搜索公司或岗位").fill("不存在的虚构岗位");
            assertThat(page.getByRole(AriaRole.HEADING,new Page.GetByRoleOptions().setName("暂无符合条件的投递"))).isVisible();
            assertThat(page.locator(".application-card")).hasCount(0);
            page.getByPlaceholder("搜索公司或岗位").fill("");
            assertThat(page.locator(".application-card")).hasCount(20);
            assertThat(page.locator(".application-toggle[aria-expanded=true]")).hasCount(0);
            org.assertj.core.api.Assertions.assertThat(errors).isEmpty();
        }
    }
    @Test void rejectedApplicationsLeaveTheListWhileOfferAndUnreadNoticesRemain() throws Exception {
        String check=id();
        db.jdbc.update("INSERT INTO check_runs(id,platform_id,trigger,status,created_at) VALUES(?,'xiaohongshu','MANUAL','SUCCEEDED',?)",check,now());
        service.apply("xiaohongshu",check,new CollectionBatch(List.of(row("failed","测试后端岗位","一面中","IN_PROGRESS"),row("offer","测试算法岗位","终面中","IN_PROGRESS")),true));
        service.apply("xiaohongshu",check,new CollectionBatch(List.of(row("failed","测试后端岗位","二面未通过","FAILED"),row("offer","测试算法岗位","Offer已发","OFFERED")),true));
        List<String> errors=new ArrayList<>();
        try(Playwright p=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")))) {
            try(Browser b=p.chromium().launch(new BrowserType.LaunchOptions().setChannel("chrome").setHeadless(true))) {
                Page page=b.newPage(new Browser.NewPageOptions().setViewportSize(1440,1000));
                page.onPageError(errors::add);
                page.navigate("http://127.0.0.1:"+port+"/#/applications");
                assertThat(page.getByRole(AriaRole.HEADING,new Page.GetByRoleOptions().setName("监控中的投递"))).isVisible();
                assertThat(page.getByText("测试算法岗位",new Page.GetByTextOptions().setExact(true))).isVisible();
                assertThat(page.getByText("测试后端岗位",new Page.GetByTextOptions().setExact(true))).hasCount(0);
                Locator active=page.locator(".application-card").first();
                assertThat(page.locator(".application-table th")).hasText(new String[]{"公司","岗位","最新状态","状态读取时间","官网链接"});
                Locator extra=page.locator(".application-extra").first();
                assertThat(active.locator(".application-toggle")).hasAttribute("aria-expanded", "false");
                assertThat(extra).isHidden();
                active.locator(".application-toggle").click();
                assertThat(extra).isVisible();
                assertThat(extra.getByText("本地自动化测试",new Locator.GetByTextOptions().setExact(true))).isVisible();
                page.waitForResponse(r->r.url().contains("/api/v1/applications?"),()->page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("刷新看板")).click());
                assertThat(active.locator(".application-toggle")).hasAttribute("aria-expanded", "true");
                active.locator(".application-toggle").focus();
                active.locator(".application-toggle").press("Enter");
                assertThat(extra).isHidden();
                active.locator(".application-toggle").press("Space");
                assertThat(extra).isVisible();
                active.locator(".application-toggle").click();
                Locator official=active.getByRole(AriaRole.LINK,new Locator.GetByRoleOptions().setName("前往官网"));
                assertThat(official).hasAttribute("href","https://job.xiaohongshu.com/campus/record");
                assertThat(official).hasAttribute("target","_blank");
                assertThat(official).hasAttribute("rel","noopener noreferrer");
                page.context().route("https://job.xiaohongshu.com/campus/record",r->r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<title>Fixture official page</title>")));
                Page popup=page.waitForPopup(official::click);
                popup.waitForURL("https://job.xiaohongshu.com/campus/record");
                popup.close();
                assertThat(extra).isHidden();
                assertThat(page.getByRole(AriaRole.LINK,new Page.GetByRoleOptions().setName("查看过程"))).hasCount(0);
                assertThat(page.getByRole(AriaRole.LINK,new Page.GetByRoleOptions().setName("历史记录").setExact(true))).hasCount(0);
                page.navigate("http://127.0.0.1:"+port+"/#/history");
                page.waitForURL("**/#/applications");
                assertThat(page.getByText("测试后端岗位",new Page.GetByTextOptions().setExact(true))).hasCount(0);
                assertThat(page.locator(".nodes,.timeline")).hasCount(0);
                Files.createDirectories(Path.of("target/browser-checks"));
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/monitor-desktop.png")).setFullPage(true));
                page.navigate("http://127.0.0.1:"+port+"/#/events");
                assertThat(page.getByText("一面中 → 二面未通过")).isVisible();
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/events-desktop.png")).setFullPage(true));
                assertThat(page.getByRole(AriaRole.LINK,new Page.GetByRoleOptions().setName("前往官网"))).hasCount(2);
                assertThat(page.getByRole(AriaRole.LINK,new Page.GetByRoleOptions().setName("前往官网")).first()).hasAttribute("href","https://job.xiaohongshu.com/campus/record");
                assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("标为已读").setExact(true))).hasCount(2);
                page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("将已加载前的通知全部标为已读")).click();
                assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("标为已读").setExact(true))).hasCount(0);
                page.setViewportSize(390,844);
                page.navigate("http://127.0.0.1:"+port+"/#/applications");
                assertThat(page.getByText("测试算法岗位",new Page.GetByTextOptions().setExact(true))).isVisible();
                page.locator(".application-card .application-toggle").click();
                assertThat(page.locator(".application-extra")).isVisible();
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/monitor-mobile.png")).setFullPage(true));
                org.assertj.core.api.Assertions.assertThat(((Number)page.evaluate("document.documentElement.scrollWidth <= window.innerWidth ? 1 : 0")).intValue()).isEqualTo(1);
                page.navigate("http://127.0.0.1:"+port+"/#/applications/legacy-bookmark");
                page.waitForURL("**/#/applications");
                assertThat(page.getByRole(AriaRole.HEADING,new Page.GetByRoleOptions().setName("监控中的投递"))).isVisible();
                page.navigate("http://127.0.0.1:"+port+"/#/platforms");
                assertThat(page.getByRole(AriaRole.BUTTON,new Page.GetByRoleOptions().setName("连接平台").setExact(true))).hasCount(4);
                org.assertj.core.api.Assertions.assertThat(((Number)page.evaluate("document.documentElement.scrollWidth <= window.innerWidth ? 1 : 0")).intValue()).isEqualTo(1);
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/platforms-mobile.png")).setFullPage(true));
                page.setViewportSize(1440,1000);
                page.screenshot(new Page.ScreenshotOptions().setPath(Path.of("target/browser-checks/platforms-desktop.png")).setFullPage(true));
                org.assertj.core.api.Assertions.assertThat(errors).isEmpty();
            }
        }
    }
}
