package com.campusprogress.monitor;

import com.campusprogress.monitor.collection.BrowserWorker;
import com.campusprogress.monitor.system.MonitorConfig;
import com.microsoft.playwright.options.Cookie;
import com.microsoft.playwright.Route;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import java.nio.file.Files;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

/** Synthetic session cookies only; no recruitment requests or personal browser profiles. */
@EnabledIfSystemProperty(named="monitor.browser-tests",matches="true")
class BrowserSessionTest {
    @Test void sessionCookiesSurviveClosingTheDedicatedBrowserWithoutChangingExpiry() throws Exception {
        MonitorConfig config=new MonitorConfig();config.setDataDir(Files.createTempDirectory("browser-session-test-").toString());
        BrowserWorker worker=new BrowserWorker(config);
        worker.submit(()->{});
        try {
            var page=worker.page("kuaishou",false);
            assertThat(page.evaluate("navigator.userAgent").toString()).contains("Edg/");
            page.context().addCookies(List.of(new Cookie("fixture_session","synthetic-session-value").setDomain("campus.kuaishou.cn").setPath("/").setSecure(true).setHttpOnly(true)));
            worker.close("kuaishou");
            var reopened=worker.page("kuaishou",false);
            var cookies=reopened.context().cookies("https://campus.kuaishou.cn");
            assertThat(cookies).anySatisfy(cookie->{
                assertThat(cookie.name).isEqualTo("fixture_session");
                assertThat(cookie.value).isEqualTo("synthetic-session-value");
                assertThat(cookie.expires).isEqualTo(-1);
            });
            worker.close("kuaishou");
        } finally {worker.shutdown();}
    }
    @Test void switchingToEdgeImportsOnlyProjectLoginStateAndKeepsTheChromeProfile() throws Exception {
        var data=Files.createTempDirectory("browser-switch-test-");
        MonitorConfig config=new MonitorConfig();config.setDataDir(data.toString());config.setBrowser("chrome");
        BrowserWorker chrome=new BrowserWorker(config);
        double expires=Math.floor(System.currentTimeMillis()/1000.0)+3600;
        try {
            var page=chrome.page("fixture",false);
            page.route("https://browser-fixture.test/**",r->r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html>synthetic browser state</html>")));
            page.navigate("https://browser-fixture.test/");
            page.evaluate("localStorage.setItem('fixture-login', 'synthetic-local-value')");
            page.evaluate("""
                () => new Promise((resolve, reject) => {
                  const request = indexedDB.open('fixture-db', 1);
                  request.onupgradeneeded = () => request.result.createObjectStore('state');
                  request.onerror = () => reject(new Error('fixture database failed'));
                  request.onsuccess = () => {
                    const database = request.result;
                    const tx = database.transaction('state', 'readwrite');
                    tx.objectStore('state').put('synthetic-indexed-value', 'fixture-key');
                    tx.oncomplete = () => { database.close(); resolve(true); };
                  };
                })
                """);
            page.context().addCookies(List.of(
                new Cookie("fixture_session","synthetic-session").setDomain("browser-fixture.test").setPath("/").setSecure(true),
                new Cookie("fixture_persistent","synthetic-persistent").setDomain("browser-fixture.test").setPath("/").setSecure(true).setExpires(expires)));
            chrome.close("fixture");
        } finally {chrome.shutdown();}
        config.setBrowser("edge");BrowserWorker edge=new BrowserWorker(config);
        try {
            var page=edge.page("fixture",false,"https://browser-fixture.test/");
            page.route("https://browser-fixture.test/**",r->r.fulfill(new Route.FulfillOptions().setContentType("text/html").setBody("<html>synthetic browser state</html>")));
            page.navigate("https://browser-fixture.test/");
            assertThat(page.evaluate("navigator.userAgent").toString()).contains("Edg/");
            assertThat(page.evaluate("localStorage.getItem('fixture-login')")).isEqualTo("synthetic-local-value");
            assertThat(page.evaluate("""
                () => new Promise((resolve, reject) => {
                  const request = indexedDB.open('fixture-db', 1);
                  request.onerror = () => reject(new Error('fixture database failed'));
                  request.onsuccess = () => {
                    const database = request.result;
                    const value = database.transaction('state').objectStore('state').get('fixture-key');
                    value.onsuccess = () => { database.close(); resolve(value.result); };
                  };
                })
                """)).isEqualTo("synthetic-indexed-value");
            assertThat(page.context().cookies("https://browser-fixture.test")).anySatisfy(cookie->{
                assertThat(cookie.name).isEqualTo("fixture_session");assertThat(cookie.expires).isEqualTo(-1);
            }).anySatisfy(cookie->{assertThat(cookie.name).isEqualTo("fixture_persistent");assertThat(cookie.expires).isEqualTo(expires);});
            edge.close("fixture");
            assertThat(Files.isDirectory(data.resolve("browser-profiles/fixture/Default"))).isTrue();
            assertThat(Files.isDirectory(data.resolve("browser-profiles/edge/fixture/Default"))).isTrue();
            try(var files=Files.list(data.resolve("browser-profiles/edge/fixture"))){
                assertThat(files.noneMatch(p->p.getFileName().toString().startsWith(".session-transfer-"))).isTrue();
            }
            var reopened=edge.page("fixture",false);
            assertThat(reopened.context().cookies("https://browser-fixture.test")).anySatisfy(cookie->assertThat(cookie.name).isEqualTo("fixture_session"));
            edge.close("fixture");
        } finally {edge.shutdown();}
    }
}
