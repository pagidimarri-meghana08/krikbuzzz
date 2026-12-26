# Krikbuzz Live

A real-time cricket match centre: live ball-by-ball over WebSockets, over-by-over predictions, moderated fan
chat, AI commentary and an "Ask the match" that shows the balls behind every answer.

Java 21 · Spring Boot 3 · MongoDB · Redis (optional) · plain HTML/JS PWA

## Run

    mvn spring-boot:run            # http://localhost:8080, needs nothing else
    mvn verify                     # unit and contract tests
    docker compose up --build      # 2 instances + Redis + MongoDB + load balancer

It works without any API key (template commentary, rule-based Q&A, local moderation).
Set the variables in `.env.example` to turn the models on. Spring does not read `.env` by itself: export them.

## Architecture

    phone (PWA) ──REST──▶ Api ──▶ MatchService ──▶ Store (MongoDB)
         ▲                             │
         │                             ▼
         └──── WebSocket ◀── Hub ◀── Bus (direct, or Redis pub/sub)
                                       ▲
              Simulator (leader) ──────┘     Commentator ──▶ LLM   (off the live path)

- `core/` holds every rule in plain Java, with no framework, so it is unit tested directly.
- `app/` is the Spring layer: controllers, WebSocket endpoint, SQL, Redis.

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

## Deploy (Render + Neon, free)

1. Create a free MongoDB Atlas cluster and copy its connection string.
2. Push this folder to GitHub.
3. On Render: New → Blueprint → pick the repository. Fill in the variables it asks for.
   Set it as `MONGODB_URI`, with `/krikbuzz` before the `?`.
4. A free Render service sleeps after 15 idle minutes. Point an uptime monitor at `/api/health` every 10 minutes.
5. Verify the live link:

       node scripts/contract.mjs https://YOUR-APP.onrender.com
       node scripts/load-test.mjs https://YOUR-APP.onrender.com 50 30

## Limits to know

- Free model tiers have daily quotas. Commentary only calls a model while someone is connected (single instance),
  and falls back to a labelled template when the quota runs out.
- Web Push needs HTTPS and a browser that supports it (on iPhone, add the app to the home screen first).
- Voice input uses the browser's speech recognition; the button is hidden where it is unavailable.
