package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.knowledge.*;
import com.szse.mcpserver.inspection.config.InspectionProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;
class KnowledgeWorkbookTest {
    @TempDir Path root;
    @Test void realWikiProtocolUsesPinnedKnowledgeBaseRawIdAndReadCredentials()throws Exception {
        var h=new InspectionServiceTest.Harness(root);byte[] workbook=Files.readAllBytes(Path.of(h.p.getModules().getLocalPath()));var count=new AtomicInteger();
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/v1/wiki/knowledge-bases/17",e->{try{
            assertThat(e.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer wiki-test");assertThat(e.getRequestHeaders().getFirst("X-Workspace-Id")).isEqualTo("1");
            byte[] data=switch(e.getRequestURI().getPath()){case "/api/v1/wiki/knowledge-bases/17"->h.json.writeValueAsBytes(Map.of("data",Map.of("id",17,"name","智能运维-巡检模块")));case "/api/v1/wiki/knowledge-bases/17/raw"->h.json.writeValueAsBytes(Map.of("data",List.of(Map.of("id",19,"kbId",17))));case "/api/v1/wiki/knowledge-bases/17/raw/19/download"->{count.incrementAndGet();yield workbook;}default->new byte[0];};
            e.sendResponseHeaders(data.length==0?404:200,data.length);e.getResponseBody().write(data);
        }finally{e.close();}});server.start();
        try {
            h.p.getKnowledge().setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());h.p.getKnowledge().setAuthorization("Bearer wiki-test");h.p.getKnowledge().setWorkspaceId("1");var s=h.p.getModules();s.setProvider("MATECLAW_WIKI_EXCEL");s.setKbId("17");s.setRawId("19");s.setKbName("智能运维-巡检模块");
            assertThat(h.catalog.read(h.p.getSubjects().getFirst()).modules()).hasSize(60);assertThat(count.get()).isEqualTo(1);
            s.setRawId("20");assertThatThrownBy(()->h.catalog.read(h.p.getSubjects().getFirst())).hasMessageContaining("不可读取");assertThat(count.get()).isEqualTo(1);
            s.setRawId("19");s.setKbName("wrong");assertThatThrownBy(()->h.catalog.read(h.p.getSubjects().getFirst())).hasMessageContaining("不可读取");
            s.setKbName("智能运维-巡检模块");s.setBaseUrl(h.p.getKnowledge().getBaseUrl());s.setWorkspaceId("1");s.setAuthorization("Bearer wiki-test");
            h.p.getKnowledge().setBaseUrl("http://127.0.0.1:1");h.p.getKnowledge().setAuthorization("");h.p.getKnowledge().setWorkspaceId("");
            assertThat(h.catalog.read(h.p.getSubjects().getFirst()).modules()).hasSize(60);assertThat(count.get()).isEqualTo(2);
        }finally{server.stop(0);}
    }
    @Test void redirectIsNotFollowedAndSourceFailureDoesNotFallBack()throws Exception {
        var h=new InspectionServiceTest.Harness(root);var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);var redirected=new AtomicInteger();
        server.createContext("/api/",e->{e.getResponseHeaders().add("Location","/leak");e.sendResponseHeaders(302,-1);e.close();});server.createContext("/leak",e->{redirected.incrementAndGet();e.sendResponseHeaders(200,-1);e.close();});server.start();
        try{h.p.getKnowledge().setBaseUrl("http://127.0.0.1:"+server.getAddress().getPort());h.p.getKnowledge().setAuthorization("Bearer test");h.p.getKnowledge().setWorkspaceId("1");h.p.getModules().setProvider("MATECLAW_WIKI_EXCEL");h.p.getModules().setKbId("1");h.p.getModules().setRawId("2");assertThatThrownBy(()->h.catalog.read(h.p.getSubjects().getFirst())).hasMessageContaining("不可读取");assertThat(redirected.get()).isZero();}finally{server.stop(0);}
    }
    @Test void emailNormalizationLimitsAndInjectionAreValidatedAsWholeSet() {
        assertThat(InspectionUserProfileProvider.parse(" a@EXAMPLE.COM / a@example.com；b@example.com ",20)).containsExactly("a@example.com","b@example.com");
        for(String invalid:List.of("a@example.com/","a@example.com/not-email","a@example.com\r\nBcc:evil@example.com","a..b@example.com","mailto:a@example.com"))assertThatThrownBy(()->InspectionUserProfileProvider.parse(invalid,20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(()->InspectionUserProfileProvider.parse("a@example.com/b@example.com",1)).hasMessageContaining("上限");
    }
    @Test void typedReaderRejectsFormulaAndNumericUserCells()throws Exception {
        Path p=root.resolve("formula.xlsx");try(var w=new org.apache.poi.xssf.usermodel.XSSFWorkbook()){var s=w.createSheet("users");s.createRow(0).createCell(0).setCellValue("user_id");s.getRow(0).createCell(1).setCellValue("emails");s.createRow(1).createCell(0).setCellValue(588523);s.getRow(1).createCell(1).setCellFormula("\"a@example.com\"");try(var out=Files.newOutputStream(p)){w.write(out);}}
        var m=new KnowledgeWorkbookSource.Material(Files.readAllBytes(p),"sha",Map.of());assertThatThrownBy(()->WorkbookRows.read(m,"users",List.of("user_id","emails"),List.of(),100,"USER_PROFILE")).hasMessageContaining("公式或数字");
    }
}
