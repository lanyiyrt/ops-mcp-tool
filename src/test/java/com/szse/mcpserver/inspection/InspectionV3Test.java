package com.szse.mcpserver.inspection;

import com.szse.mcpserver.inspection.config.*;
import com.szse.mcpserver.inspection.gateway.*;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import com.szse.mcpserver.inspection.service.*;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class InspectionV3Test {
    @TempDir Path root;Harness h;
    @BeforeEach void setup()throws Exception{h=new Harness(root);}
    static final class TestClock extends Clock {
        long millis=Instant.parse("2026-12-07T00:00:00Z").toEpochMilli();
        public ZoneId getZone(){return ZoneOffset.UTC;}public Clock withZone(ZoneId z){return this;}
        public Instant instant(){return Instant.ofEpochMilli(millis);}public long millis(){return millis;}
    }
    static class Harness {
        final InspectionProperties p=new InspectionProperties();final ObjectMapper json=new ObjectMapper();
        final TestClock clock=new TestClock();final List<Long> sleeps=new ArrayList<>();
        final InspectionInvocationContext caller=new InspectionInvocationContext("42","inspection-local");
        final JdbcDataSource db=new JdbcDataSource();final JdbcTemplate jdbc;final InspectionCatalog catalog;
        final InspectionUserProfileProvider profiles;final TimedMockInspectionBackend backend;
        final InspectionService service;final InspectionToolRegistry tools;final Path users;
        Harness(Path root)throws Exception {
            Path modules=root.resolve("modules.xlsx");try(var in=new ClassPathResource("inspection/modules.xlsx").getInputStream()){Files.copy(in,modules);}
            users=root.resolve("users.xlsx");InspectionServiceTest.workbook(users,new String[][]{{"user_id","emails"},{"y00588523","xx@example.invalid/yyy@example.invalid"},{"other","other@example.invalid"}});
            p.setApiVersion(3);p.setEnabled(true);p.getModules().setProvider("LOCAL_EXCEL");p.getModules().setLocalPath(modules.toString());p.getProfile().setProvider("LOCAL_EXCEL");p.getProfile().setLocalPath(users.toString());p.getProfile().setSheet("users");
            var a=new InspectionProperties.Subject();a.setSubject("42");a.setBusinessUserId("y00588523");var b=new InspectionProperties.Subject();b.setSubject("43");b.setBusinessUserId("other");p.setSubjects(List.of(a,b));
            db.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(db);new ResourceDatabasePopulator(new ClassPathResource("inspection/db/h2-mock-v3.sql")).execute(db);
            var source=new KnowledgeWorkbookSource(p,HttpClient.newHttpClient(),json);catalog=new InspectionCatalog(p,source);profiles=new InspectionUserProfileProvider(p,source);backend=new TimedMockInspectionBackend(p,db,json,clock);
            service=new InspectionService(p,null,catalog,profiles,backend,json,ms->{sleeps.add(ms);clock.millis+=ms;});tools=new InspectionToolRegistry(service);
        }
        InspectionResult call(String tool,Map<String,Object> args){return tools.execute(tool,args,caller);}
        String run(){return call("start_inspection",Map.of("inspection_items",List.of("SUBDB数据库","Redis"))).data().get("task_id").toString();}
        Map<String,Object> query(String id,int wait){return call("get_inspection_task",Map.of("task_id",id,"wait_seconds",wait)).data();}
        String plan(){return call("create_inspection_schedule",Map.of("inspection_items",List.of("Redis"),"cron_expression","0 0 9 * * *")).data().get("task_id").toString();}
    }
    @Test void toolSurfaceIsFourBusinessToolsAndOptionalCatalog() {
        assertThat(h.tools.definitions()).extracting(m->m.get("name")).containsExactlyInAnyOrder("start_inspection","get_inspection_task","create_inspection_schedule","list_inspection_tasks","list_inspection_items");
        h.p.setCatalogToolEnabled(false);assertThat(new InspectionToolRegistry(h.service).definitions()).hasSize(4);
    }
    @Test void createIsImmediateAndPassesBothEmailsWithoutLedger() {
        var result=h.call("start_inspection",Map.of("inspection_items",List.of("SUBDB数据库")));
        assertThat(result.message()).isEqualTo("巡检任务已经创建");assertThat(result.data()).containsEntry("status","CREATED").containsEntry("recipient_count",2);
        assertThat(result.data().get("task_id").toString()).matches("[0-9a-z]{10}");assertThat(h.sleeps).isEmpty();
        var snapshot=h.json.readValue(h.jdbc.queryForObject("SELECT request_json FROM mock_inspection_task",String.class),InspectionRequest.class);
        assertThat(snapshot.businessUserId).isEqualTo("y00588523");assertThat(snapshot.recipientEmails).containsExactly("xx@example.invalid","yyy@example.invalid");assertThat(snapshot.inspectionItems).containsExactly("SUBDB数据库");
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) LIKE 'ops_inspection_%'",Integer.class)).isZero();
    }
    @Test void queriesNeverAdvanceExecutionAndEmptyAnomaliesAreValidCompletion() {
        String id=h.run();for(int n=0;n<10;n++)assertThat(h.query(id,0)).containsEntry("execution_state","PENDING");
        assertThat(h.query(id,15)).containsEntry("terminal",false);var completed=h.query(id,15);
        assertThat(completed).containsEntry("execution_state","COMPLETED").containsEntry("has_result",true).containsEntry("terminal",true).containsEntry("real_email_sent",false).containsEntry("scripts_executed",false);
        assertThat((List<?>)((Map<?,?>)completed.get("result")).get("anomalies")).isEmpty();assertThat(h.sleeps).containsExactly(15000L,15000L);
    }
    @Test void sixPendingQueriesDoNotCancelTaskAndManualQueryDoesNotWait() {
        h.p.getMock().setCompletionDelaySeconds(180);String id=h.run();
        for(int n=0;n<6;n++)assertThat(h.query(id,15)).containsEntry("execution_state","PENDING");
        assertThat(h.sleeps).hasSize(6);h.clock.millis+=90000;assertThat(h.query(id,0)).containsEntry("execution_state","COMPLETED");assertThat(h.sleeps).hasSize(6);
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isEqualTo(1);
    }
    @Test void failureIsTerminalAndDoesNotClaimDelivery() {
        h.p.getMock().setOutcome("FAILED");h.p.getMock().setCompletionDelaySeconds(0);
        assertThat(h.query(h.run(),0)).containsEntry("execution_state","FAILED").containsEntry("terminal",true).containsEntry("has_result",false).doesNotContainKey("delivery_status");
    }
    @Test void temporaryQueryErrorCountsAsOneAttemptWithoutRecreation() {
        h.p.getMock().setTransientQueryErrors(1);String id=h.run();assertThatThrownBy(()->h.query(id,15)).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("DEPENDENCY_UNAVAILABLE"));
        assertThat(h.query(id,15)).containsEntry("execution_state","COMPLETED");assertThat(h.sleeps).hasSize(2);assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isEqualTo(1);
    }
    @Test void unknownSubmissionReturnsOriginalIdForQuery() {
        h.p.getMock().setCreateBehavior("UNKNOWN_AFTER_CREATE");var result=h.call("start_inspection",Map.of("inspection_items",List.of("Redis")));
        assertThat(result.ok()).isFalse();assertThat(result.code()).isEqualTo("SUBMIT_UNKNOWN");assertThat(h.query(result.data().get("task_id").toString(),0)).containsEntry("execution_state","PENDING");
    }
    @Test void explicitRejectionCreatesNothing() {
        h.p.getMock().setCreateBehavior("REJECT");assertThatThrownBy(h::run).hasMessageContaining("拒绝");assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isZero();
    }
    @Test void invalidAnswerEmailAndMissingTimeBlockCreation()throws Exception {
        assertThatThrownBy(()->h.call("start_inspection",Map.of("inspection_items",List.of("SUBDB")))).hasMessageContaining("模块答案");
        assertThatThrownBy(()->h.call("create_inspection_schedule",Map.of("inspection_items",List.of("Redis")))).hasMessageContaining("缺少");
        InspectionServiceTest.workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","good@example.invalid/bad"}});assertThatThrownBy(h::run).hasMessageContaining("无效邮箱");
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM mock_inspection_task",Integer.class)).isZero();assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM t_scheduled_task",Integer.class)).isZero();
    }
    @Test void historicalQueriesDoNotNeedKnowledgeButAreUserIsolated()throws Exception {
        String id=h.run();Files.delete(h.users);Files.delete(Path.of(h.p.getModules().getLocalPath()));assertThat(h.query(id,0)).containsEntry("execution_state","PENDING");
        assertThatThrownBy(()->h.tools.execute("get_inspection_task",Map.of("task_id",id),new InspectionInvocationContext("43","inspection-local"))).hasMessageContaining("无权");
    }
    @Test void originalMaasScheduleRowsArePagedAndUserFiltered() {
        h.plan();h.jdbc.update("INSERT INTO t_scheduled_task VALUES(?,?,?,?,?,?)","000-old-maas","y00588523","[\"Redis\"]","0 0 9 * * *","ENABLED","a@example.invalid/b@example.invalid");
        h.jdbc.update("INSERT INTO t_scheduled_task VALUES(?,?,?,?,?,?)","000-other","other","[]","0 0 9 * * *","ENABLED","other@example.invalid");
        var first=h.call("list_inspection_tasks",Map.of("page_size",1)).data();var rows=(List<Map<String,Object>>)first.get("items");assertThat(rows).hasSize(1);assertThat(rows.getFirst()).containsEntry("task_id","000-old-maas");
        var second=h.call("list_inspection_tasks",Map.of("cursor",first.get("next_cursor"),"page_size",1)).data();assertThat((List<?>)second.get("items")).hasSize(1);assertThat(second.get("next_cursor")).isEqualTo("");
        assertThat(h.jdbc.queryForObject("SELECT send_mail FROM t_scheduled_task WHERE task_id<>? AND user_id=?",String.class,"000-old-maas","y00588523")).contains("xx@example.invalid","yyy@example.invalid");assertThat(h.sleeps).isEmpty();
    }
    @Test void fullCatalogHasSixtyRowsAndCreatesWithAnswersWithoutVersion() {
        var answers=new LinkedHashSet<String>();int rows=0;String cursor="";
        do{var input=new LinkedHashMap<String,Object>();input.put("page_size",20);if(!cursor.isEmpty())input.put("cursor",cursor);var page=h.call("list_inspection_items",input).data();assertThat(page).doesNotContainKey("catalog_version");for(var m:(List<Map<String,Object>>)page.get("items")){answers.add(m.get("backend_value").toString());rows++;}cursor=page.get("next_cursor").toString();}while(!cursor.isEmpty());
        assertThat(rows).isEqualTo(60);assertThat(h.call("start_inspection",Map.of("inspection_items",List.copyOf(answers))).ok()).isTrue();
    }
    @Test void forgedIdentityAndLegacyParametersAndInvalidWaitAreRejectedBeforeSleeping() {
        for(var args:List.of(Map.of("inspection_items",List.of("Redis"),"user_id","other"),Map.of("inspection_items",List.of("Redis"),"request_id","old"),Map.of("inspection_items",List.of("Redis"),"recipient_emails",List.of("x@example.invalid"))))assertThatThrownBy(()->h.call("start_inspection",new LinkedHashMap<String,Object>(args))).hasMessageContaining("契约");
        assertThatThrownBy(()->h.query("any",1)).hasMessageContaining("契约");assertThat(h.sleeps).isEmpty();
    }
    @Test void interruptionStopsBeforeBackendQuery() {
        var service=new InspectionService(h.p,null,h.catalog,h.profiles,h.backend,h.json,ms->{throw new InterruptedException();});
        try{assertThatThrownBy(()->service.execute("get_inspection_task",Map.of("task_id","missing","wait_seconds",15),h.caller)).hasMessageContaining("中断");assertThat(Thread.currentThread().isInterrupted()).isTrue();}finally{Thread.interrupted();}
    }
    @Test void jsonIntegerWaitWorksWithLongAndFloatingPointRepresentations() {
        String id=h.run();
        assertThat(h.call("get_inspection_task",Map.of("task_id",id,"wait_seconds",15L)).data()).containsEntry("execution_state","PENDING");
        assertThat(h.call("get_inspection_task",Map.of("task_id",id,"wait_seconds",15.0)).data()).containsEntry("execution_state","COMPLETED");
        assertThat(h.sleeps).containsExactly(15000L,15000L);
    }
    @Test void liveSpringWiringNeedsNeitherLocalJdbcNorSubmissionStore() {
        var p=new InspectionProperties();p.setApiVersion(3);p.setMode("LIVE");p.setApiVersion(3);p.setEnabled(true);var l=p.getLegacy();l.setContractVerified(true);l.setMultiRecipientVerified(true);l.setQuerySupportsClientId(true);l.setBaseUrl("http://127.0.0.1:1");l.setRecipientField("send_mail");l.setSuccessField("code");l.setSuccessValue("0");l.setTaskStatusField("status");
        new ApplicationContextRunner().withUserConfiguration(InspectionDataSourceConfiguration.class).withPropertyValues("inspection.enabled=true","inspection.mode=LIVE","inspection.api-version=3").withBean(InspectionProperties.class,()->p).withBean(ObjectMapper.class,ObjectMapper::new).withBean(HttpClient.class,HttpClient::newHttpClient).run(context->{assertThat(context).hasNotFailed().hasSingleBean(InspectionService.class).doesNotHaveBean("inspectionDataSource").doesNotHaveBean(com.szse.mcpserver.inspection.repository.InspectionStore.class);});
    }
}
