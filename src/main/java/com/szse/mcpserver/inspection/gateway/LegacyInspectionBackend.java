package com.szse.mcpserver.inspection.gateway;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import com.szse.mcpserver.inspection.repository.ScheduledTaskRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Explicitly gated real adapter. Values come from the module Excel ANSWER column. */
public class LegacyInspectionBackend implements InspectionBackend {
    private final InspectionProperties p;private final JdbcTemplate scheduleDb;private final ObjectMapper json;private final HttpClient http;
    public LegacyInspectionBackend(InspectionProperties p,DataSource scheduleDataSource,ObjectMapper json,HttpClient http) {
        this.p=p;this.json=json;this.http=http;this.scheduleDb=scheduleDataSource==null?null:new JdbcTemplate(scheduleDataSource);
        var l=p.getLegacy();
        if(!l.isContractVerified()||!l.isMultiRecipientVerified()||l.getBaseUrl().isBlank()||l.getRecipientField().isBlank()||l.getSuccessField().isBlank()||l.getSuccessValue().isBlank()||l.getTaskStatusField().isBlank()||!l.isQuerySupportsClientId())throw new IllegalStateException("LIVE requires verified module, multi-recipient and client-id query contracts");
        if(!Set.of("ARRAY","JSON_STRING","DELIMITED").contains(l.getRecipientEncoding())||"DELIMITED".equals(l.getRecipientEncoding())&&!Set.of(",",";","/").contains(l.getRecipientSeparator()))throw new IllegalStateException("Invalid verified recipient encoding");
        if(Set.of("task_id","user_id","inspection_items").contains(l.getRecipientField().toLowerCase(Locale.ROOT)))throw new IllegalStateException("Recipient field must not replace identity or module fields");
    }
    public void validate(InspectionRequest r) {
        var l=p.getLegacy();
        if("SCHEDULE".equals(r.kind))scheduleRepository();
    }
    public Map<String,Object> startRun(String id,InspectionRequest r) {
        var body=new LinkedHashMap<String,Object>();body.put("task_id",id);body.put("user_id",r.businessUserId);body.put("inspection_items",r.inspectionItems);
        body.put(p.getLegacy().getRecipientField(),recipients(r.recipientEmails));
        var response=post(p.getLegacy().getCreatePath(),body,true);
        Object returnedId=field(response,p.getLegacy().getQueryIdField());
        if(returnedId!=null&&!id.equals(returnedId.toString()))throw new InspectionException("SUBMIT_UNKNOWN","后台返回任务ID与提交编号不一致，请核实原编号");
        if(p.getApiVersion()==2)return receipt(id,response);
        return Map.of("task_id",id,"status","CREATED","backend_status",Objects.toString(field(response,p.getLegacy().getTaskStatusField()),"UNAVAILABLE"),"mock",false);
    }
    public Map<String,Object> createSchedule(String id,InspectionRequest r) {
        var l=p.getLegacy();
        scheduleRepository().insert(id,r.businessUserId,r.inspectionItems,r.schedule.get("expression").toString(),l.getScheduleInitialStatus(),recipients(r.recipientEmails));
        return Map.of("task_id",id,"status","CREATED","schedule",r.schedule,"inspection_items",r.inspectionItems,"recipient_count",r.recipientEmails.size(),"scheduler_activation","NOT_VERIFIED");
    }
    public Map<String,Object> query(String id,InspectionInvocationContext caller,String businessUser) {
        var l=p.getLegacy();
        if(p.getApiVersion()==3&&!l.isQueryOwnershipVerified()&&l.getTaskOwnerField().isBlank())throw new InspectionException("CAPABILITY_NOT_AVAILABLE","尚未确认后台查询按当前用户隔离，不能开放任务ID查询");
        var body=post(l.getQueryPath(),Map.of(l.getQueryIdField(),id,"user_id",businessUser),false);
        if(p.getApiVersion()>=3&&!l.getTaskOwnerField().isBlank()&&!businessUser.equals(Objects.toString(field(body,l.getTaskOwnerField()),"")))throw new InspectionException("NOT_FOUND_OR_FORBIDDEN","任务不存在或不属于传入业务账号");
        if(!id.equals(Objects.toString(field(body,p.getLegacy().getQueryIdField()))))throw new InspectionException("SUBMIT_UNKNOWN","后台查询未返回匹配任务编号，不能确认受理");
        if(p.getApiVersion()==2)return receipt(id,body);
        String status=Objects.toString(field(body,l.getTaskStatusField()),"");
        if(status.isBlank())throw new InspectionException("DEPENDENCY_UNAVAILABLE","后台查询缺少已配置的状态字段");
        String state=l.getCompletedStatuses().contains(status)?"COMPLETED":l.getFailedStatuses().contains(status)?"FAILED":l.getCancelledStatuses().contains(status)?"CANCELLED":l.getPendingStatuses().contains(status)?"PENDING":"UNKNOWN";
        var result=new LinkedHashMap<String,Object>();result.put("task_id",id);result.put("status",status);result.put("execution_state",state);result.put("terminal",Set.of("COMPLETED","FAILED","CANCELLED").contains(state));result.put("has_result","COMPLETED".equals(state));result.put("mock",false);
        Set<String> outputs=Set.of("result","summary","anomalies","report_url","failure_reason","delivery_status");
        l.getResultFields().forEach((name,path)->{if(outputs.contains(name)){Object value=field(body,path);if(value!=null)result.put(name,value);}});
        result.put("delivery_verification",result.containsKey("delivery_status")?"BACKEND_REPORTED":"UNAVAILABLE");
        return result;
    }
    public Map<String,Object> listSchedules(String user,String cursor,int pageSize) {
        var result=new LinkedHashMap<>(scheduleRepository().list(user,cursor,pageSize));result.put("mock",false);return result;
    }
    private ScheduledTaskRepository scheduleRepository() {
        var l=p.getLegacy();
        if(scheduleDb==null||!l.isScheduleContractVerified()||!Set.of("SPRING_6","UNIX_5").contains(l.getCronDialect())||l.getScheduleInitialStatus().isBlank()||!l.getScheduleRecipientColumn().matches("[A-Za-z_][A-Za-z0-9_]*"))throw new InspectionException("CAPABILITY_NOT_AVAILABLE","真实定时数据库、多邮箱字段及cron契约尚未验证");
        return new ScheduledTaskRepository(Objects.requireNonNull(scheduleDb.getDataSource()),json,l.getScheduleRecipientColumn());
    }
    public Map<String,Object> reconcile(String id,InspectionRequest r,InspectionInvocationContext c) {
        if(!"SCHEDULE".equals(r.kind))return query(id,c,r.businessUserId);
        if(scheduleDb==null)throw new InspectionException("SUBMIT_UNKNOWN","计划写入结果尚无法核实");
        var rows=scheduleDb.queryForList("SELECT task_id FROM t_scheduled_task WHERE task_id=? AND user_id=?",id,r.businessUserId);
        if(rows.isEmpty())throw new InspectionException("SUBMIT_UNKNOWN","尚未找到计划，不代表写入一定失败；不要换编号重试");
        return Map.of("task_id",id,"status","CREATED","scheduler_activation","NOT_VERIFIED");
    }
    private Object recipients(List<String> emails) {
        if(emails.isEmpty())throw new InspectionException("RECIPIENTS_MISSING","没有有效收件人");
        return switch(p.getLegacy().getRecipientEncoding()){case "ARRAY"->emails;case "JSON_STRING"->json.writeValueAsString(emails);case "DELIMITED"->String.join(p.getLegacy().getRecipientSeparator(),emails);default->throw new IllegalStateException();};
    }
    private Map<String,Object> receipt(String id,Map<String,Object> body) {
        var status=field(body,p.getLegacy().getTaskStatusField());if(status==null)throw new InspectionException("SUBMIT_UNKNOWN","后台缺少已验证的状态字段");
        return Map.of("task_id",id,"status",status.toString(),"delivery_verification","UNAVAILABLE","mock",false);
    }
    private Map<String,Object> post(String path,Map<String,Object> payload,boolean creation) {
        try {
            URI base=URI.create(p.getLegacy().getBaseUrl()),target=base.resolve(path);
            if(!Set.of("http","https").contains(base.getScheme())||base.getHost()==null||!Objects.equals(base.getAuthority(),target.getAuthority())||!Objects.equals(base.getScheme(),target.getScheme()))throw new IllegalArgumentException();
            var b=HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(p.getLegacy().getTimeoutSeconds())).header("Content-Type","application/json");
            if(!p.getLegacy().getAuthorization().isBlank())b.header("Authorization",p.getLegacy().getAuthorization());
            var res=http.send(b.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload))).build(),HttpResponse.BodyHandlers.ofInputStream());
            try(var in=res.body()) {
                byte[] data=in.readNBytes(1048577);if(data.length>1048576||res.statusCode()<200||res.statusCode()>=300)throw new IllegalStateException();
                var body=json.readValue(data,Map.class);if(!p.getLegacy().getSuccessValue().equals(Objects.toString(field(body,p.getLegacy().getSuccessField()))))throw new InspectionException(creation?"BACKEND_REJECTED":"QUERY_REJECTED",creation?"后台明确拒绝创建，请检查业务参数":"后台未返回成功查询结果，请核实编号或权限");return body;
            }
        }catch(InspectionException e){throw e;}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new InspectionException(creation?"SUBMIT_UNKNOWN":"DEPENDENCY_UNAVAILABLE","调用中断，请按原编号核实");}
        catch(Exception e){throw new InspectionException(creation?"SUBMIT_UNKNOWN":"DEPENDENCY_UNAVAILABLE",creation?"后台未返回可验证的受理结果，请查询原编号":"后台查询暂不可用，可在剩余次数内查询原编号");}
    }
    private static Object field(Map<String,Object> body,String path){Object v=body;for(String k:path.split("\\."))v=v instanceof Map<?,?> m?m.get(k):null;return v;}
}
