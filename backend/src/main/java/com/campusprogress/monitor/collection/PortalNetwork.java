package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.microsoft.playwright.*;
import com.microsoft.playwright.options.WaitUntilState;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/** Replays only already observed, explicitly allowlisted read endpoints. Credentials stay in memory. */
final class PortalNetwork implements AutoCloseable {
    record Captured(Request request,JsonNode json) {}
    private final Page page;
    private final ObjectMapper mapper;
    private final Set<String> paths;
    private final String domain;
    private final List<Captured> responses=new ArrayList<>();
    private final Consumer<Response> listener=this::observe;
    private RuntimeException error;
    PortalNetwork(Page page,ObjectMapper mapper,String domain,String...paths){this.page=page;this.mapper=mapper;this.domain=domain;this.paths=Set.of(paths);page.onResponse(listener);}
    private boolean allowed(String url){try{URI u=URI.create(url);return "https".equals(u.getScheme())&&u.getHost()!=null&&(u.getHost().equals(domain)||u.getHost().endsWith("."+domain))&&paths.contains(u.getPath());}catch(Exception e){return false;}}
    private void observe(Response response){
        if(!allowed(response.url()))return;
        if(!response.ok()){error=CollectionFailures.http(response.status(),response.headerValue("retry-after"));return;}
        try{responses.add(new Captured(response.request(),mapper.readTree(response.body())));}
        catch(PlaywrightException e){error=CollectionFailures.from(e);}
        catch(Exception e){error=PortalFields.invalid();}
    }
    void navigate(String url){
        // Navigating to the same SPA fragment does not reload its data requests.
        if(page.url().equals(url))page.reload(new Page.ReloadOptions().setTimeout(35000).setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
        else page.navigate(url,new Page.NavigateOptions().setTimeout(35000).setWaitUntil(WaitUntilState.DOMCONTENTLOADED));
    }
    List<Captured> await(String path,int count){
        return await(path,rows->rows.size()>=count);
    }
    List<Captured> await(String path,java.util.function.Predicate<List<Captured>> ready){
        try{page.waitForCondition(()->error!=null||ready.test(at(path)),new Page.WaitForConditionOptions().setTimeout(25000));}
        catch(TimeoutError e){
            throw CollectionFailures.missingResponse(page);
        }
        if(error!=null)throw error;return at(path);
    }
    List<Captured> at(String path){return responses.stream().filter(r->URI.create(r.request.url()).getPath().equals(path)).toList();}
    Map<String,String> parameters(Request request){
        Map<String,String> result=new LinkedHashMap<>();
        decode(URI.create(request.url()).getRawQuery(),result);
        String body=request.postData();
        if(body!=null&&!body.isBlank()){
            if(body.stripLeading().startsWith("{")){try{mapper.readTree(body).fields().forEachRemaining(e->result.put(e.getKey(),e.getValue().asText()));}catch(Exception e){throw PortalFields.invalid();}}
            else decode(body,result);
        }
        return result;
    }
    private static void decode(String input,Map<String,String> result){
        if(input==null)return;
        for(String part:input.split("&")){String[] pair=part.split("=",2);if(pair.length==2)result.put(URLDecoder.decode(pair[0],StandardCharsets.UTF_8),URLDecoder.decode(pair[1],StandardCharsets.UTF_8));}
    }
    JsonNode repeat(Request original,Map<String,Object> overrides){
        if(!allowed(original.url())||!Set.of("GET","POST").contains(original.method()))throw new CollectionException("SOURCE_ERROR","未允许的采集请求。");
        Map<String,String> headers=new HashMap<>(original.allHeaders());
        for(String key:new ArrayList<>(headers.keySet()))if(key.startsWith(":")||key.toLowerCase().startsWith("sec-")||Set.of("cookie","content-length","host","connection","accept-encoding","origin","referer","user-agent","priority").contains(key.toLowerCase()))headers.remove(key);
        String url=original.url();Object data=null;
        if(original.method().equals("GET")){
            Map<String,String> query=new LinkedHashMap<>();decode(URI.create(url).getRawQuery(),query);overrides.forEach((k,v)->query.put(k,String.valueOf(v)));
            String base=url.split("\\?",2)[0];
            url=base+"?"+encode(query);
        }else{
            String body=original.postData();
            if(body!=null&&body.stripLeading().startsWith("{")){
                try{ObjectNode json=(ObjectNode)mapper.readTree(body);overrides.forEach((k,v)->json.set(k,mapper.valueToTree(v)));data=mapper.writeValueAsString(json);}catch(Exception e){throw PortalFields.invalid();}
            } else {
                Map<String,String> form=new LinkedHashMap<>();decode(body,form);overrides.forEach((k,v)->form.put(k,String.valueOf(v)));data=encode(form);
            }
        }
        Map<String,Object> request=new HashMap<>();request.put("url",url);request.put("method",original.method());request.put("headers",headers);request.put("body",data);
        Object result=page.evaluate("""
            async input => {
              const controller = new AbortController();
              const timer = setTimeout(() => controller.abort(), 20000);
              try {
                const response = await fetch(input.url, {method: input.method, headers: input.headers,
                  body: input.body, credentials: 'include', signal: controller.signal});
                return {status: response.status, retryAfter: response.headers.get('retry-after'), body: await response.text()};
              } finally { clearTimeout(timer); }
            }
            """,request);
        if(!(result instanceof Map<?,?> response))throw PortalFields.invalid();
        int status=((Number)response.get("status")).intValue();
        if(status<200||status>=300)throw CollectionFailures.http(status,(String)response.get("retryAfter"));
        try{return mapper.readTree(response.get("body").toString());}catch(Exception e){throw PortalFields.invalid();}
    }
    private static String encode(Map<String,String> params){return params.entrySet().stream().map(e->URLEncoder.encode(e.getKey(),StandardCharsets.UTF_8)+"="+URLEncoder.encode(e.getValue(),StandardCharsets.UTF_8)).collect(Collectors.joining("&"));}
    public void close(){page.offResponse(listener);}
}
