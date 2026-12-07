package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.microsoft.playwright.*;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;

@Component
public class HuaweiAdapter implements PlatformAdapter {
    private static final String LIST="/api/apig/channelhw/process/getApplicationProfileProcess",DETAIL="/api/apig/channelhw/process/getProcessStatusForCR";
    private final ObjectMapper mapper;private final HuaweiParser parser;
    public HuaweiAdapter(ObjectMapper mapper,HuaweiParser parser){this.mapper=mapper;this.parser=parser;}
    public String platformId(){return "huawei";}
    public String recordUrl(){return "https://career.huawei.com/cn/personal-center?pageType=myApplication&recType=CR";}
    public CollectionBatch collect(Page page){
        try(var network=new PortalNetwork(page,mapper,"huawei.com",LIST,DETAIL)){
            network.navigate(recordUrl());var captures=network.await(LIST,rows->{
                Set<String> found=new HashSet<>();
                for(var row:rows){var parameters=network.parameters(row.request());if("CR".equals(parameters.get("recruitType")))found.add(parameters.get("statusType"));}
                return found.containsAll(Set.of("1","0"));
            });
            Map<String,PortalNetwork.Captured> groups=new HashMap<>();
            for(var c:captures){var params=network.parameters(c.request());if("CR".equals(params.get("recruitType")))groups.put(params.get("statusType"),c);}
            if(!groups.keySet().containsAll(Set.of("1","0")))throw invalid();
            int expected=0;for(var c:groups.values())expected+=parser.content(c.json()).size();
            if(expected>0)network.await(DETAIL,1);
            List<Observation> rows=new ArrayList<>();
            var details=network.at(DETAIL);
            for(String group:List.of("1","0"))for(JsonNode application:parser.content(groups.get(group).json())){
                String applicationId=required(application,"applicationProfileId");
                PortalNetwork.Captured matching=details.stream().filter(c->applicationId.equals(network.parameters(c.request()).get("applicationProfileId"))).findFirst().orElse(null);
                JsonNode process;
                if(matching!=null)process=matching.json();
                else{
                    if(details.isEmpty())throw invalid();
                    // Read additional ended records not automatically expanded by the website.
                    Object key=application.get("applicationProfileId").isNumber()?application.get("applicationProfileId").numberValue():applicationId;
                    process=network.repeat(details.get(0).request(),Map.of("applicationProfileId",key,"recruitType","CR"));
                }
                rows.add(parser.parse(application,process,group.equals("0")));
            }
            unique(rows);return new CollectionBatch(List.copyOf(rows),true);
        }catch(Exception e){throw CollectionFailures.from(e);}

    }
}
