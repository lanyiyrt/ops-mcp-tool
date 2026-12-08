package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.mock.InspectionAdmin;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
class InspectionMigrationTest {
    @TempDir Path root;
    @Test void importsIntoSeparateEmptyDatabaseAndDoesNotRewriteLegacyOwnershipOrSource()throws Exception {
        Path old=root.resolve("old");String sourceUrl="jdbc:h2:file:"+old;
        try(var c=DriverManager.getConnection(sourceUrl,"sa","");var s=c.createStatement()) {
            s.execute("CREATE TABLE ops_inspection_submission(draft_id VARCHAR,state VARCHAR,workspace_id VARCHAR,business_user_id VARCHAR,task_id VARCHAR,kind VARCHAR,created_at BIGINT,receipt_json CLOB)");
            s.execute("CREATE TABLE ops_inspection_mock_job(job_id VARCHAR,workspace_id VARCHAR,business_user_id VARCHAR,payload_json CLOB)");
            s.execute("INSERT INTO ops_inspection_submission VALUES('d','SUBMITTED','1','old-user','abc123','SCHEDULE',1,'{}')");
            s.execute("INSERT INTO ops_inspection_mock_job VALUES('abc123','1','old-user','{\"stage\":\"MOCK_CREATED\",\"recipient\":\"old@example.invalid\",\"items\":[{\"id\":\"acs-connect\",\"name\":\"old ACS\"}]}')");
        }
        byte[] before=Files.readAllBytes(root.resolve("old.mv.db"));var p=new Properties();String targetUrl="jdbc:h2:file:"+root.resolve("new");
        p.setProperty("inspection.mode","MOCK");p.setProperty("inspection.jdbc-url",targetUrl);p.setProperty("inspection.scope-id","inspection-local");p.setProperty("inspection.subjects[0].subject","42");p.setProperty("inspection.subjects[0].business-user-id","new-user");p.setProperty("inspection.mock-artifact-root",root.resolve("new-artifacts").toString());Path config=root.resolve("target.properties");try(var out=Files.newOutputStream(config)){p.store(out,"");}
        assertThat(InspectionAdmin.migrate(old,config,"1","old-user","42")).isEqualTo(1);assertThat(Files.readAllBytes(root.resolve("old.mv.db"))).isEqualTo(before);
        try(var c=DriverManager.getConnection(targetUrl,"sa","");var s=c.createStatement();var rs=s.executeQuery("SELECT * FROM ops_inspection_submission")){assertThat(rs.next()).isTrue();assertThat(rs.getString("task_id")).isEqualTo("abc123");assertThat(rs.getString("request_id")).isEqualTo("legacy-abc123");assertThat(rs.getString("origin")).isEqualTo("LEGACY_V1");assertThat(rs.getString("request_json")).contains("old-user","LEGACY_CONFIG");}
        assertThatThrownBy(()->InspectionAdmin.migrate(old,config,"1","old-user","42")).hasMessageContaining("empty");
    }
}