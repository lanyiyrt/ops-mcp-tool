package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.*;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.szse.mcpserver.inspection.repository.*;
import com.szse.mcpserver.inspection.security.*;
import com.szse.mcpserver.inspection.service.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.ObjectMapper;
import java.net.http.HttpClient;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;

class InspectionServiceTest {
    @TempDir Path root;Harness h;
    @BeforeEach void setup()throws Exception{h=new Harness(root);}
    static void workbook(Path file,String[][] rows)throws Exception {
        try(var w=new XSSFWorkbook()){var s=w.createSheet("users");for(int i=0;i<rows.length;i++){var r=s.createRow(i);for(int j=0;j<rows[i].length;j++)r.createCell(j).setCellValue(rows[i][j]);}try(var out=Files.newOutputStream(file)){w.write(out);}}
    }
    static class Harness {
        final ObjectMapper json=new ObjectMapper();final InspectionProperties p=new InspectionProperties();
        final InspectionInvocationContext caller=new InspectionInvocationContext("42","inspection-local");
        final JdbcDataSource db=new JdbcDataSource();final JdbcTemplate jdbc;final JdbcInspectionStore store;final InspectionCatalog catalog;
        final InspectionUserProfileProvider profiles;final InspectionService service;final InspectionToolRegistry registry;final Path users;
        Harness(Path root)throws Exception {
            Path modules=root.resolve("modules.xlsx");try(var in=new ClassPathResource("inspection/modules.xlsx").getInputStream()){Files.copy(in,modules);}
            users=root.resolve("users.xlsx");workbook(users,new String[][]{{"user_id","emails","enabled"},{"y00588523","xx@gmail.com/yyy@gmail.com","true"},{"other-user","other@example.invalid","true"}});
            p.setApiVersion(2);p.setEnabled(true);p.setMockArtifactRoot(root.resolve("reports").toString());p.getModules().setProvider("LOCAL_EXCEL");p.getModules().setLocalPath(modules.toString());p.getProfile().setProvider("LOCAL_EXCEL");p.getProfile().setLocalPath(users.toString());p.getProfile().setSheet("users");
            var a=new InspectionProperties.Subject();a.setSubject("42");a.setBusinessUserId("y00588523");var b=new InspectionProperties.Subject();b.setSubject("43");b.setBusinessUserId("other-user");p.setSubjects(List.of(a,b));
            db.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");jdbc=new JdbcTemplate(db);new ResourceDatabasePopulator(new ClassPathResource("inspection/db/h2-mock.sql")).execute(db);store=new JdbcInspectionStore(db,json);
            var source=new KnowledgeWorkbookSource(p,HttpClient.newHttpClient(),json);catalog=new InspectionCatalog(p,source);profiles=new InspectionUserProfileProvider(p,source);
            service=new InspectionService(p,store,catalog,profiles,new MockInspectionBackend(p,db,json),json);registry=new InspectionToolRegistry(service);
        }
        Map<String,Object> request(String...ids){return new LinkedHashMap<>(Map.of("request_id",UUID.randomUUID().toString(),"module_ids",List.of(ids),"catalog_version",catalog.read(p.getSubjects().getFirst()).version()));}
        InspectionResult call(String tool,Map<String,Object> args){return registry.execute(tool,args,caller);}
        Map<String,Object> receipt(InspectionResult result){return (Map<String,Object>)result.data().get("receipt");}
        String run(String...ids){return call("start_inspection",request(ids)).data().get("task_id").toString();}
        String plan(){var a=request("SUBDB","Redis");a.put("schedule_spec",Map.of("type","DAILY","time","09:00"));return call("create_inspection_schedule",a).data().get("task_id").toString();}
    }
    @Test void realWorkbookHasSixtyModulesPreservesCaseAndUsesAnswerColumn() {
        var c=h.catalog.read(h.p.getSubjects().getFirst());assertThat(c.modules()).hasSize(60);
        assertThat(c.modules().stream().filter(x->x.id().equals("SUBDB")).findFirst().orElseThrow().backendValue()).isEqualTo("SUBDB数据库");
        assertThat(c.modules().stream().map(InspectionCatalog.Module::id)).contains("UPMDB","upmdb","SUBDB","subdb","CMS_DB").doesNotContain("acs-connect");
        var result=h.call("resolve_inspection_items",Map.of("query","upmdb"));assertThat(result.data().get("total")).isEqualTo(1);
        assertThat(((List<Map<String,Object>>)result.data().get("items")).getFirst().get("module_id")).isEqualTo("upmdb");
    }
    @Test void directSubmissionSnapshotsBothRecipientsAndDoesNotCreateDraftTable() {
        var a=h.request("SUBDB","Redis");var result=h.call("start_inspection",a);assertThat(result.ok()).isTrue();assertThat(h.receipt(result).get("inspection_items")).isEqualTo(List.of("SUBDB数据库","Redis"));
        assertThat(h.receipt(result).get("recipient_count")).isEqualTo(2);var row=h.store.byRequest(h.caller,a.get("request_id").toString());
        assertThat(((InspectionRequest)row.get("snapshot")).recipientEmails).containsExactly("xx@gmail.com","yyy@gmail.com");
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME)='ops_inspection_active_slot'",Integer.class)).isZero();
    }
    @Test void retriesReturnOriginalSnapshotEvenIfBothKnowledgeFilesDisappear()throws Exception {
        var a=h.request("SUBDB");var first=h.call("start_inspection",a);Files.delete(Path.of(h.p.getModules().getLocalPath()));Files.delete(h.users);
        var retry=h.call("start_inspection",a);assertThat(retry.code()).isEqualTo("ALREADY_SUBMITTED");assertThat(retry.data().get("task_id")).isEqualTo(first.data().get("task_id"));assertThat(h.receipt(retry).get("recipient_count")).isEqualTo(2);
    }
    @Test void newRequestUsesUpdatedUserKnowledgeAndSameIdChangedInputConflicts()throws Exception {
        var a=h.request("Redis");h.call("start_inspection",a);workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","new@example.invalid"}});
        var b=h.request("Redis");var second=h.call("start_inspection",b);assertThat(h.receipt(second).get("recipient_count")).isEqualTo(1);
        a.put("module_ids",List.of("Kafka"));assertThatThrownBy(()->h.call("start_inspection",a)).isInstanceOf(InspectionException.class).hasMessageContaining("request_id");
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_submission",Integer.class)).isEqualTo(2);
    }
    @Test void invalidOneOfTwoEmailsBlocksEntireCreationAndMissingUserDoesNotUseOtherRow()throws Exception {
        var a=h.request("Redis");workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","valid@example.invalid/not-an-email"}});
        assertThatThrownBy(()->h.call("start_inspection",a)).hasMessageContaining("无效邮箱");assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_submission",Integer.class)).isZero();
        workbook(h.users,new String[][]{{"user_id","emails"},{"y005885230","other@example.invalid"}});assertThatThrownBy(()->h.call("start_inspection",a)).hasMessageContaining("未找到");
    }
    @Test void duplicateConflictingProfilesBlockButEquivalentRowsDeduplicate()throws Exception {
        workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","a@example.invalid/b@example.invalid"},{"y00588523","b@example.invalid/a@example.invalid"}});assertThat(h.profiles.resolve("y00588523").emails()).hasSize(2);
        workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","a@example.invalid"},{"y00588523","b@example.invalid"}});assertThatThrownBy(()->h.profiles.resolve("y00588523")).hasMessageContaining("冲突");
    }
    @Test void catalogVersionAndAuthorizationAreCheckedWithoutOldStaticFallback() {
        var stale=h.request("Redis");stale.put("catalog_version","stale");assertThatThrownBy(()->h.call("start_inspection",stale)).hasMessageContaining("目录");
        var unknown=h.request("acs-connect");assertThatThrownBy(()->h.call("start_inspection",unknown)).hasMessageContaining("不存在");
        h.p.getSubjects().getFirst().setAllowedModuleIds(List.of("Kafka"));assertThat(h.catalog.read(h.p.getSubjects().getFirst()).modules()).extracting(InspectionCatalog.Module::id).containsExactly("Kafka");
    }
    @Test void sameRequestConcurrentSubmissionsCreateOneTask()throws Exception {
        var a=h.request("Redis");try(var pool=Executors.newFixedThreadPool(6)){var tasks=new ArrayList<Callable<InspectionResult>>();for(int i=0;i<12;i++)tasks.add(()->h.call("start_inspection",a));var results=pool.invokeAll(tasks);var ids=new HashSet<Object>();for(var r:results)ids.add(r.get().data().get("task_id"));assertThat(ids).hasSize(1);}
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_submission",Integer.class)).isEqualTo(1);assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_mock_job",Integer.class)).isEqualTo(1);
    }
    @Test void distinctRequestWithSameParametersIsLegitimateNewExecution() {assertThat(h.run("Redis")).isNotEqualTo(h.run("Redis"));}
    @Test void queryByRequestAndOwnershipDoNotNeedConversationOrAgent() {
        var a=h.request("Redis");var result=h.call("start_inspection",a);assertThat(h.call("get_inspection_task",Map.of("request_id",a.get("request_id"))).data().get("task_id")).isEqualTo(result.data().get("task_id"));
        assertThatThrownBy(()->h.registry.execute("get_inspection_task",Map.of("task_id",result.data().get("task_id")),new InspectionInvocationContext("43","inspection-local"))).hasMessageContaining("无权");
    }
    @Test void noDraftOrModelSuppliedIdentityAndEmailParametersAreAccepted() {
        assertThat(h.registry.definitions()).hasSize(8);assertThat(h.registry.contains("prepare_inspection_request")).isFalse();assertThat(h.registry.contains("get_inspection_context")).isFalse();
        var a=h.request("Redis");a.put("recipient_emails",List.of("attacker@example.invalid"));assertThatThrownBy(()->h.call("start_inspection",a)).hasMessageContaining("契约");
        assertThatThrownBy(()->h.call("create_inspection_schedule",h.request("Redis"))).hasMessageContaining("缺少");
    }
}