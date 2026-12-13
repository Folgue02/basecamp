# Changelog

All notable changes to Basecamp are listed here. Versions follow [semantic versioning](https://semver.org/);
release files are named `basecamp-<version>+<minecraft version>.jar`.

## [0.3.1] - 2026-12-13

### Changed
- Personal records are no longer sidebar boards; they're only shown with `/records` (and still announced when broken).
  A sidebar set to one of them goes back to Ore Score.

## [0.3.0] - 2026-12-13

### Added
- **Next session planner** (`/when sat 18:00 nether fortress`): plan the next session, say if you're in or not,
  and see a countdown in the sidebar on session day. Understands `tomorrow 21:00`, `in 2h`, `20/12 18:00`, `6pm`.
  Times use each player's own time zone (`/settings timezone`, default Europe/Madrid).
- **Arrival notices** on session day ("Brody is here · session starts in 10 min").
- **Session recap**: each play session is summarised when everyone logs off (time played, ore points, diamonds,
  advancements, mobs, deaths, firsts, records, to-dos finished). Shown in the join box and with `/when recap`.
- **Firsts** (`/firsts`): the first player to enter the Nether, find a stronghold, kill the dragon and more gets
  an announcement. Firsts from before Basecamp are filled in from the advancement dates.
- **Personal records** (`/records`): longest life, longest elytra flight, deepest point, biggest fall survived,
  most kills in one life and farthest from 0, 0. Each is also a sidebar board; breaking a server record is announced.
- **Death quips**: a line under each death message with a quip, how long that life lasted and how it ranks.
- **`/find <item>`**: finds an item in chests, barrels and shulker boxes (also inside boxes) in loaded chunks
  around you, with a [Pin] button for each container.
- New `/settings` switches for all of the above.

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
