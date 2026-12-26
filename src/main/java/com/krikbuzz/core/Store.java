package com.krikbuzz.core;

import java.util.List;

/** Persistence port. MongoStore implements it; tests use an in-memory one. */
public interface Store {
    record User(String id, String email, String name, String passwordHash, String role) {}
    record Prediction(String userId, String matchId, int game, int innings, int over, String bucket, long createdAt) {}
    record Standing(String userId, String name, int points, int correct, int predictions) {}
    record Chat(String id, String matchId, String userId, String name, String text, long ts) {}

    /** @return false if the email is already taken */
    boolean createUser(User u);
    User userByEmail(String email);
    User userById(String id);

    void addBall(Ball b);
    void setCommentary(String matchId, long seq, String text, String source);
    List<Ball> ballsSince(String matchId, long since, int limit);
    List<Ball> gameBalls(String matchId, int game);
    Ball lastBall(String matchId);
    Ball lastWicket(String matchId);

    /** @return false if this fan already predicted this over (enforced by the primary key) */
    boolean addPrediction(Prediction p);
    /** Scores unscored predictions of one over; those made at or after {@code cutoff} get 0. */
    void scoreOver(String matchId, int game, int innings, int over, String actualBucket, long cutoff);
    /** Predictions for overs that will never be bowled. */
    void voidAfter(String matchId, int game, int innings, int lastOver);
    List<Standing> leaderboard(String matchId, int limit);

    void addChat(Chat c);
    List<Chat> recentChat(String matchId, int limit);

    void addSummary(String matchId, int game, int innings, String json);
    List<String> summaries(String matchId, int limit);

    void addSubscription(String matchId, String endpoint);
    List<String> subscriptions(String matchId);
    void removeSubscription(String endpoint);

    String getSetting(String key);
    void putSetting(String key, String value);
}
