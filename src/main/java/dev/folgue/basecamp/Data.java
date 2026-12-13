package dev.folgue.basecamp;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Everything the mod remembers, saved as JSON inside the world folder. */
public class Data {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public static class PlayerInfo {
		public String name = "";
		/** Total XP points ever picked up (vanilla has no stat for this). */
		public long xpGathered = 0;
		/** Completed advancements (only the ones shown in the advancements screen). */
		public int advancements = 0;
		/** When they were last online (millis), for /stats. */
		public long lastSeen = 0;
		/** Personal records (see Records): longest life, longest flight, deepest point, ... */
		public Map<String, Long> records = new LinkedHashMap<>();
		/** Length of every life since Basecamp was installed, in ticks, for "their 2nd longest life". */
		public List<Long> lives = new ArrayList<>();
		/** Mobs and players killed since the last death. */
		public long lifeKills = 0;
		/** Last known value of every board for this player, so offline players still show up. */
		public Map<String, Long> values = new LinkedHashMap<>();
	}

	/** One player's own choices for everything that isn't the sidebar. */
	public static class Prefs {
		/** What the "Welcome back" box shows when you join. */
		public boolean joinMail = true;
		public boolean joinTodos = true;
		public boolean joinStats = false;
		/** Minutes between to-do reminders; 0 = off. */
		public int reminderMinutes = 30;
		/** Chat announcements from other players' actions. */
		public boolean notifyTodo = true;
		public boolean notifyWaypoint = true;
		public boolean readReceipts = true;
		/** A message when another player pins you. */
		public boolean notifyPinned = true;
		/** Announcements when someone does something first on the server (/firsts). */
		public boolean notifyFirsts = true;
		/** Announcements when someone breaks a server record (/records). */
		public boolean notifyRecords = true;
		/** The extra line under death messages: a quip and how long they lived. */
		public boolean notifyDeaths = true;
		/** Next session planner (/when): what shows where. */
		public boolean joinSession = true;
		public boolean joinRecap = true;
		public boolean notifySession = true;
		public boolean sidebarSession = true;
		/** Time zone used to read and show session times, e.g. Europe/Madrid. */
		public String timezone = "Europe/Madrid";
		/** Spot shown in the boss bar at the top of the screen, or null. */
		public Pin pin = null;
		/** Name color in chat, the Tab list and above your head (e.g. "aqua"), or null for default. */
		public String nameColor = null;
	}

	/** A pinned spot: a copy of a waypoint, coordinates shared with /coords, or a player. */
	public static class Pin {
		public String label;
		/** UUID of a pinned player, whose position is followed live; null for a fixed spot. */
		public String player;
		public String dimension;
		public int x, y, z;
	}

	/** One player's own sidebar choices. */
	public static class BoardSettings {
		public boolean visible = true;
		public String current = "ores";
		public boolean rotate = false;
		public int rotateSeconds = 15;
		/** Boards used by rotation; empty means all boards. */
		public List<String> rotation = new ArrayList<>();
		public int lines = 10;
	}

	public static class Mail {
		public long id;
		public String from;
		public String fromName;
		public String to;
		public String toName;
		public String text;
		public long sentAt;
		public boolean read = false;
	}

	public static class Waypoint {
		public String name;
		/** Dimension id, e.g. minecraft:overworld. */
		public String dimension;
		public int x, y, z;
		public String createdBy;
		public long createdAt;
	}

	public List<Waypoint> waypoints = new ArrayList<>();

	public static class Task {
		public long id;
		/** Group name, lowercase, e.g. "building". */
		public String tag;
		public String text;
		public String createdBy;
		public long createdAt;
		/** Who said they're working on it, or null. */
		public String claimedBy;
		public boolean done = false;
		public String doneBy;
		public long doneAt;
	}

	public List<Task> tasks = new ArrayList<>();

	/** Someone was the first on the server to do something (see Firsts). */
	public static class First {
		public String player;
		public String name;
		/** Millis; 0 if it happened before Basecamp tracked it and the date is unknown. */
		public long at;
	}

	public Map<String, First> firsts = new LinkedHashMap<>();

	/** The next planned play session (/when), or null. */
	public static class Session {
		public long at;
		public String note;
		public String createdBy;
		/** Player UUID to true (going) or false (can't). */
		public Map<String, Boolean> rsvp = new LinkedHashMap<>();
		public boolean startAnnounced = false;
	}

	public Session session = null;

	/** Summary of one play session: from the first join until everyone left. */
	public static class Recap {
		public long start, end;
		public List<PlayerRecap> players = new ArrayList<>();
		public List<String> deaths = new ArrayList<>();
		/** Firsts and records that happened during the session. */
		public List<String> highlights = new ArrayList<>();
		public int todosDone;
	}

	public static class PlayerRecap {
		public String name;
		public long playedMs;
		public long ores, diamonds, advancements, mobs, deaths, blocks;
	}

	/** Most recent last; only the last 20 are kept. */
	public List<Recap> recaps = new ArrayList<>();
	public long nextTaskId = 1;
	public Map<String, PlayerInfo> players = new LinkedHashMap<>();
	/** Personal settings per player UUID. */
	public Map<String, Prefs> prefs = new LinkedHashMap<>();

	/** Sidebar settings per player UUID. */
	public Map<String, BoardSettings> boardPrefs = new LinkedHashMap<>();
	public List<Mail> mail = new ArrayList<>();
	public long nextMailId = 1;

	public transient Path file;
	public transient boolean dirty;

	public Prefs prefs(String uuid) {
		return this.prefs.computeIfAbsent(uuid, k -> {
			this.dirty = true;
			return new Prefs();
		});
	}

	public BoardSettings boardPrefs(String uuid) {
		return this.boardPrefs.computeIfAbsent(uuid, k -> {
			this.dirty = true;
			return new BoardSettings();
		});
	}

	public PlayerInfo player(String uuid) {
		return this.players.computeIfAbsent(uuid, k -> new PlayerInfo());
	}

	public static Data load(Path file) {
		Data data = null;
		if (Files.exists(file)) {
			try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				data = GSON.fromJson(r, Data.class);
			} catch (Exception e) {
				Basecamp.LOGGER.error("Could not read {}, starting fresh (old file kept as .broken)", file, e);
				try {
					Files.copy(file, file.resolveSibling(file.getFileName() + ".broken"), StandardCopyOption.REPLACE_EXISTING);
				} catch (IOException ignored) {
				}
			}
		}
		if (data == null) data = new Data();
		if (data.boardPrefs == null) data.boardPrefs = new LinkedHashMap<>();
		if (data.prefs == null) data.prefs = new LinkedHashMap<>();
		if (data.players == null) data.players = new LinkedHashMap<>();
		if (data.mail == null) data.mail = new ArrayList<>();
		if (data.waypoints == null) data.waypoints = new ArrayList<>();
		if (data.tasks == null) data.tasks = new ArrayList<>();
		if (data.firsts == null) data.firsts = new LinkedHashMap<>();
		if (data.recaps == null) data.recaps = new ArrayList<>();
		for (PlayerInfo info : data.players.values()) {
			if (info.records == null) info.records = new LinkedHashMap<>();
			if (info.lives == null) info.lives = new ArrayList<>();
		}
		for (Prefs p : data.prefs.values()) if (p.timezone == null) p.timezone = "Europe/Madrid";
		// Finished tasks are kept a week for reference, then cleaned up
		long weekAgo = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
		data.tasks.removeIf(t -> t.done && t.doneAt < weekAgo);
		data.file = file;
		return data;
	}

	public void save() {
		if (this.file == null) return;
		try {
			Path tmp = this.file.resolveSibling(this.file.getFileName() + ".tmp");
			try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
				GSON.toJson(this, w);
			}
			Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			this.dirty = false;
		} catch (IOException e) {
			Basecamp.LOGGER.error("Could not save {}", this.file, e);
		}
	}
}
