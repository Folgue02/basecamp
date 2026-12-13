package dev.folgue.basecamp.session;

import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.board.Boards;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Blocks;

/**
 * Keeps a summary of each play session: it starts when the first player joins an empty
 * server and ends when the last one leaves (or with /when end).
 */
public final class Recaps {
	/** Sessions shorter than this aren't saved (a quick log in to check something). */
	private static final long MIN_LENGTH_MS = 5 * 60 * 1000;
	private static final int KEEP = 20;

	private static final class Part {
		String name;
		long joinedAt;
		long playedMs;
		long[] start;
		long[] end;
	}

	private static final class Play {
		long start;
		final Map<String, Part> parts = new LinkedHashMap<>();
		final List<String> deaths = new ArrayList<>();
		final List<String> highlights = new ArrayList<>();
	}

	private static Play current;

	/** ores, diamonds, advancements, mobs, deaths, blocks */
	private static long[] values(ServerPlayer p) {
		ServerStatsCounter s = p.getStats();
		Data.PlayerInfo info = Basecamp.data().player(p.getUUID().toString());
		return new long[] {
			Boards.ALL.get("ores").value().applyAsLong(s, info),
			s.getValue(Stats.BLOCK_MINED, Blocks.DIAMOND_ORE) + s.getValue(Stats.BLOCK_MINED, Blocks.DEEPSLATE_DIAMOND_ORE),
			Boards.countAdvancements(p, Boards.visibleAdvancements(p.level().getServer())),
			s.getValue(Stats.CUSTOM, Stats.MOB_KILLS),
			s.getValue(Stats.CUSTOM, Stats.DEATHS),
			Boards.ALL.get("blocks").value().applyAsLong(s, info)
		};
	}

	public static void onJoin(ServerPlayer p) {
		long now = System.currentTimeMillis();
		if (current == null) {
			current = new Play();
			current.start = now;
		}
		Part part = current.parts.get(p.getUUID().toString());
		if (part == null) {
			part = new Part();
			part.start = values(p);
			current.parts.put(p.getUUID().toString(), part);
		}
		part.name = p.getPlainTextName();
		part.joinedAt = now;
	}

	public static void onLeave(ServerPlayer p, MinecraftServer server) {
		if (current == null) return;
		Part part = current.parts.get(p.getUUID().toString());
		if (part != null && part.joinedAt > 0) {
			part.end = values(p);
			part.playedMs += System.currentTimeMillis() - part.joinedAt;
			part.joinedAt = 0;
		}
		boolean anyoneLeft = server.getPlayerList().getPlayers().stream().anyMatch(o -> o != p);
		if (!anyoneLeft) finish(server, false);
	}

	public static void onDeath(ServerPlayer p, String message) {
		if (current != null && current.deaths.size() < 30) current.deaths.add(message);
	}

	public static void highlight(String text) {
		if (current != null && current.highlights.size() < 30) current.highlights.add(text);
	}

	/**
	 * Ends the current play session and saves its recap. With show, it's also shown to everyone
	 * online, and a new session starts for them (used by /when end).
	 */
	public static Data.Recap finish(MinecraftServer server, boolean show) {
		Play play = current;
		current = null;
		if (play == null) return null;
		long now = System.currentTimeMillis();
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			Part part = play.parts.get(p.getUUID().toString());
			if (part != null && part.joinedAt > 0) {
				part.end = values(p);
				part.playedMs += now - part.joinedAt;
				part.joinedAt = 0;
			}
		}

		Data data = Basecamp.data();
		Data.Recap recap = new Data.Recap();
		recap.start = play.start;
		recap.end = now;
		for (Part part : play.parts.values()) {
			if (part.end == null) continue;
			Data.PlayerRecap r = new Data.PlayerRecap();
			r.name = part.name;
			r.playedMs = part.playedMs;
			r.ores = part.end[0] - part.start[0];
			r.diamonds = part.end[1] - part.start[1];
			r.advancements = part.end[2] - part.start[2];
			r.mobs = part.end[3] - part.start[3];
			r.deaths = part.end[4] - part.start[4];
			r.blocks = part.end[5] - part.start[5];
			recap.players.add(r);
		}
		recap.deaths.addAll(play.deaths);
		recap.highlights.addAll(play.highlights);
		recap.todosDone = (int) data.tasks.stream().filter(t -> t.done && t.doneAt >= play.start && t.doneAt <= now).count();

		if (now - play.start >= MIN_LENGTH_MS) {
			data.recaps.add(recap);
			while (data.recaps.size() > KEEP) data.recaps.remove(0);
			data.dirty = true;
		}
		if (show) {
			for (ServerPlayer p : server.getPlayerList().getPlayers()) {
				show(p, recap);
				onJoin(p);
			}
		}
		return recap;
	}

	public static Data.Recap last() {
		List<Data.Recap> list = Basecamp.data().recaps;
		return list.isEmpty() ? null : list.get(list.size() - 1);
	}

	private static long sum(Data.Recap r, java.util.function.ToLongFunction<Data.PlayerRecap> f) {
		long total = 0;
		for (Data.PlayerRecap p : r.players) total += f.applyAsLong(p);
		return total;
	}

	/** One line for the join box. */
	public static Component joinLine(ServerPlayer viewer, Data.Recap r) {
		StringBuilder parts = new StringBuilder();
		long diamonds = sum(r, p -> p.diamonds), deaths = sum(r, p -> p.deaths), adv = sum(r, p -> p.advancements);
		if (diamonds > 0) parts.append(" · ").append(diamonds).append(diamonds == 1 ? " diamond" : " diamonds");
		if (adv > 0) parts.append(" · ").append(adv).append(adv == 1 ? " advancement" : " advancements");
		parts.append(" · ").append(deaths).append(deaths == 1 ? " death" : " deaths");
		if (!r.highlights.isEmpty()) parts.append(" · ").append(r.highlights.size()).append(" highlight").append(r.highlights.size() == 1 ? "" : "s");
		return Component.literal("↺ ").withStyle(ChatFormatting.DARK_AQUA)
			.append(Component.literal("Last session ").withStyle(ChatFormatting.WHITE))
			.append(Component.literal(When.formatShort(r.start, viewer) + ", " + When.duration(r.end - r.start) + parts).withStyle(ChatFormatting.GRAY))
			.append(Component.literal("  [Details]").withStyle(s -> s.withColor(ChatFormatting.DARK_AQUA)
				.withClickEvent(new ClickEvent.RunCommand("/when recap"))));
	}

	public static void show(ServerPlayer viewer, Data.Recap r) {
		viewer.sendSystemMessage(Ui.header(Ui.Theme.SESSION, "↺", "Session Recap"));
		viewer.sendSystemMessage(Component.literal(When.formatWhen(r.start, viewer) + " – " + When.formatTime(r.end, viewer)
			+ "  (" + When.duration(r.end - r.start) + ")").withStyle(ChatFormatting.WHITE));
		for (Data.PlayerRecap p : r.players) {
			MutableComponent row = Component.literal("☺ ").withStyle(ChatFormatting.DARK_AQUA)
				.append(Component.literal(p.name).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
				.append(Component.literal("  " + When.duration(p.playedMs)).withStyle(ChatFormatting.GRAY));
			stat(row, "⛏ ", p.ores, " ore pts", ChatFormatting.AQUA);
			stat(row, "♦ ", p.diamonds, "", ChatFormatting.AQUA);
			stat(row, "★ ", p.advancements, " adv", ChatFormatting.GREEN);
			stat(row, "⚔ ", p.mobs, " mobs", ChatFormatting.RED);
			stat(row, "☠ ", p.deaths, "", ChatFormatting.DARK_RED);
			row.withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(Component.literal(
				"Ore points: " + p.ores + "\nDiamonds: " + p.diamonds + "\nAdvancements: " + p.advancements
					+ "\nMobs killed: " + p.mobs + "\nDeaths: " + p.deaths + "\nBlocks mined: " + p.blocks))));
			viewer.sendSystemMessage(row);
		}
		for (String d : r.deaths) viewer.sendSystemMessage(Component.literal("☠ " + d).withStyle(ChatFormatting.DARK_GRAY));
		for (String h : r.highlights) viewer.sendSystemMessage(Component.literal("✦ " + h).withStyle(ChatFormatting.LIGHT_PURPLE));
		if (r.todosDone > 0) {
			viewer.sendSystemMessage(Component.literal("☑ " + r.todosDone + " to-do" + (r.todosDone == 1 ? "" : "s") + " finished").withStyle(ChatFormatting.BLUE));
		}
		viewer.sendSystemMessage(Ui.footer(Ui.Theme.SESSION));
	}

	private static void stat(MutableComponent row, String icon, long value, String unit, ChatFormatting color) {
		if (value <= 0) return;
		row.append(Component.literal("  " + icon + value + unit).withStyle(color));
	}

	private Recaps() {
	}
}
