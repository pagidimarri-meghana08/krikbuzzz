package com.krikbuzz.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;

/** Returns null when no model is available; every caller has a non-AI fallback. */
public interface Llm {
    String complete(String system, String user, int timeoutMs);

    record Provider(String baseUrl, String apiKey, String model) {
        boolean configured() { return apiKey != null && !apiKey.isBlank(); }
    }

    /** Any OpenAI-compatible endpoint (Groq, Gemini, OpenRouter). Providers are tried in order. */
    static Llm http(List<Provider> providers) {
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        ObjectMapper json = new ObjectMapper();
        Map<Provider, Long> coolingUntil = new java.util.concurrent.ConcurrentHashMap<>();
        return (system, user, timeoutMs) -> {
            for (Provider p : providers) {
                if (!p.configured() || coolingUntil.getOrDefault(p, 0L) > System.currentTimeMillis()) continue;
                try {
                    Map<String, Object> body = new HashMap<>(Map.of("model", p.model(), "temperature", 0.6, "max_tokens", 800,
                            "messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user))));
                    if (p.model().contains("gpt-oss")) body.put("reasoning_effort", "low");
                    HttpRequest req = HttpRequest.newBuilder(URI.create(p.baseUrl() + "/chat/completions"))
                            .timeout(Duration.ofMillis(timeoutMs*2L))
                            .header("Authorization", "Bearer " + p.apiKey()).header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))).build();
                    HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
                    if (res.statusCode() == 429) { coolingUntil.put(p, System.currentTimeMillis() + 60_000); continue; }
                    if (res.statusCode() != 200) {
                        System.err.println("LLM " + p.model() + " returned HTTP " + res.statusCode());
                        continue;
                    }
                    String text = json.readTree(res.body()).at("/choices/0/message/content").asText("").trim();
                    if (!text.isEmpty()) return text;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt(); return null;
                } catch (Exception e) {
                    System.err.println("LLM " + p.model() + " call failed: " + e.getClass().getSimpleName());
                }
            }
            return null;
        };
    }
}
