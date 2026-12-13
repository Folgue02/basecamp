# Basecamp

A server-side Fabric mod for small survival servers played with friends: leaderboards in the
sidebar, mail, shared waypoints, a shared to-do list and a few quality-of-life commands.

**Server only.** Players join with plain vanilla or any client modpack (for example Fabulously
Optimized); nothing needs to be installed on their side.

- Minecraft **26.3**, Fabric Loader 0.20.1+, Fabric API, Java 25+
- Download the jar from [Releases](https://github.com/Folgue02/basecamp/releases) and put it in the
  server's `mods/` folder next to Fabric API.

## Features

| Command | What it does |
|---|---|
| `/board` | Your own leaderboard sidebar: pick a board, rotate through boards, hide it. |
| `/stats [player]` | All of a player's numbers and their rank on each board. |
| `/mail send <player> <message>` | Mail that waits until they read it, even if they're offline. `/mail read`, `inbox`, `sent`, `clear`. |
| `/waypoint add <name> [x y z]` | Shared waypoints, listed by dimension (`/waypoint list`, also `/wp`). |
| `/pin <waypoint or player>` / `/unpin` | Keep a waypoint, or a player you follow live, in a bar at the top of your screen with distance and direction. |
| `/coords [note]` | Share where you are, with buttons to save it as a waypoint or pin it. |
| `/todo add <tag> <task>` | Shared to-do list grouped by tags like `building` or `dragon`. `/todo` to see it. |
| `/settings` | Your join message, to-do reminders, notifications, name color and pin. |
| `/color [color]` | Your name color in chat, the Tab list and above your head. |
| `/sit` | Sit down where you stand. Shift to get up. |
| `/when <time> [note]` | Plan the next session (`sat 18:00`, `tomorrow 21:00`, `in 2h`), RSVP, and see last session's recap with `/when recap`. |
| `/firsts` | Who was first to enter the Nether, kill the dragon and more. |
| `/records` | Server records: longest life, longest flight, deepest point, biggest fall, kills in one life, farthest from spawn. |
| `/find <item>` | Find an item in containers near you, with a button to pin the container. |

Boards: XP Gathered, Ore Score, Ancient Debris, Advancements, Mobs Killed, Deaths, Blocks Mined,
Time Played, Distance Travelled, Villager Trades, Player Kills, plus the six personal records.

Ore Score points: coal, copper, nether quartz, nether gold 1 · iron, redstone 2 · lapis 3 · gold 4 ·
emerald 8 · diamond 10 · ancient debris 15.

The mod's data is stored in `world/basecamp.json`.

## Building

```sh
./gradlew build
```

The jar is written to `build/libs/basecamp-<version>+<minecraft version>.jar`.

## Versioning and releases

Versions are `MAJOR.MINOR.PATCH+MINECRAFT`, e.g. `0.1.0+26.3`. `mod_version` in `gradle.properties`
holds the first part.

To release:

1. Add a `## [X.Y.Z]` section to `CHANGELOG.md`.
2. Run `scripts/release.sh X.Y.Z`. It sets `mod_version`, commits, tags `vX.Y.Z` and pushes.
3. GitHub Actions builds the jar and publishes the release with the changelog section as notes.

## License

CC0-1.0, see [LICENSE](LICENSE).
