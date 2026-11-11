package com.campusprogress.monitor.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.net.URI;
import java.util.*;

@Component
public class LocalRequestFilter extends OncePerRequestFilter {
    private final ObjectMapper mapper;
    public LocalRequestFilter(ObjectMapper mapper){this.mapper=mapper;}
    protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        response.setHeader("X-Content-Type-Options","nosniff");
        response.setHeader("Referrer-Policy","no-referrer");
        response.setHeader("Content-Security-Policy","default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'");
        String host=request.getServerName();
        boolean local=Set.of("127.0.0.1","localhost","::1","[::1]").contains(host);
        boolean writing=!Set.of("GET","HEAD","OPTIONS").contains(request.getMethod());
        boolean valid=local;
        if(writing) {
            String origin=request.getHeader("Origin");
            if(origin!=null) {
                try {var uri=URI.create(origin);int port=uri.getPort();valid&=uri.getScheme().equals("http")&&Set.of("127.0.0.1","localhost").contains(uri.getHost())&&(port==request.getServerPort()||port==15173);}
                catch(Exception e){valid=false;}
            }
            valid&="1".equals(request.getHeader("X-Monitor-Request"));
            valid&=request.getContentType()!=null&&request.getContentType().toLowerCase().startsWith("application/json");
            valid&=!"cross-site".equals(request.getHeader("Sec-Fetch-Site"));
        }
        if(!valid) {
            response.setStatus(403);response.setContentType("application/problem+json;charset=UTF-8");
            mapper.writeValue(response.getOutputStream(),Map.of("type","about:blank","title","请求来源不受支持","status",403,"code","LOCAL_REQUEST_REQUIRED","detail","仅允许本机页面发起此操作。"));return;
        }
        if(request.getRequestURI().startsWith("/api/"))response.setHeader("Cache-Control","no-store");
        chain.doFilter(request,response);
    }
}
