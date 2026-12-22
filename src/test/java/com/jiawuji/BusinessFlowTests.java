package com.jiawuji;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("dev")
@EnabledIfEnvironmentVariable(named = "DB_NAME", matches = "jiawuji_test(_[a-zA-Z0-9]+)?")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.address=127.0.0.1", "jiawuji.family.member-limit=2"})
class BusinessFlowTests {
    private static final HttpClient CLIENT = HttpClient.newHttpClient();
    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Value("${local.server.port}") int port;
    @Autowired JdbcTemplate jdbc;
    private String token;

    @BeforeEach
    void login() throws Exception {
        token = newToken();
    }

    private String newToken() throws Exception {
        return ok(send("", "auth/login", "{\"code\":\"" + UUID.randomUUID() + "\"}", key()))
                .get("token").asString();
    }

    private String key() {
        return UUID.randomUUID().toString();
    }

    private JsonNode send(String bearer, String path, String body, String key) throws Exception {
        return send(bearer, body == null ? "GET" : "POST", path, body, key);
    }

    private JsonNode send(String bearer, String method, String path, String body, String key) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/v1/" + path))
                .timeout(java.time.Duration.ofSeconds(10)).header("Content-Type", "application/json");
        if (!bearer.isEmpty()) request.header("Authorization", "Bearer " + bearer);
        if (key != null) request.header("Idempotency-Key", key);
        request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofString(body));
        return JSON.readTree(CLIENT.send(request.build(), HttpResponse.BodyHandlers.ofString()).body());
    }

    private JsonNode ok(JsonNode response) {
        assertEquals(0, response.get("code").asInt(), () -> response.get("message").asString());
        return response.get("data");
    }

    private JsonNode call(String path, String body) throws Exception {
        return ok(send(token, path, body, key()));
    }

    private String item() throws Exception {
        call("families", "{\"name\":\"库存测试\"}");
        long category = call("categories", null).get(0).get("id").asLong();
        var created = call("items", """
                {"categoryId":%d,"name":"纸巾","unit":"包","initialQuantity":3,
                 "minQuantity":2,"targetQuantity":6,"enableAutoRestock":true,"enableStockAlert":true}
                """.formatted(category));
        return "items/" + created.get("id").asLong();
    }

    private List<Integer> race(String first, String second, String path, String body) throws Exception {
        var gate = new CyclicBarrier(2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var requests = List.of(first, second).stream().map(bearer -> workers.submit(() -> {
                gate.await(5, TimeUnit.SECONDS);
                return send(bearer, path, body, null).get("code").asInt();
            })).toList();
            return List.of(requests.get(0).get(), requests.get(1).get()).stream().sorted().toList();
        }
    }

    @Test
    void singleMembershipAndLastSeat() throws Exception {
        assertEquals(List.of(0, 11007), race(token, token, "families", "{\"name\":\"家庭\"}"));
        String invite = call("families/current", null).get("inviteCode").asString();
        assertEquals(List.of(0, 11005), race(newToken(), newToken(), "families/join",
                "{\"inviteCode\":\"" + invite + "\"}"));
    }

    @Test
    void doubleUndoAndAutoRestock() throws Exception {
        String path = item();
        long log = call(path + "/usage", "{\"amount\":1}").get("logId").asLong();
        assertEquals(1, call("restock?status=PENDING", null).size());
        assertEquals(List.of(0, 10003), race(token, token, path + "/usage/" + log + "/undo", "{}"));
        assertEquals(3, call(path, null).get("quantity").asInt());
        assertTrue(call("restock?status=PENDING", null).isEmpty());
    }

    @Test
    void undoPreservesEditedRestock() throws Exception {
        String path = item();
        long log = call(path + "/usage", "{\"amount\":1}").get("logId").asLong();
        long row = call("restock?status=PENDING", null).get(0).get("id").asLong();
        ok(send(token, "PUT", "restock/" + row, "{\"quantity\":9}", key()));
        call(path + "/usage/" + log + "/undo", "{}");
        assertEquals(9, call("restock?status=PENDING", null).get(0).get("quantity").asInt());
    }

    @Test
    void undoRetryReplaysSameLog() throws Exception {
        String path = item();
        long log = call(path + "/usage", "{\"amount\":1}").get("logId").asLong();
        String undo = path + "/usage/" + log + "/undo";
        String key = key();
        var first = ok(send(token, undo, "{}", key));
        assertEquals(first, ok(send(token, undo, "{}", key)));
        assertEquals(3, call(path, null).get("quantity").asInt());
    }

    @Test
    void adjustmentCannotOverwriteSubsequentUse() throws Exception {
        String path = item();
        long log = call(path + "/adjust", "{\"targetQuantity\":20,\"reason\":\"盘点\"}").get("logId").asLong();
        call(path + "/usage", "{\"amount\":1}");
        assertEquals(13005, send(token, path + "/usage/" + log + "/undo", "{}", key()).get("code").asInt());
        assertEquals(19, call(path, null).get("quantity").asInt());
    }

    @Test
    void deferredPurchaseUsesConfirmedQuantityAndLocation() throws Exception {
        String path = item();
        long id = call(path, null).get("id").asLong();
        long room = call("locations", "{\"name\":\"厨房\",\"type\":\"ROOM\"}").get("id").asLong();
        assertEquals(room, call("locations/tree", null).get(0).get("id").asLong());
        long row = call("restock", "{\"itemId\":" + id + ",\"quantity\":2}").get("id").asLong();
        var purchase = call("restock/purchase", """
                {"mode":"MARK_ONLY","items":[{"id":%d,"quantity":5,"locationId":%d}]}
                """.formatted(row, room));
        assertTrue(purchase.get("failed").isEmpty());
        var stocked = call("restock/" + row + "/stock", "{}");
        assertEquals(5, stocked.get("quantity").asInt());
        assertEquals(room, stocked.get("locationId").asLong());
        assertEquals(8, call(path, null).get("quantity").asInt());
    }

    @Test
    void homeCountsAllItemsButLimitsPreviews() throws Exception {
        String path = item();
        call(path + "/usage", "{\"amount\":1}");
        var empty = call("home/overview", null);
        assertEquals(1, empty.at("/counts/lowCount").asInt());
        assertEquals(1, empty.at("/counts/pendingCount").asInt());
        assertTrue(empty.get("expiring").isEmpty());
        long family = empty.at("/family/id").asLong();
        long category = call("categories", null).get(0).get("id").asLong();
        var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
        jdbc.update("""
                INSERT INTO item(family_id,category_id,name,unit,created_by,expiry_date)
                WITH RECURSIVE nums AS (SELECT 1 n UNION ALL SELECT n+1 FROM nums WHERE n<301)
                SELECT ?,?,CONCAT('测试物品',n),'个',?,? FROM nums
                """, family, category, empty.at("/profile/id").asLong(), today.plusDays(30));
        call("items", """
                {"categoryId":%d,"name":"开封","unit":"个","openedDate":"%s","openedShelfDays":1,"expiryDate":"%s"}
                """.formatted(category, today.minusDays(2), today.plusDays(90)));
        call("items", """
                {"categoryId":%d,"name":"未临期","unit":"个","expiryDate":"%s"}
                """.formatted(category, today.plusDays(31)));
        var data = call("home/overview", null);
        assertEquals(304, data.at("/counts/itemTotal").asInt());
        assertEquals(303, data.at("/counts/outCount").asInt());
        assertEquals(302, data.at("/counts/expiringCount").asInt());
        assertEquals(2, data.get("stock").size());
        assertEquals(2, data.get("expiring").size());
        assertEquals("开封", data.at("/expiring/0/name").asString());
        assertEquals(today.minusDays(1).toString(), data.at("/expiring/0/effectiveExpiryDate").asString());
        token = newToken();
        assertEquals(11002, send(token, "home/overview", null, null).get("code").asInt());
        call("families", "{\"name\":\"空家庭\"}");
        assertEquals(0, call("home/overview?familyId=" + family, null).at("/counts/itemTotal").asInt());
    }
}
