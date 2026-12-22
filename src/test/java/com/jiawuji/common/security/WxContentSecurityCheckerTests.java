package com.jiawuji.common.security;

import com.jiawuji.auth.infrastructure.UserRepository;
import com.jiawuji.common.error.BizException;
import com.jiawuji.common.error.ErrorCode;
import com.jiawuji.common.wx.WxAccessTokenProvider;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WxContentSecurityCheckerTests {
    private final WxAccessTokenProvider tokens = mock(WxAccessTokenProvider.class);
    private final ConcurrentLinkedQueue<String> replies = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> framing = new ConcurrentLinkedQueue<>();
    private final JsonMapper json = JsonMapper.builder().build();
    private HttpServer server;
    private WxContentSecurityChecker checker;

    @BeforeEach
    void setup() throws Exception {
        when(tokens.isConfigured()).thenReturn(true);
        when(tokens.getToken()).thenReturn("old", "new");
        var users = mock(UserRepository.class);
        when(users.findById(1L)).thenReturn(Optional.of(
                new UserRepository.UserRow(1, "test", "test", "", "ACTIVE")));
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try (exchange) {
                var headers = exchange.getRequestHeaders();
                byte[] body = exchange.getRequestBody().readAllBytes();
                framing.add(headers.getFirst("Content-Length") + "/" + body.length + "/"
                        + headers.getFirst("Transfer-Encoding") + "/" + json.readTree(body).get("content").asString());
                byte[] reply = replies.remove().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, reply.length);
                exchange.getResponseBody().write(reply);
            }
        });
        server.start();
        var factory = new JdkClientHttpRequestFactory();
        var builder = RestClient.builder().requestFactory((uri, method) -> factory.createRequest(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + uri.getRawPath()), method));
        checker = new WxContentSecurityChecker(tokens, builder, users, json);
    }

    @AfterEach
    void stop() {
        if (server != null) server.stop(0);
    }

    @Test
    void sendsFixedUtf8LengthAndRetriesExpiredTokenOnce() {
        replies.add("{\"errcode\":40001}");
        replies.add("{\"errcode\":0,\"result\":{\"suggest\":\"pass\"}}");
        checker.check("纸巾", 1);
        verify(tokens).evict();
        verify(tokens, times(2)).getToken();
        assertEquals(2, framing.size());
        for (String request : framing) {
            String[] parts = request.split("/");
            assertEquals(parts[1], parts[0]);
            assertEquals("null", parts[2]);
            assertEquals("纸巾", parts[3]);
        }
    }

    @Test
    void rejectsRiskAndReviewEvenWithSuccessfulTransport() {
        replies.add("{\"errcode\":0,\"result\":{\"suggest\":\"risky\",\"label\":100},\"trace_id\":\"test\"}");
        replies.add("{\"errcode\":0,\"result\":{\"suggest\":\"review\"}}");
        replies.add("{\"errcode\":87014}");
        for (var expected : new ErrorCode[]{ErrorCode.CONTENT_RISKY, ErrorCode.CONTENT_REVIEW, ErrorCode.CONTENT_RISKY}) {
            assertEquals(expected, assertThrows(BizException.class, () -> checker.check("测试", 1)).getErrorCode());
        }
    }
}
