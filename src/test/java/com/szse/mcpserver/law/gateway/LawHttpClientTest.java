package com.szse.mcpserver.law.gateway;

import com.sun.net.httpserver.HttpServer;
import com.szse.mcpserver.config.LawKnowledgeProperties;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LawHttpClientTest {
  @Test
  void appliesPerRequestTimeoutAndAbortsSlowResponse() throws Exception {
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/slow", exchange -> {
      try {
        byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, body.length);
        Thread.sleep(1_000);
        exchange.getResponseBody().write(body);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        exchange.close();
      }
    });
    server.start();
    try {
      LawHttpClient http = httpClient(new LawKnowledgeProperties());
      String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/slow";

      assertThatThrownBy(() -> http.postOnce(url, Map.of(), Map.of(),
          Duration.ofMillis(100)))
          .isInstanceOf(LawHttpClient.DownstreamTimeoutException.class)
          .hasMessageContaining("调用超时");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void downloadsBinaryResponseWithoutTextConversion() throws Exception {
    byte[] expected = new byte[]{0, 1, 2, 127, (byte) 128, (byte) 255};
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/file", exchange -> {
      exchange.getResponseHeaders().set("Content-Type", "application/pdf");
      exchange.sendResponseHeaders(200, expected.length);
      exchange.getResponseBody().write(expected);
      exchange.close();
    });
    server.start();
    try {
      LawHttpClient http = httpClient(new LawKnowledgeProperties());

      byte[] actual = http.getBytes(
          "http://127.0.0.1:" + server.getAddress().getPort() + "/file", Map.of());

      assertThat(Arrays.equals(actual, expected)).isTrue();
    } finally {
      server.stop(0);
    }
  }

  @Test
  void opensBinaryResponseAsStreamAndPreservesStatusAndHeaders() throws Exception {
    byte[] expected = new byte[]{0, 1, 2, 127, (byte) 128, (byte) 255};
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/file", exchange -> {
      assertThat(exchange.getRequestHeaders().getFirst("Range")).isEqualTo("bytes=0-5");
      exchange.getResponseHeaders().set("Content-Type", "application/pdf");
      exchange.getResponseHeaders().set("Content-Range", "bytes 0-5/6");
      exchange.sendResponseHeaders(206, expected.length);
      exchange.getResponseBody().write(expected);
      exchange.close();
    });
    server.start();
    try {
      LawHttpClient http = httpClient(new LawKnowledgeProperties());

      try (LawHttpClient.DownloadResponse response = http.getStream(
          "http://127.0.0.1:" + server.getAddress().getPort() + "/file",
          Map.of("Range", "bytes=0-5"))) {
        assertThat(response.statusCode()).isEqualTo(206);
        assertThat(response.headers().get("content-type")).containsExactly("application/pdf");
        assertThat(response.headers().get("content-range")).containsExactly("bytes 0-5/6");
        assertThat(response.body().readAllBytes()).containsExactly(expected);
      }
    } finally {
      server.stop(0);
    }
  }

  @Test
  void returnsClientErrorWithoutRetryingSoItCanBePassedThrough() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    byte[] error = "{\"error_code\":\"KOS.00050001\"}"
        .getBytes(StandardCharsets.UTF_8);
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/missing", exchange -> {
      calls.incrementAndGet();
      exchange.getResponseHeaders().set("Content-Type", "application/json");
      exchange.sendResponseHeaders(404, error.length);
      exchange.getResponseBody().write(error);
      exchange.close();
    });
    server.start();
    try {
      LawKnowledgeProperties properties = new LawKnowledgeProperties();
      properties.setRetryCount(3);
      LawHttpClient http = httpClient(properties);

      try (LawHttpClient.DownloadResponse response = http.getStream(
          "http://127.0.0.1:" + server.getAddress().getPort() + "/missing", Map.of())) {
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body().readAllBytes()).containsExactly(error);
      }
      assertThat(calls).hasValue(1);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void retriesTransientDownloadStatusAndReturnsRecoveredStream() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    byte[] expected = "recovered".getBytes(StandardCharsets.UTF_8);
    HttpServer server = HttpServer.create(new InetSocketAddress(0), 0);
    server.createContext("/transient", exchange -> {
      int call = calls.incrementAndGet();
      byte[] body = call == 1 ? "unavailable".getBytes(StandardCharsets.UTF_8) : expected;
      exchange.sendResponseHeaders(call == 1 ? 503 : 200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    });
    server.start();
    try {
      LawKnowledgeProperties properties = new LawKnowledgeProperties();
      properties.setRetryCount(3);
      LawHttpClient http = httpClient(properties);

      try (LawHttpClient.DownloadResponse response = http.getStream(
          "http://127.0.0.1:" + server.getAddress().getPort() + "/transient", Map.of())) {
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body().readAllBytes()).containsExactly(expected);
      }
      assertThat(calls).hasValue(2);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void insecureTlsIsScopedToConfiguredLakeSearchBaseUrl() {
    LawKnowledgeProperties properties = new LawKnowledgeProperties();
    properties.getLakeSearch().setBaseUrl("https://10.132.70.149:20026/LakeSearch/SearchServer/12");
    properties.getLakeSearch().setInsecureSkipTlsVerify(true);
    LawHttpClient http = httpClient(properties);

    assertThat(http.isInsecureLakeSearchRequest(
        "https://10.132.70.149:20026/LakeSearch/SearchServer/12/v1/search"))
        .isTrue();
    assertThat(http.isInsecureLakeSearchRequest(
        "https://10.132.70.149:20026/another-service/v1/search"))
        .isFalse();
    assertThat(http.isInsecureLakeSearchRequest(
        "https://another-host:20026/LakeSearch/SearchServer/12/v1/search"))
        .isFalse();
  }

  @Test
  void lakeHeadersCanUseKnowledgeBaseSpecificCredentials() {
    LawKnowledgeProperties properties = new LawKnowledgeProperties();
    properties.getLakeSearch().setUsername("law-user");
    properties.getLakeSearch().setPassword("law-password");
    LawHttpClient http = httpClient(properties);

    Map<String, String> journalHeaders =
        http.lakeHeaders("journal-user", "journal-password");

    String expected = Base64.getEncoder().encodeToString(
        "journal-user:journal-password".getBytes(StandardCharsets.UTF_8));
    assertThat(journalHeaders).containsEntry("Authorization", "Basic " + expected);
    assertThat(http.lakeHeaders().get("Authorization"))
        .isNotEqualTo(journalHeaders.get("Authorization"));
  }

  private static LawHttpClient httpClient(LawKnowledgeProperties properties) {
    HttpClient transport = HttpClient.newBuilder()
        .connectTimeout(properties.connectTimeout())
        .build();
    return new LawHttpClient(properties, JsonMapper.builder().build(), transport);
  }
}
