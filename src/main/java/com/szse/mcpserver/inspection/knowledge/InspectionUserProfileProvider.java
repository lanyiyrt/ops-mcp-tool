package com.szse.mcpserver.inspection.knowledge;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.model.InspectionException;
import java.time.Instant;
import java.util.*;

public class InspectionUserProfileProvider {
    private final InspectionProperties p;private final KnowledgeWorkbookSource source;
    public InspectionUserProfileProvider(InspectionProperties p,KnowledgeWorkbookSource source){this.p=p;this.source=source;}
    public record Profile(String businessUserId,List<String> emails,Map<String,Object> source){}
    public Profile resolve(String user) {
        var s=p.getProfile();var material=source.read(s,"USER_PROFILE");
        var rows=WorkbookRows.read(material,s.getSheet(),List.of(s.getUserIdColumn(),s.getEmailsColumn()),List.of(s.getEnabledColumn()),p.getKnowledge().getMaxRows(),"USER_PROFILE");
        var matching=rows.stream().filter(r->user.equals(r.values().get(s.getUserIdColumn()).strip())).toList();
        if(matching.isEmpty())throw fail("USER_PROFILE_NOT_FOUND","用户知识库未找到当前业务账号的收件资料");
        List<String> chosen=null;int rowNumber=0,activeRows=0;
        for(var row:matching) {
            String enabled=row.values().getOrDefault(s.getEnabledColumn(),"true").strip().toLowerCase(Locale.ROOT);
            if(enabled.isBlank())enabled="true";
            if(!Set.of("true","false","1","0").contains(enabled))throw fail("USER_PROFILE_FORMAT_INVALID","enabled字段不合法");
            if(Set.of("false","0").contains(enabled))continue;
            var emails=parse(row.values().get(s.getEmailsColumn()),s.getMaxRecipients());
            activeRows++;
            if(chosen!=null && !new HashSet<>(chosen).equals(new HashSet<>(emails)))throw fail("USER_PROFILE_CONFLICT","当前账号存在冲突的启用邮箱记录，请管理员修复");
            chosen=emails;rowNumber=row.number();
        }
        if(chosen==null)throw fail("USER_PROFILE_DISABLED","用户知识库中的当前账号已停用");
        var ref=new LinkedHashMap<>(material.source());ref.put("row",rowNumber);ref.put("resolved_at",Instant.now().toString());
        if(activeRows>1){ref.put("warning_code","DUPLICATE_EQUIVALENT_PROFILE");ref.put("equivalent_rows",activeRows);}
        return new Profile(user,chosen,ref);
    }
    public static List<String> parse(String raw,int max) {
        return com.szse.mcpserver.inspection.model.RecipientValidator.parse(raw,max);
    }
    private static InspectionException fail(String c,String m){return new InspectionException(c,m);}
}
