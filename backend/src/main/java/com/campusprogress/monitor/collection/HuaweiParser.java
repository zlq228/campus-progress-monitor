package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;

@Component
public class HuaweiParser {
    JsonNode content(JsonNode response){
        if(!text(response,"status").equals("SUCCESS"))throw new CollectionException("SOURCE_ERROR","华为招聘未成功返回申请流程，请确认登录。");
        // The official view uses data || [] for an explicitly empty result.
        if(response.has("data")&&response.path("data").isNull())return com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
        if(!response.path("data").isArray())throw invalid();return response.path("data");
    }
    public Observation parse(JsonNode application,JsonNode process,boolean endedGroup){
        String id=required(application,"applicationProfileId");
        String position=text(application,"positionExternalName"),external=text(application,"externalJobName");
        if(position.isBlank())position=external;else if(!external.isBlank()&&!external.equals(position))position+=" - "+external;
        if(position.isBlank())throw invalid();
        boolean cancelled=application.path("cancelFlag").asInt(0)==1;
        boolean ended=endedGroup||text(application,"applicationStatus").equals("10")||cancelled;
        List<Map<String,Object>> nodes=new ArrayList<>();String current="",last="";boolean failure=false,offer=false;
        for(var step:content(process)){
            String name=required(step,"processName"),code=required(step,"processCode"),stateName=text(step,"processStatusName");
            if(!step.path("processStatus").isIntegralNumber())throw invalid();int state=step.path("processStatus").asInt();
            if(state<0||state>3)throw invalid();
            String mapped=switch(state){case 0->"failed";case 1->"done";case 2->"doing";default->"todo";};
            nodes.add(node(name+(stateName.isBlank()?"":" · "+stateName),mapped,null));
            if(state==2)current=name+(stateName.isBlank()?"":" · "+stateName);
            if(state==1)last=name+(stateName.isBlank()?"":" · "+stateName);
            if(state==0){failure=true;current=name+(stateName.isBlank()?" · 未通过":" · "+stateName);}
            if((code.equals("OFFER")||code.equals("ONBOARD")||name.matches("(?is).*(offer|录用|签约|入职).*"))&&(state==1||state==2))offer=true;
        }
        String label=!current.isBlank()?current:!last.isBlank()?last:ended?"流程已结束":"已提交，等待处理";
        String result=cancelled?"WITHDRAWN":failure?"FAILED":ended?"ENDED":offer?"OFFERED":"IN_PROGRESS";
        String raw=cancelled?"已撤销申请":ended?"流程已结束 · "+label:label;
        return new Observation(id,"华为",position,text(application,"recruitSceneName"),"https://career.huawei.com/cn/personal-center?pageType=myApplication&recType=CR",true,!ended,snapshot(raw,result,label,nodes,List.of()));
    }
}
