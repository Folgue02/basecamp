package dev.folgue.basecamp.board;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.fun.Records;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.LongFunction;
import java.util.function.ToLongBiFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** All the leaderboards the sidebar can show. */
public final class Boards {
	public record Board(String id, String title, ChatFormatting color, ToLongBiFunction<ServerStatsCounter, Data.PlayerInfo> value,
			LongFunction<String> format, String info) {
	}

	public static final Map<String, Board> ALL = new LinkedHashMap<>();

	private static void add(String id, String title, ChatFormatting color, ToLongBiFunction<ServerStatsCounter, Data.PlayerInfo> value) {
		add(id, title, color, value, null);
	}

	private static void add(String id, String title, ChatFormatting color, ToLongBiFunction<ServerStatsCounter, Data.PlayerInfo> value,
			LongFunction<String> format) {
		add(id, title, color, value, format, null);
	}

	private static void add(String id, String title, ChatFormatting color, ToLongBiFunction<ServerStatsCounter, Data.PlayerInfo> value,
			LongFunction<String> format, String info) {
		ALL.put(id, new Board(id, title, color, value, format, info));
	}

	private static long custom(ServerStatsCounter s, Identifier stat) {
		return s.getValue(Stats.CUSTOM, stat);
	}

	private static long mined(ServerStatsCounter s, Block... blocks) {
		long total = 0;
		for (Block b : blocks) total += s.getValue(Stats.BLOCK_MINED, b);
		return total;
	}

	private static final Identifier[] TRAVEL = {
		Stats.WALK_ONE_CM, Stats.CROUCH_ONE_CM, Stats.SPRINT_ONE_CM, Stats.WALK_ON_WATER_ONE_CM, Stats.CLIMB_ONE_CM,
		Stats.FLY_ONE_CM, Stats.WALK_UNDER_WATER_ONE_CM, Stats.MINECART_ONE_CM, Stats.BOAT_ONE_CM, Stats.PIG_ONE_CM,
		Stats.HAPPY_GHAST_ONE_CM, Stats.HORSE_ONE_CM, Stats.AVIATE_ONE_CM, Stats.SWIM_ONE_CM, Stats.STRIDER_ONE_CM,
		Stats.NAUTILUS_ONE_CM
	};

	/** Points per ore for the "ores" board. Stone and deepslate variants are worth the same. */
	public static final Map<Block, Integer> ORE_POINTS = new LinkedHashMap<>();

	static {
		ORE_POINTS.put(Blocks.COAL_ORE, 1);
		ORE_POINTS.put(Blocks.DEEPSLATE_COAL_ORE, 1);
		ORE_POINTS.put(Blocks.COPPER_ORE, 1);
		ORE_POINTS.put(Blocks.DEEPSLATE_COPPER_ORE, 1);
		ORE_POINTS.put(Blocks.NETHER_QUARTZ_ORE, 1);
		ORE_POINTS.put(Blocks.NETHER_GOLD_ORE, 1);
		ORE_POINTS.put(Blocks.IRON_ORE, 2);
		ORE_POINTS.put(Blocks.DEEPSLATE_IRON_ORE, 2);
		ORE_POINTS.put(Blocks.REDSTONE_ORE, 2);
		ORE_POINTS.put(Blocks.DEEPSLATE_REDSTONE_ORE, 2);
		ORE_POINTS.put(Blocks.LAPIS_ORE, 3);
		ORE_POINTS.put(Blocks.DEEPSLATE_LAPIS_ORE, 3);
		ORE_POINTS.put(Blocks.GOLD_ORE, 4);
		ORE_POINTS.put(Blocks.DEEPSLATE_GOLD_ORE, 4);
		ORE_POINTS.put(Blocks.EMERALD_ORE, 8);
		ORE_POINTS.put(Blocks.DEEPSLATE_EMERALD_ORE, 8);
		ORE_POINTS.put(Blocks.DIAMOND_ORE, 10);
		ORE_POINTS.put(Blocks.DEEPSLATE_DIAMOND_ORE, 10);
		ORE_POINTS.put(Blocks.ANCIENT_DEBRIS, 15);
	}

	static {
		add("xp", "XP Gathered", ChatFormatting.GREEN, (s, p) -> p.xpGathered);
		add("ores", "Ore Score", ChatFormatting.AQUA, (s, p) -> {
			long total = 0;
			for (Map.Entry<Block, Integer> e : ORE_POINTS.entrySet()) total += (long) s.getValue(Stats.BLOCK_MINED, e.getKey()) * e.getValue();
			return total;
		}, null, "Points per ore mined:\n"
			+ "Coal, Copper, Quartz, Nether Gold: 1\n"
			+ "Iron, Redstone: 2\n"
			+ "Lapis: 3\n"
			+ "Gold: 4\n"
			+ "Emerald: 8\n"
			+ "Diamond: 10\n"
			+ "Ancient Debris: 15");
		add("debris", "Ancient Debris", ChatFormatting.GOLD, (s, p) -> mined(s, Blocks.ANCIENT_DEBRIS));
		add("advancements", "Advancements", ChatFormatting.DARK_GREEN, (s, p) -> p.advancements,
			v -> Boards.advancementTotal > 0 ? v + "/" + Boards.advancementTotal : String.valueOf(v));
		add("mobs", "Mobs Killed", ChatFormatting.RED, (s, p) -> custom(s, Stats.MOB_KILLS));
		add("deaths", "Deaths", ChatFormatting.DARK_RED, (s, p) -> custom(s, Stats.DEATHS));
		add("blocks", "Blocks Mined", ChatFormatting.YELLOW, (s, p) -> {
			long total = 0;
			for (Block b : BuiltInRegistries.BLOCK) total += s.getValue(Stats.BLOCK_MINED, b);
			return total;
		});
		add("playtime", "Time Played", ChatFormatting.LIGHT_PURPLE, (s, p) -> custom(s, Stats.PLAY_TIME), Boards::formatTicks);
		add("distance", "Distance Travelled", ChatFormatting.BLUE, (s, p) -> {
			long cm = 0;
			for (Identifier id : TRAVEL) cm += custom(s, id);
			return cm;
		}, cm -> cm >= 100_000 ? String.format("%.1f km", cm / 100_000.0) : (cm / 100) + " m");
		add("trades", "Villager Trades", ChatFormatting.DARK_PURPLE, (s, p) -> custom(s, Stats.TRADED_WITH_VILLAGER));
		add("pvp", "Player Kills", ChatFormatting.DARK_GRAY, (s, p) -> custom(s, Stats.PLAYER_KILLS));
		// Personal records measured by Basecamp itself (see /records)
		for (Records.Kind k : Records.ALL.values()) {
			String id = k.id();
			add(id, k.title(), k.color(), (s, p) -> p.records.getOrDefault(id, 0L), k.format());
		}
	}

	/** Advancements that show up in the advancements screen (recipe unlocks and other hidden ones don't count). */
	/** How many advancements exist, shown as "12/125" on the board. */
	public static int advancementTotal = 0;

	public static List<AdvancementHolder> visibleAdvancements(MinecraftServer server) {
		List<AdvancementHolder> list = new ArrayList<>();
		for (AdvancementHolder h : server.getAdvancements().getAllAdvancements()) {
			if (h.value().display().isPresent()) list.add(h);
		}
		advancementTotal = list.size();
		return list;
	}

	public static int countAdvancements(ServerPlayer player, List<AdvancementHolder> visible) {
		int done = 0;
		for (AdvancementHolder h : visible) if (player.getAdvancements().getOrStartProgress(h).isDone()) done++;
		return done;
	}

	/** Counts completed advancements in an offline player's world/players/advancements/<uuid>.json. */
	public static int countAdvancements(MinecraftServer server, Path file) {
		if (!Files.isRegularFile(file)) return 0;
		int done = 0;
		try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
			for (Map.Entry<String, JsonElement> e : root.entrySet()) {
				if (!e.getValue().isJsonObject()) continue;
				JsonElement doneEl = e.getValue().getAsJsonObject().get("done");
				if (doneEl == null || !doneEl.getAsBoolean()) continue;
				Identifier id = Identifier.tryParse(e.getKey());
				AdvancementHolder h = id == null ? null : server.getAdvancements().get(id);
				if (h != null && h.value().display().isPresent()) done++;
			}
		} catch (Exception e) {
			Basecamp.LOGGER.warn("Could not read advancements file {}", file, e);
		}
		return done;
	}

	public static String formatTicks(long ticks) {
		long minutes = ticks / 20 / 60;
		long hours = minutes / 60;
		if (hours > 0) return hours + "h " + (minutes % 60) + "m";
		return minutes + "m";
	}

	private Boards() {
	}
}
