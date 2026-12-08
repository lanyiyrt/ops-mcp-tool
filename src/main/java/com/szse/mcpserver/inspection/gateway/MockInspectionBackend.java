package com.szse.mcpserver.inspection.gateway;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import com.szse.mcpserver.inspection.mock.*;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.Instant;
import java.util.*;

/** One generic module simulation, not sixty collectors. Never sends real email. */
public class MockInspectionBackend implements InspectionBackend {
    private final InspectionProperties p;private final MockJobRepository jobs;private final MockReportFiles reports;
    public MockInspectionBackend(InspectionProperties p,DataSource source,ObjectMapper json){this.p=p;jobs=new MockJobRepository(source,json);reports=new MockReportFiles(p.getMockArtifactRoot(),json);}
    public Map<String,Object> createSchedule(String id,InspectionRequest r){var j=snapshot(id,r);j.stage="MOCK_CREATED";jobs.insert(j);return receipt(j);}
    public Map<String,Object> startRun(String id,InspectionRequest r){var j=snapshot(id,r);jobs.insert(j);return receipt(j);}
    private MockJob snapshot(String id,InspectionRequest r){var j=new MockJob();j.id=id;j.kind=r.kind;j.request=r;j.parentPlanId=r.parentTaskId;j.createdAt=Instant.now().toString();return j;}
    public Map<String,Object> query(String id,InspectionInvocationContext c,String user) {
        return jobs.locked(id,c,user,j->{
            if(j.legacyReadOnly)throw new InspectionException("LEGACY_READ_ONLY","历史模拟任务不自动转换执行，可读取已生成报告");
            if(!"RUN".equals(j.kind))return receipt(j);
            switch(j.stage) {
                case "MOCK_ACCEPTED"->j.stage="MOCK_COLLECTING";
                case "MOCK_COLLECTING"->{for(String module:j.request.inspectionItems)j.results.add(Map.of("item_name",module,"executor","AMR_MODULE","details",Map.of("module",module,"mock",true,"observation","合成模块巡检样例，未执行真实采集","warning_count",0)));j.stage="MOCK_ANALYZING";}
                case "MOCK_ANALYZING"->{j.analysis=new LinkedHashMap<>(Map.of("module_count",j.results.size(),"summary","合成模块分析，不代表真实系统状态","analyzer","mock-rule-analysis","ai_model_called",false));j.artifacts=reports.create(j);j.reportReady=true;j.stage="MOCK_REPORT_READY";}
                case "MOCK_REPORT_READY"->{j.stage="MOCK_COMPLETED";for(String email:j.request.recipientEmails)j.deliveryResults.add(Map.of("recipient",mask(email),"status",p.getMockDeliveryFailureRecipients().contains(email)?"MOCK_FAILED":"MOCK_SENT","real_email_sent",false));}
                case "MOCK_COMPLETED"->{}
                default->throw new InspectionException("INVALID_STATE","未知模拟执行阶段");
            }return receipt(j);
        });
    }
    public Map<String,Object> report(String id,InspectionInvocationContext c,String user,String format) {
        return jobs.locked(id,c,user,j->{
            if(!"RUN".equals(j.kind))throw new InspectionException("INVALID_STATE","计划本身没有报告，请选择执行实例");
            if(!j.reportReady)throw new InspectionException("REPORT_NOT_READY","报告尚未就绪，请查询执行状态推进模拟阶段");
            var r=receipt(j);r.put("format",format);
            if(!"SUMMARY".equals(format)) {String name="HTML".equals(format)?"report.html":"result.json";
                String hash=j.artifacts.stream().filter(a->name.equals(a.get("name"))).findFirst().map(a->a.get("sha256").toString()).orElseThrow(()->new InspectionException("REPORT_NOT_AVAILABLE","报告元数据缺失"));r.put("content",reports.read(id,format,hash));}
            return r;
        });
    }
    public static String mask(String email){int at=email.indexOf('@');return at>0?email.substring(0,1)+"***"+email.substring(at):"***";}
    private LinkedHashMap<String,Object> receipt(MockJob j) {
        var r=new LinkedHashMap<String,Object>();r.put("task_id",j.id);r.put("kind",j.kind);r.put("status",j.stage);r.put("mock",true);
        r.put("data_origin","SYNTHETIC_FIXTURE");r.put("progress_mode","QUERY_DRIVEN");r.put("automatic_trigger",false);r.put("parent_plan_id",Objects.toString(j.parentPlanId,""));
        r.put("user_id",j.request.businessUserId);r.put("inspection_items",j.request.inspectionItems);r.put("modules",j.request.modules);r.put("schedule",j.request.schedule);r.put("created_at",j.createdAt);
        r.put("recipient_count",j.request.recipientEmails.size());r.put("recipients_masked",j.request.recipientEmails.stream().map(MockInspectionBackend::mask).toList());
        if(j.request.profileSource.containsKey("warning_code"))r.put("profile_warning",j.request.profileSource.get("warning_code"));
        r.put("recipient_policy",j.request.recipientPolicy);r.put("report_status",j.reportReady?"MOCK_READY":"MOCK_PENDING");r.put("delivery_results",j.deliveryResults);
        long sent=j.deliveryResults.stream().filter(x->"MOCK_SENT".equals(x.get("status"))).count();
        r.put("delivery_status",j.legacyReadOnly&&j.request.recipientEmails.isEmpty()?"MOCK_NO_RECIPIENT":j.deliveryResults.isEmpty()?"MOCK_PENDING":sent==j.deliveryResults.size()?"MOCK_SENT":sent==0?"MOCK_FAILED":"MOCK_PARTIAL");
        r.put("real_email_sent",false);r.put("ai_model_called",false);r.put("results",j.results);r.put("analysis",j.analysis);r.put("artifacts",j.artifacts);return r;
    }
}
