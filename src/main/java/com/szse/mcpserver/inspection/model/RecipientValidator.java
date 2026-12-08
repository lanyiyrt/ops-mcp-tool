package com.szse.mcpserver.inspection.model;

import java.util.*;
import java.util.regex.Pattern;

/** Parameter validation only: never reads a knowledge base or resolves an identity. */
public final class RecipientValidator {
    private RecipientValidator(){}
    private static final Pattern EMAIL=Pattern.compile("[A-Za-z0-9.!#$%&'*+\\-=?^_`{|}~]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)+");
    public static List<String> parse(String raw,int max) {
        if(raw==null||raw.isBlank())throw fail("RECIPIENTS_MISSING","没有报告邮箱，未创建任务");
        if(raw.contains("\r")||raw.contains("\n"))throw fail("RECIPIENTS_INVALID","邮箱字段不允许换行或邮件头");
        var result=new LinkedHashSet<String>();
        for(String part:raw.split("[/,;，；]",-1)) {
            String email=part.strip();int at=email.lastIndexOf('@');
            if(email.length()>254||!EMAIL.matcher(email).matches()||email.startsWith(".")||email.substring(0,Math.max(0,at)).endsWith(".")||email.substring(0,Math.max(0,at)).contains(".."))
                throw fail("RECIPIENTS_INVALID","包含无效邮箱，请修复全部地址后再创建");
            result.add(email.substring(0,at+1)+email.substring(at+1).toLowerCase(Locale.ROOT));
        }
        if(max<1||result.size()>max)throw fail("RECIPIENT_LIMIT_EXCEEDED","收件人数超过配置上限");return List.copyOf(result);
    }
    public static List<String> validate(List<String> values,int max) {
        if(values==null||values.isEmpty())throw fail("RECIPIENTS_MISSING","没有报告邮箱，未创建任务");
        var result=new LinkedHashSet<String>();
        for(String value:values) {
            if(value==null)throw fail("RECIPIENTS_INVALID","邮箱数组不能包含空值");
            var one=parse(value,max);
            if(one.size()!=1||value.matches(".*[/,;，；].*"))throw fail("RECIPIENTS_INVALID","recipient_emails的每个元素必须是一个邮箱");
            result.add(one.getFirst());
        }
        if(max<1||result.size()>max)throw fail("RECIPIENT_LIMIT_EXCEEDED","收件人数超过配置上限");return List.copyOf(result);
    }
    public static String mask(String email){int at=email.indexOf('@');return at>0?email.substring(0,1)+"***"+email.substring(at):"***";}
    private static InspectionException fail(String code,String message){return new InspectionException(code,message);}
}
