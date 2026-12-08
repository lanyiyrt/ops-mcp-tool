package com.szse.mcpserver.inspection.repository;
import com.szse.mcpserver.inspection.model.InspectionRequest;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.util.*;
import java.util.function.Supplier;

@Repository @ConditionalOnProperty(name="inspection.enabled",havingValue="true")
@ConditionalOnExpression("'${inspection.api-version:4}' == '2'")
public class JdbcInspectionStore implements InspectionStore {
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final ObjectMapper json;
    public JdbcInspectionStore(@Qualifier("inspectionDataSource")DataSource source,ObjectMapper json){jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));this.json=json;}
    public <T>T transaction(Supplier<T> action){return tx.execute(s->action.get());}
    public Map<String,Object> byRequest(InspectionInvocationContext c,String id){return one("SELECT * FROM ops_inspection_submission WHERE scope_id=? AND subject=? AND request_id=?",c.scopeId(),c.subject(),id);}
    public Map<String,Object> task(InspectionInvocationContext c,String id){return one("SELECT * FROM ops_inspection_submission WHERE scope_id=? AND subject=? AND task_id=?",c.scopeId(),c.subject(),id);}
    public List<Map<String,Object>> tasks(InspectionInvocationContext c){return jdbc.query("SELECT * FROM ops_inspection_submission WHERE scope_id=? AND subject=? ORDER BY created_at DESC,task_id DESC LIMIT 1000",(rs,n)->row(rs),c.scopeId(),c.subject());}
    private Map<String,Object> one(String sql,Object...args){var rows=jdbc.query(sql,(rs,n)->row(rs),args);return rows.isEmpty()?Map.of():rows.getFirst();}
    private Map<String,Object> row(java.sql.ResultSet rs)throws java.sql.SQLException {
        var m=new LinkedHashMap<String,Object>();for(String col:List.of("submission_id","scope_id","subject","business_user_id","request_id","task_id","kind","operation","parent_task_id","request_hash","state","origin"))m.put(col,rs.getString(col));
        m.put("snapshot",json.readValue(rs.getString("request_json"),InspectionRequest.class));m.put("receipt",json.readValue(rs.getString("receipt_json"),Map.class));m.put("created_at",rs.getLong("created_at"));m.put("updated_at",rs.getLong("updated_at"));return m;
    }
    public void reserve(InspectionInvocationContext c,String requestId,String hash,String taskId,String operation,InspectionRequest snapshot) {
        long now=System.currentTimeMillis();
        jdbc.update("INSERT INTO ops_inspection_submission(submission_id,scope_id,subject,business_user_id,request_id,task_id,kind,operation,parent_task_id,request_hash,request_json,state,receipt_json,origin,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID().toString(),c.scopeId(),c.subject(),snapshot.businessUserId,requestId,taskId,snapshot.kind,operation,snapshot.parentTaskId,hash,json.writeValueAsString(snapshot),"SUBMITTING","{}","NATIVE_V2",now,now);
    }
    public void finish(String taskId,String state,Map<String,Object> receipt) {
        jdbc.update("UPDATE ops_inspection_submission SET state=?,receipt_json=?,updated_at=? WHERE task_id=? AND (state<>'SUBMITTED' OR ?='SUBMITTED')",state,json.writeValueAsString(receipt),System.currentTimeMillis(),taskId,state);
    }
}
