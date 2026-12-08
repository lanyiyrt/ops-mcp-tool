package com.szse.mcpserver.inspection.gateway;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.repository.ScheduledTaskRepository;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.time.Clock;
import java.util.*;

/** Simulates only task acceptance/results and the original schedule table. No collectors or delivery pipeline. */
public class TimedMockInspectionBackend implements InspectionBackend {
    private final InspectionProperties p;private final JdbcTemplate jdbc;private final ObjectMapper json;
    private final ScheduledTaskRepository schedules;private final Clock clock;
    public TimedMockInspectionBackend(InspectionProperties p,DataSource source,ObjectMapper json){this(p,source,json,Clock.systemUTC());}
    public TimedMockInspectionBackend(InspectionProperties p,DataSource source,ObjectMapper json,Clock clock) {
        this.p=p;this.jdbc=new JdbcTemplate(source);this.json=json;this.clock=clock;this.schedules=new ScheduledTaskRepository(source,json,"send_mail");
        var m=p.getMock();
        if(m.getCompletionDelaySeconds()<0||m.getCompletionDelaySeconds()>604800||m.getTransientQueryErrors()<0||!Set.of("COMPLETED","FAILED","NEVER").contains(m.getOutcome())||!Set.of("ACCEPT","REJECT","UNKNOWN_AFTER_CREATE").contains(m.getCreateBehavior()))throw new IllegalStateException("Invalid mock scenario");
    }
    public Map<String,Object> startRun(String id,InspectionRequest r) {
        var m=p.getMock();
        if("REJECT".equals(m.getCreateBehavior()))throw new InspectionException("BACKEND_REJECTED","模拟后台拒绝创建，未创建任务");
        jdbc.update("INSERT INTO mock_inspection_task(task_id,user_id,created_at,ready_at,outcome,query_errors_left,request_json) VALUES(?,?,?,?,?,?,?)",id,r.businessUserId,clock.millis(),clock.millis()+m.getCompletionDelaySeconds()*1000,m.getOutcome(),m.getTransientQueryErrors(),json.writeValueAsString(r));
        if("UNKNOWN_AFTER_CREATE".equals(m.getCreateBehavior()))throw new InspectionException("SUBMIT_UNKNOWN","模拟创建回执丢失，请查询原任务ID");
        return Map.of("task_id",id,"status","CREATED","mock",true);
    }
    public Map<String,Object> createSchedule(String id,InspectionRequest r) {
        schedules.insert(id,r.businessUserId,r.inspectionItems,r.schedule.get("expression").toString(),"ENABLED",r.recipientEmails);
        return Map.of("task_id",id,"status","CREATED","mock",true,"automatic_trigger",false);
    }
    public Map<String,Object> listSchedules(String user,String cursor,int pageSize) {
        var result=new LinkedHashMap<>(schedules.list(user,cursor,pageSize));result.put("mock",true);return result;
    }
    public Map<String,Object> query(String id,InspectionInvocationContext caller,String user) {
        var rows=jdbc.queryForList("SELECT * FROM mock_inspection_task WHERE task_id=? AND user_id=?",id,user);
        if(rows.isEmpty())throw new InspectionException("NOT_FOUND_OR_FORBIDDEN","任务不存在或无权访问");
        var row=rows.getFirst();
        // Fault counter is separate from execution progress. Queries never advance execution stages.
        int errors=((Number)row.get("query_errors_left")).intValue();
        if(errors>0&&jdbc.update("UPDATE mock_inspection_task SET query_errors_left=query_errors_left-1 WHERE task_id=? AND user_id=? AND query_errors_left>0",id,user)>0)
            throw new InspectionException("DEPENDENCY_UNAVAILABLE","模拟查询临时不可用，可在剩余轮询次数内继续");
        String outcome=row.get("outcome").toString();boolean ready=clock.millis()>=((Number)row.get("ready_at")).longValue()&&!"NEVER".equals(outcome);
        String state=ready?outcome:"PENDING";
        var r=json.readValue(row.get("request_json").toString(),InspectionRequest.class);
        var result=new LinkedHashMap<String,Object>();result.put("task_id",id);result.put("status",state);result.put("execution_state",state);result.put("terminal",ready);result.put("has_result",ready&&"COMPLETED".equals(state));
        result.put("mock",true);result.put("progress_mode","TIME_BASED");result.put("real_email_sent",false);result.put("ai_model_called",false);result.put("scripts_executed",false);
        result.put("user_id",user);result.put("inspection_items",r.inspectionItems);result.put("recipient_count",r.recipientEmails.size());result.put("recipients_masked",r.recipientEmails.stream().map(MockInspectionBackend::mask).toList());
        if(ready&&"COMPLETED".equals(state)){result.put("summary","模拟巡检结果：所选模块未发现异常，未执行真实采集或发信");result.put("result",Map.of("anomalies",List.of(),"data_origin","SYNTHETIC_FIXTURE"));}
        if(ready&&"FAILED".equals(state))result.put("failure_reason","模拟后台执行失败");
        return result;
    }
}
