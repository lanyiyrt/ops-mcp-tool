package com.szse.mcpserver.inspection.mock;
import com.szse.mcpserver.inspection.model.InspectionException;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import javax.sql.DataSource;
import java.util.function.Function;
public class MockJobRepository {
    private final JdbcTemplate jdbc;private final TransactionTemplate tx;private final ObjectMapper json;
    public MockJobRepository(DataSource source,ObjectMapper json){jdbc=new JdbcTemplate(source);tx=new TransactionTemplate(new DataSourceTransactionManager(source));this.json=json;}
    public void insert(MockJob j){jdbc.update("INSERT INTO ops_inspection_mock_job(job_id,kind,scope_id,subject,business_user_id,payload_json) VALUES(?,?,?,?,?,?)",j.id,j.kind,j.request.scopeId,j.request.subject,j.request.businessUserId,json.writeValueAsString(j));}
    public <T>T locked(String id,InspectionInvocationContext c,String business,Function<MockJob,T> action) {
        return tx.execute(s->{var rows=jdbc.query("SELECT payload_json FROM ops_inspection_mock_job WHERE job_id=? AND scope_id=? AND subject=? AND business_user_id=? FOR UPDATE",(rs,n)->json.readValue(rs.getString(1),MockJob.class),id,c.scopeId(),c.subject(),business);
            if(rows.isEmpty())throw new InspectionException("NOT_FOUND_OR_FORBIDDEN","任务不存在或无权访问");
            var job=rows.getFirst();if(job.request==null)throw new InspectionException("LEGACY_READ_ONLY","旧模拟记录仅保留历史，不自动转换为新模块执行");
            T result=action.apply(job);jdbc.update("UPDATE ops_inspection_mock_job SET payload_json=? WHERE job_id=?",json.writeValueAsString(job),id);return result;});
    }
}