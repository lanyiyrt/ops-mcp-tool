package com.szse.mcpserver.inspection;

import com.szse.mcpserver.inspection.config.*;
import com.szse.mcpserver.inspection.controller.InspectionMcpController;
import com.szse.mcpserver.inspection.gateway.*;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.repository.InspectionStore;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import com.szse.mcpserver.inspection.service.*;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.HttpClient;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class InspectionV31Test {
    Harness h;
    @BeforeEach void setup(){h=new Harness();}
    static final class TestClock extends Clock {
        long milliseconds=Instant.parse("2026-12-08T00:00:00Z").toEpochMilli();
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}
        public Instant instant(){return Instant.ofEpochMilli(milliseconds);}public long millis(){return milliseconds;}
    }
    static class Harness {
        final InspectionProperties p=new InspectionProperties();final ObjectMapper json=new ObjectMapper();
        final JdbcDataSource db=new JdbcDataSource();final JdbcTemplate jdbc;final TestClock clock=new TestClock();
        final List<Long> waits=new ArrayList<>();final TimedMockInspectionBackend backend;final InspectionService service;final InspectionToolRegistry tools;final InspectionMcpController controller;
        Harness(){
            p.setEnabled(true);p.setServiceToken("connection-only-token");
            db.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(db);new ResourceDatabasePopulator(new ClassPathResource("inspection/db/h2-mock-v3.sql")).execute(db);
            backend=new TimedMockInspectionBackend(p,db,json,clock);service=new InspectionService(p,backend,ms->{waits.add(ms);clock.milliseconds+=ms;});tools=new InspectionToolRegistry(service);
            controller=new InspectionMcpController(p,tools,(InspectionIdentityVerifier)null,json);
        }
        Map<String,Object> createArgs(String user){return new LinkedHashMap<>(Map.of("user_id",user,"inspection_items",List.of("SUBDB数据库","Redis"),"recipient_emails",List.of("xx@example.invalid","yyy@EXAMPLE.INVALID")));}
        InspectionResult call(String name,Map<String,Object> args){return tools.execute(name,args,null);}
        String run(){return call("start_inspection",createArgs("y00588523")).data().get("task_id").toString();}
        Map<String,Object> query(String id,String user,int wait){return call("get_inspection_task",Map.of("user_id",user,"task_id",id,"wait_seconds",wait)).data();}
        Map<String,Object> rpc(String tool,Map<String,Object> args){return (Map<String,Object>)controller.rpc("Bearer connection-only-token",Map.of("jsonrpc","2.0","id",1,"method","tools/call","params",Map.of("name",tool,"arguments",args))).getBody();}
    }
    @Test void exactlyFourToolsAndCronDescriptionRequireNoKnowledge() {
        assertThat(h.tools.definitions()).extracting(t->t.get("name")).containsExactlyInAnyOrder("start_inspection","create_inspection_schedule","get_inspection_task","list_inspection_tasks");
        assertThat(h.tools.definitions().toString()).contains("SPRING_6","Asia/Shanghai").doesNotContain("catalog_version");
        assertThat(h.tools.contains("list_inspection_items")).isFalse();assertThat(h.tools.contains("resolve_inspection_items")).isFalse();
        assertThat(h.p.getPublicKeyPem()).isEmpty();assertThat(h.p.getSubjects()).isEmpty();assertThat(h.p.getKnowledge().getBaseUrl()).isEmpty();
    }
    @Test void explicitUserAndEveryRecipientArePassedAndCreationDoesNotWait() {
        var result=h.call("start_inspection",h.createArgs("y00588523"));assertThat(result.ok()).isTrue();assertThat(result.message()).isEqualTo("巡检任务已经创建");
        assertThat(result.data()).containsEntry("status","CREATED").containsEntry("user_id","y00588523").containsEntry("recipient_count",2).containsEntry("parameter_source","SKILL");
        var snapshot=h.json.readValue(h.jdbc.queryForObject("SELECT request_json FROM mock_inspection_task",String.class),InspectionRequest.class);
        assertThat(snapshot.businessUserId).isEqualTo("y00588523");assertThat(snapshot.inspectionItems).containsExactly("SUBDB数据库","Redis");assertThat(snapshot.recipientEmails).containsExactly("xx@example.invalid","yyy@example.invalid");assertThat(h.waits).isEmpty();
    }
    @Test void moduleValuesAreSkillParametersAndNoCatalogValidationOccurs() {
        var args=h.createArgs("y00588523");args.put("inspection_items",List.of(" 新模块答案 ","新模块答案","UPMDB数据库","upmdb数据库"));
        assertThat(h.call("start_inspection",args).data().get("inspection_items")).isEqualTo(List.of("新模块答案","UPMDB数据库","upmdb数据库"));
    }
    @Test void sameUserAndTaskAreKeptAcrossSixWaitsAndLaterManualQuery() {
        h.p.getMock().setCompletionDelaySeconds(180);String id=h.run();
        for(int n=0;n<6;n++)assertThat(h.query(id,"y00588523",15)).containsEntry("execution_state","PENDING");
        assertThat(h.waits).hasSize(6);h.clock.milliseconds+=90000;assertThat(h.query(id,"y00588523",0)).containsEntry("execution_state","COMPLETED").containsEntry("has_result",true);
        assertThat(h.waits).hasSize(6);assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isEqualTo(1);
    }
    @Test void manualQueriesDoNotAdvanceTimeAndTwoWaitsProduceEmptySuccessfulResult() {
        String id=h.run();for(int i=0;i<8;i++)assertThat(h.query(id,"y00588523",0)).containsEntry("execution_state","PENDING");
        assertThat(h.query(id,"y00588523",15)).containsEntry("terminal",false);var result=h.query(id,"y00588523",15);
        assertThat(result).containsEntry("terminal",true).containsEntry("real_email_sent",false).containsEntry("ai_model_called",false).containsEntry("scripts_executed",false);
        assertThat((List<?>)((Map<?,?>)result.get("result")).get("anomalies")).isEmpty();
    }
    @Test void queriesUseEachExplicitAccountWithoutStaticMappings() {
        String id=h.run();assertThatThrownBy(()->h.query(id,"other-user",0)).hasMessageContaining("无权");
        var other=h.call("start_inspection",h.createArgs("other-user"));assertThat(h.query(other.data().get("task_id").toString(),"other-user",0)).containsEntry("user_id","other-user");
        assertThat(h.p.getSubjects()).isEmpty();
    }
    @Test void missingFieldsAndUnknownOldParametersAreRejectedBeforeCreatingAnything() {
        for(String key:List.of("user_id","inspection_items","recipient_emails")){var args=h.createArgs("u");args.remove(key);assertThatThrownBy(()->h.call("start_inspection",args)).hasMessageContaining("缺少");}
        var old=h.createArgs("u");old.put("catalog_version","obsolete");assertThatThrownBy(()->h.call("start_inspection",old)).hasMessageContaining("契约");
        assertThatThrownBy(()->h.call("create_inspection_schedule",h.createArgs("u"))).hasMessageContaining("缺少");
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isZero();
    }
    @Test void invalidEmailBlocksAllRecipientsAndArraysRequireOneAddressPerElement() {
        for(var emails:List.of(List.of("valid@example.invalid","bad"),List.of("a@example.invalid/b@example.invalid"),List.of("a@example.invalid\r\nBcc:x@example.invalid"))){var args=h.createArgs("u");args.put("recipient_emails",emails);assertThatThrownBy(()->h.call("start_inspection",args)).isInstanceOf(InspectionException.class);}
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isZero();
    }
    @Test void duplicateEmailsDeduplicateAndLimitIsEnforced() {
        var args=h.createArgs("u");args.put("recipient_emails",List.of("a@EXAMPLE.INVALID","a@example.invalid"));assertThat(h.call("start_inspection",args).data()).containsEntry("recipient_count",1);
        h.p.setMaxRecipients(1);assertThatThrownBy(()->h.call("start_inspection",h.createArgs("u"))).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("RECIPIENT_LIMIT_EXCEEDED"));
    }
    @Test void scheduleSavesPassedEmailsAndListsHistoricalRowsByParameterizedUser() {
        var args=h.createArgs("y00588523");args.put("cron_expression","0 0 9 * * *");var plan=h.call("create_inspection_schedule",args);
        assertThat(plan.data()).containsEntry("status","CREATED").containsEntry("automatic_trigger",false);
        h.jdbc.update("INSERT INTO t_scheduled_task VALUES(?,?,?,?,?,?)","000-maas","y00588523","[\"Redis\"]","0 0 9 * * *","ENABLED","old@example.invalid");
        var first=h.call("list_inspection_tasks",Map.of("user_id","y00588523","page_size",1)).data();assertThat(((List<Map<String,Object>>)first.get("items")).getFirst()).containsEntry("task_id","000-maas");
        var second=h.call("list_inspection_tasks",Map.of("user_id","y00588523","cursor",first.get("next_cursor"),"page_size",1)).data();assertThat((List<?>)second.get("items")).hasSize(1);assertThat(second.get("next_cursor")).isEqualTo("");
        assertThat((List<?>)h.call("list_inspection_tasks",Map.of("user_id","x' OR 1=1 --")).data().get("items")).isEmpty();
        assertThat(h.jdbc.queryForObject("SELECT send_mail FROM t_scheduled_task WHERE task_id=?",String.class,plan.data().get("task_id"))).contains("xx@example.invalid","yyy@example.invalid");assertThat(h.waits).isEmpty();
    }
    @Test void unknownCreationRetainsUserAndIdAndRejectionCreatesNothingElse() {
        h.p.getMock().setCreateBehavior("UNKNOWN_AFTER_CREATE");var unknown=h.call("start_inspection",h.createArgs("u"));assertThat(unknown.code()).isEqualTo("SUBMIT_UNKNOWN");assertThat(unknown.data()).containsEntry("user_id","u");
        assertThat(h.query(unknown.data().get("task_id").toString(),"u",0)).containsEntry("execution_state","PENDING");
        h.p.getMock().setCreateBehavior("REJECT");assertThatThrownBy(()->h.call("start_inspection",h.createArgs("u"))).hasMessageContaining("拒绝");assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isEqualTo(1);
    }
    @Test void failedExecutionAndTemporaryQueryFailureAreNotCreationFailures() {
        h.p.getMock().setOutcome("FAILED");h.p.getMock().setCompletionDelaySeconds(15);h.p.getMock().setTransientQueryErrors(1);String id=h.run();
        assertThatThrownBy(()->h.query(id,"y00588523",15)).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        assertThat(h.query(id,"y00588523",0)).containsEntry("execution_state","FAILED").containsEntry("terminal",true).doesNotContainKey("delivery_status");assertThat(h.waits).hasSize(1);
    }
    @Test void connectionTokenIsRequiredButPerUserTokenIsNotAndReservedFieldsAreIgnored() {
        assertThat(h.controller.rpc("",Map.of("jsonrpc","2.0","id",1,"method","ping")).getStatusCode().value()).isEqualTo(401);
        var args=h.createArgs("u");args.put("__mateclaw_token__","not-a-real-jwt");args.put("__mateclaw_user__","authenticated:other");args.put("__mateclaw_request__",Map.of("subject","other"));
        var response=h.rpc("start_inspection",args).toString();assertThat(response).contains("user_id=u","CREATED").doesNotContain("not-a-real-jwt","authenticated:other");
        assertThat(h.rpc("get_inspection_task",Map.of("task_id","missing"))).asString().contains("NEEDS_INPUT");
    }
    @Test void fractionalAndUnexpectedWaitValuesAndControlCharactersAreRejected() {
        for(Number wait:List.of(1,15.1,-1,16))assertThatThrownBy(()->h.call("get_inspection_task",Map.of("user_id","u","task_id","t","wait_seconds",wait))).isInstanceOf(InspectionException.class);
        var args=h.createArgs("u\nother");assertThatThrownBy(()->h.call("start_inspection",args)).hasMessageContaining("控制字符");assertThat(h.waits).isEmpty();
    }
    @Test void nativeSdkDiscoversFourToolsAndCreatesWithoutUserJwt()throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/mcp/inspection",e->{try{
            if(!"POST".equals(e.getRequestMethod())){e.sendResponseHeaders(405,-1);return;}
            var body=h.json.readValue(e.getRequestBody().readAllBytes(),Map.class);var reply=h.controller.rpc(Objects.toString(e.getRequestHeaders().getFirst("Authorization"),""),body);
            if(reply.getBody()==null){e.sendResponseHeaders(reply.getStatusCode().value(),-1);return;}
            byte[] bytes=h.json.writeValueAsBytes(reply.getBody());e.getResponseHeaders().add("Content-Type","application/json");e.sendResponseHeaders(reply.getStatusCode().value(),bytes.length);e.getResponseBody().write(bytes);
        }finally{e.close();}});server.start();
        try{var transport=HttpClientStreamableHttpTransport.builder("http://127.0.0.1:"+server.getAddress().getPort()).endpoint("/mcp/inspection").customizeRequest(b->b.header("Authorization","Bearer connection-only-token")).build();
            try(var client=McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build()){
                assertThat(client.initialize().serverInfo().version()).isEqualTo("3.1.0");assertThat(client.listTools().tools()).hasSize(4);
                var result=client.callTool(new McpSchema.CallToolRequest("start_inspection",h.createArgs("y00588523")));assertThat(result.isError()).isFalse();assertThat(result.structuredContent().toString()).contains("CREATED","recipient_count=2");
            }
        }finally{server.stop(0);}
    }
    @Test void mockSpringWiringHasNoKnowledgeIdentityOrLedgerBeans() {
        new ApplicationContextRunner().withUserConfiguration(InspectionDataSourceConfiguration.class,InspectionToolRegistry.class,InspectionIdentityVerifier.class,InspectionMcpController.class)
            .withPropertyValues("inspection.enabled=true","inspection.mode=MOCK","inspection.api-version=4").withBean(InspectionProperties.class,()->{var p=new InspectionProperties();p.setEnabled(true);p.setServiceToken("connection-only");p.setJdbcUrl("jdbc:h2:mem:"+UUID.randomUUID());p.setInitializeMockSchema(true);return p;})
            .withBean(ObjectMapper.class,ObjectMapper::new).withBean(HttpClient.class,HttpClient::newHttpClient).run(context->{
                assertThat(context).hasNotFailed().hasSingleBean(InspectionMcpController.class).doesNotHaveBean(KnowledgeWorkbookSource.class).doesNotHaveBean(InspectionCatalog.class).doesNotHaveBean(InspectionUserProfileProvider.class).doesNotHaveBean(InspectionIdentityVerifier.class).doesNotHaveBean(InspectionStore.class);
                assertThat(context.getBean(InspectionToolRegistry.class).definitions()).hasSize(4);
            });
    }
    @Test void liveSpringWiringDoesNotRequireLocalH2OrKnowledgeOrIdentity() {
        var p=new InspectionProperties();p.setMode("LIVE");p.setEnabled(true);var l=p.getLegacy();l.setContractVerified(true);l.setMultiRecipientVerified(true);l.setQuerySupportsClientId(true);l.setBaseUrl("http://127.0.0.1:1");l.setRecipientField("send_mail");l.setSuccessField("code");l.setSuccessValue("0");l.setTaskStatusField("status");
        new ApplicationContextRunner().withUserConfiguration(InspectionDataSourceConfiguration.class).withPropertyValues("inspection.enabled=true","inspection.mode=LIVE","inspection.api-version=4").withBean(InspectionProperties.class,()->p).withBean(ObjectMapper.class,ObjectMapper::new).withBean(HttpClient.class,HttpClient::newHttpClient).run(context->{assertThat(context).hasNotFailed().hasSingleBean(InspectionService.class).doesNotHaveBean("inspectionDataSource").doesNotHaveBean(KnowledgeWorkbookSource.class).doesNotHaveBean(InspectionStore.class);});
    }
    @Test void interruptedWaitStopsBeforeQueryAndDoesNotCancelTask() {
        String id=h.run();var service=new InspectionService(h.p,h.backend,ms->{throw new InterruptedException();});
        try{assertThatThrownBy(()->service.execute("get_inspection_task",Map.of("user_id","y00588523","task_id",id,"wait_seconds",15),null)).hasMessageContaining("中断");assertThat(Thread.currentThread().isInterrupted()).isTrue();}
        finally{Thread.interrupted();}
        assertThat(h.query(id,"y00588523",0)).containsEntry("execution_state","PENDING");
    }
}
