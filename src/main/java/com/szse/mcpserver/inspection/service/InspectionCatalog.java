package com.szse.mcpserver.inspection.service;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.model.InspectionException;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import java.util.*;

public class InspectionCatalog {
    private final InspectionProperties p;private final KnowledgeWorkbookSource source;
    private final Map<String,List<Module>> cache=new LinkedHashMap<>();
    public InspectionCatalog(InspectionProperties p,KnowledgeWorkbookSource source){this.p=p;this.source=source;}
    public record Module(String id,String name,String backendValue,Map<String,Object> source) {
        public Map<String,Object> view(){return Map.of("module_id",id,"name",name,"backend_value",backendValue,"source",source);}
    }
    public record Catalog(String version,List<Module> modules){}
    public Catalog read(InspectionProperties.Subject user) {
        var s=p.getModules();var m=source.read(s,"MODULE");List<Module> modules;
        String cacheKey=m.version()+":"+s.getSheet()+":"+s.getKeyColumn()+":"+s.getBackendValueColumn()+":"+m.source();
        synchronized(cache){modules=cache.get(cacheKey);}
        if(modules==null) {
            var rows=WorkbookRows.read(m,s.getSheet(),List.of(s.getKeyColumn(),s.getBackendValueColumn()),List.of(),p.getKnowledge().getMaxRows(),"MODULE_SOURCE");
            var parsed=new ArrayList<Module>();var ids=new HashSet<String>();
            for(var row:rows) {
                String id=row.values().get(s.getKeyColumn()).strip(),value=row.values().get(s.getBackendValueColumn()).strip();
                if(id.isBlank() || value.isBlank() || id.length()>256 || value.length()>512 || id.chars().anyMatch(Character::isISOControl) || value.chars().anyMatch(Character::isISOControl))
                    throw new InspectionException("MODULE_SOURCE_FORMAT_INVALID","模块问题/答案为空、超长或含控制字符");
                if(!ids.add(id))throw new InspectionException("MODULE_CONFLICT","模块问题列存在重复标识，请修复知识库");
                var ref=new LinkedHashMap<>(m.source());ref.put("row",row.number());parsed.add(new Module(id,value,value,ref));
            }
            if(parsed.isEmpty())throw new InspectionException("MODULE_SOURCE_FORMAT_INVALID","模块知识库没有有效记录");
            modules=List.copyOf(parsed);synchronized(cache){if(cache.size()>=8)cache.remove(cache.keySet().iterator().next());cache.put(cacheKey,modules);}
        }
        var allowed=user.getAllowedModuleIds();
        var visible=modules.stream().filter(x->allowed.isEmpty() || allowed.contains(x.id())).toList();
        String version=InspectionInvocationContext.digest(m.version()+":"+String.join("|",visible.stream().map(Module::id).sorted().toList()));
        return new Catalog(version,visible);
    }
    public Map<String,Object> list(InspectionProperties.Subject user,Map<String,Object> args,boolean resolve) {
        var catalog=read(user);String query=Objects.toString(args.get(resolve?"query":"keyword"),"").strip();
        List<Module> found=catalog.modules();
        if(!query.isEmpty()) {
            var exact=found.stream().filter(x->x.id().equals(query)||x.name().equals(query)).toList();
            if(!exact.isEmpty())found=exact;
            else {String q=query.toLowerCase(Locale.ROOT);found=found.stream().filter(x->x.id().toLowerCase(Locale.ROOT).contains(q)||x.name().toLowerCase(Locale.ROOT).contains(q)).toList();}
        }
        int offset=number(args.get("cursor"),0),limit=number(args.get(resolve?"limit":"page_size"),20);
        if(offset<0 || offset>found.size() || limit<1 || limit>100)throw new IllegalArgumentException("Invalid pagination");
        int end=Math.min(found.size(),offset+limit);var result=new LinkedHashMap<String,Object>();
        result.put("items",found.subList(offset,end).stream().map(Module::view).toList());result.put("total",found.size());
        result.put("catalog_version",catalog.version());result.put("next_cursor",end<found.size()?Integer.toString(end):"");
        result.put("match_status",found.isEmpty()?"NOT_SUPPORTED":found.size()>1&&resolve?"AMBIGUOUS":"MATCHED");
        result.put("environment",p.getMode());result.put("timezone",p.getTimezone());result.put("module_granularity","BACKEND_MODULE");
        result.put("execution_verified",!"MOCK".equals(p.getMode())&&p.getLegacy().isContractVerified());
        return result;
    }
    public List<Module> select(InspectionProperties.Subject user,List<String> ids,String version) {
        var c=read(user);if(!c.version().equals(version))throw new InspectionException("CATALOG_CHANGED","模块目录或权限已变化，请刷新候选后重试");
        if(ids.isEmpty() || ids.size()>1000 || new HashSet<>(ids).size()!=ids.size())throw new InspectionException("INVALID_ARGUMENTS","请选择1—1000个不重复模块");
        var result=new ArrayList<Module>();
        for(String id:ids)result.add(c.modules().stream().filter(x->x.id().equals(id)).findFirst().orElseThrow(()->new InspectionException("MODULE_NOT_SUPPORTED","模块不存在或无权使用，请按目录选择")));
        return result;
    }
    /** V3 accepts exact ANSWER values; no model-supplied catalogue version or IDs. */
    public List<Module> selectAnswers(InspectionProperties.Subject user,List<String> answers) {
        if(answers==null||answers.isEmpty()||answers.size()>1000||new HashSet<>(answers).size()!=answers.size())
            throw new InspectionException("INVALID_ARGUMENTS","请选择1—1000个不重复的模块答案");
        var current=read(user);var result=new ArrayList<Module>();
        for(String answer:answers) {
            var matches=current.modules().stream().filter(m->m.backendValue().equals(answer)).toList();
            if(matches.isEmpty())throw new InspectionException("MODULE_NOT_SUPPORTED","模块答案不存在、已变化或无权使用，请重新查询知识库");
            result.add(matches.getFirst());
        }
        return result;
    }
    private static int number(Object n,int fallback){return n==null?fallback:Integer.parseInt(n.toString());}
}
