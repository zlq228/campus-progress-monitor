package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;
import static com.campusprogress.monitor.persistence.Database.map;

@Component
public class KuaishouParser {
    JsonNode content(JsonNode response){
        if(!response.has("code")||response.path("code").asInt(-1)!=0){
            String msg=text(response,"message");if(msg.matches(".*(登录|未认证|登录过期).*"))throw new CollectionException("LOGIN_REQUIRED","快手招聘需要重新登录。");
            throw new CollectionException("SOURCE_ERROR","快手招聘未成功返回投递列表。");
        }
        var c=response.path("result");if(!c.path("list").isArray()||!c.has("total"))throw invalid();return c;
    }
    private String normalizedTime(String value){
        try{return java.time.LocalDateTime.parse(value.replace(' ','T')).atOffset(java.time.ZoneOffset.ofHours(8)).toString();}
        catch(java.time.format.DateTimeParseException e){return null;}
    }
    public List<Observation> parse(JsonNode response){
        List<Observation> rows=new ArrayList<>();
        for(var r:content(response).path("list")){
            String id=required(r,"applyCode"),position=required(r,"applyPositionName"),current=required(r,"applyStageCode");
            if(!r.path("ifArchive").isBoolean())throw invalid();boolean ended=r.path("ifArchive").asBoolean();
            String result=outcome(current,ended),raw=ended?"流程已结束 · "+current:current;
            List<Map<String,Object>> nodes=new ArrayList<>(),arrangements=new ArrayList<>();
            nodes.add(node(current,ended?"ended":"doing",text(r,"stageTime")));
            if(r.hasNonNull("interviewers")){
                if(!r.path("interviewers").isArray())throw invalid();
                for(var interview:r.path("interviewers")){
                    String tag=text(interview,"tag"),state=text(interview,"status"),at=text(interview,"interviewStartDate");
                    if(tag.isBlank())continue;
                    // tag, schedule and status are candidate-visible; omit internal interviewer identifiers.
                    nodes.add(node(tag+" · "+state,state.equals("finished")?"done":"doing",at));
                    if(!at.isBlank())arrangements.add(map("startsAt",normalizedTime(at),"location",null,"method",tag));
                }
            }
            rows.add(new Observation(id,"快手",position,text(r,"recruitSubProjectCode"),"https://campus.kuaishou.cn/recruit/campus/e/#/campus/my-apply",true,!ended,snapshot(raw,result,current,nodes,arrangements)));
        }
        return rows;
    }
}
