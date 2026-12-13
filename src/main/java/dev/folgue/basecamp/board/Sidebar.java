package dev.folgue.basecamp.board;

import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.session.When;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * Draws the leaderboard in the sidebar with packets sent straight to each player, so every
 * player has their own board, rotation and visibility, and the world's real scoreboard is never touched.
 */
public class Sidebar {
	private static final String OBJECTIVE = "basecamp_board";
	/** Score holder for the session countdown line; not a valid player name, so it can't clash. */
	private static final String SESSION_LINE = "#basecamp_session";
	private static final Scoreboard DETACHED = new Scoreboard();

	private record Line(int value, Component display, FixedFormat number) {
	}

	/** What one player's client is currently showing. */
	private static final class View {
		String board;
		Map<String, Line> shown = new LinkedHashMap<>();
	}

	private final MinecraftServer server;
	private final Data data;
	/** Players whose client currently has our objective, and what it shows. */
	private final Map<UUID, View> views = new HashMap<>();
	/** Seconds since each player's board last rotated. */
	private final Map<UUID, Integer> rotateTimers = new HashMap<>();

	public Sidebar(MinecraftServer server, Data data) {
		this.server = server;
		this.data = data;
	}

	public Data.BoardSettings prefs(ServerPlayer player) {
		return this.data.boardPrefs(player.getUUID().toString());
	}

	public static Boards.Board currentBoard(Data.BoardSettings prefs) {
		Boards.Board b = Boards.ALL.get(prefs.current);
		if (b == null) {
			// Unknown board (for example "diamonds" from an older version): fall back to the ore score
			b = Boards.ALL.getOrDefault("ores", Boards.ALL.values().iterator().next());
			prefs.current = b.id();
		}
		return b;
	}

	public static List<String> rotationList(Data.BoardSettings prefs) {
		List<String> list = new ArrayList<>();
		for (String id : prefs.rotation) if (Boards.ALL.containsKey(id)) list.add(id);
		if (list.isEmpty()) list.addAll(Boards.ALL.keySet());
		return list;
	}

	public void onDisconnect(ServerPlayer player) {
		this.views.remove(player.getUUID());
		this.rotateTimers.remove(player.getUUID());
	}

	/** Called once a second. */
	public void tick() {
		// Snapshot live stats of online players into the saved data
		List<AdvancementHolder> advancements = Boards.visibleAdvancements(this.server);
		for (ServerPlayer p : this.server.getPlayerList().getPlayers()) {
			Data.PlayerInfo info = this.data.player(p.getUUID().toString());
			info.name = p.getPlainTextName();
			info.advancements = Boards.countAdvancements(p, advancements);
			info.lastSeen = System.currentTimeMillis();
			for (Boards.Board b : Boards.ALL.values()) {
				long v = b.value().applyAsLong(p.getStats(), info);
				Long old = info.values.put(b.id(), v);
				if (old == null || old != v) this.data.dirty = true;
			}
		}

		Map<String, Map<String, Line>> cache = new HashMap<>();
		for (ServerPlayer p : this.server.getPlayerList().getPlayers()) {
			Data.BoardSettings prefs = this.prefs(p);
			if (prefs.rotate && prefs.visible) {
				int t = this.rotateTimers.merge(p.getUUID(), 1, Integer::sum);
				if (t >= Math.max(3, prefs.rotateSeconds)) {
					this.rotateTimers.put(p.getUUID(), 0);
					List<String> list = rotationList(prefs);
					prefs.current = list.get((list.indexOf(prefs.current) + 1) % list.size());
					this.data.dirty = true;
				}
			} else {
				this.rotateTimers.remove(p.getUUID());
			}
			this.send(p, prefs, cache);
		}
	}

	/** Redraws one player's sidebar right away, after they change a setting. */
	public void refresh(ServerPlayer player) {
		this.rotateTimers.remove(player.getUUID());
		this.send(player, this.prefs(player), new HashMap<>());
	}

	private void send(ServerPlayer p, Data.BoardSettings prefs, Map<String, Map<String, Line>> cache) {
		UUID id = p.getUUID();
		View view = this.views.get(id);
		Boards.Board board = currentBoard(prefs);
		Objective objective = objective(board);

		if (!prefs.visible) {
			if (view != null) {
				p.connection.send(new ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_REMOVE));
				this.views.remove(id);
			}
			return;
		}

		int max = Math.max(1, Math.min(15, prefs.lines));
		Map<String, Line> lines = cache.computeIfAbsent(board.id() + "/" + max, k -> this.buildLines(board, max));
		String countdown = When.sidebarLine(p);
		if (countdown != null) {
			lines = new LinkedHashMap<>(lines);
			// Score 0 puts it below every player line
			lines.put(SESSION_LINE, new Line(0, Component.literal(countdown).withStyle(ChatFormatting.YELLOW), new FixedFormat(Component.empty())));
		}

		if (view == null) {
			view = new View();
			p.connection.send(new ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_ADD));
			p.connection.send(new ClientboundSetDisplayObjectivePacket(DisplaySlot.SIDEBAR, objective));
			for (Map.Entry<String, Line> e : lines.entrySet()) p.connection.send(score(e.getKey(), e.getValue()));
			this.views.put(id, view);
		} else {
			boolean boardChanged = !board.id().equals(view.board);
			if (boardChanged) p.connection.send(new ClientboundSetObjectivePacket(objective, ClientboundSetObjectivePacket.METHOD_CHANGE));
			for (String owner : view.shown.keySet()) {
				if (!lines.containsKey(owner)) p.connection.send(new ClientboundResetScorePacket(owner, OBJECTIVE));
			}
			for (Map.Entry<String, Line> e : lines.entrySet()) {
				if (boardChanged || !e.getValue().equals(view.shown.get(e.getKey()))) p.connection.send(score(e.getKey(), e.getValue()));
			}
		}
		view.board = board.id();
		view.shown = lines;
	}

	private Map<String, Line> buildLines(Boards.Board board, int max) {
		List<Map.Entry<String, Long>> rows = new ArrayList<>();
		for (Data.PlayerInfo info : this.data.players.values()) {
			if (info.name == null || info.name.isEmpty()) continue;
			rows.add(Map.entry(info.name, info.values.getOrDefault(board.id(), 0L)));
		}
		rows.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder()).thenComparing(Map.Entry.comparingByKey()));

		Map<String, Line> lines = new LinkedHashMap<>();
		int rank = 0;
		for (Map.Entry<String, Long> row : rows) {
			if (rank >= max) break;
			rank++;
			long v = row.getValue();
			ChatFormatting rankColor = switch (rank) {
				case 1 -> ChatFormatting.GOLD;
				case 2 -> ChatFormatting.GRAY;
				case 3 -> ChatFormatting.RED;
				default -> ChatFormatting.DARK_GRAY;
			};
			MutableComponent name = Component.literal(rank + ". ").withStyle(rankColor)
				.append(Component.literal(row.getKey()).withStyle(ChatFormatting.WHITE));
			String text = board.format() != null ? board.format().apply(v) : String.format("%,d", v);
			// The client sorts lines by score, highest first; ranks keep ties in our order.
			int sortKey = max - rank + 1;
			lines.put(row.getKey(), new Line(sortKey, name, new FixedFormat(Component.literal(text).withStyle(board.color()))));
		}
		return lines;
	}

	private static Objective objective(Boards.Board board) {
		Component title = Component.literal("★ " + board.title() + " ★").withStyle(board.color(), ChatFormatting.BOLD);
		return new Objective(DETACHED, OBJECTIVE, ObjectiveCriteria.DUMMY, title, ObjectiveCriteria.RenderType.INTEGER, false, null);
	}

	private static ClientboundSetScorePacket score(String owner, Line line) {
		return new ClientboundSetScorePacket(owner, OBJECTIVE, line.value(), Optional.of(line.display()), Optional.of(line.number()));
	}
}
