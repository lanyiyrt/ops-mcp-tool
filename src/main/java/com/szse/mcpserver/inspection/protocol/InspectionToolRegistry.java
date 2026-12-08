package com.szse.mcpserver.inspection.protocol;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import com.szse.mcpserver.inspection.service.InspectionService;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import java.util.*;

/** Authenticated-only registry, intentionally not a general McpTool. */
@Component @ConditionalOnProperty(name="inspection.enabled",havingValue="true")
public class InspectionToolRegistry {
    private final Map<String,Map<String,Object>> definitions=new LinkedHashMap<>();private final InspectionService service;
    public InspectionToolRegistry(InspectionService service) {
        this.service=service;
        if(service.apiVersion()==4){v31();return;}
        if(service.apiVersion()==3){v3();return;}
        add("resolve_inspection_items","从智能运维-巡检模块Excel识别候选；问题是module_id，答案是后台执行值；大小写有歧义须追问",Map.of("query",str(16000),"limit",integer(1,100)),List.of("query"));
        add("list_inspection_items","分页读取真实模块目录；全部巡检必须取全并保持catalog_version一致；无静态18项回退",Map.of("keyword",str(16000),"cursor",str(16),"page_size",integer(1,100)),List.of());
        var common=new LinkedHashMap<String,Object>();common.put("request_id",str(80));common.put("module_ids",Map.of("type","array","items",str(256),"minItems",1,"maxItems",1000));common.put("catalog_version",str(64));
        add("start_inspection","完整参数立即提交模块巡检。request_id同次重试必须复用，重新执行用新编号。MCP自动查当前用户全部邮箱。Mock不实际执行或发信",common,List.of("request_id","module_ids","catalog_version"));
        var schedule=object(Map.of("type",enumeration("DAILY","WEEKLY","MONTHLY","INTERVAL","RAW_CRON"),"time",str(5),"days_of_week",Map.of("type","array","items",enumeration("MON","TUE","WED","THU","FRI","SAT","SUN"),"maxItems",7),"day",integer(1,28),"minutes",integer(1,60),"expression",str(256),"dialect",enumeration("SPRING_6")),List.of("type"));
        var plan=new LinkedHashMap<>(common);plan.put("schedule_spec",schedule);
        add("create_inspection_schedule","直接创建模块定时计划；保存答案数组及全部邮箱快照。Mock不自动按cron运行；不创建或维护对话草稿",plan,List.of("request_id","module_ids","catalog_version","schedule_spec"));
        add("list_inspection_tasks","查询本用户本助手最近1000条记录；state是提交状态，不等于执行完成",Map.of("kind",enumeration("SCHEDULE","RUN","ALL"),"status",str(32),"cursor",str(16),"page_size",integer(1,100)),List.of());
        add("get_inspection_task","task_id与request_id二选一；按原request_id核实超时结果；Mock执行每次查询推进一个阶段",Map.of("task_id",str(64),"request_id",str(80),"kind",enumeration("SCHEDULE","RUN","UNKNOWN")),List.of());
        add("get_inspection_report","读取本用户执行实例报告；计划本身没有报告；Mock数据为合成样例",Map.of("task_id",str(64),"format",enumeration("SUMMARY","HTML","JSON")),List.of("task_id"));
        add("trigger_mock_inspection_schedule","仅用户明确要求时模拟触发一次计划；继承原计划模块/邮箱快照，创建独立执行，不启动真实定时器",Map.of("request_id",str(80),"task_id",str(64)),List.of("request_id","task_id"));
    }
    private void v31() {
        var create=new LinkedHashMap<String,Object>();
        create.put("user_id",str(256));
        create.put("inspection_items",Map.of("type","array","items",str(512),"minItems",1,"maxItems",1000));
        create.put("recipient_emails",Map.of("type","array","items",str(254),"minItems",1,"maxItems",1000));
        add("start_inspection","创建立即巡检，只确认任务已创建。Skill先从知识库读取模块答案与全部邮箱，再显式传入业务user_id、inspection_items、recipient_emails；不自动取登录身份或读取知识库。成功后同一user_id/task_id每15秒查询一次，最多6次",create,List.of("user_id","inspection_items","recipient_emails"));
        var schedule=new LinkedHashMap<>(create);schedule.put("cron_expression",str(256));
        add("create_inspection_schedule","按传入业务参数写原定时表，由原调度器执行。"+service.scheduleDescription()+"。Skill补齐账号、模块答案、全部邮箱和cron后创建；计划创建不轮询",schedule,List.of("user_id","inspection_items","recipient_emails","cron_expression"));
        add("get_inspection_task","按传入业务user_id和task_id查询原后台，不读取知识库或用户映射。手工查询默认wait_seconds=0；创建后轮询设15，每轮最多6次；本工具单次只查询一次",Map.of("user_id",str(256),"task_id",str(64),"wait_seconds",Map.of("type","integer","minimum",0,"maximum",15,"enum",List.of(0,15))),List.of("user_id","task_id"));
        add("list_inspection_tasks","按传入业务user_id查询原表定时计划，包括MAAS旧计划，不代表全部立即巡检历史；按task_id升序分页，不读取用户邮箱",Map.of("user_id",str(256),"cursor",str(64),"page_size",integer(1,100)),List.of("user_id"));
    }
    private void v3() {
        if(service.catalogToolEnabled())add("list_inspection_items","分页读取智能运维-巡检模块原始Excel。问题用于识别，答案backend_value用于创建；全部必须取完各页。回执包含当前cron方言",Map.of("keyword",str(16000),"cursor",str(16),"page_size",integer(1,100)),List.of());
        var items=Map.<String,Object>of("inspection_items",Map.of("type","array","items",str(512),"minItems",1,"maxItems",1000));
        add("start_inspection","创建立即巡检任务，只确认已创建。当前用户和全部邮箱由服务端获取。成功后Skill每15秒查询原task_id，最多6次；不自动重复创建",items,List.of("inspection_items"));
        var schedule=new LinkedHashMap<>(items);schedule.put("cron_expression",str(256));
        add("create_inspection_schedule","参数齐全后直接写入原定时表，由原调度器执行。使用已配置cron方言；创建计划不轮询，不创建草稿",schedule,List.of("inspection_items","cron_expression"));
        add("list_inspection_tasks","查询当前业务用户在原定时表中的计划，包含MAAS旧计划；不代表立即巡检历史。按task_id升序分页",Map.of("cursor",str(64),"page_size",integer(1,100)),List.of());
        add("get_inspection_task","查询本人任务，含历史任务，不依赖本地台账。手工查询wait_seconds=0；立即创建后的Skill轮询设15，每轮最多6次；单次工具只查询一次",Map.of("task_id",str(64),"wait_seconds",Map.of("type","integer","minimum",0,"maximum",15,"enum",List.of(0,15))),List.of("task_id"));
    }
    private void add(String n,String d,Map<String,?> props,List<String> required){definitions.put(n,Map.of("name",n,"description",d,"inputSchema",object(props,required)));}
    public List<Map<String,Object>> definitions(){return List.copyOf(definitions.values());}
    public boolean contains(String name){return definitions.containsKey(name);}
    public InspectionResult execute(String name,Map<String,Object> args,InspectionInvocationContext c){if(!contains(name))throw new IllegalArgumentException();validate(args,(Map<String,Object>)definitions.get(name).get("inputSchema"));return service.execute(name,args,c);}
    private static Map<String,Object> str(int max){return Map.of("type","string","minLength",1,"maxLength",max);}
    private static Map<String,Object> integer(int min,int max){return Map.of("type","integer","minimum",min,"maximum",max);}
    private static Map<String,Object> enumeration(String... v){return Map.of("type","string","enum",List.of(v));}
    private static Map<String,Object> object(Map<String,?> props,List<String> req){return Map.of("type","object","properties",props,"required",req,"additionalProperties",false);}
    private static void validate(Object value,Map<String,Object> schema) {
        boolean valid=switch(schema.get("type").toString()){case "object"->value instanceof Map;case "array"->value instanceof List;case "string"->value instanceof String;case "integer"->value instanceof Number n&&Double.isFinite(n.doubleValue())&&n.doubleValue()==n.longValue();default->false;};
        if(!valid || schema.containsKey("enum")&&((List<?>)schema.get("enum")).stream().noneMatch(option->option instanceof Number a&&value instanceof Number b?Double.compare(a.doubleValue(),b.doubleValue())==0:Objects.equals(option,value)))invalid();
        if(value instanceof String s && (s.isBlank()||s.length()>((Number)schema.getOrDefault("maxLength",16000)).intValue()))invalid();
        if(value instanceof Number n&&(n.doubleValue()<((Number)schema.get("minimum")).doubleValue()||n.doubleValue()>((Number)schema.get("maximum")).doubleValue()))invalid();
        if(value instanceof Map<?,?> m){var props=(Map<String,Map<String,Object>>)schema.get("properties");if(!m.keySet().containsAll((List<?>)schema.get("required")))throw new InspectionException("NEEDS_INPUT","工具缺少必要参数，请补齐后再提交");if(!props.keySet().containsAll(m.keySet()))invalid();m.forEach((k,v)->validate(v,props.get(k)));}
        if(value instanceof List<?> list){if(list.size()>((Number)schema.getOrDefault("maxItems",1000)).intValue()||list.size()<((Number)schema.getOrDefault("minItems",0)).intValue())invalid();list.forEach(v->validate(v,(Map<String,Object>)schema.get("items")));}
    }
    private static void invalid(){throw new InspectionException("INVALID_ARGUMENTS","参数不符合当前巡检工具契约，请检查字段、类型和范围");}
}
