package dev.folgue.basecamp.board;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.storage.LevelResource;

/** /stats [player]: every leaderboard number for one player, with their rank. */
public final class StatsCommand {
	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("stats")
			.executes(c -> {
				ServerPlayer self = c.getSource().getPlayerOrException();
				return show(c, self.getUUID().toString());
			})
			.then(Commands.argument("player", StringArgumentType.word())
				.suggests((c, b) -> SharedSuggestionProvider.suggest(
					Basecamp.data().players.values().stream().map(p -> p.name).filter(n -> n != null && !n.isEmpty()).toList(), b))
				.executes(c -> {
					String name = StringArgumentType.getString(c, "player");
					for (Map.Entry<String, Data.PlayerInfo> e : Basecamp.data().players.entrySet()) {
						if (name.equalsIgnoreCase(e.getValue().name)) return show(c, e.getKey());
					}
					c.getSource().sendFailure(Component.literal("No stats for \"" + name + "\". They need to have joined this server."));
					return 0;
				})));
	}

	private static int show(CommandContext<CommandSourceStack> c, String uuid) {
		MinecraftServer server = c.getSource().getServer();
		Data data = Basecamp.data();
		Data.PlayerInfo info = data.player(uuid);
		ServerPlayer online = server.getPlayerList().getPlayer(UUID.fromString(uuid));

		String status;
		if (online != null) status = "online now";
		else if (info.lastSeen > 0) status = "last seen " + ago(info.lastSeen);
		else status = "offline";

		c.getSource().sendSystemMessage(Ui.header(Ui.Theme.STATS, "★", info.name));
		MutableComponent statusLine = Component.literal(online != null ? "● " : "○ ").withStyle(online != null ? ChatFormatting.GREEN : ChatFormatting.DARK_GRAY)
			.append(Component.literal(status.substring(0, 1).toUpperCase() + status.substring(1))
				.withStyle(online != null ? ChatFormatting.GREEN : ChatFormatting.GRAY));
		if (online != null && online != c.getSource().getPlayer()) {
			statusLine.append(Component.literal("  [Pin]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
				.withClickEvent(new ClickEvent.RunCommand("/pin player " + info.name))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Follow " + info.name + " in a bar at the top of your screen")))));
		}
		c.getSource().sendSystemMessage(statusLine);

		int players = (int) data.players.values().stream().filter(p -> p.name != null && !p.name.isEmpty()).count();
		ServerStatsCounter stats = online != null ? online.getStats() : loadStats(server, uuid);

		for (Boards.Board b : Boards.ALL.values()) {
			long v = info.values.getOrDefault(b.id(), 0L);
			// Rank = 1 + number of players with a strictly higher value
			int rank = 1;
			for (Data.PlayerInfo other : data.players.values()) {
				if (other.name == null || other.name.isEmpty()) continue;
				if (other.values.getOrDefault(b.id(), 0L) > v) rank++;
			}
			String text = b.format() != null ? b.format().apply(v) : String.format("%,d", v);
			ChatFormatting rankColor = switch (rank) {
				case 1 -> ChatFormatting.GOLD;
				case 2 -> ChatFormatting.GRAY;
				case 3 -> ChatFormatting.RED;
				default -> ChatFormatting.DARK_GRAY;
			};

			MutableComponent hover = Component.literal(b.title()).withStyle(b.color(), ChatFormatting.BOLD)
				.append(Component.literal("\nClick to show this board in your sidebar").withStyle(ChatFormatting.GRAY)
					.withStyle(x -> x.withBold(false)));
			if (b.id().equals("ores") && stats != null) hover.append(oreBreakdown(stats));

			MutableComponent row = Component.literal("  " + b.title() + ": ").withStyle(s -> s.withColor(ChatFormatting.GRAY)
					.withHoverEvent(new HoverEvent.ShowText(hover))
					.withClickEvent(new ClickEvent.RunCommand("/board set " + b.id())))
				.append(Component.literal(text).withStyle(b.color()))
				.append(Component.literal("  #" + rank + (players > 1 ? " of " + players : "")).withStyle(rankColor));
			if (b.id().equals("ores")) row.append(Component.literal(" (hover)").withStyle(ChatFormatting.DARK_GRAY));
			c.getSource().sendSystemMessage(row);
		}
		c.getSource().sendSystemMessage(Ui.footer(Ui.Theme.STATS));
		return 1;
	}

	/** Ores mined, stone and deepslate variants together, with the points they gave. */
	private static Component oreBreakdown(ServerStatsCounter stats) {
		Map<String, Block> firstBlock = new LinkedHashMap<>();
		Map<String, long[]> counts = new LinkedHashMap<>(); // key -> {mined, points}
		for (Map.Entry<Block, Integer> e : Boards.ORE_POINTS.entrySet()) {
			String key = BuiltInRegistries.BLOCK.getKey(e.getKey()).getPath().replace("deepslate_", "");
			firstBlock.putIfAbsent(key, e.getKey());
			long mined = stats.getValue(Stats.BLOCK_MINED, e.getKey());
			long[] c = counts.computeIfAbsent(key, k -> new long[2]);
			c[0] += mined;
			c[1] += mined * e.getValue();
		}
		MutableComponent out = Component.literal("\n");
		List<String> keys = new ArrayList<>(counts.keySet());
		for (String key : keys) {
			long[] c = counts.get(key);
			out.append(Component.literal("\n"))
				.append(firstBlock.get(key).getName().withStyle(c[0] > 0 ? ChatFormatting.WHITE : ChatFormatting.DARK_GRAY))
				.append(Component.literal(": " + c[0] + " mined").withStyle(c[0] > 0 ? ChatFormatting.GRAY : ChatFormatting.DARK_GRAY))
				.append(Component.literal(c[1] > 0 ? "  +" + c[1] : "").withStyle(ChatFormatting.AQUA));
		}
		return out;
	}

	private static ServerStatsCounter loadStats(MinecraftServer server, String uuid) {
		Path file = server.getWorldPath(LevelResource.PLAYER_STATS_DIR).resolve(uuid + ".json");
		return Files.isRegularFile(file) ? new ServerStatsCounter(server, file) : null;
	}

	private static String ago(long millis) {
		long s = (System.currentTimeMillis() - millis) / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		return (s / 86400) + "d ago";
	}

	private StatsCommand() {
	}
}
