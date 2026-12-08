package com.szse.mcpserver.inspection;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.LegacyInspectionBackend;
import com.szse.mcpserver.inspection.service.InspectionService;
import com.szse.mcpserver.inspection.protocol.InspectionToolRegistry;
import com.sun.net.httpserver.HttpServer;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.HttpClient;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;

/** Tests LIVE adapter semantics against local HTTP/H2 substitutes, never a production service. */
class LegacyV31AdapterTest {
    final ObjectMapper json=new ObjectMapper();HttpServer server;InspectionToolRegistry tools;JdbcTemplate jdbc;
    final AtomicReference<Map<String,Object>> received=new AtomicReference<>();
    @BeforeEach void setup()throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{try{
            var input=json.readValue(e.getRequestBody().readAllBytes(),Map.class);received.set(input);
            boolean query=e.getRequestURI().getPath().endsWith("_query");
            var response=new LinkedHashMap<String,Object>();response.put("code",0);response.put("task_id",input.get("task_id"));response.put("status",query?"COMPLETED":"ACCEPTED");
            if(query){response.put("summary","后端已有摘要");response.put("result",List.of());}
            byte[] body=json.writeValueAsBytes(response);e.sendResponseHeaders(200,body.length);e.getResponseBody().write(body);
        }finally{e.close();}});server.start();
        var p=new InspectionProperties();p.setMode("LIVE");var l=p.getLegacy();l.setContractVerified(true);l.setMultiRecipientVerified(true);l.setQuerySupportsClientId(true);l.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());l.setRecipientField("send_mail");l.setRecipientEncoding("DELIMITED");l.setRecipientSeparator("/");l.setSuccessField("code");l.setSuccessValue("0");l.setTaskStatusField("status");l.setScheduleContractVerified(true);l.setCronDialect("UNIX_5");l.setScheduleInitialStatus("ENABLED");l.setScheduleRecipientColumn("send_mail");
        var db=new JdbcDataSource();db.setURL("jdbc:h2:mem:"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1");jdbc=new JdbcTemplate(db);new ResourceDatabasePopulator(new ClassPathResource("inspection/db/h2-mock-v3.sql")).execute(db);
        tools=new InspectionToolRegistry(new InspectionService(p,new LegacyInspectionBackend(p,db,json,HttpClient.newHttpClient())));
    }
    @AfterEach void close(){server.stop(0);}
    Map<String,Object> args(){return new LinkedHashMap<>(Map.of("user_id","y00588523","inspection_items",List.of("SUBDB数据库"),"recipient_emails",List.of("xx@example.invalid","yyy@example.invalid")));}
    @Test void explicitSkillValuesReachOriginalHttpAndHistoricalQueryNeedsNoIdentityMapping() {
        var created=tools.execute("start_inspection",args(),null);assertThat(created.data()).containsEntry("status","CREATED");
        assertThat(received.get()).containsEntry("user_id","y00588523").containsEntry("inspection_items",List.of("SUBDB数据库")).containsEntry("send_mail","xx@example.invalid/yyy@example.invalid");
        var result=tools.execute("get_inspection_task",Map.of("user_id","y00588523","task_id","maas-historical-id"),null);
        assertThat(received.get()).containsEntry("task_id","maas-historical-id").containsEntry("user_id","y00588523");
        assertThat(result.data()).containsEntry("summary","后端已有摘要").containsEntry("result",List.of()).containsEntry("terminal",true).containsEntry("delivery_verification","UNAVAILABLE");
    }
    @Test void originalTableInsertAndListUsePassedAccountEmailsAndConfiguredCron() {
        var input=args();input.put("cron_expression","0 9 * * *");var result=tools.execute("create_inspection_schedule",input,null);
        var row=jdbc.queryForMap("SELECT user_id,inspection_items,cron_expression,send_mail FROM t_scheduled_task WHERE task_id=?",result.data().get("task_id"));
        assertThat(row).containsEntry("user_id","y00588523").containsEntry("cron_expression","0 9 * * *").containsEntry("send_mail","xx@example.invalid/yyy@example.invalid");
        assertThat((List<?>)tools.execute("list_inspection_tasks",Map.of("user_id","y00588523"),null).data().get("items")).hasSize(1);
        assertThat((List<?>)tools.execute("list_inspection_tasks",Map.of("user_id","other"),null).data().get("items")).isEmpty();
    }
}
