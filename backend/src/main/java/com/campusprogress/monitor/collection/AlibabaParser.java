package com.campusprogress.monitor.collection;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.collection.PortalFields.*;

@Component
public class AlibabaParser {
    JsonNode content(JsonNode response){
        if(!response.path("success").asBoolean()){
            String code=text(response,"errorCode");
            if(code.toLowerCase().matches(".*(login|auth|session).*"))throw new CollectionException("LOGIN_REQUIRED","阿里招聘需要重新登录。");
            throw new CollectionException("SOURCE_ERROR","阿里招聘未成功返回应聘记录。");
        }
        var c=response.path("content");
        if(!c.isObject()||!c.path("totalCount").isIntegralNumber()||c.path("totalCount").asInt(-1)<0)throw invalid();
        if(c.path("datas").isNull()&&c.path("totalCount").asInt()==0){var copy=c.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)copy).set("datas",com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode());return copy;}
        if(!c.path("datas").isArray())throw invalid();return c;
    }
    public List<Observation> parse(JsonNode response,boolean ended){
        List<Observation> rows=new ArrayList<>();
        for(var r:content(response).path("datas")){
            String id=required(r,"id"),position=required(r,"position"),official=required(r,"status");
            if(!r.path("flows").isArray())throw invalid();
            List<Map<String,Object>> nodes=new ArrayList<>();String current="",completed="";boolean failed=false,offered=false;
            for(var flow:r.path("flows")){
                String state=required(flow,"status"),name=required(flow,"name"),type=text(flow,"type");
                if(!Set.of("DRAFT","PROCESS","COMPLETED","FAILED","EXPIRED").contains(state))throw invalid();
                String label=name;
                if(flow.hasNonNull("subFlows")){
                    if(!flow.path("subFlows").isArray())throw invalid();
                    for(var sub:flow.path("subFlows")){
                        String subType=text(sub,"type"),accept=text(sub,"acceptStatus");
                        if(subType.isBlank()||accept.isBlank())continue;
                        String subLabel=switch(subType){case "INTENTION"->"录用意向";case "PREOFFER"->"预Offer";case "TRAINEEOFFER"->"实习Offer";case "OFFER"->"正式Offer";case "AGREEMENT"->"协议";default->subType;};
                        String subState=switch(accept){case "waiting_send","pending_send_offer"->"待发送";case "sending"->"已发送";case "accepted","accepted_offer"->"已确认";case "refused","refused_offer"->"已拒绝";case "expired"->"已失效";case "pending_create_offer"->"待确认";default->accept;};
                        label+=" / "+subLabel+"："+subState;
                    }
                }
                String mapped=switch(state){case "PROCESS"->"doing";case "COMPLETED"->"done";case "FAILED","EXPIRED"->"failed";default->"todo";};
                nodes.add(node(label,mapped,null));
                if(state.equals("PROCESS"))current=name;
                if(state.equals("COMPLETED"))completed=name;
                if(state.equals("FAILED"))failed=true;
                if(type.equals("OFFER")&&!state.equals("DRAFT")&&!state.equals("FAILED")&&!state.equals("EXPIRED"))offered=true;
                // Do not persist signed offer URLs, contacts or the full response.
            }
            String result=outcome(official,ended);
            if(failed)result="FAILED";
            else if(!ended&&offered)result="OFFERED";
            String label=!current.isBlank()?current:!completed.isBlank()?completed:official;
            String raw=official+(label.equals(official)?"":" · "+label);
            var normalized=snapshot(raw,result,label,nodes,List.of());
            // Alibaba returns symbolic flow names as well as Chinese labels.
            String knownStage=switch(label.toUpperCase(Locale.ROOT)){
                case "POST","EVALUATION"->"SCREENING";
                case "INTERVIEW"->"INTERVIEW";
                case "OFFER","ENTERING","ENTERED"->"OFFER";
                default->stage(label);
            };
            normalized.put("stage",knownStage);
            rows.add(new Observation(id,"阿里",position,text(r,"batchName"),"https://campus-talent.alibaba.com/personal/applications",true,!ended,normalized));
        }
        return rows;
    }
}
