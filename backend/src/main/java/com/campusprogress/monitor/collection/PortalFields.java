package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.map;

final class PortalFields {
    private PortalFields() {}
    static String text(JsonNode n,String key){return n.path(key).asText("").strip();}
    static String required(JsonNode n,String key){String s=text(n,key);if(s.isBlank())throw invalid();return s;}
    static CollectionException invalid(){return new CollectionException("PARSE_ERROR","官网投递字段或分页结构变化，本次保留上次有效进度。");}
    static String outcome(String text,boolean ended) {
        if(text.matches("(?s).*(未通过|不通过|不予录用|淘汰|不合适|面试失败).*"))return "FAILED";
        if(text.matches("(?s).*(已撤回|已放弃|主动放弃|已撤销).*"))return "WITHDRAWN";
        if(text.matches("(?s).*(招聘取消|流程已取消|申请已取消).*"))return "CANCELLED";
        if(ended)return "ENDED";
        if(text.matches("(?is).*(offer|录用意向|录用通知|签约|已入职|预入职|已录用).*"))return "OFFERED";
        return "IN_PROGRESS";
    }
    static String stage(String text){
        if(text.matches("(?is).*(offer|录用|签约|入职).*"))return "OFFER";
        if(text.matches(".*(面试|[一二三四五初复终]面).*$"))return "INTERVIEW";
        if(text.matches(".*(笔试|测评|考试|作业).*"))return "ASSESSMENT";
        if(text.matches(".*(筛选|简历|初筛|评估|投递).*"))return "SCREENING";
        return "UNKNOWN";
    }
    static Map<String,Object> snapshot(String raw,String result,String current,List<Map<String,Object>> nodes,List<Map<String,Object>> arrangements){
        var match=java.util.regex.Pattern.compile("(第?[一二三四五六七八九十0-9]+轮|[一二三四五初复终]面)").matcher(current);
        return map("rawStatus",raw,"recruitmentStatus",result,"stage",stage(current),"round",match.find()?match.group():null,
            "progressNodes",nodes,"arrangements",arrangements,"deadline",null,"sourceUpdatedAt",null);
    }
    static Map<String,Object> node(String label,String status,String time){return map("label",label,"status",status,"time",time==null||time.isBlank()?null:time);}
    static void unique(List<Observation> rows){Set<String> seen=new HashSet<>();for(var r:rows)if(!seen.add(r.sourceId()))throw invalid();}
}
