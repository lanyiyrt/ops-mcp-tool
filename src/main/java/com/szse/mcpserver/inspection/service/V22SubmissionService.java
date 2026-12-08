package com.szse.mcpserver.inspection.service;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.InspectionBackend;
import com.szse.mcpserver.inspection.knowledge.InspectionUserProfileProvider;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.repository.InspectionStore;
import com.szse.mcpserver.inspection.schedule.ScheduleNormalizer;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import org.springframework.dao.DuplicateKeyException;
import tools.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;

/** Complete business requests only. Conversation memory belongs to MateClaw. */
final class V22SubmissionService {
    private final InspectionProperties p;private final InspectionStore store;private final InspectionCatalog catalog;
    private final InspectionUserProfileProvider profiles;private final InspectionBackend backend;private final ObjectMapper json;
    private final ScheduleNormalizer schedules=new ScheduleNormalizer();
    public V22SubmissionService(InspectionProperties p,InspectionStore store,InspectionCatalog catalog,InspectionUserProfileProvider profiles,InspectionBackend backend,ObjectMapper json) {
        this.p=p;this.store=store;this.catalog=catalog;this.profiles=profiles;this.backend=backend;this.json=json;
        if(!p.getScopeId().matches("[A-Za-z0-9_.-]{1,64}") || !Set.of("MOCK","LIVE").contains(p.getMode()) || !"PLAN_CREATION_SNAPSHOT".equals(p.getProfile().getRecipientPolicy()))throw new IllegalStateException("Invalid inspection scope, mode or snapshot policy");
    }
    public InspectionResult execute(String name,Map<String,Object> args,InspectionInvocationContext c) {
        var user=user(c);
        return switch(name) {
            case "resolve_inspection_items","list_inspection_items"->{var d=catalog.list(user,args,name.startsWith("resolve"));yield InspectionResult.of(d.get("match_status").toString(),"巡检模块目录结果",d);}
            case "start_inspection"->submit(args,c,user,"RUN",false);
            case "create_inspection_schedule"->submit(args,c,user,"SCHEDULE",false);
            case "trigger_mock_inspection_schedule"->submit(args,c,user,"RUN",true);
            case "list_inspection_tasks"->list(args,c,user);
            case "get_inspection_task"->"MOCK".equals(p.getMode())?store.transaction(()->query(args,c,user)):query(args,c,user);
            case "get_inspection_report"->report(args,c,user);
            default->throw new IllegalArgumentException("Unknown inspection tool");
        };
    }
    private InspectionProperties.Subject user(InspectionInvocationContext c) {
        if(!p.getScopeId().equals(c.scopeId()))throw new SecurityException();
        var matches=p.getSubjects().stream().filter(u->u.isEnabled()&&c.subject().equals(u.getSubject())&&u.getBusinessUserId()!=null&&!u.getBusinessUserId().isBlank()).toList();
        if(matches.size()!=1)throw error("IDENTITY_MAPPING_REQUIRED","尚未建立唯一业务用户映射，请联系管理员");return matches.getFirst();
    }
    private InspectionResult submit(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user,String kind,boolean trigger) {
        if(trigger && !"MOCK".equals(p.getMode()))throw error("CAPABILITY_NOT_AVAILABLE","模拟触发工具不操作真实调度器");
        String requestId=Objects.toString(args.get("request_id"),"");
        if(!requestId.matches("[A-Za-z0-9_-]{16,80}") || requestId.startsWith("legacy-"))throw error("INVALID_ARGUMENTS","request_id必须为16—80位业务请求标识，重试须复用原标识");
        String operation=trigger?"TRIGGER_MOCK":"SCHEDULE".equals(kind)?"CREATE_SCHEDULE":"START_RUN";
        var input=new TreeMap<String,Object>(args);input.remove("request_id");
        String hash=InspectionInvocationContext.digest(json.writeValueAsString(canonical(Map.of("operation",operation,"input",input))));
        var existing=store.byRequest(c,requestId);if(!existing.isEmpty())return existing(existing,hash,user);
        InspectionRequest request;
        if(trigger) {
            var plan=owned(store.task(c,Objects.toString(args.get("task_id"))),user);
            if(!"SCHEDULE".equals(plan.get("kind")) || !"SUBMITTED".equals(plan.get("state")))throw error("INVALID_STATE","仅能触发已受理的定时计划");
            if(!"NATIVE_V2".equals(plan.get("origin")))throw error("LEGACY_READ_ONLY","旧脚本计划不自动转为新模块，请从新目录创建计划");
            request=json.readValue(json.writeValueAsString(plan.get("snapshot")),InspectionRequest.class);
            if(request.recipientEmails.isEmpty())throw error("RECIPIENTS_MISSING","计划快照没有有效收件人");
            if(!user.getAllowedModuleIds().isEmpty()&&!user.getAllowedModuleIds().containsAll(request.moduleIds))throw error("FORBIDDEN","当前已无权执行计划中的模块");
            request.kind="RUN";request.parentTaskId=plan.get("task_id").toString();request.schedule=new LinkedHashMap<>();
        } else {
            @SuppressWarnings("unchecked") var ids=(List<String>)args.get("module_ids");
            var modules=catalog.select(user,ids,Objects.toString(args.get("catalog_version")));
            var schedule="SCHEDULE".equals(kind)?schedules.normalize((Map<String,Object>)args.get("schedule_spec"),p.getTimezone()):Map.<String,Object>of();
            var profile=profiles.resolve(user.getBusinessUserId());
            request=new InspectionRequest();request.kind=kind;request.scopeId=c.scopeId();request.subject=c.subject();request.businessUserId=user.getBusinessUserId();
            request.catalogVersion=args.get("catalog_version").toString();request.moduleIds=new ArrayList<>(ids);request.modules=modules.stream().map(InspectionCatalog.Module::view).toList();
            request.inspectionItems=modules.stream().map(InspectionCatalog.Module::backendValue).distinct().toList();request.schedule=new LinkedHashMap<>(schedule);
            request.recipientEmails=profile.emails();request.profileSource=profile.source();request.recipientPolicy="SCHEDULE".equals(kind)?"PLAN_CREATION_SNAPSHOT":"TASK_CREATION_SNAPSHOT";
        }
        backend.validate(request);
        String taskId=UUID.randomUUID().toString().replace("-","");
        if("MOCK".equals(p.getMode())) {
            try {return store.transaction(()->{
                store.reserve(c,requestId,hash,taskId,operation,request);
                Map<String,Object> receipt="SCHEDULE".equals(kind)?backend.createSchedule(taskId,request):backend.startRun(taskId,request);
                store.finish(taskId,"SUBMITTED",receipt);return InspectionResult.of("OK",trigger?"已模拟触发一次计划":"SCHEDULE".equals(kind)?"模拟计划已创建":"模拟任务已受理，尚未表示巡检完成",publicView(store.task(c,taskId)));
            });}catch(DuplicateKeyException e){return collision(c,requestId,hash,user);}
        }
        try {store.transaction(()->{store.reserve(c,requestId,hash,taskId,operation,request);return null;});}
        catch(DuplicateKeyException e){return collision(c,requestId,hash,user);}
        Map<String,Object> receipt;String state;
        try {receipt=enrich( "SCHEDULE".equals(kind)?backend.createSchedule(taskId,request):backend.startRun(taskId,request),request);state="SUBMITTED";}
        catch(RuntimeException e){receipt=Map.of("task_id",taskId,"status","SUBMIT_UNKNOWN");state="SUBMIT_UNKNOWN";}
        try {String finalState=state;Map<String,Object> finalReceipt=receipt;store.transaction(()->{store.finish(taskId,finalState,finalReceipt);return null;});}
        catch(RuntimeException e){return InspectionResult.of("SUBMIT_UNKNOWN","回执记录待核实，请按原request_id查询，不要重新创建",Map.of("request_id",requestId,"task_id",taskId,"next_action","QUERY_TASK"));}
        return InspectionResult.of("SUBMITTED".equals(state)?"OK":"SUBMIT_UNKNOWN","SUBMITTED".equals(state)?"任务已提交，报告与全部邮箱交付由巡检后台完成":"提交结果待核实，请查询原编号，不要重新创建",publicView(store.task(c,taskId)));
    }
    private InspectionResult collision(InspectionInvocationContext c,String id,String hash,InspectionProperties.Subject user) {
        var row=store.byRequest(c,id);if(row.isEmpty())throw error("DEPENDENCY_UNAVAILABLE","并发提交结果待核实，请保留request_id查询");return existing(row,hash,user);
    }
    private InspectionResult existing(Map<String,Object> row,String hash,InspectionProperties.Subject user) {
        owned(row,user);if(!Objects.equals(hash,row.get("request_hash")))throw error("REQUEST_CONFLICT","同一request_id参数不同，不能覆盖原请求");
        String state=row.get("state").toString();return InspectionResult.of("SUBMITTED".equals(state)?"ALREADY_SUBMITTED":state,"已有提交记录，请使用原任务编号查询",publicView(row));
    }
    private InspectionResult list(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user) {
        String kind=Objects.toString(args.get("kind"),"ALL");
        var rows=store.tasks(c).stream().filter(r->user.getBusinessUserId().equals(r.get("business_user_id")))
            .filter(r->"ALL".equals(kind)||kind.equals(r.get("kind"))).filter(r->!args.containsKey("status")||args.get("status").equals(r.get("state"))).toList();
        int start=Integer.parseInt(Objects.toString(args.get("cursor"),"0")),size=((Number)args.getOrDefault("page_size",20)).intValue();
        if(start<0||start>rows.size())throw error("INVALID_ARGUMENTS","分页位置无效");int end=Math.min(rows.size(),start+size);
        return InspectionResult.of("OK","仅查询本助手最近1000条提交记录；提交状态不等于执行完成",Map.of("items",rows.subList(start,end).stream().map(this::publicView).toList(),"next_cursor",end<rows.size()?Integer.toString(end):"","history_scope","THIS_ASSISTANT_LATEST_1000","queried_at",Instant.now().toString(),"environment",p.getMode()));
    }
    private InspectionResult query(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user) {
        boolean task=args.containsKey("task_id"),request=args.containsKey("request_id");if(task==request)throw error("INVALID_ARGUMENTS","task_id和request_id必须二选一");
        var row=owned(task?store.task(c,args.get("task_id").toString()):store.byRequest(c,args.get("request_id").toString()),user);
        String requested=Objects.toString(args.get("kind"),"UNKNOWN");if(!"UNKNOWN".equals(requested)&&!requested.equals(row.get("kind")))throw error("INVALID_STATE","编号类型不匹配");
        if("NATIVE_V2".equals(row.get("origin")) && ("RUN".equals(row.get("kind")) || !"SUBMITTED".equals(row.get("state")))) {
            try {
                var snapshot=(InspectionRequest)row.get("snapshot");
                var receipt=enrich(backend.reconcile(row.get("task_id").toString(),snapshot,c),snapshot);
                store.finish(row.get("task_id").toString(),"SUBMITTED",receipt);row=store.task(c,row.get("task_id").toString());
            }catch(InspectionException e) {
                if("SUBMITTED".equals(row.get("state")))throw e;
                if(System.currentTimeMillis()-((Number)row.get("updated_at")).longValue()>p.getSubmittingTimeoutSeconds()*1000) {
                    store.finish(row.get("task_id").toString(),"SUBMIT_UNKNOWN",Map.of("status","SUBMIT_UNKNOWN"));row=store.task(c,row.get("task_id").toString());
                }
            }
        }
        String state=row.get("state").toString();return InspectionResult.of(Set.of("SUBMITTING","SUBMIT_UNKNOWN").contains(state)?state:"OK","任务查询结果",publicView(row));
    }
    private InspectionResult report(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user) {
        var row=owned(store.task(c,args.get("task_id").toString()),user);
        if(!"RUN".equals(row.get("kind")))throw error("INVALID_STATE","计划没有独立报告，请选择执行实例");
        return InspectionResult.of("OK","报告读取结果；Mock为合成样例，未执行真实AI或邮件发送",backend.report(row.get("task_id").toString(),c,user.getBusinessUserId(),Objects.toString(args.get("format"),"SUMMARY")));
    }
    private Map<String,Object> owned(Map<String,Object> row,InspectionProperties.Subject user) {
        if(row.isEmpty())throw error("NOT_FOUND_OR_FORBIDDEN","任务不存在或无权访问");
        if(!user.getBusinessUserId().equals(row.get("business_user_id")))throw error("IDENTITY_MAPPING_CHANGED","业务账号映射已变化，不能自动跨账号访问历史任务");return row;
    }
    private Map<String,Object> publicView(Map<String,Object> row) {
        var out=new LinkedHashMap<String,Object>();for(String key:List.of("request_id","task_id","kind","state","origin"))out.put(key,row.get(key));
        out.put("receipt",row.get("receipt"));out.put("environment",p.getMode());out.put("queried_at",Instant.now().toString());
        out.put("created_at",Instant.ofEpochMilli(((Number)row.get("created_at")).longValue()).toString());
        out.put("next_action",Set.of("SUBMITTING","SUBMIT_UNKNOWN").contains(row.get("state"))?"QUERY_TASK":"SHOW_RESULT");return out;
    }
    private static Map<String,Object> enrich(Map<String,Object> receipt,InspectionRequest request) {
        var result=new LinkedHashMap<>(receipt);
        result.putIfAbsent("user_id",request.businessUserId);result.putIfAbsent("inspection_items",request.inspectionItems);
        result.putIfAbsent("recipient_count",request.recipientEmails.size());
        result.putIfAbsent("recipients_masked",request.recipientEmails.stream().map(com.szse.mcpserver.inspection.gateway.MockInspectionBackend::mask).toList());
        result.putIfAbsent("recipient_policy",request.recipientPolicy);
        if(request.profileSource.containsKey("warning_code"))result.putIfAbsent("profile_warning",request.profileSource.get("warning_code"));
        return result;
    }
    private static Object canonical(Object value) {
        if(value instanceof Map<?,?> map){var result=new TreeMap<String,Object>();map.forEach((k,v)->result.put(k.toString(),canonical(v)));return result;}
        if(value instanceof List<?> list)return list.stream().map(V22SubmissionService::canonical).toList();return value;
    }
    private static InspectionException error(String code,String message){return new InspectionException(code,message);}
}
