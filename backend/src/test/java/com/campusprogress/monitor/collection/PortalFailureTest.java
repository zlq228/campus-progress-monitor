package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PortalFailureTest {
    private String responseCode(int status){
        Page page=mock(Page.class);var listener=new AtomicReference<Consumer<Response>>();
        doAnswer(call->{listener.set(call.getArgument(0));return null;}).when(page).onResponse(any());
        Response response=mock(Response.class);when(response.url()).thenReturn("https://campus.kuaishou.cn/fixture-read");when(response.status()).thenReturn(status);
        try(var network=new PortalNetwork(page,new ObjectMapper(),"kuaishou.cn","/fixture-read")){
            listener.get().accept(response);
            try{network.await("/fixture-read",1);throw new AssertionError("Expected collection failure");}
            catch(CollectionException e){return e.code;}
        }
    }
    @Test void serverFailureIsRetryableRatherThanARequestForAnotherLogin(){assertThat(responseCode(503)).isEqualTo("SOURCE_UNAVAILABLE");}
    @Test void forbiddenResponseRequiresVerificationWithoutClaimingThePasswordSessionExpired(){assertThat(responseCode(403)).isEqualTo("VERIFICATION_REQUIRED");}
    @Test void connectionLossWhileReadingAResponseBodyIsRetriedInsteadOfCalledASchemaChange(){
        Page page=mock(Page.class);var listener=new AtomicReference<Consumer<Response>>();
        doAnswer(call->{listener.set(call.getArgument(0));return null;}).when(page).onResponse(any());
        Response response=mock(Response.class);when(response.url()).thenReturn("https://campus.kuaishou.cn/fixture-read");
        when(response.ok()).thenReturn(true);when(response.body()).thenThrow(new PlaywrightException("synthetic net::ERR_CONNECTION_RESET"));
        try(var network=new PortalNetwork(page,new ObjectMapper(),"kuaishou.cn","/fixture-read")){
            listener.get().accept(response);
            assertThatThrownBy(()->network.await("/fixture-read",1)).isInstanceOfSatisfying(CollectionException.class,error->assertThat(error.code).isEqualTo("NETWORK_ERROR"));
        }
    }
    @Test void aFooterLoginButtonDoesNotTurnMissingDataIntoExpiredAuthentication(){
        Page page=mock(Page.class);Locator footer=mock(Locator.class);
        when(page.url()).thenReturn("https://campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply");
        when(page.getByText(eq("登录"),any(Page.GetByTextOptions.class))).thenReturn(footer);when(footer.count()).thenReturn(1);
        doThrow(new TimeoutError("synthetic delayed response")).when(page).waitForCondition(any(),any());
        try(var network=new PortalNetwork(page,new ObjectMapper(),"kuaishou.cn","/fixture-read")){
            assertThatThrownBy(()->network.await("/fixture-read",1)).isInstanceOfSatisfying(CollectionException.class,error->assertThat(error.code).isEqualTo("NETWORK_TIMEOUT"));
        }
    }
}
