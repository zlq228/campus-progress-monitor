package com.campusprogress.monitor.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class PortalParserTest {
    private final ObjectMapper mapper=new ObjectMapper();

    @Test void alibabaIgnoresFutureOfferAndKeepsCurrentStage() throws Exception {
        var response=mapper.readTree("""
          {"success":true,"content":{"datas":[{"id":101,"position":"虚构测试岗位","status":"面试中","flows":[
          {"type":"INTERVIEW","name":"面试","status":"PROCESS"},
          {"type":"OFFER","name":"Offer","status":"DRAFT"}]}],"totalCount":1}}
          """);
        var row=new AlibabaParser().parse(response,false).get(0);
        assertThat(row.result()).isEqualTo("IN_PROGRESS");
        assertThat(row.monitorEligible()).isTrue();
        assertThat(row.snapshot().get("stage")).isEqualTo("INTERVIEW");
    }

    @Test void alibabaFailedFlowIsDefinitiveEvenWithGenericEndedLabel() throws Exception {
        var response=mapper.readTree("""
          {"success":true,"content":{"datas":[{"id":102,"position":"虚构测试岗位","status":"已结束","flows":[
          {"type":"INTERVIEW","name":"面试","status":"FAILED"}]}],"totalCount":1}}
          """);
        var row=new AlibabaParser().parse(response,true).get(0);
        assertThat(row.result()).isEqualTo("FAILED");
        assertThat(row.ended()).isTrue();
        assertThat(row.monitorEligible()).isFalse();
    }

    @Test void alibabaOfferSubsequentSigningRemainsEligible() throws Exception {
        var response=mapper.readTree("""
          {"success":true,"content":{"datas":[{"id":103,"position":"虚构测试岗位","status":"签约中","flows":[
          {"type":"OFFER","name":"Offer","status":"COMPLETED","url":"https://invalid.example/signed-document",
          "subFlows":[{"type":"AGREEMENT","acceptStatus":"sending","url":"https://invalid.example/private-agreement"}]}]}],"totalCount":1}}
          """);
        var row=new AlibabaParser().parse(response,false).get(0);
        assertThat(row.result()).isEqualTo("OFFERED");
        assertThat(row.monitorEligible()).isTrue();
        assertThat(row.snapshot().toString()).contains("协议：已发送").doesNotContain("signed-document","private-agreement");
        var accepted=new AlibabaParser().parse(mapper.readTree(response.toString().replace("sending","accepted")),false).get(0);
        assertThat(accepted.snapshot()).isNotEqualTo(row.snapshot());
        assertThat(accepted.result()).isEqualTo("OFFERED");
        assertThat(accepted.snapshot().toString()).contains("协议：已确认");
    }

    @Test void kuaishouArchivedMeansEndedNotAutomaticallyFailed() throws Exception {
        var response=mapper.readTree("""
          {"code":0,"result":{"list":[{"applyCode":"fixture-archived","applyPositionName":"虚构岗位","applyStageCode":"HR初筛","ifArchive":true}],"total":1}}
          """);
        var row=new KuaishouParser().parse(response).get(0);
        assertThat(row.result()).isEqualTo("ENDED");
        assertThat(row.monitorEligible()).isFalse();
    }

    @Test void kuaishouCapturesScheduleWithoutInterviewerIdentifiersOrSignedLinks() throws Exception {
        var response=mapper.readTree("""
          {"code":0,"result":{"list":[{"applyCode":"fixture-current","applyPositionName":"虚构岗位","applyStageCode":"面试","ifArchive":false,
          "interviewers":[{"id":999,"tag":"一面","interviewStartDate":"2027-01-01 10:00:00","status":"scheduled"}],
          "thirdAgreementSignUrl":"https://invalid.example/private-document"}],"total":1}}
          """);
        var row=new KuaishouParser().parse(response).get(0);
        assertThat(row.monitorEligible()).isTrue();
        assertThat(row.snapshot().toString()).contains("一面").doesNotContain("999","private-document");
        assertThat(row.snapshot().toString()).contains("2027-01-01T10:00+08:00");
    }

    @Test void huaweiFailureCodeStopsWhileUnknownStatusIsRejected() throws Exception {
        var app=mapper.readTree("""
          {"applicationProfileId":201,"positionExternalName":"虚构岗位","applicationStatus":"5"}
          """);
        var failed=mapper.readTree("""
          {"status":"SUCCESS","data":[{"processName":"面试","processCode":"INTERVIEW","processStatus":0,"processStatusName":"未通过"}]}
          """);
        var parser=new HuaweiParser();
        assertThat(parser.parse(app,failed,false).result()).isEqualTo("FAILED");
        ((com.fasterxml.jackson.databind.node.ObjectNode)failed.path("data").get(0)).put("processStatus",99);
        assertThatThrownBy(()->parser.parse(app,failed,false)).isInstanceOf(CollectionException.class);
    }

    @Test void huaweiCancellationAndOfferHaveDifferentMonitoringMeaning() throws Exception {
        var app=mapper.readTree("""
          {"applicationProfileId":202,"positionExternalName":"虚构岗位","applicationStatus":"5"}
          """);
        var process=mapper.readTree("""
          {"status":"SUCCESS","data":[{"processName":"录用","processCode":"OFFER","processStatus":2,"processStatusName":"待确认"}]}
          """);
        var parser=new HuaweiParser();
        assertThat(parser.parse(app,process,false).result()).isEqualTo("OFFERED");
        ((com.fasterxml.jackson.databind.node.ObjectNode)app).put("cancelFlag",1);
        assertThat(parser.parse(app,process,true).result()).isEqualTo("WITHDRAWN");
    }

    @Test void unauthenticatedAndMalformedResponsesCannotEraseBaseline() throws Exception {
        var a=new AlibabaParser();var k=new KuaishouParser();var h=new HuaweiParser();
        assertThatThrownBy(()->a.parse(mapper.readTree("{\"success\":false,\"errorCode\":\"LOGIN_REQUIRED\"}"),false)).isInstanceOf(CollectionException.class);
        assertThatThrownBy(()->k.parse(mapper.readTree("{\"code\":1,\"message\":\"请登录\"}"))).isInstanceOf(CollectionException.class);
        assertThatThrownBy(()->h.content(mapper.readTree("{\"status\":\"SUCCESS\",\"data\":{}}"))).isInstanceOf(CollectionException.class);
    }
}
