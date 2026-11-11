package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;
import java.util.*;
import static com.campusprogress.monitor.persistence.Database.map;

@Component
public class XiaohongshuParser {
    public CollectionBatch parse(JsonNode response) {
        if(response.path("code").asInt(0)==-101 || response.path("result").asInt(0)==-101)
            throw new CollectionException("LOGIN_REQUIRED","小红书登录已失效，请重新登录。");
        if(response.has("success") && !response.path("success").asBoolean())
            throw new CollectionException("SOURCE_ERROR","小红书未成功返回投递记录，请稍后重试。");
        JsonNode data=response.isArray()?response:response.path("data");
        if(!data.isArray()) throw new CollectionException("PARSE_ERROR","小红书记录结构已变化，保留上次进度，请检查采集适配。");
        List<Observation> list=new ArrayList<>();
        Set<String> seen=new HashSet<>();
        for(JsonNode r:data) {
            String id=text(r,"interviewId"),position=text(r,"positionName"),group=text(r,"statusGroup");
            if(id.isBlank() || position.isBlank() || !Set.of("doing","todo","finished").contains(group))
                throw new CollectionException("PARSE_ERROR","官网申请标识或状态字段缺失，本次不覆盖原进度。");
            if(!seen.add(id)) throw new CollectionException("PARSE_ERROR","官网返回重复申请标识，本次不覆盖原进度。");
            List<Map<String,Object>> steps=new ArrayList<>();
            String active="", lastDone="", explicit="";
            JsonNode sourceSteps=r.path("steps");
            if(!sourceSteps.isArray()) throw new CollectionException("PARSE_ERROR","官网流程节点缺失，本次不覆盖原进度。");
            for(JsonNode step:sourceSteps) {
                String name=text(step,"stepName"),state=text(step,"stepStatus");
                if(name.isBlank() || !Set.of("todo","doing","done").contains(state))
                    throw new CollectionException("PARSE_ERROR","官网流程节点格式变化，请检查适配。");
                steps.add(map("label",name,"status",state,"time",step.hasNonNull("time")?step.get("time").asText():null));
                if(state.equals("doing"))active=name;
                if(state.equals("done"))lastDone=name;
                // 未激活的未来节点不表示已发生的结果。
                if(!state.equals("todo"))explicit+=" "+name;
            }
            String label=!active.isBlank()?active:!lastDone.isBlank()?lastDone:group.equals("todo")?"已投递，等待流程开始":"已投递，等待处理";
            String result="IN_PROGRESS";
            if(group.equals("finished")) {
                // 官网终止节点通常以最后一项文案解释结束原因，仅在 finished 中读该项。
                String end=sourceSteps.isEmpty()?"流程已结束":text(sourceSteps.get(sourceSteps.size()-1),"stepName");
                label=end.isBlank()?"流程已结束":end; explicit+=" "+label;
                if(explicit.matches("(?s).*(未通过|不通过|不予录用|淘汰).*")) result="FAILED";
                else if(explicit.matches("(?s).*(已撤回|已放弃|主动放弃).*")) result="WITHDRAWN";
                else if(explicit.matches("(?s).*(已取消|招聘取消).*")) result="CANCELLED";
                else result="ENDED";
            } else if(explicit.matches("(?s).*(未通过|不通过|不予录用|淘汰).*")) result="FAILED";
            else if(explicit.matches("(?s).*(已撤回|已放弃|主动放弃).*")) result="WITHDRAWN";
            else if(explicit.matches("(?s).*(已取消|招聘取消).*")) result="CANCELLED";
            else if(explicit.matches("(?is).*(offer|录用|签约|入职).*")) result="OFFERED";
            String stage=label.matches("(?is).*(offer|录用|签约|入职).*")?"OFFER":label.contains("面试")||label.matches(".*[一二三四五终初复]面.*")?"INTERVIEW":
                label.matches(".*(测评|笔试|考试|作业).*")?"ASSESSMENT":label.matches(".*(简历|筛选|投递).*")?"SCREENING":"UNKNOWN";
            var roundMatch=java.util.regex.Pattern.compile("(第?[一二三四五六七八九十0-9]+轮|[一二三四五初复终]面)").matcher(label);
            String round=roundMatch.find()?roundMatch.group():null;
            // 保留激活/完成状态，不把完成误写成通过。
            String raw=group.equals("finished")?"流程已结束 · "+label:!active.isBlank()?label+"（进行中）":!lastDone.isBlank()?label+"（已完成，等待后续）":label;
            boolean submitted=!group.equals("todo") || r.hasNonNull("applyTime");
            var snapshot=map("rawStatus",raw,"recruitmentStatus",result,"stage",stage,"round",round,
                "arrangements",List.of(),"deadline",null,"sourceUpdatedAt",null,"progressNodes",steps);
            list.add(new Observation(id,"小红书",position,text(r,"projectName"),
                "https://job.xiaohongshu.com/campus/record",submitted,group.equals("doing"),snapshot));
        }
        if(list.stream().filter(o -> o.monitorEligible() && !o.ended()).count()>1)
            throw new CollectionException("PARSE_ERROR","官网返回多个正在进行的志愿，本次保留原进度，不擅自选择监控对象。");
        return new CollectionBatch(List.copyOf(list),true);
    }
    private static String text(JsonNode n,String key) {return n.path(key).asText("").strip();}
}
