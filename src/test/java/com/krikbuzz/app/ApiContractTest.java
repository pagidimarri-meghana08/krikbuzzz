package com.krikbuzz.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import static org.junit.jupiter.api.Assertions.*;

/** The published contract, over real HTTP and WebSocket against a local MongoDB. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.mongodb.uri=mongodb://localhost:27017/kb_test_${random.int}",
        "SIMULATOR_ENABLED=false", "ADMIN_EMAIL=admin@test.io", "ADMIN_PASSWORD=admin-pass-123", "OVERS_PER_INNINGS=2"})
class ApiContractTest {
    @LocalServerPort int port;
    final HttpClient http = HttpClient.newHttpClient();
    final ObjectMapper json = new ObjectMapper();

    record Res(int status, JsonNode body) {}

    Res call(String method, String path, String token, Object body) throws Exception {
        var b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (token != null) b.header("Authorization", "Bearer " + token);
        var r = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
        return new Res(r.statusCode(), json.readTree(r.body()));
    }

    @Test
    void contract() throws Exception {
        assertEquals("ok", call("GET", "/api/health", null, null).body().get("status").asText());

        var signup = call("POST", "/api/auth/signup", null, Map.of("email", "fan@test.io", "password", "secret1", "name", "Fan"));
        assertEquals(200, signup.status());
        String fan = signup.body().get("token").asText();
        String admin = call("POST", "/api/auth/login", null, Map.of("email", "admin@test.io", "password", "admin-pass-123"))
                .body().get("token").asText();

        assertEquals(401, call("POST", "/api/matches/nets/simulate", null, null).status());
        assertEquals(403, call("POST", "/api/matches/nets/simulate", fan, null).status());
        var open = Map.of("innings", 1, "over", 1, "bucket", "6-10");
        assertEquals(200, call("POST", "/api/matches/nets/predictions", fan, open).status());
        assertEquals(409, call("POST", "/api/matches/nets/predictions", fan, open).status());

        BlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        http.newWebSocketBuilder().buildAsync(URI.create("ws://localhost:" + port + "/ws?matchId=nets&since=0"), new WebSocket.Listener() {
            final StringBuilder part = new StringBuilder();
            @Override public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
                part.append(data);
                if (last) {
                    try { frames.add(json.readTree(part.toString())); } catch (Exception e) { throw new IllegalStateException(e); }
                    part.setLength(0);
                }
                ws.request(1);
                return null;
            }
        }).get(5, TimeUnit.SECONDS);
        assertEquals("sync", frames.poll(5, TimeUnit.SECONDS).get("type").asText());

        assertEquals(200, call("POST", "/api/matches/nets/simulate", admin, Map.of("balls", 10)).status());
        long expected = 1;
        while (expected <= 10) {
            JsonNode f = frames.poll(5, TimeUnit.SECONDS);
            assertNotNull(f, "ball " + expected + " did not arrive");
            if (f.get("type").asText().equals("ball")) assertEquals(expected++, f.get("seq").asLong());
        }

        assertEquals(6, call("GET", "/api/matches/nets/balls?since=4", null, null).body().get("balls").size());
        assertEquals(1, call("GET", "/api/matches/nets/leaderboard", null, null).body().get("leaderboard").size());
        assertEquals(200, call("POST", "/api/matches/nets/chat", fan, Map.of("text", "lovely shot")).status());
        assertEquals(422, call("POST", "/api/matches/nets/chat", fan, Map.of("text", "you idiot")).status());
        assertTrue(call("POST", "/api/matches/nets/ask", fan, Map.of("question", "who is the top scorer?")).body().has("answer"));
        assertEquals(2, call("GET", "/api/matches", null, null).body().get("matches").size());
        assertEquals(404, call("GET", "/api/matches/nope/balls", null, null).status());
    }
}
