package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.szse.mcpserver.inspection.gateway.LegacyInspectionBackend;
import com.szse.mcpserver.inspection.model.InspectionRequest;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.HttpClient;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.assertj.core.api.Assertions.*;
class LegacyModuleAdapterTest {
    @Test void verifiedAdapterTransmitsAnswerValuesUserAndEveryRecipient()throws Exception {
        var json=new ObjectMapper();var received=new AtomicReference<Map>();var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/system_inspection",e->{try{received.set(json.readValue(e.getRequestBody().readAllBytes(),Map.class));byte[] body=json.writeValueAsBytes(Map.of("code",0,"status","ACCEPTED"));e.sendResponseHeaders(200,body.length);e.getResponseBody().write(body);}finally{e.close();}});server.start();
        try {
            var p=new InspectionProperties();p.setApiVersion(2);var l=p.getLegacy();l.setContractVerified(true);l.setMultiRecipientVerified(true);l.setQuerySupportsClientId(true);l.setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());l.setRecipientField("recipient_emails");l.setSuccessField("code");l.setSuccessValue("0");l.setTaskStatusField("status");
            var adapter=new LegacyInspectionBackend(p,null,json,HttpClient.newHttpClient());var r=new InspectionRequest();r.kind="RUN";r.businessUserId="y00588523";r.inspectionItems=List.of("SUBDB数据库","Redis");r.recipientEmails=List.of("xx@example.invalid","yyy@example.invalid");
            assertThat(adapter.startRun("task1",r).get("status")).isEqualTo("ACCEPTED");assertThat(received.get().get("user_id")).isEqualTo("y00588523");assertThat(received.get().get("inspection_items")).isEqualTo(r.inspectionItems);assertThat(received.get().get("recipient_emails")).isEqualTo(r.recipientEmails);
            r.kind="SCHEDULE";assertThatThrownBy(()->adapter.validate(r)).hasMessageContaining("尚未验证");
        }finally{server.stop(0);}
    }
    @Test void unverifiedLiveAdapterFailsClosedBeforeNetworking() {assertThatThrownBy(()->new LegacyInspectionBackend(new InspectionProperties(),null,new ObjectMapper(),HttpClient.newHttpClient())).hasMessageContaining("verified");}
}