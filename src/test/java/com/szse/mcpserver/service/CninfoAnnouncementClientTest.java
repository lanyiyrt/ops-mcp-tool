package com.szse.mcpserver.service;

import com.szse.mcpserver.config.CninfoProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class CninfoAnnouncementClientTest {

    @Test
    void resolvesConfiguredRelativeAndAbsoluteUrls() {
        CninfoProperties properties = new CninfoProperties();
        properties.setBaseUrl("https://cninfo.example.com/");
        CninfoAnnouncementClient client = client(properties);

        assertThat(client.resolveUrl("custom/token"))
            .isEqualTo("https://cninfo.example.com/custom/token");
        assertThat(client.resolveUrl("/custom/search"))
            .isEqualTo("https://cninfo.example.com/custom/search");
        assertThat(client.resolveUrl("https://gateway.example.com/search"))
            .isEqualTo("https://gateway.example.com/search");
    }

    @Test
    void dynamicallySkipsOrUsesTokenAccordingToConfiguration() throws IOException {
        AtomicInteger tokenRequests = new AtomicInteger();
        List<RequestCapture> searchRequests = new ArrayList<>();
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            tokenRequests.incrementAndGet();
            respondJson(exchange, "{\"access_token\":\"token-value\",\"expires_in\":3600}");
        });
        server.createContext("/search", exchange -> {
            searchRequests.add(new RequestCapture(exchange.getRequestHeaders()
                .getFirst("Content-Type"), new String(exchange.getRequestBody().readAllBytes(),
                StandardCharsets.UTF_8)));
            respondJson(exchange, "{\"records\":[]}");
        });
        server.start();

        try {
            CninfoProperties properties = new CninfoProperties();
            properties.setBaseUrl("http://" + server.getAddress().getHostString() + ":"
                + server.getAddress().getPort());
            properties.setTokenPath("/token");
            properties.setSearchPath("/search");
            CninfoAnnouncementClient client = client(properties);

            properties.setTokenEnabled(false);
            client.searchRegulatoryLetters(Map.of("question", "监管函"));
            assertThat(tokenRequests).hasValue(0);

            properties.setTokenEnabled(true);
            client.searchRegulatoryLetters(Map.of("question", "监管函"));

            assertThat(tokenRequests).hasValue(1);
            assertThat(searchRequests).hasSize(2);
            assertThat(searchRequests.get(0).contentType())
                .isEqualTo("application/json; charset=UTF-8");
            assertThat(searchRequests.get(0).body())
                .isEqualTo("{\"question\":\"监管函\",\"sourceType\":16}");
            assertThat(searchRequests.get(1).contentType())
                .isEqualTo("application/x-www-form-urlencoded; charset=UTF-8");
            assertThat(searchRequests.get(1).body()).contains("access_token=token-value");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void supportsTokenlessResultResponse() throws IOException {
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/search", exchange -> respondJson(exchange, """
            {
              "status": 200,
              "taskId": "task-1",
              "message": "",
              "result": [
                {
                  "fileId": "file-1",
                  "content": "第一段内容",
                  "fileName": "关于某公司的监管函",
                  "announcementDate": "2026-08-01",
                  "secName": "某公司",
                  "secCode": "000001",
                  "companyName": "某公司股份有限公司",
                  "blockIdList": ["block-1"],
                  "pdfUrl": "http://static.example.com/notice.pdf?token=a&part=1",
                  "announcementType": "监管函"
                },
                {
                  "fileId": "file-1",
                  "content": "第二段内容",
                  "fileName": "关于某公司的监管函",
                  "announcementDate": "2026-08-01",
                  "secName": "某公司",
                  "secCode": "000001",
                  "companyName": "某公司股份有限公司",
                  "blockIdList": ["block-2"],
                  "pdfUrl": "http://static.example.com/notice.pdf?token=a&part=1",
                  "announcementType": "监管函"
                }
              ]
            }
            """));
        server.start();

        try {
            CninfoProperties properties = tokenlessProperties(server);
            CninfoAnnouncementClient client = client(properties);

            String result = client.searchRegulatoryLetters(Map.of("question", "监管函"));

            List<Map<String, Object>> items = parseResults(result);
            assertThat(items).hasSize(1);
            Map<String, Object> item = items.getFirst();
            assertThat(item).hasSize(8)
                .containsEntry("fileName", "关于某公司的监管函")
                .containsEntry("secCode", "000001")
                .containsEntry("secName", "某公司")
                .containsEntry("announcementDate", "2026-08-01")
                .containsEntry("fileId", "file-1")
                .containsEntry("contents", List.of("第一段内容", "第二段内容"))
                .containsEntry("pdfUrl", "http://lawqa.sscctest.com/lawqa/document-preview"
                    + "?url=http://static.example.com/notice.pdf?token%3Da%26part%3D1"
                    + "&title=%E5%85%B3%E4%BA%8E%E6%9F%90%E5%85%AC%E5%8F%B8%E7%9A%84"
                    + "%E7%9B%91%E7%AE%A1%E5%87%BD&type=1")
                .containsEntry("announcementType", "监管函");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void handlesTokenlessEmptyAndFailureResponses() throws IOException {
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/empty", exchange -> respondJson(exchange,
            "{\"status\":200,\"taskId\":\"task-1\",\"message\":\"\",\"result\":null}"));
        server.createContext("/failure", exchange -> respondJson(exchange,
            "{\"status\":400,\"taskId\":\"task-2\",\"message\":\"参数错误\",\"result\":null}"));
        server.start();

        try {
            CninfoProperties properties = tokenlessProperties(server);
            CninfoAnnouncementClient client = client(properties);

            properties.setSearchPath("/empty");
            assertThat(client.searchRegulatoryLetters(Map.of("question", "监管函")))
                .isEqualTo("[]");

            properties.setSearchPath("/failure");
            assertThat(client.searchRegulatoryLetters(Map.of("question", "监管函")))
                .isEqualTo("公告库检索失败：参数错误");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void supportsTokenEnabledRecordsResponseAndInternalError() throws IOException {
        AtomicInteger tokenRequests = new AtomicInteger();
        HttpServer server = HttpServer.create(
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", exchange -> {
            tokenRequests.incrementAndGet();
            respondJson(exchange, "{\"access_token\":\"token-value\",\"expires_in\":3600}");
        });
        server.createContext("/success", exchange -> respondJson(exchange, """
            {
              "total": 1,
              "records": [
                {
                  "fileName": "关于某公司的监管函",
                  "secName": "某公司",
                  "secCode": "000001",
                  "announcementDate": "2026-08-01",
                  "content": "监管函正文",
                  "fileId": "file-1",
                  "pdfUrl": "https://static.example.com/notice.pdf",
                  "announcementType": "监管函"
                }
              ],
              "resultmsg": "success",
              "count": 1,
              "resultCode": 200
            }
            """));
        server.createContext("/failure", exchange -> respondJson(exchange, """
            {
              "total": 1,
              "records": [
                {
                  "status": 500,
                  "message": "服务器返回错误，请稍后重试"
                }
              ],
              "resultmsg": "success",
              "count": 1,
              "resultCode": 200
            }
            """));
        server.start();

        try {
            CninfoProperties properties = new CninfoProperties();
            properties.setBaseUrl("http://" + server.getAddress().getHostString() + ":"
                + server.getAddress().getPort());
            properties.setTokenPath("/token");
            properties.setTokenEnabled(true);
            properties.setDocumentPreviewUrl("https://preview.example.com/document");
            CninfoAnnouncementClient client = client(properties);

            properties.setSearchPath("/success");
            String result = client.searchRegulatoryLetters(Map.of("question", "监管函"));
            Map<String, Object> item = parseResults(result).getFirst();
            assertThat(item)
                .containsEntry("fileName", "关于某公司的监管函")
                .containsEntry("announcementDate", "2026-08-01")
                .containsEntry("contents", List.of("监管函正文"))
                .containsEntry("pdfUrl", "https://preview.example.com/document"
                    + "?url=https://static.example.com/notice.pdf"
                    + "&title=%E5%85%B3%E4%BA%8E%E6%9F%90%E5%85%AC%E5%8F%B8%E7%9A%84"
                    + "%E7%9B%91%E7%AE%A1%E5%87%BD&type=1")
                .containsEntry("announcementType", "监管函");

            properties.setSearchPath("/failure");
            assertThat(client.searchRegulatoryLetters(Map.of("question", "监管函")))
                .isEqualTo("公告库检索失败：服务器返回错误，请稍后重试");
            assertThat(tokenRequests).hasValue(1);
        } finally {
            server.stop(0);
        }
    }

    private static CninfoProperties tokenlessProperties(HttpServer server) {
        CninfoProperties properties = new CninfoProperties();
        properties.setBaseUrl("http://" + server.getAddress().getHostString() + ":"
            + server.getAddress().getPort());
        properties.setSearchPath("/search");
        properties.setTokenEnabled(false);
        return properties;
    }

    private static List<Map<String, Object>> parseResults(String json) throws IOException {
        return JsonMapper.builder().build().readValue(json, new TypeReference<>() {
        });
    }

    private static CninfoAnnouncementClient client(CninfoProperties properties) {
        return new CninfoAnnouncementClient(properties, JsonMapper.builder().build(),
            HttpClient.newHttpClient());
    }

    private record RequestCapture(String contentType, String body) {
    }

    private static void respondJson(HttpExchange exchange, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
}
