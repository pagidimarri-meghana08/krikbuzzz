package com.krikbuzz.app;

import static com.mongodb.client.model.Accumulators.sum;
import static com.mongodb.client.model.Aggregates.*;
import static com.mongodb.client.model.Filters.*;
import static com.mongodb.client.model.Sorts.*;
import static com.mongodb.client.model.Updates.*;

import com.krikbuzz.core.Ball;
import com.krikbuzz.core.MatchService;
import com.krikbuzz.core.Store;
import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.IndexOptions;
import com.mongodb.client.model.Indexes;
import java.util.*;
import org.bson.Document;
import org.springframework.data.mongodb.core.MongoTemplate;

/** MongoDB version of the Store. Unique indexes do the work of SQL primary keys. */
public class MongoStore implements Store {
    private final MongoCollection<Document> users, balls, predictions, chat, summaries, subscriptions, settings;

    public MongoStore(MongoTemplate db) {
        users = db.getCollection("users");
        balls = db.getCollection("balls");
        predictions = db.getCollection("predictions");
        chat = db.getCollection("chat");
        summaries = db.getCollection("summaries");
        subscriptions = db.getCollection("push_subscriptions");
        settings = db.getCollection("settings");

        IndexOptions unique = new IndexOptions().unique(true);
        users.createIndex(Indexes.ascending("email"), unique);
        balls.createIndex(Indexes.ascending("matchId", "seq"), unique);
        balls.createIndex(Indexes.ascending("matchId", "game", "seq"));
        predictions.createIndex(Indexes.ascending("userId", "matchId", "game", "innings", "over"), unique);
        predictions.createIndex(Indexes.ascending("matchId", "game", "innings", "over"));
        chat.createIndex(Indexes.ascending("matchId", "ts"));
        summaries.createIndex(Indexes.ascending("matchId", "game", "innings"), unique);
    }

    /** @return false when a unique index rejects the document */
    private static boolean insert(MongoCollection<Document> c, Document d) {
        try {
            c.insertOne(d);
            return true;
        } catch (MongoWriteException e) {
            if (e.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) return false;
            throw e;
        }
    }

    @Override public boolean createUser(User u) {
        return insert(users, new Document("_id", u.id()).append("email", u.email()).append("name", u.name())
                .append("passwordHash", u.passwordHash()).append("role", u.role()));
    }
    private static User user(Document d) {
        return d == null ? null : new User(d.getString("_id"), d.getString("email"), d.getString("name"),
                d.getString("passwordHash"), d.getString("role"));
    }
    @Override public User userByEmail(String email) { return user(users.find(eq("email", email)).first()); }
    @Override public User userById(String id) { return user(users.find(eq("_id", id)).first()); }

    @Override public void addBall(Ball b) {
        balls.insertOne(new Document("matchId", b.matchId()).append("seq", b.seq()).append("game", b.game())
                .append("innings", b.innings()).append("over", b.over()).append("ball", b.ball())
                .append("battingTeam", b.battingTeam()).append("batter", b.batter()).append("nonStriker", b.nonStriker())
                .append("bowler", b.bowler()).append("runsBat", b.runsBat()).append("extras", b.extras())
                .append("extraType", b.extraType()).append("wicketType", b.wicketType())
                .append("commentary", b.commentary()).append("commentarySource", b.commentarySource()).append("ts", b.ts()));
    }
    private static Ball ball(Document d) {
        return d == null ? null : new Ball(d.getString("matchId"), d.getLong("seq"), d.getInteger("game"),
                d.getInteger("innings"), d.getInteger("over"), d.getInteger("ball"), d.getString("battingTeam"),
                d.getString("batter"), d.getString("nonStriker"), d.getString("bowler"), d.getInteger("runsBat"),
                d.getInteger("extras"), d.getString("extraType"), d.getString("wicketType"),
                d.getString("commentary"), d.getString("commentarySource"), d.getLong("ts"));
    }
    @Override public void setCommentary(String matchId, long seq, String text, String source) {
        balls.updateOne(and(eq("matchId", matchId), eq("seq", seq)),
                combine(set("commentary", text), set("commentarySource", source)));
    }
    @Override public List<Ball> ballsSince(String matchId, long since, int limit) {
        return balls.find(and(eq("matchId", matchId), gt("seq", since))).sort(ascending("seq")).limit(limit)
                .map(MongoStore::ball).into(new ArrayList<>());
    }
    @Override public List<Ball> gameBalls(String matchId, int game) {
        return balls.find(and(eq("matchId", matchId), eq("game", game))).sort(ascending("seq"))
                .map(MongoStore::ball).into(new ArrayList<>());
    }
    @Override public Ball lastBall(String matchId) {
        return ball(balls.find(eq("matchId", matchId)).sort(descending("seq")).first());
    }
    @Override public Ball lastWicket(String matchId) {
        return ball(balls.find(and(eq("matchId", matchId), ne("wicketType", null))).sort(descending("seq")).first());
    }

    @Override public boolean addPrediction(Prediction p) {
        return insert(predictions, new Document("userId", p.userId()).append("matchId", p.matchId())
                .append("game", p.game()).append("innings", p.innings()).append("over", p.over())
                .append("bucket", p.bucket()).append("createdAt", p.createdAt()).append("points", null));
    }
    @Override public void scoreOver(String matchId, int game, int innings, int over, String actual, long cutoff) {
        var open = and(eq("matchId", matchId), eq("game", game), eq("innings", innings), eq("over", over), eq("points", null));
        for (Document d : predictions.find(open).into(new ArrayList<>())) {
            int points = d.getLong("createdAt") < cutoff ? MatchService.points(d.getString("bucket"), actual) : 0;
            predictions.updateOne(eq("_id", d.get("_id")), set("points", points));
        }
    }
    @Override public void voidAfter(String matchId, int game, int innings, int lastOver) {
        predictions.updateMany(and(eq("matchId", matchId), eq("game", game), eq("innings", innings),
                gt("over", lastOver), eq("points", null)), set("points", 0));
    }
    @Override public List<Standing> leaderboard(String matchId, int limit) {
        var exact = new Document("$cond", List.of(new Document("$eq", List.of("$points", 10)), 1, 0));
        return predictions.aggregate(List.of(
                match(eq("matchId", matchId)),
                group("$userId", sum("pts", "$points"), sum("correct", exact), sum("total", 1)),
                lookup("users", "_id", "_id", "user"),
                unwind("$user"),
                sort(orderBy(descending("pts", "correct"), ascending("user.name"))),
                limit(limit)))
                .map(d -> new Standing(d.getString("_id"), d.get("user", Document.class).getString("name"),
                        ((Number) d.get("pts")).intValue(), ((Number) d.get("correct")).intValue(),
                        ((Number) d.get("total")).intValue()))
                .into(new ArrayList<>());
    }

    @Override public void addChat(Chat c) {
        chat.insertOne(new Document("_id", c.id()).append("matchId", c.matchId()).append("userId", c.userId())
                .append("name", c.name()).append("text", c.text()).append("ts", c.ts()));
    }
    @Override public List<Chat> recentChat(String matchId, int limit) {
        List<Chat> list = chat.find(eq("matchId", matchId)).sort(descending("ts")).limit(limit)
                .map(d -> new Chat(d.getString("_id"), d.getString("matchId"), d.getString("userId"),
                        d.getString("name"), d.getString("text"), d.getLong("ts")))
                .into(new ArrayList<>());
        Collections.reverse(list);
        return list;
    }

    @Override public void addSummary(String matchId, int game, int innings, String json) {
        insert(summaries, new Document("matchId", matchId).append("game", game).append("innings", innings).append("body", json));
    }
    @Override public List<String> summaries(String matchId, int limit) {
        return summaries.find(eq("matchId", matchId)).sort(descending("game", "innings")).limit(limit)
                .map(d -> d.getString("body")).into(new ArrayList<>());
    }

    @Override public void addSubscription(String matchId, String endpoint) {
        insert(subscriptions, new Document("_id", endpoint).append("matchId", matchId));
    }
    @Override public List<String> subscriptions(String matchId) {
        return subscriptions.find(eq("matchId", matchId)).map(d -> d.getString("_id")).into(new ArrayList<>());
    }
    @Override public void removeSubscription(String endpoint) {
        subscriptions.deleteOne(eq("_id", endpoint));
    }

    @Override public String getSetting(String key) {
        Document d = settings.find(eq("_id", key)).first();
        return d == null ? null : d.getString("value");
    }
    @Override public void putSetting(String key, String value) {
        insert(settings, new Document("_id", key).append("value", value)); // first writer wins
    }
}
