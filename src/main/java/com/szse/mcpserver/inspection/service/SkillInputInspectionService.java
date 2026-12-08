package com.szse.mcpserver.inspection.service;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.InspectionBackend;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.schedule.ScheduleNormalizer;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Release 3.1: a four-operation business service with no platform/knowledge dependencies. */
final class SkillInputInspectionService {
    private final InspectionProperties p;private final InspectionBackend backend;private final InspectionService.Sleeper sleeper;
    SkillInputInspectionService(InspectionProperties p,InspectionBackend backend,InspectionService.Sleeper sleeper) {
        this.p=p;this.backend=backend;this.sleeper=sleeper;
        if(!Set.of("MOCK","LIVE").contains(p.getMode())||!Set.of("SHORT_10","UUID_32").contains(p.getTaskIdFormat())||p.getMaxRecipients()<1||p.getMaxRecipients()>1000)throw new IllegalStateException("Invalid inspection mode, ID format or recipient limit");
    }
    InspectionResult execute(String name,Map<String,Object> args) {
        String user=text(args.get("user_id"),256,"业务用户ID");
        return switch(name) {
            case "start_inspection"->create(args,user,false);
            case "create_inspection_schedule"->create(args,user,true);
            case "get_inspection_task"->query(args,user);
            case "list_inspection_tasks"->InspectionResult.of("OK","按传入业务账号查询定时巡检任务，不包含立即巡检历史",backend.listSchedules(user,Objects.toString(args.get("cursor"),""),((Number)args.getOrDefault("page_size",20)).intValue()));
            default->throw new IllegalArgumentException("Unknown inspection tool");
        };
    }
    private InspectionResult create(Map<String,Object> args,String user,boolean scheduled) {
        @SuppressWarnings("unchecked") var input=(List<String>)args.get("inspection_items");
        if(input==null||input.isEmpty()||input.size()>1000)throw new InspectionException("INVALID_ARGUMENTS","请选择1—1000个模块答案");
        var items=input.stream().map(value->text(value,512,"模块答案")).distinct().toList();
        @SuppressWarnings("unchecked") var emails=(List<String>)args.get("recipient_emails");
        var recipients=RecipientValidator.validate(emails,p.getMaxRecipients());
        String dialect="MOCK".equals(p.getMode())?p.getMock().getCronDialect():p.getLegacy().getCronDialect();
        var rule=scheduled?new ScheduleNormalizer().validateExpression(Objects.toString(args.get("cron_expression"),""),dialect,p.getTimezone()):Map.<String,Object>of();
        var request=new InspectionRequest();request.kind=scheduled?"SCHEDULE":"RUN";request.businessUserId=user;request.inspectionItems=items;request.recipientEmails=recipients;request.schedule=new LinkedHashMap<>(rule);
        request.recipientPolicy=scheduled?"PLAN_CREATION_SNAPSHOT":"TASK_CREATION_SNAPSHOT";
        backend.validate(request);String id=taskId();Map<String,Object> receipt;
        try {receipt=scheduled?backend.createSchedule(id,request):backend.startRun(id,request);}
        catch(InspectionException e){if(!Set.of("SUBMIT_UNKNOWN","DEPENDENCY_UNAVAILABLE").contains(e.code()))throw e;return unknown(id,user,scheduled);}
        catch(RuntimeException e){return unknown(id,user,scheduled);}
        if(!id.equals(receipt.get("task_id")))return unknown(id,user,scheduled);
        var data=new LinkedHashMap<>(receipt);data.put("task_id",id);data.put("user_id",user);data.put("kind",request.kind);data.put("status","CREATED");
        data.put("inspection_items",items);data.put("recipient_count",recipients.size());data.put("recipients_masked",recipients.stream().map(RecipientValidator::mask).toList());
        data.put("recipient_policy",request.recipientPolicy);data.put("parameter_source","SKILL");data.put("mock","MOCK".equals(p.getMode()));if(scheduled)data.put("schedule",rule);
        return InspectionResult.of("OK",scheduled?"定时巡检任务已创建":"巡检任务已经创建",data);
    }
    private InspectionResult query(Map<String,Object> args,String user) {
        String id=text(args.get("task_id"),64,"任务ID");int wait=((Number)args.getOrDefault("wait_seconds",0)).intValue();
        if(wait!=0&&wait!=15)throw new InspectionException("INVALID_ARGUMENTS","wait_seconds只支持0或15");
        try{if(wait>0)sleeper.sleep(wait*1000L);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new InspectionException("WAIT_CANCELLED","本次等待已中断，后台任务不会因此取消");}
        var data=new LinkedHashMap<>(backend.query(id,user));data.put("queried_at",Instant.now().toString());data.put("wait_seconds",wait);data.put("user_id",user);data.put("mock","MOCK".equals(p.getMode()));
        return InspectionResult.of("OK","任务查询结果",data);
    }
    private InspectionResult unknown(String id,String user,boolean scheduled) {
        return InspectionResult.of("SUBMIT_UNKNOWN","提交结果待核实，请保留原用户和任务ID查询，不能自动重新创建",Map.of("task_id",id,"user_id",user,"kind",scheduled?"SCHEDULE":"RUN","status","SUBMIT_UNKNOWN","next_action",scheduled?"LIST_SCHEDULES":"QUERY_TASK","mock","MOCK".equals(p.getMode())));
    }
    private String text(Object value,int max,String label) {
        if(!(value instanceof String raw))throw new InspectionException("NEEDS_INPUT","请补充"+label);
        String text=raw.strip();if(text.isEmpty()||text.length()>max||text.chars().anyMatch(Character::isISOControl))throw new InspectionException("INVALID_ARGUMENTS",label+"为空、过长或含控制字符");return text;
    }
    private String taskId() {
        String uuid=UUID.randomUUID().toString();if("UUID_32".equals(p.getTaskIdFormat()))return uuid.replace("-","");
        try{String base36=new BigInteger(1,MessageDigest.getInstance("MD5").digest(uuid.getBytes(StandardCharsets.UTF_8))).toString(36);return ("0".repeat(Math.max(0,10-base36.length()))+base36).substring(0,10);}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
