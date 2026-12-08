package com.szse.mcpserver.inspection.service;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.*;
import com.szse.mcpserver.inspection.knowledge.InspectionUserProfileProvider;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.repository.InspectionStore;
import com.szse.mcpserver.inspection.schedule.ScheduleNormalizer;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import tools.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** V3 has no submission ledger or conversation state. The original backend owns tasks. */
public class InspectionService {
    @FunctionalInterface public interface Sleeper { void sleep(long milliseconds) throws InterruptedException; }
    private final InspectionProperties p;
    private final InspectionCatalog catalog;
    private final InspectionUserProfileProvider profiles;
    private final InspectionBackend backend;
    private final Sleeper sleeper;
    private final V22SubmissionService v22;
    private final SkillInputInspectionService skillInput;

    public InspectionService(InspectionProperties p,InspectionBackend backend) {this(p,backend,Thread::sleep);}
    public InspectionService(InspectionProperties p,InspectionBackend backend,Sleeper sleeper) {
        if(p.getApiVersion()!=4)throw new IllegalStateException("Explicit business parameter contract required");
        this.p=p;this.backend=backend;this.sleeper=sleeper;this.catalog=null;this.profiles=null;this.v22=null;
        this.skillInput=new SkillInputInspectionService(p,backend,sleeper);
    }

    public InspectionService(InspectionProperties p,InspectionStore store,InspectionCatalog catalog,InspectionUserProfileProvider profiles,InspectionBackend backend,ObjectMapper json) {
        this(p,store,catalog,profiles,backend,json,Thread::sleep);
    }
    public InspectionService(InspectionProperties p,InspectionStore store,InspectionCatalog catalog,InspectionUserProfileProvider profiles,InspectionBackend backend,ObjectMapper json,Sleeper sleeper) {
        this.p=p;this.catalog=catalog;this.profiles=profiles;this.backend=backend;this.sleeper=sleeper;this.skillInput=null;
        if(!p.getScopeId().matches("[A-Za-z0-9_.-]{1,64}")||!Set.of("MOCK","LIVE").contains(p.getMode())||!Set.of(2,3).contains(p.getApiVersion()))throw new IllegalStateException("Invalid inspection scope, mode or API version");
        if(!Set.of("SHORT_10","UUID_32").contains(p.getTaskIdFormat()))throw new IllegalStateException("Unsupported task ID format");
        v22=p.getApiVersion()==2?new V22SubmissionService(p,Objects.requireNonNull(store),catalog,profiles,backend,json):null;
    }
    public int apiVersion(){return p.getApiVersion();}
    public boolean catalogToolEnabled(){return p.isCatalogToolEnabled();}
    public String scheduleDescription(){return "当前cron方言="+cronDialect()+"，时区="+p.getTimezone();}
    public InspectionResult execute(String name,Map<String,Object> args,InspectionInvocationContext c) {
        if(skillInput!=null)return skillInput.execute(name,args);
        if(v22!=null)return v22.execute(name,args,c);
        var user=user(c);
        return switch(name) {
            case "list_inspection_items"->{
                var data=new LinkedHashMap<>(catalog.list(user,args,false));
                data.remove("catalog_version");data.put("cron_dialect",cronDialect());
                yield InspectionResult.of("OK","巡检模块目录；backend_value为创建时的答案",data);
            }
            case "start_inspection"->create(args,c,user,false);
            case "create_inspection_schedule"->create(args,c,user,true);
            case "list_inspection_tasks"->InspectionResult.of("OK","我的定时巡检任务，不包含立即巡检历史",backend.listSchedules(user.getBusinessUserId(),Objects.toString(args.get("cursor"),""),((Number)args.getOrDefault("page_size",20)).intValue()));
            case "get_inspection_task"->query(args,c,user);
            default->throw new IllegalArgumentException("Unknown inspection tool");
        };
    }
    private InspectionProperties.Subject user(InspectionInvocationContext c) {
        if(!p.getScopeId().equals(c.scopeId()))throw new SecurityException();
        var matches=p.getSubjects().stream().filter(u->u.isEnabled()&&c.subject().equals(u.getSubject())&&u.getBusinessUserId()!=null&&!u.getBusinessUserId().isBlank()).toList();
        if(matches.size()!=1)throw new InspectionException("IDENTITY_MAPPING_REQUIRED","尚未建立唯一业务用户映射，请联系管理员");
        return matches.getFirst();
    }
    private String cronDialect(){return "MOCK".equals(p.getMode())?p.getMock().getCronDialect():p.getLegacy().getCronDialect();}
    private InspectionResult create(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user,boolean schedule) {
        @SuppressWarnings("unchecked") var answers=(List<String>)args.get("inspection_items");
        var modules=catalog.selectAnswers(user,answers);
        var rule=schedule?new ScheduleNormalizer().validateExpression(Objects.toString(args.get("cron_expression"),""),cronDialect(),p.getTimezone()):Map.<String,Object>of();
        var profile=profiles.resolve(user.getBusinessUserId());
        var r=new InspectionRequest();r.kind=schedule?"SCHEDULE":"RUN";r.scopeId=c.scopeId();r.subject=c.subject();r.businessUserId=user.getBusinessUserId();
        r.moduleIds=modules.stream().map(InspectionCatalog.Module::id).toList();r.inspectionItems=List.copyOf(answers);r.recipientEmails=profile.emails();r.profileSource=profile.source();
        r.recipientPolicy=schedule?"PLAN_CREATION_SNAPSHOT":"TASK_CREATION_SNAPSHOT";r.schedule=new LinkedHashMap<>(rule);
        backend.validate(r);
        String id=taskId();
        Map<String,Object> receipt;
        try {receipt=schedule?backend.createSchedule(id,r):backend.startRun(id,r);}
        catch(InspectionException e) {
            if(!Set.of("SUBMIT_UNKNOWN","DEPENDENCY_UNAVAILABLE").contains(e.code()))throw e;
            return unknown(id,schedule);
        }catch(RuntimeException e){return unknown(id,schedule);}
        if(!id.equals(receipt.get("task_id")))return unknown(id,schedule);
        var data=new LinkedHashMap<>(receipt);data.put("task_id",id);data.put("status","CREATED");data.put("kind",r.kind);data.put("user_id",r.businessUserId);
        data.put("inspection_items",r.inspectionItems);data.put("recipient_count",r.recipientEmails.size());
        data.put("recipients_masked",r.recipientEmails.stream().map(MockInspectionBackend::mask).toList());data.put("recipient_policy",r.recipientPolicy);
        data.put("mock","MOCK".equals(p.getMode()));if(schedule)data.put("schedule",r.schedule);
        if(profile.source().containsKey("warning_code"))data.put("profile_warning",profile.source().get("warning_code"));
        return InspectionResult.of("OK",schedule?"定时巡检任务已创建":"巡检任务已经创建",data);
    }
    private InspectionResult unknown(String id,boolean schedule) {
        return InspectionResult.of("SUBMIT_UNKNOWN","提交结果待核实，请保留原任务ID查询，不能自动重新创建",Map.of("task_id",id,"kind",schedule?"SCHEDULE":"RUN","status","SUBMIT_UNKNOWN","next_action",schedule?"LIST_SCHEDULES":"QUERY_TASK","mock","MOCK".equals(p.getMode())));
    }
    private InspectionResult query(Map<String,Object> args,InspectionInvocationContext c,InspectionProperties.Subject user) {
        int wait=((Number)args.getOrDefault("wait_seconds",0)).intValue();
        if(wait!=0&&wait!=15)throw new InspectionException("INVALID_ARGUMENTS","wait_seconds只支持0或15");
        // Authentication/mapping already finished. No transaction, JDBC connection, or business lock is held.
        try {if(wait>0)sleeper.sleep(wait*1000L);}
        catch(InterruptedException e){Thread.currentThread().interrupt();throw new InspectionException("WAIT_CANCELLED","本次等待已中断，后台任务不会因此取消");}
        var data=new LinkedHashMap<>(backend.query(args.get("task_id").toString(),c,user.getBusinessUserId()));
        data.put("queried_at",Instant.now().toString());data.put("wait_seconds",wait);data.put("mock","MOCK".equals(p.getMode()));
        return InspectionResult.of("OK","任务查询结果",data);
    }
    private String taskId() {
        var uuid=UUID.randomUUID().toString();if("UUID_32".equals(p.getTaskIdFormat()))return uuid.replace("-","");
        try {
            var encoded=new BigInteger(1,MessageDigest.getInstance("MD5").digest(uuid.getBytes(StandardCharsets.UTF_8))).toString(36);
            return ("0".repeat(Math.max(0,10-encoded.length()))+encoded).substring(0,10);
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
