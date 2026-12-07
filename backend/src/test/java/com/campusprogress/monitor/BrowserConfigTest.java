package com.campusprogress.monitor;

import com.campusprogress.monitor.system.MonitorConfig;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class BrowserConfigTest {
    @Test void edgeIsTheDefaultAndTheOtherSupportedBrowsersCanBeSelected(){
        var config=new MonitorConfig();
        assertThat(config.browserChannel()).isEqualTo("msedge");
        config.setBrowser(" Chrome ");assertThat(config.browserChannel()).isEqualTo("chrome");
        config.setBrowser("chromium");assertThat(config.browserChannel()).isNull();
        assertThatThrownBy(()->config.setBrowser("unsupported-browser")).isInstanceOf(IllegalArgumentException.class);
    }
}
