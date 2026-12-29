# ClueApi

A lightweight REST API that serves Jeopardy clues grouped by canonical topic, built with [Javalin](https://javalin.io/).

## Overview

ClueApi sits in front of the PostgreSQL database populated by [ClueStorer](../ClueStorer). Its endpoints serve the web app and the Android app's sync:

| Method | Path | Description |
|--------|------|-------------|
| GET | `/api/topics` | All canonical topics, sorted alphabetically |
| GET | `/api/clues?topic=<topic>` | Up to 20 random clues for the given topic |
| GET | `/api/stats/bubble` | Clue count, average value and accuracy per topic |
| GET | `/api/health` | 200 when the API and database are both up |
| POST | `/api/stats` | Record one result. `canonicalTopic` and `passed` are required; `clueId`, `jeopardyCategory`, `responseMs`, `source`, `clientUuid` and `recordedAt` are optional |
| POST | `/api/stats/batch` | Record up to 500 results (a JSON array). Each also needs a `clientUuid`. Returns `{"accepted": [...]}` with the IDs now stored; repeats are accepted but stored once |

If `clueId` is known, the clue's current topic is saved instead of the one sent.

## Requirements

- Java 21
- Maven 3.x
- PostgreSQL database populated by ClueStorer (see `../ClueStorer`)

## Configuration

The API reads database credentials from environment variables:

| Variable | Example |
|----------|---------|
| `DB_URL` | `jdbc:postgresql://localhost:5432/jeopardy` |
| `DB_USER` | `jeopardy_user` |
| `DB_PASSWORD` | `yourpassword` |

## Running

```bash
DB_URL=jdbc:postgresql://localhost:5432/jeopardy \
DB_USER=jeopardy_user \
DB_PASSWORD=yourpassword \
mvn compile exec:java -Dexec.mainClass=org.clueapi.ClueApi
```

If your local Postgres doesn't ask for a password (the Homebrew default), use your macOS username and any non-empty password:

```bash
DB_URL=jdbc:postgresql://localhost:5432/jeopardy DB_USER=$USER DB_PASSWORD=unused \
  mvn compile exec:java -Dexec.mainClass=org.clueapi.ClueApi
```

The server starts on port **7070**; stop it with Ctrl+C. `java -jar` doesn't work, because the packaged jar doesn't include the libraries.

### Starting at login

The phone can sync only while ClueApi is running, so on the Mac with the database, let macOS run it:

```bash
scripts/install-service.sh              # install; run it again after changing the code
scripts/install-service.sh --uninstall
```

It starts at login and restarts if it stops, so don't also start it by hand (port 7070 would be taken). The log is `~/Library/Logs/ClueApi.log`. The first time, Postgres.app asks whether to let java connect: click **Allow**.

ClueApi has no login: anyone on the same network can read clues and add results. Only run it on a network you trust.

### With the web app

To use the web app, leave this running and start [clue-study](https://github.com/joevandevusse/clue-study) with `npm run dev` in a second terminal.

## Running Tests

Tests use an H2 in-memory database — no PostgreSQL required.

```bash
mvn test
```

## Database Tables

See `../ClueStorer/db/migrations.sql` for the full schema. The tables used by this API are:

- `clues_java` — raw Jeopardy clues
- `category_mappings` — maps Jeopardy category names to canonical topics (populated by the LLM normalization pipeline)
- `user_stats` — pass/fail records written by the two `POST` endpoints
