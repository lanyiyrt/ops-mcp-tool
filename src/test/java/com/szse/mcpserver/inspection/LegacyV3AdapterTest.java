package com.szse.mcpserver.inspection;

import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.LegacyInspectionBackend;
import com.szse.mcpserver.inspection.model.*;
import com.szse.mcpserver.inspection.security.InspectionInvocationContext;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.HttpClient;
import java.util.*;
import java.util.concurrent.atomic.*;
import static org.assertj.core.api.Assertions.*;

class LegacyV3AdapterTest {
    final ObjectMapper json=new ObjectMapper();HttpServer server;InspectionProperties p;LegacyInspectionBackend backend;
    final AtomicReference<Map<String,Object>> response=new AtomicReference<>(),received=new AtomicReference<>();final AtomicInteger calls=new AtomicInteger();
    @BeforeEach void setup()throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{try{calls.incrementAndGet();received.set(json.readValue(e.getRequestBody().readAllBytes(),Map.class));byte[] bytes=json.writeValueAsBytes(response.get());e.sendResponseHeaders(200,bytes.length);e.getResponseBody().write(bytes);}finally{e.close();}});server.start();
        p=new InspectionProperties();p.setApiVersion(3);p.setMode("LIVE");var l=p.getLegacy();l.setContractVerified(true);l.setMultiRecipientVerified(true);l.setQuerySupportsClientId(true);l.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());l.setSuccessField("code");l.setSuccessValue("0");l.setTaskStatusField("status");l.setRecipientField("send_mail");l.setTaskOwnerField("data.user_id");
        l.setResultFields(Map.of("result","data.result","summary","data.summary","report_url","data.report_url","delivery_status","data.delivery_status"));
        backend=new LegacyInspectionBackend(p,null,json,HttpClient.newHttpClient());response.set(Map.of("code",0,"status","ACCEPTED","task_id","old-task","data",Map.of("user_id","y00588523")));
    }
    @AfterEach void stop(){server.stop(0);}
    @Test void creationPassesExactAnswerAllEmailsAndOnlyAcknowledgesCreated() {
        var r=new InspectionRequest();r.kind="RUN";r.businessUserId="y00588523";r.inspectionItems=List.of("SUBDB数据库");r.recipientEmails=List.of("xx@example.invalid","yyy@example.invalid");
        assertThat(backend.startRun("old-task",r)).containsEntry("status","CREATED").containsEntry("backend_status","ACCEPTED");
        assertThat(received.get()).containsEntry("user_id","y00588523").containsEntry("inspection_items",r.inspectionItems).containsEntry("send_mail",r.recipientEmails);
    }
    @Test void historicalResultPreservesConfiguredFieldsAndEmptyResultsAreTerminal() {
        response.set(Map.of("code",0,"task_id","old-task","status","COMPLETED","data",Map.of("user_id","y00588523","summary","已完成","result",List.of(),"report_url","https://reports.example.invalid/old-task","secret","do-not-return")));
        var result=backend.query("old-task",new InspectionInvocationContext("42","inspection-local"),"y00588523");
        assertThat(result).containsEntry("terminal",true).containsEntry("has_result",true).containsEntry("summary","已完成").containsEntry("result",List.of()).containsEntry("delivery_verification","UNAVAILABLE").doesNotContainKey("secret").doesNotContainKey("data");
    }
    @Test void ownerMismatchIsRejectedAndUnverifiedOwnershipFailsBeforeNetworking() {
        assertThatThrownBy(()->backend.query("old-task",new InspectionInvocationContext("43","inspection-local"),"other")).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("NOT_FOUND_OR_FORBIDDEN"));
        p.getLegacy().setTaskOwnerField("");int before=calls.get();assertThatThrownBy(()->backend.query("old-task",new InspectionInvocationContext("42","inspection-local"),"y00588523")).hasMessageContaining("隔离");assertThat(calls.get()).isEqualTo(before);
    }
    @Test void unknownStateNeverBecomesCompletionOrMailSuccess() {
        response.set(Map.of("code",0,"task_id","old-task","status","NEW_UNRECOGNIZED","data",Map.of("user_id","y00588523")));
        assertThat(backend.query("old-task",new InspectionInvocationContext("42","inspection-local"),"y00588523")).containsEntry("execution_state","UNKNOWN").containsEntry("terminal",false).doesNotContainKey("delivery_status");
    }
    @Test void changedBackendIdIsNotAcknowledgedAsOurTask() {
        var r=new InspectionRequest();r.businessUserId="y00588523";r.inspectionItems=List.of("Redis");r.recipientEmails=List.of("x@example.invalid");
        assertThatThrownBy(()->backend.startRun("different-id",r)).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("SUBMIT_UNKNOWN"));
    }
    @Test void explicitBusinessRejectionIsDistinguishedFromUnknownSubmission() {
        response.set(Map.of("code",99));var r=new InspectionRequest();r.businessUserId="y00588523";r.inspectionItems=List.of("Redis");r.recipientEmails=List.of("x@example.invalid");
        assertThatThrownBy(()->backend.startRun("old-task",r)).isInstanceOfSatisfying(InspectionException.class,e->assertThat(e.code()).isEqualTo("BACKEND_REJECTED"));
    }
}
