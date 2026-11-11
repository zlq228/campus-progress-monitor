package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;

@Component
public class AlibabaAdapter implements PlatformAdapter {
    private static final String PATH="/application/applies";
    private final ObjectMapper mapper;private final AlibabaParser parser;
    public AlibabaAdapter(ObjectMapper mapper,AlibabaParser parser){this.mapper=mapper;this.parser=parser;}
    public String platformId(){return "alibaba";}
    public String recordUrl(){return "https://campus-talent.alibaba.com/personal/applications";}
    public CollectionBatch collect(Page page){
        try(var network=new PortalNetwork(page,mapper,"alibaba.com",PATH)){
            network.navigate(recordUrl());var captures=network.await(PATH,2);
            Map<String,PortalNetwork.Captured> groups=new HashMap<>();
            for(var c:captures){String end=network.parameters(c.request()).get("isEnd");if(end!=null)groups.put(end,c);}
            if(!groups.keySet().containsAll(Set.of("N","Y")))throw invalid();
            List<Observation> rows=new ArrayList<>();
            for(String end:List.of("N","Y")){
                var first=groups.get(end);var response=first.json();int total=parser.content(response).path("totalCount").asInt(-1),expectedPage=1;
                int received=0;
                while(true){
                    var content=parser.content(response);int actualPage=content.path("currentPage").asInt(expectedPage);
                    if(actualPage!=expectedPage||total<0||content.path("totalCount").asInt(-1)!=total)throw invalid();
                    var parsed=parser.parse(response,end.equals("Y"));rows.addAll(parsed);received+=parsed.size();
                    // The current-applications endpoint may overcount totalCount. Like the site's
                    // own current-list view, a short page at its requested size is the end.
                    int size=content.path("pageSize").asInt(network.parameters(first.request()).containsKey("pageSize")?Integer.parseInt(network.parameters(first.request()).get("pageSize")):10);
                    if(size<=0||parsed.size()>size)throw invalid();
                    if(received>=total||end.equals("N")&&parsed.size()<size)break;
                    if(parsed.isEmpty()||++expectedPage>100)throw invalid();
                    response=network.repeat(first.request(),Map.of("page",expectedPage));
                }
                if(end.equals("Y")&&received!=total)throw invalid();
            }
            unique(rows);return new CollectionBatch(List.copyOf(rows),true);
        }catch(CollectionException e){throw e;}catch(TimeoutError e){throw new CollectionException("NETWORK_TIMEOUT","阿里招聘读取超时，本次保留上次进度。");}
        catch(Exception e){throw new CollectionException("SOURCE_ERROR","阿里招聘采集失败，请重新登录或稍后重试。");}
    }
}
