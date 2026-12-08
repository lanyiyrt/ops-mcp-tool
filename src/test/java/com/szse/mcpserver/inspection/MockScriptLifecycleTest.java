package com.szse.mcpserver.inspection;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
class MockScriptLifecycleTest {
    @TempDir Path root;InspectionServiceTest.Harness h;
    @BeforeEach void setup()throws Exception{h=new InspectionServiceTest.Harness(root);}
    @Test void genericModulesAdvanceOnceAndReportIsNotRealAIOrEmail() {
        String id=h.run("SUBDB","Redis");assertThatThrownBy(()->h.call("get_inspection_report",Map.of("task_id",id))).hasMessageContaining("尚未就绪");
        for(String state:List.of("MOCK_COLLECTING","MOCK_ANALYZING","MOCK_REPORT_READY","MOCK_COMPLETED","MOCK_COMPLETED"))assertThat(h.receipt(h.call("get_inspection_task",Map.of("task_id",id))).get("status")).isEqualTo(state);
        var report=h.call("get_inspection_report",Map.of("task_id",id,"format","HTML"));assertThat(report.data().get("content").toString()).contains("MOCK","SUBDB数据库","Redis");
        assertThat(report.data().get("real_email_sent")).isEqualTo(false);assertThat(report.data().get("ai_model_called")).isEqualTo(false);assertThat(report.data().get("delivery_status")).isEqualTo("MOCK_SENT");assertThat((List<?>)report.data().get("delivery_results")).hasSize(2);
    }
    @Test void planDoesNotAutomaticallyRunAndTriggerCopiesOriginalSnapshots()throws Exception {
        String plan=h.plan();assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_mock_job",Integer.class)).isEqualTo(1);
        InspectionServiceTest.workbook(h.users,new String[][]{{"user_id","emails"},{"y00588523","changed@example.invalid"}});
        Files.delete(Path.of(h.p.getModules().getLocalPath()));
        var args=Map.<String,Object>of("request_id",UUID.randomUUID().toString(),"task_id",plan);var run=h.call("trigger_mock_inspection_schedule",args);
        assertThat(h.receipt(run).get("recipient_count")).isEqualTo(2);assertThat(h.receipt(run).get("parent_plan_id")).isEqualTo(plan);assertThat(h.receipt(run).get("inspection_items")).isEqualTo(List.of("SUBDB数据库","Redis"));
        assertThat(h.call("trigger_mock_inspection_schedule",args).data().get("task_id")).isEqualTo(run.data().get("task_id"));
        assertThat(h.jdbc.queryForObject("SELECT COUNT(*) FROM ops_inspection_mock_job",Integer.class)).isEqualTo(2);
        assertThatThrownBy(()->h.call("get_inspection_report",Map.of("task_id",plan))).hasMessageContaining("计划");
    }
    @Test void partialDeliveryIsNotAllSentAndTamperedReportIsRejected()throws Exception {
        h.p.setMockDeliveryFailureRecipients(List.of("yyy@gmail.com"));String id=h.run("Redis");for(int i=0;i<4;i++)h.call("get_inspection_task",Map.of("task_id",id));
        assertThat(h.call("get_inspection_report",Map.of("task_id",id)).data().get("delivery_status")).isEqualTo("MOCK_PARTIAL");
        Files.writeString(root.resolve("reports").resolve(id).resolve("report.html"),"tampered");
        assertThatThrownBy(()->h.call("get_inspection_report",Map.of("task_id",id,"format","HTML"))).hasMessageContaining("完整性");
    }
}