# Walkthrough notes

Read the code next to this. Practise saying each answer in your own words.

## Read in this order
1. `core/Ball.java`: one delivery; wides and no-balls are not legal balls.
2. `core/Scorecard.java`: the score is a fold over balls, never stored.
3. `core/MatchService.java`: `deliver`, `settle`, `predict`, `chat`.
4. `core/Hub.java`: fan-out and replay.
5. `core/AskEngine.java`, `NumberGuard.java`, `Commentator.java`, `Moderator.java`.
6. `core/Auth.java`, then `app/Sockets.java`, `Api.java`, `Wiring.java`, `MongoStore.java`, the `Redis*` classes.

## 1. How does a reconnecting fan get missed balls?
- The page remembers `lastSeq` and reconnects to `/ws?matchId=demo&since=lastSeq`, with jittered backoff.
- `Hub.connect` registers the client for live frames **first**, then its writer thread reads the database.
  Balls bowled during the replay wait in the client's queue.
- The writer sends the replay in pages of 500, then drains the queue, skipping `seq <= last`. No loss, no duplicate.
- If a queued ball jumps ahead (a lost Redis message, since pub/sub does not retry), the gap is filled from the database.
- A ball is stored **before** it is published, so anything a fan saw can be replayed.
- A slow client's queue fills up and it is disconnected; it comes back with `since` and catches up.
- Why register first? Reading first then subscribing would lose any ball bowled between the two steps.

## 2. How do you stop the AI inventing stats?
- **Ask:** the model never writes an answer. Regular expressions route common questions; otherwise the model may only
  choose one label from a fixed enum. Java computes the number from stored balls and returns the ball ids as proof.
  Anything else is refused.
- **Commentary:** the prompt gets only that ball. The output is rejected if it has a number not in the ball, or says
  six/four/wicket when it was not one. Then a template is used, labelled as not AI.
- **Summary:** highlights are computed in Java; the AI paragraph must pass the same number check.
- Honest limit: the guard checks numbers and key events. It cannot catch every invented adjective ("straight drive").
  The prompt forbids shot directions, but a prompt is not a guarantee.

## 3. What breaks first at 100,000 fans?
- Today: one instance. Every ball is sent 100,000 times by one machine; CPU and bandwidth go first
  (100k × ~600 bytes every 2 s is about 30 MB/s).
- Then the database during a reconnect storm (a deploy, a cell tower drop): each client runs its own replay query.
- Fixes, in order: several hub instances behind a load balancer (already works with `REDIS_URL`); keep the last
  few hundred balls in memory so replays skip the database; put `/scorecard` and `/balls` behind a CDN with a
  1 s cache; send smaller ball frames; move from Redis pub/sub to Redis Streams or Kafka for durable delivery.
- Also: the leaderboard sums all predictions on each read. It should become a running total per fan.
- The rate limiter and leader lease already live in Redis. The login limiter does too.

## Likely follow-ups
- **Why not store the score?** One source of truth. It cannot drift from the balls, and any instance can rebuild it.
- **How are predictions locked?** `predict` holds the same per-match lock as `deliver`. Across two instances the lock
  does not reach, so scoring also gives 0 to anything created at or after the over's first ball.
  Server clocks must agree for that; a database-side timestamp would be stricter.
- **No double predictions?** The primary key (user, match, game, innings, over), not an `if` in code.
- **Why `game` in that key?** The demo loops, so over 1 of innings 1 happens again.
- **Two simulators?** A Redis lease (`SET NX PX 6000`); only the holder bowls, and `(match_id, seq)` is a primary key.
- **Why PBKDF2 and a hand-written token?** Both are in the JDK and short enough to explain: salted slow hash, and
  HMAC-signed JWT compared in constant time. In a larger team I would use Spring Security.
- **Why is the role read from the database?** So removing admin takes effect at once, whatever an old token says.
- **XSS in chat?** The page only ever uses `textContent`.
- **Push without a payload?** VAPID signs the request; the service worker then fetches the last wicket,
  so no payload encryption is needed. Endpoints are limited to real push services (no SSRF).
- **Prompt injection in chat or Ask?** The model's output is only BLOCK/ALLOW or a fixed label, so there is little to steer.
- **What would you do next?** Redis Streams, CDN caching, running leaderboard totals, database migrations (Flyway).
