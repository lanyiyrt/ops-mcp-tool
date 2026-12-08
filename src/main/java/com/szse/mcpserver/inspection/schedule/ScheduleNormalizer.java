package com.szse.mcpserver.inspection.schedule;

import com.szse.mcpserver.inspection.model.InspectionException;
import org.springframework.scheduling.support.CronExpression;
import java.time.*;
import java.util.*;

/** Explicit Spring-six-field subset. Other dialects are not silently treated as equivalent. */
public class ScheduleNormalizer {
    /** Preserve the configured dialect; never silently write a converted expression. */
    public Map<String,Object> validateExpression(String expression,String dialect,String timezone) {
        try {ZoneId.of(timezone);}catch(Exception e){throw new InspectionException("INVALID_SCHEDULE","无效时区");}
        String value=expression.strip().replaceAll("\\s+"," ");
        if("SPRING_6".equals(dialect))return normalize(Map.of("type","RAW_CRON","expression",value,"dialect",dialect),timezone);
        if(!"UNIX_5".equals(dialect))throw new InspectionException("CAPABILITY_NOT_AVAILABLE","请先确认并配置原调度器cron方言，当前支持SPRING_6或UNIX_5");
        String namesRemoved=value.toUpperCase(Locale.ROOT).replaceAll("JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC|MON|TUE|WED|THU|FRI|SAT|SUN","1");
        if(value.split(" ").length!=5||!value.matches("[0-9A-Za-z*,/ \\-]+")||namesRemoved.matches(".*[A-Z].*")||!CronExpression.isValidExpression("0 "+value))
            throw new InspectionException("INVALID_SCHEDULE","无效或不支持的UNIX五字段cron");
        // Spring only checks field ranges here; UNIX DOM/DOW semantics belong to the original scheduler.
        return Map.of("expression",value,"dialect",dialect,"timezone",timezone,"description",value);
    }
    public Map<String, Object> normalize(Map<String, Object> spec, String timezone) {
        if (spec.isEmpty()) return Map.of();
        String type = Objects.toString(spec.get("type"), "");
        ZoneId zone;
        try { zone = ZoneId.of(timezone); }
        catch (Exception e) { throw new InspectionException("INVALID_SCHEDULE", "无效时区"); }
        String cron;
        String description;
        if ("RAW_CRON".equals(type)) {
            if (!"SPRING_6".equals(spec.get("dialect"))) unsupported();
            cron = Objects.toString(spec.get("expression"), "");
            description = cron;
        } else {
            if ("ONCE".equals(type)) return unsupported();
            if ("INTERVAL".equals(type)) {
                int minutes = number(spec.get("minutes"));
                if (minutes < 1 || minutes > 60 || 60 % minutes != 0) return unsupported();
                cron = "0 */" + minutes + " * * * *";
                description = "每 " + minutes + " 分钟";
            } else {
                LocalTime time;
                try {
                    String value = Objects.toString(spec.get("time"), "");
                    if (!value.matches("[0-2][0-9]:[0-5][0-9]")) throw new IllegalArgumentException();
                    time = LocalTime.parse(value);
                } catch (Exception e) { throw new InspectionException("INVALID_SCHEDULE", "请提供明确的 HH:mm 时间"); }
                String prefix = "0 " + time.getMinute() + " " + time.getHour() + " ";
                switch (type) {
                    case "DAILY" -> { cron = prefix + "* * *"; description = "每天 " + time; }
                    case "WEEKLY" -> {
                        if (!(spec.get("days_of_week") instanceof List<?> days) || days.isEmpty()
                                || days.stream().anyMatch(d -> !Set.of("MON","TUE","WED","THU","FRI","SAT","SUN").contains(d))) {
                            throw new InspectionException("INVALID_SCHEDULE", "请提供明确的星期范围");
                        }
                        cron = prefix + "* * " + String.join(",", days.stream().map(Object::toString).distinct().toList());
                        description = String.join("、", days.stream().map(Object::toString).toList()) + " " + time + "（不含节假日历修正）";
                    }
                    case "MONTHLY" -> {
                        int day = number(spec.get("day"));
                        if (day < 1 || day > 28) return unsupported();
                        cron = prefix + day + " * *"; description = "每月 " + day + " 日 " + time;
                    }
                    default -> { return unsupported(); }
                }
            }
        }
        if (!CronExpression.isValidExpression(cron)) throw new InspectionException("INVALID_SCHEDULE", "无效的 Spring 六字段 cron");
        var expression = CronExpression.parse(cron);
        var next = ZonedDateTime.now(zone);
        List<String> times = new ArrayList<>();
        for (int i=0; i<3; i++) {
            next = expression.next(next);
            if (next == null) throw new InspectionException("INVALID_SCHEDULE", "该规则没有后续执行时间");
            times.add(next.toString());
        }
        return Map.of("expression", cron, "dialect", "SPRING_6", "timezone", zone.toString(),
                "description", description, "next_runs", times, "spec", spec);
    }
    private static int number(Object value) {
        if (!(value instanceof Number n) || n.doubleValue() != n.intValue()) return -1;
        return n.intValue();
    }
    private static <T> T unsupported() { throw new InspectionException("CAPABILITY_NOT_AVAILABLE", "此时间规则尚未支持，请选择明确的每日、每周或受支持的周期"); }
}
