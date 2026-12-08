package com.szse.mcpserver.inspection.mock;
import com.szse.mcpserver.inspection.model.InspectionRequest;
import com.szse.mcpserver.inspection.knowledge.InspectionUserProfileProvider;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import tools.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Offline administration only. Never starts Spring or contacts a real inspection service. */
public final class InspectionAdmin {
    private static final ObjectMapper JSON=new ObjectMapper();
    public static void main(String[] args)throws Exception {
        if(args.length==3 && "fixture".equals(args[0])){fixture(Path.of(args[1]),args[2]);return;}
        if(args.length==6 && "migrate".equals(args[0])){System.out.println("Migrated legacy submissions: "+migrate(Path.of(args[1]),Path.of(args[2]),args[3],args[4],args[5]));return;}
        throw new IllegalArgumentException("fixture <new-xlsx> <business-user> OR migrate <old-db-base> <new-config> <source-workspace> <source-business-user> <target-subject>");
    }
    public static void fixture(Path output,String businessUser)throws Exception {
        if(Files.exists(output))throw new IllegalArgumentException("Refusing to overwrite existing user workbook");
        Files.createDirectories(output.toAbsolutePath().getParent());
        try(var w=new XSSFWorkbook()){var s=w.createSheet("users");String[][] rows={{"user_id","emails","enabled"},{businessUser,"xx@example.invalid/yyy@example.invalid","true"},{"other-demo","other@example.invalid","true"}};
            for(int i=0;i<rows.length;i++){var r=s.createRow(i);for(int j=0;j<rows[i].length;j++)r.createCell(j).setCellValue(rows[i][j]);}try(var out=Files.newOutputStream(output,StandardOpenOption.CREATE_NEW)){w.write(out);}}
        System.out.println("Created synthetic user workbook (no real email): "+output.toAbsolutePath());
    }
    public static int migrate(Path oldBase,Path targetConfig,String workspace,String oldBusiness,String subject)throws Exception {
        var props=new Properties();try(var in=Files.newInputStream(targetConfig)){props.load(in);}
        if(!"MOCK".equals(props.getProperty("inspection.mode")))throw new IllegalArgumentException("Migration target must be MOCK");
        String url=props.getProperty("inspection.jdbc-url","");if(!url.startsWith("jdbc:h2:file:"))throw new IllegalArgumentException("Target must be a separate H2 file");
        String sourceBase=oldBase.toAbsolutePath().normalize().toString().replace('\\','/');
        if(url.substring("jdbc:h2:file:".length()).split(";")[0].equalsIgnoreCase(sourceBase))throw new IllegalArgumentException("Source and target must be different databases");
        String business=null;for(int i=0;i<10000;i++){String prefix="inspection.subjects["+i+"]";if(subject.equals(props.getProperty(prefix+".subject"))){if(business!=null)throw new IllegalArgumentException("Ambiguous target mapping");business=props.getProperty(prefix+".business-user-id");}}
        if(business==null)throw new IllegalArgumentException("Target subject mapping is missing");
        String scope=props.getProperty("inspection.scope-id","inspection-local");
        try(var source=DriverManager.getConnection("jdbc:h2:file:"+sourceBase+";IFEXISTS=TRUE;ACCESS_MODE_DATA=r","sa","");var target=DriverManager.getConnection(url,props.getProperty("inspection.jdbc-username","sa"),props.getProperty("inspection.jdbc-password",""))) {
            ScriptUtils.executeSqlScript(target,new ClassPathResource("inspection/db/h2-mock.sql"));
            try(var st=target.createStatement();var rs=st.executeQuery("SELECT COUNT(*) FROM ops_inspection_submission")){rs.next();if(rs.getInt(1)!=0)throw new IllegalArgumentException("Target must be empty; existing records will not be overwritten");}
            target.setAutoCommit(false);int count=0;
            try(var select=source.prepareStatement("SELECT * FROM ops_inspection_submission WHERE workspace_id=? AND business_user_id=?")) {
                select.setString(1,workspace);select.setString(2,oldBusiness);
                try(var rs=select.executeQuery()){while(rs.next()) {
                    String id=rs.getString("task_id");if(!id.matches("[A-Za-z0-9_-]{1,64}"))throw new IllegalArgumentException("Invalid legacy task id");
                    var request=new InspectionRequest();request.scopeId=scope;request.subject=subject;request.businessUserId=business;request.kind=rs.getString("kind");request.profileSource=Map.of("provider","LEGACY_CONFIG","original_business_user",oldBusiness);request.recipientPolicy="SCHEDULE".equals(request.kind)?"PLAN_CREATION_SNAPSHOT":"TASK_CREATION_SNAPSHOT";
                    MockJob job=null;
                    try(var q=source.prepareStatement("SELECT payload_json FROM ops_inspection_mock_job WHERE job_id=? AND workspace_id=? AND business_user_id=?")){q.setString(1,id);q.setString(2,workspace);q.setString(3,oldBusiness);try(var jobs=q.executeQuery()){if(jobs.next())job=legacyJob(id,JSON.readValue(jobs.getString(1),Map.class),request);}}
                    if(job!=null){try(var ins=target.prepareStatement("INSERT INTO ops_inspection_mock_job(job_id,kind,scope_id,subject,business_user_id,payload_json) VALUES(?,?,?,?,?,?)")){ins.setString(1,id);ins.setString(2,request.kind);ins.setString(3,scope);ins.setString(4,subject);ins.setString(5,business);ins.setString(6,JSON.writeValueAsString(job));ins.executeUpdate();}
                        Path oldArtifacts=oldBase.toAbsolutePath().getParent().resolve("artifacts");Path newArtifacts=Path.of(props.getProperty("inspection.mock-artifact-root"));copyReports(oldArtifacts,newArtifacts,id);}
                    try(var ins=target.prepareStatement("INSERT INTO ops_inspection_submission(submission_id,scope_id,subject,business_user_id,request_id,task_id,kind,operation,parent_task_id,request_hash,request_json,state,receipt_json,origin,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                        Object[] v={UUID.randomUUID().toString(),scope,subject,business,"legacy-"+id,id,request.kind,"LEGACY_IMPORT",job==null?null:job.parentPlanId,null,JSON.writeValueAsString(request),rs.getString("state"),rs.getString("receipt_json"),"LEGACY_V1",rs.getLong("created_at"),System.currentTimeMillis()};for(int i=0;i<v.length;i++)ins.setObject(i+1,v[i]);ins.executeUpdate();}
                    count++;
                }}
                target.commit();return count;
            }catch(Exception e){target.rollback();throw e;}
        }
    }
    @SuppressWarnings("unchecked") private static MockJob legacyJob(String id,Map<String,Object> old,InspectionRequest r) {
        var j=new MockJob();j.id=id;j.kind=r.kind;j.request=r;j.legacyReadOnly=true;j.parentPlanId=(String)old.get("parentPlanId");j.createdAt=(String)old.get("createdAt");j.stage=Objects.toString(old.get("stage"),"LEGACY_UNKNOWN");j.reportReady=Boolean.TRUE.equals(old.get("reportReady"));
        j.results=(List<Map<String,Object>>)old.getOrDefault("results",new ArrayList<>());j.artifacts=(List<Map<String,Object>>)old.getOrDefault("artifacts",new ArrayList<>());j.analysis=(Map<String,Object>)old.getOrDefault("analysis",new LinkedHashMap<>());
        String email=Objects.toString(old.get("recipient"),"");if(!email.isBlank())try{r.recipientEmails=InspectionUserProfileProvider.parse(email,20);}catch(RuntimeException ignored){}
        if("MOCK_COMPLETED".equals(j.stage))for(String recipient:r.recipientEmails)j.deliveryResults.add(Map.of("recipient",com.szse.mcpserver.inspection.gateway.MockInspectionBackend.mask(recipient),"status","MOCK_SENT","real_email_sent",false));
        r.schedule=(Map<String,Object>)old.getOrDefault("schedule",new LinkedHashMap<>());
        for(Object x:(List<?>)old.getOrDefault("items",List.of()))if(x instanceof Map<?,?> m){String key=Objects.toString(m.get("id")),name=Objects.toString(m.get("name"),key);r.moduleIds.add(key);r.inspectionItems.add(name);r.modules.add(Map.of("module_id",key,"name",name,"backend_value",name,"source",Map.of("provider","LEGACY_V1")));}
        return j;
    }
    private static void copyReports(Path oldRoot,Path newRoot,String id)throws Exception {
        Path src=oldRoot.resolve(id);if(!Files.exists(src))return;
        if(Files.isSymbolicLink(src)||!src.toRealPath().startsWith(oldRoot.toRealPath()))throw new IllegalArgumentException("Unsafe legacy report path");
        Path dest=newRoot.toAbsolutePath().normalize().resolve(id);Files.createDirectories(dest);
        for(String name:List.of("report.html","result.json","manifest.json","report.tar.gz")){Path from=src.resolve(name),to=dest.resolve(name);if(!Files.exists(from))continue;if(Files.isSymbolicLink(from))throw new IllegalArgumentException("Symlink report rejected");if(Files.exists(to)){if(Files.mismatch(from,to)!=-1)throw new IllegalArgumentException("Target report differs");}else Files.copy(from,to);}
    }
}
