package com.krikbuzz.app;

import com.krikbuzz.core.Ball;
import com.krikbuzz.core.MatchService;
import com.krikbuzz.core.Store;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bson.Document;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

/** MongoDB implementation of the Store persistence port. */
public class MongoStore implements Store {
    private final MongoTemplate mongo;

    public MongoStore(MongoTemplate mongo) {
        this.mongo = mongo;
        mongo.indexOps("users").ensureIndex(new Index().on("email", Sort.Direction.ASC).unique());
        mongo.indexOps("predictions").ensureIndex(new Index()
                .on("userId", Sort.Direction.ASC).on("matchId", Sort.Direction.ASC)
                .on("game", Sort.Direction.ASC).on("innings", Sort.Direction.ASC)
                .on("over", Sort.Direction.ASC).unique());
    }

    private static <T> T first(List<T> values) {
        return values.isEmpty() ? null : values.get(0);
    }

    private static long longValue(Document document, String field) {
        Number value = (Number) document.get(field);
        return value == null ? 0 : value.longValue();
    }

    private static int intValue(Document document, String field) {
        Number value = (Number) document.get(field);
        return value == null ? 0 : value.intValue();
    }

    private static Document userDocument(User user) {
        return new Document("_id", user.id())
                .append("email", user.email())
                .append("name", user.name())
                .append("passwordHash", user.passwordHash())
                .append("role", user.role());
    }

    private static User user(Document document) {
        return new User(document.getString("_id"), document.getString("email"), document.getString("name"),
                document.getString("passwordHash"), document.getString("role"));
    }

    private static Document ballDocument(Ball ball) {
        return new Document("_id", ball.matchId() + ":" + ball.seq())
                .append("matchId", ball.matchId()).append("seq", ball.seq())
                .append("game", ball.game()).append("innings", ball.innings())
                .append("over", ball.over()).append("ball", ball.ball())
                .append("battingTeam", ball.battingTeam()).append("batter", ball.batter())
                .append("nonStriker", ball.nonStriker()).append("bowler", ball.bowler())
                .append("runsBat", ball.runsBat()).append("extras", ball.extras())
                .append("extraType", ball.extraType()).append("wicketType", ball.wicketType())
                .append("commentary", ball.commentary()).append("commentarySource", ball.commentarySource())
                .append("ts", ball.ts());
    }

    private static Ball ball(Document document) {
        return new Ball(document.getString("matchId"), longValue(document, "seq"), intValue(document, "game"),
                intValue(document, "innings"), intValue(document, "over"), intValue(document, "ball"),
                document.getString("battingTeam"), document.getString("batter"), document.getString("nonStriker"),
                document.getString("bowler"), intValue(document, "runsBat"), intValue(document, "extras"),
                document.getString("extraType"), document.getString("wicketType"), document.getString("commentary"),
                document.getString("commentarySource"), longValue(document, "ts"));
    }

    @Override
    public boolean createUser(User user) {
        if (userByEmail(user.email()) != null) return false;
        try {
            mongo.insert(userDocument(user), "users");
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public User userByEmail(String email) {
        Document document = mongo.findOne(Query.query(Criteria.where("email").is(email)), Document.class, "users");
        return document == null ? null : user(document);
    }

    @Override
    public User userById(String id) {
        Document document = mongo.findById(id, Document.class, "users");
        return document == null ? null : user(document);
    }

    @Override
    public void addBall(Ball ball) {
        mongo.insert(ballDocument(ball), "balls");
    }

    @Override
    public void setCommentary(String matchId, long seq, String text, String source) {
        mongo.updateFirst(Query.query(Criteria.where("matchId").is(matchId).and("seq").is(seq)),
                new Update().set("commentary", text).set("commentarySource", source), "balls");
    }

    @Override
    public List<Ball> ballsSince(String matchId, long since, int limit) {
        Query query = Query.query(Criteria.where("matchId").is(matchId).and("seq").gt(since))
                .with(Sort.by(Sort.Direction.ASC, "seq")).limit(limit);
        return mongo.find(query, Document.class, "balls").stream().map(MongoStore::ball).toList();
    }

    @Override
    public List<Ball> gameBalls(String matchId, int game) {
        Query query = Query.query(Criteria.where("matchId").is(matchId).and("game").is(game))
                .with(Sort.by(Sort.Direction.ASC, "seq"));
        return mongo.find(query, Document.class, "balls").stream().map(MongoStore::ball).toList();
    }

    @Override
    public Ball lastBall(String matchId) {
        Query query = Query.query(Criteria.where("matchId").is(matchId))
                .with(Sort.by(Sort.Direction.DESC, "seq")).limit(1);
        return first(mongo.find(query, Document.class, "balls").stream().map(MongoStore::ball).toList());
    }

    @Override
    public Ball lastWicket(String matchId) {
        Query query = Query.query(Criteria.where("matchId").is(matchId).and("wicketType").ne(null))
                .with(Sort.by(Sort.Direction.DESC, "seq")).limit(1);
        return first(mongo.find(query, Document.class, "balls").stream().map(MongoStore::ball).toList());
    }

    private static Document predictionDocument(Prediction prediction) {
        return new Document("_id", prediction.userId() + "|" + prediction.matchId() + "|" + prediction.game()
                + "|" + prediction.innings() + "|" + prediction.over())
                .append("userId", prediction.userId()).append("matchId", prediction.matchId())
                .append("game", prediction.game()).append("innings", prediction.innings())
                .append("over", prediction.over()).append("bucket", prediction.bucket())
                .append("createdAt", prediction.createdAt());
    }

    @Override
    public boolean addPrediction(Prediction prediction) {
        try {
            mongo.insert(predictionDocument(prediction), "predictions");
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public void scoreOver(String matchId, int game, int innings, int over, String actualBucket, long cutoff) {
        Query query = Query.query(Criteria.where("matchId").is(matchId).and("game").is(game)
                .and("innings").is(innings).and("over").is(over).and("points").exists(false));
        for (Document prediction : mongo.find(query, Document.class, "predictions")) {
            int points = longValue(prediction, "createdAt") < cutoff
                    ? MatchService.points(prediction.getString("bucket"), actualBucket) : 0;
            Query single = Query.query(Criteria.where("_id").is(prediction.getString("_id")));
            mongo.updateFirst(single, new Update().set("points", points), "predictions");
        }
    }

    @Override
    public void voidAfter(String matchId, int game, int innings, int lastOver) {
        Query query = Query.query(Criteria.where("matchId").is(matchId).and("game").is(game)
                .and("innings").is(innings).and("over").gt(lastOver).and("points").exists(false));
        mongo.updateMulti(query, new Update().set("points", 0), "predictions");
    }

    @Override
    public List<Standing> leaderboard(String matchId, int limit) {
        Query query = Query.query(Criteria.where("matchId").is(matchId));
        Map<String, int[]> totals = new HashMap<>();
        for (Document prediction : mongo.find(query, Document.class, "predictions")) {
            String userId = prediction.getString("userId");
            int[] total = totals.computeIfAbsent(userId, key -> new int[3]);
            int points = intValue(prediction, "points");
            total[0] += points;
            if (points == 10) total[1]++;
            total[2]++;
        }

        List<Standing> standings = new ArrayList<>();
        for (Map.Entry<String, int[]> entry : totals.entrySet()) {
            User user = userById(entry.getKey());
            if (user != null) {
                int[] total = entry.getValue();
                standings.add(new Standing(entry.getKey(), user.name(), total[0], total[1], total[2]));
            }
        }
        standings.sort(Comparator.comparingInt((Standing standing) -> -standing.points()));
        return standings.stream().limit(limit).toList();
    }

    @Override
    public void addChat(Chat chat) {
        Document document = new Document("_id", chat.id())
                .append("matchId", chat.matchId()).append("userId", chat.userId())
                .append("name", chat.name()).append("text", chat.text()).append("ts", chat.ts());
        mongo.insert(document, "chat");
    }

    @Override
    public List<Chat> recentChat(String matchId, int limit) {
        Query query = Query.query(Criteria.where("matchId").is(matchId))
                .with(Sort.by(Sort.Direction.DESC, "ts")).limit(limit);
        List<Document> rows = mongo.find(query, Document.class, "chat");
        Collections.reverse(rows);
        return rows.stream().map(row -> new Chat(row.getString("_id"), row.getString("matchId"),
                row.getString("userId"), row.getString("name"), row.getString("text"), longValue(row, "ts"))).toList();
    }

    @Override
    public void addSummary(String matchId, int game, int innings, String json) {
        Query query = Query.query(Criteria.where("_id").is(matchId + "|" + game + "|" + innings));
        Document summary = new Document("_id", matchId + "|" + game + "|" + innings)
                .append("matchId", matchId).append("game", game).append("innings", innings).append("json", json);
        mongo.upsert(query, new Update().set("matchId", summary.get("matchId")).set("game", game)
                .set("innings", innings).set("json", json), "summaries");
    }

    @Override
    public List<String> summaries(String matchId, int limit) {
        Query query = Query.query(Criteria.where("matchId").is(matchId))
                .with(Sort.by(Sort.Direction.DESC, "game", "innings")).limit(limit);
        return mongo.find(query, Document.class, "summaries").stream()
                .map(document -> document.getString("json")).toList();
    }

    @Override
    public void addSubscription(String matchId, String endpoint) {
        Query query = Query.query(Criteria.where("_id").is(endpoint));
        mongo.upsert(query, new Update().set("matchId", matchId), "pushSubscriptions");
    }

    @Override
    public List<String> subscriptions(String matchId) {
        Query query = Query.query(Criteria.where("matchId").is(matchId));
        return mongo.find(query, Document.class, "pushSubscriptions").stream()
                .map(document -> document.getString("_id")).toList();
    }

    @Override
    public void removeSubscription(String endpoint) {
        mongo.remove(Query.query(Criteria.where("_id").is(endpoint)), "pushSubscriptions");
    }

    @Override
    public String getSetting(String key) {
        Document setting = mongo.findById(key, Document.class, "settings");
        return setting == null ? null : setting.getString("value");
    }

    @Override
    public void putSetting(String key, String value) {
        Query query = Query.query(Criteria.where("_id").is(key));
        mongo.upsert(query, new Update().set("value", value), "settings");
    }
}
