package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;

@Component
public class KuaishouAdapter implements PlatformAdapter {
    private static final String PATH="/recruit/campus/e/api/v1/apply/record/list";
    private final ObjectMapper mapper;private final KuaishouParser parser;
    public KuaishouAdapter(ObjectMapper mapper,KuaishouParser parser){this.mapper=mapper;this.parser=parser;}
    public String platformId(){return "kuaishou";}
    public String recordUrl(){return "https://campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply";}
    public CollectionBatch collect(Page page){
        try(var network=new PortalNetwork(page,mapper,"kuaishou.cn",PATH)){
            network.navigate(recordUrl());var captured=network.await(PATH,1).get(0);var response=captured.json();
            // Request both current and archived rows using the site's observed read-only query.
            var query=network.parameters(captured.request());
            List<Observation> rows=new ArrayList<>();
            List<String> groups=query.containsKey("ifArchive")?List.of("false","true"):List.of("ALL");
            for(String group:groups){
                Map<String,Object> changes=new HashMap<>();changes.put("pageNum",1);
                if(!group.equals("ALL"))changes.put("ifArchive",Boolean.valueOf(group));
                response=group.equals("ALL")?captured.json():network.repeat(captured.request(),changes);
                int pageNo=1,received=0,total=parser.content(response).path("total").asInt(-1);
                while(true){
                    var content=parser.content(response);
                    if(total<0||content.path("total").asInt(-1)!=total||content.path("pageNum").asInt(1)!=pageNo)throw invalid();
                    var parsed=parser.parse(response);rows.addAll(parsed);received+=parsed.size();
                    if(received>=total)break;
                    if(parsed.isEmpty()||++pageNo>100)throw invalid();
                    changes.put("pageNum",pageNo);
                    response=network.repeat(captured.request(),changes);
                }
                if(received!=total)throw invalid();
            }
            unique(rows);return new CollectionBatch(List.copyOf(rows),true);
        }catch(CollectionException e){throw e;}catch(TimeoutError e){throw new CollectionException("NETWORK_TIMEOUT","快手招聘读取超时，本次保留上次进度。");}
        catch(Exception e){throw new CollectionException("SOURCE_ERROR","快手招聘采集失败，请重新登录或稍后重试。");}
    }
}
