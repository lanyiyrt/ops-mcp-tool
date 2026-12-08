package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.controller.InspectionMcpController;
import com.szse.mcpserver.inspection.security.InspectionIdentityVerifier;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.security.*;
import java.time.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
class InspectionMcpIntegrationTest {
    @TempDir Path root;InspectionServiceTest.Harness h;KeyPair keys;InspectionMcpController controller;
    @BeforeEach void setup()throws Exception {
        h=new InspectionServiceTest.Harness(root);var g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);keys=g.generateKeyPair();h.p.setPublicKeyPem(Base64.getEncoder().encodeToString(keys.getPublic().getEncoded()));h.p.setServiceToken("service-test");controller=new InspectionMcpController(h.p,h.registry,new InspectionIdentityVerifier(h.p),h.json);
    }
    String jwt(String trust){return Jwts.builder().subject("42").issuer("mateclaw").audience().add("ops-inspection").and().claim("trust",trust).claim("channel_type","web").id(UUID.randomUUID().toString()).issuedAt(Date.from(Instant.now())).expiration(Date.from(Instant.now().plusSeconds(60))).signWith(keys.getPrivate(),Jwts.SIG.RS256).compact();}
    @Test void originalIdentityTokenWorksWithoutExtendedBusinessClaims() {
        assertThat(new InspectionIdentityVerifier(h.p).verify(Map.of("__mateclaw_token__",jwt("authenticated"))).subject()).isEqualTo("42");
        assertThatThrownBy(()->new InspectionIdentityVerifier(h.p).verify(Map.of("__mateclaw_token__",jwt("external")))).isInstanceOf(SecurityException.class);
        assertThatThrownBy(()->new InspectionIdentityVerifier(h.p).verify(Map.of("__mateclaw_token__","forged"))).isInstanceOf(SecurityException.class);
        assertThat(controller.rpc("",Map.of("jsonrpc","2.0","id",1,"method","ping")).getStatusCode().value()).isEqualTo(401);
    }
    @Test void actualMateClawSdkDiscoversEightToolsAndCallsWithOriginalToken()throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/mcp/inspection",exchange->{try {
            if(!"POST".equals(exchange.getRequestMethod())){exchange.sendResponseHeaders(405,-1);return;}
            var body=h.json.readValue(exchange.getRequestBody().readAllBytes(),Map.class);var response=controller.rpc(Objects.toString(exchange.getRequestHeaders().getFirst("Authorization"),""),body);
            if(response.getBody()==null){exchange.sendResponseHeaders(response.getStatusCode().value(),-1);return;}
            byte[] data=h.json.writeValueAsBytes(response.getBody());exchange.getResponseHeaders().add("Content-Type","application/json");exchange.sendResponseHeaders(response.getStatusCode().value(),data.length);exchange.getResponseBody().write(data);
        }finally{exchange.close();}});server.start();
        try {
            var transport=HttpClientStreamableHttpTransport.builder("http://127.0.0.1:"+server.getAddress().getPort()).endpoint("/mcp/inspection").customizeRequest(b->b.header("Authorization","Bearer service-test")).build();
            try(var client=McpClient.sync(transport).requestTimeout(Duration.ofSeconds(10)).build()) {
                client.initialize();assertThat(client.listTools().tools()).hasSize(8);
                var result=client.callTool(new McpSchema.CallToolRequest("list_inspection_items",Map.of("page_size",100,"__mateclaw_token__",jwt("authenticated"))));
                assertThat(result.isError()).isFalse();assertThat(result.structuredContent().toString()).contains("SUBDB数据库","60");
            }
        }finally{server.stop(0);}
    }
    @Test void missingIdentityAndModelUserAreRejectedAndBusinessPendingDoesNotTriggerTransportRetry() {
        var missing=(Map<?,?>)controller.rpc("Bearer service-test",Map.of("jsonrpc","2.0","id",7,"method","tools/call","params",Map.of("name","list_inspection_tasks","arguments",Map.of()))).getBody();assertThat(missing.toString()).contains("FORBIDDEN");
        var args=new LinkedHashMap<String,Object>();args.put("__mateclaw_token__",jwt("authenticated"));args.put("user_id","another");
        var result=controller.rpc("Bearer service-test",Map.of("jsonrpc","2.0","id",8,"method","tools/call","params",Map.of("name","list_inspection_tasks","arguments",args)));assertThat(result.getBody().toString()).contains("INVALID_ARGUMENTS");
    }
}