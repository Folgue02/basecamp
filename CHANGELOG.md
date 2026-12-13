# Changelog

All notable changes to Basecamp are listed here. Versions follow [semantic versioning](https://semver.org/);
release files are named `basecamp-<version>+<minecraft version>.jar`.

## [0.2.0] - 2026-12-13

### Added
- **Pin players** (`/pin <player>` or `/pin player <player>`): the bar at the top of your screen follows them
  live. If they log out it keeps their last position. There's also a **[Pin]** button in `/stats <player>`.
- **"Pinned by others"** notification in `/settings`: a message when someone pins you (on by default).

## [0.1.0] - 2026-12-13

First release, for Minecraft 26.3 (Fabric). Everything runs on the server: players don't install anything.

### Added
- **Leaderboard sidebar** (`/board`): XP gathered, Ore Score, Ancient Debris, Advancements, Mobs Killed, Deaths,
  Blocks Mined, Time Played, Distance Travelled, Villager Trades and Player Kills. Each player picks their own
  board, rotation, line count and visibility.
- **Ore Score**: every ore mined is worth points (coal 1 up to ancient debris 15).
- **`/stats [player]`**: all of a player's numbers with their rank, and an ore breakdown on hover.
- **Mail** (`/mail`): messages that wait until the other player reads them, with read receipts.
- **Shared waypoints** (`/waypoint`, `/wp`), grouped by dimension, with Nether/Overworld coordinate conversion.
- **Pinned waypoints** (`/pin`, `/unpin`): a boss bar at the top of your screen with live distance and direction.
- **`/coords [note]`**: share your position with buttons to save it as a waypoint or pin it.
- **Shared to-do list with tags** (`/todo`): claim, finish, reopen and move tasks between tags.
- **`/settings`**: a personal panel for the join message, to-do reminders, notifications, name color and pin.
- **Join message** showing unread mail and open to-dos, and **timed to-do reminders**.
- **`/color`**: your name color in chat, the Tab list and above your head.
- **`/sit`**: sit down where you stand.
