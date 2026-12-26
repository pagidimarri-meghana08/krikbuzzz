# Krikbuzz Live

A real-time cricket match centre: live ball-by-ball over WebSockets, over-by-over predictions, moderated fan
chat, AI commentary and an "Ask the match" that shows the balls behind every answer.

Java 21 · Spring Boot 3 · MongoDB · Redis (optional) · plain HTML/JS PWA

## Run in IntelliJ IDEA

Needs JDK 21 and MongoDB running on `localhost:27017` (MongoDB Compass is only a viewer). Maven is built into IntelliJ.

1. **File → Open** and select the folder containing `pom.xml`. Trust the project and let Maven load.
2. **File → Project Structure → Project → SDK**: choose 21.
3. Open `src/main/java/com/krikbuzz/app/App.java` and click the green ▶ next to `main`.
4. Wait for `Started App`, then open http://localhost:8082.

Optional settings go in **Run → Edit Configurations → App → Environment variables**, separated by `;`:

    LLM_API_KEY=your-key;JWT_SECRET=32-or-more-random-characters;ADMIN_EMAIL=you@example.com;ADMIN_PASSWORD=8-or-more-characters

**Tests:** keep MongoDB running, right-click `src/test/java` and choose **Run 'All Tests'**.

**Docker (optional):** `docker compose up --build` starts 2 instances, Redis, MongoDB and a load balancer.

It works without an API key (template commentary, rule-based Q&A, local moderation).
Never commit keys or passwords.

## Architecture

    phone (PWA) ──REST──▶ Api ──▶ MatchService ──▶ Store (MongoDB)
         ▲                             │
         │                             ▼
         └──── WebSocket ◀── Hub ◀── Bus (direct, or Redis pub/sub)
                                       ▲
              Simulator (leader) ──────┘     Commentator ──▶ LLM   (off the live path)

- `core/` holds every rule in plain Java, with no framework, so it is unit tested directly.
- `app/` is the Spring layer: controllers, WebSocket endpoint, MongoDB store (`MongoStore.java`), Redis.

## API

| Method | Path | Auth |
|---|---|---|
| GET | `/api/health`, `/api/matches`, `/api/matches/{id}/balls?since=`, `/scorecard`, `/over`, `/leaderboard`, `/chat`, `/summaries` | none |
| POST | `/api/auth/signup`, `/api/auth/login` | none |
| POST | `/api/matches/{id}/predictions`, `/chat`, `/push` | fan |
| POST | `/api/matches/{id}/ask` | optional |
| POST | `/api/matches/{id}/simulate` `{"balls":1..36}` | admin |
| WS | `/ws?matchId={id}&since={seq}` | none (read-only) |

Matches: `demo` (always live, one ball every 2 s) and `nets` (moves only when an admin calls simulate).

## Choices I made where the brief was silent

- Overs are numbered from 1 in the API. The demo plays 5-over innings so a full game loops in under 3 minutes of play.
- Only one over is open for predictions: the next one that has not started (`GET /over` returns it).
- "The next one" for 3 points means the neighbouring bucket.
- Errors are `{"error": "..."}`: 409 locked or duplicate, 422 moderated, 429 rate limited.
- Teams and players are fictional.

## Deploy (Render + MongoDB Atlas)

1. Create a free Atlas cluster and database user. Under Network Access, allow `0.0.0.0/0` and use a strong password.
2. Push this project to GitHub.
3. On Render: **New → Web Service**, pick the repository, choose **Docker**.
4. Add these environment variables:
   - `MONGODB_URI`: the Atlas connection string, with `/krikbuzz` before the `?`
   - `JWT_SECRET`, `ADMIN_EMAIL`, `ADMIN_PASSWORD`, `LLM_API_KEY`
5. A free service sleeps after 15 idle minutes. Point an uptime monitor at `/api/health` every 5 minutes.
6. Check the live link (needs Node.js):

       node scripts/contract.mjs https://YOUR-APP.onrender.com
       node scripts/load-test.mjs https://YOUR-APP.onrender.com 50 30

## Limits to know

- Free model tiers have daily quotas. Commentary only calls a model while someone is connected (single instance),
  and falls back to a labelled template when the quota runs out.
- Web Push needs HTTPS and a browser that supports it (on iPhone, add the app to the home screen first).
- Voice input uses the browser's speech recognition; the button is hidden where it is unavailable.
