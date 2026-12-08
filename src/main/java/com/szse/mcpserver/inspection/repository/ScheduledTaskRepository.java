package com.szse.mcpserver.inspection.repository;

import com.szse.mcpserver.inspection.gateway.MockInspectionBackend;
import com.szse.mcpserver.inspection.model.InspectionException;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.util.*;

/** Two fixed original-table operations, not a general SQL execution service. */
public class ScheduledTaskRepository {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final String recipientColumn;
    public ScheduledTaskRepository(DataSource source,ObjectMapper json,String recipientColumn) {
        if(!recipientColumn.matches("[A-Za-z_][A-Za-z0-9_]*"))throw new IllegalArgumentException("Invalid configured recipient column");
        this.jdbc=new JdbcTemplate(source);this.json=json;this.recipientColumn=recipientColumn;
    }
    public void insert(String id,String user,List<String> items,String cron,String status,Object recipients) {
        Object encoded=recipients instanceof List<?>?json.writeValueAsString(recipients):recipients;
        int changed=jdbc.update("INSERT INTO t_scheduled_task(task_id,user_id,inspection_items,cron_expression,status,"+recipientColumn+") VALUES(?,?,?,?,?,?)",id,user,json.writeValueAsString(items),cron,status,encoded);
        if(changed!=1)throw new IllegalStateException("Scheduled task insert was not confirmed");
    }
    public Map<String,Object> list(String user,String cursor,int pageSize) {
        if(pageSize<1||pageSize>100||cursor.length()>64)throw new InspectionException("INVALID_ARGUMENTS","无效分页参数");
        String sql="SELECT task_id,user_id,inspection_items,cron_expression,status,"+recipientColumn+" FROM t_scheduled_task WHERE user_id=?"+(cursor.isEmpty()?"":" AND task_id>?")+" ORDER BY task_id ASC";
        var rows=jdbc.query(connection->{
            var statement=connection.prepareStatement(sql);statement.setString(1,user);if(!cursor.isEmpty())statement.setString(2,cursor);
            // JDBC limit avoids assuming a particular GaussDB LIMIT/OFFSET dialect.
            statement.setMaxRows(pageSize+1);return statement;
        },(rs,n)->{
            var row=new LinkedHashMap<String,Object>();
            for(String col:List.of("task_id","user_id","inspection_items","cron_expression","status"))row.put(col,Objects.toString(rs.getString(col),""));
            String emails=rs.getString(recipientColumn);var recipients=decode(emails);
            row.put("recipient_count",recipients.size());row.put("recipients_masked",recipients.stream().map(MockInspectionBackend::mask).toList());
            return row;
        });
        boolean more=rows.size()>pageSize;var visible=rows.subList(0,Math.min(pageSize,rows.size()));
        return Map.of("items",visible,"next_cursor",more?visible.getLast().get("task_id"):"","history_scope","ORIGINAL_SCHEDULED_TASKS","sort","task_id ASC");
    }
    private List<String> decode(String value) {
        if(value==null||value.isBlank())return List.of();
        if(value.stripLeading().startsWith("["))try {
            var values=json.readValue(value,List.class);return values.stream().filter(String.class::isInstance).map(Object::toString).distinct().toList();
        }catch(RuntimeException ignored){return List.of();}
        return Arrays.stream(value.split("[/,;，；]")).map(String::strip).filter(s->!s.isEmpty()).distinct().toList();
    }
}
