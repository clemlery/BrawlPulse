# backend

This project was created using the [Ktor Project Generator](https://start.ktor.io).

Here are some useful links to get you started:

- [Ktor Documentation](https://ktor.io/docs/home.html)
- [Ktor GitHub page](https://github.com/ktorio/ktor)
- The [Ktor Slack chat](https://app.slack.com/client/T09229ZC6/C0A974TJ9). You'll need
  to [request an invite](https://surveys.jetbrains.com/s3/kotlin-slack-sign-up) to join.

## API routes

Players are identified by their **Brawlhalla ID**. A Steam ID is optional: it is only
stored when the player was added by Steam ID.

| Method | Route | Description |
|--------|-------|-------------|
| `GET` | `/health` | Server and database status |
| `POST` | `/players` | Track a player. Body: `{"brawlhallaId": 5461700}` **or** `{"steamId": 76561198000000000}` (exactly one) |
| `DELETE` | `/players/{brawlhallaId}` | Stop tracking a player (its snapshots are deleted) |
| `GET` | `/players/{brawlhallaId}/stats?period=7d` | Deltas over `7d`, `4w`, `6m`, `1y` or `all` |
| `POST` | `/admin/snapshot/run` | Run the daily snapshot job now (`Authorization: Bearer $ADMIN_TOKEN`). `?resumeSince=YYYY-MM-DD` only snapshots players without a snapshot since that date, to finish an interrupted run |
| `GET` | `/overview` | Dashboard figures: counts, snapshots per day, rating distribution, job progress |
| `GET` | `/players?period=7d&q=&sort=rating&order=desc&limit=50&offset=0` | Tracked players with their latest snapshot and deltas over the period. `sort`: `rating`, `peakRating`, `games`, `name`, `ratingDelta`, `gamesDelta` |
| `GET` | `/players/{brawlhallaId}/snapshots` | Daily snapshots of a player, oldest first |
| `GET` | `/` | One-page web dashboard (`src/main/resources/static/index.html`) |

`POST /players` answers `201` with the new player, `200` if it was already tracked
(adding by Steam ID a player already tracked by Brawlhalla ID records the Steam ID),
`404` if the Brawlhalla ID does not exist or the Steam ID is not linked to an account,
`503` if the Brawlhalla API is unavailable.

Errors always have a generic JSON body, details stay in the server logs:

```json
{"error": "Provide exactly one of brawlhallaId or steamId"}
```

## Features

Here's a list of features included in this project:

| Name                                                                   | Description                                                                        |
|------------------------------------------------------------------------|------------------------------------------------------------------------------------|
| [Routing](https://start.ktor.io/p/routing)                             | Provides a structured routing DSL                                                  |
| [Content Negotiation](https://start.ktor.io/p/content-negotiation)     | Provides automatic content conversion according to Content-Type and Accept headers |
| [kotlinx.serialization](https://start.ktor.io/p/kotlinx-serialization) | Handles JSON serialization using kotlinx.serialization library                     |
| [Exposed](https://start.ktor.io/p/exposed)                             | Adds Exposed database to your application                                          |
| [Resources](https://start.ktor.io/p/resources)                         | Provides type-safe routing                                                         |
| [Call Logging](https://start.ktor.io/p/call-logging)                   | Logs client requests                                                               |
| [Status Pages](https://start.ktor.io/p/status-pages)                   | Provides exception handling for routes                                             |
| [Authentication](https://start.ktor.io/p/auth)                         | Provides extension point for handling the Authorization header                     |
| [Authentication JWT](https://start.ktor.io/p/auth-jwt)                 | Handles JSON Web Token (JWT) bearer authentication scheme                          |

## Building & Running

To build or run the project, use one of the following tasks:

| Task                                    | Description                                                          |
|-----------------------------------------|----------------------------------------------------------------------|
| `./gradlew test`                        | Run the tests                                                        |
| `./gradlew build`                       | Build everything                                                     |
| `./gradlew buildFatJar`                 | Build an executable JAR of the server with all dependencies included |
| `./gradlew buildImage`                  | Build the docker image to use with the fat JAR                       |
| `./gradlew publishImageToLocalRegistry` | Publish the docker image locally                                     |
| `./gradlew run`                         | Run the server                                                       |
| `./gradlew runDocker`                   | Run using the local docker image                                     |

If the server starts successfully, you'll see the following output:

```
2024-12-04 14:32:45.584 [main] INFO  Application - Application started in 0.303 seconds.
2024-12-04 14:32:45.682 [main] INFO  Application - Responding at http://0.0.0.0:8080
```

