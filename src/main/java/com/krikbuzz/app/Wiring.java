package com.krikbuzz.app;

import com.krikbuzz.core.*;
import io.lettuce.core.RedisClient;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.springframework.core.env.Environment;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;

/** Builds the core objects. Redis is used only when REDIS_URL is set (several instances). */
@Configuration
public class Wiring {
    private final String redisUrl;
    private final RedisClient redis;

    public Wiring(Environment env) {
        redisUrl = env.getProperty("REDIS_URL", "");
        redis = redisUrl.isBlank() ? null : RedisClient.create(redisUrl);
    }

    private Limiter limiter(String name, int max, long windowMs) {
        return redis == null ? Limiter.memory(max, windowMs, System::currentTimeMillis) : new RedisLimiter(redis, name, max, windowMs);
    }

    @Bean Store store(MongoTemplate mongo) { return new MongoStore(mongo); }

    @Bean Llm llm(Environment env) {
        return Llm.http(List.of(
                new Llm.Provider(env.getProperty("LLM_BASE_URL", "https://api.groq.com/openai/v1"),
                        env.getProperty("LLM_API_KEY", ""), env.getProperty("LLM_MODEL", "openai/gpt-oss-20b")),
                new Llm.Provider(env.getProperty("LLM2_BASE_URL", "https://generativelanguage.googleapis.com/v1beta/openai"),
                        env.getProperty("LLM2_API_KEY", ""), env.getProperty("LLM2_MODEL", "gemini-flash-lite-latest"))));
    }

    @Bean Auth auth(Store store, Environment env) {
        String secret = env.getProperty("JWT_SECRET", "");
        if (secret.isBlank()) { // local runs only: tokens stop working after a restart
            byte[] random = new byte[48];
            new SecureRandom().nextBytes(random);
            secret = Base64.getEncoder().encodeToString(random);
        }
        Auth auth = new Auth(store, secret, limiter("login", 10, 60_000));
        auth.ensureAdmin(env.getProperty("ADMIN_EMAIL"), env.getProperty("ADMIN_PASSWORD"));
        return auth;
    }

    @Bean WebPush webPush(Store store, Environment env) {
        return new WebPush(store, env.getProperty("PUSH_SUBJECT", "mailto:admin@example.com"));
    }

    @Bean MatchService matchService(Store store, Llm llm, WebPush push, Environment env) {
        MatchService service = new MatchService(store, new Simulator(new Random()), llm,
                limiter("chat", 5, 10_000), limiter("ask", 10, 60_000),
                Integer.parseInt(env.getProperty("OVERS_PER_INNINGS", "5")));
        service.start(redis == null ? null : new RedisBus(redis, service::onBus), push);
        return service;
    }

    /** Drives the demo match. With Redis, only the instance holding the leader lock bowls. */
    @Bean(destroyMethod = "shutdownNow")
    ScheduledExecutorService ticker(MatchService service, Environment env) {
        ScheduledExecutorService timer = Executors.newScheduledThreadPool(2);
        BooleanSupplier leader = redis == null ? () -> true : new RedisLeader(redis);
        long every = Math.min(2500, Long.parseLong(env.getProperty("BALL_INTERVAL_MS", "2000")));
        if (!"false".equals(env.getProperty("SIMULATOR_ENABLED"))) {
            timer.scheduleAtFixedRate(() -> {
                // an uncaught exception would silently stop the schedule forever
                try {
                    if (leader.getAsBoolean())
                        service.matches.values().stream().filter(MatchService.Info::auto).forEach(m -> service.deliver(m.id()));
                } catch (Throwable t) { System.err.println("simulator: " + t); }
            }, every, every, TimeUnit.MILLISECONDS);
        }
        timer.scheduleWithFixedDelay(() -> {
            try { service.commentator().drain(); } catch (Throwable t) { System.err.println("commentary: " + t); }
        }, 4, Long.parseLong(env.getProperty("COMMENTARY_EVERY_SECONDS", "4")), TimeUnit.SECONDS);
        return timer;
    }
}
