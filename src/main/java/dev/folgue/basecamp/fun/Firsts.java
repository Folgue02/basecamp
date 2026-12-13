package dev.folgue.basecamp.fun;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.session.Recaps;
import dev.folgue.basecamp.session.When;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.storage.LevelResource;

/** Who did what first on the server. Announced once; /firsts lists them with dates. */
public final class Firsts {
	/** Advancement id to what it means. Kept in rough order of progression. */
	private static final Map<String, String> ADVANCEMENTS = new LinkedHashMap<>();
	/** Boss kills, which have no advancement of their own. */
	private static final Map<EntityType<?>, String> KILLS = new LinkedHashMap<>();
	/** Every first, in display order: id to description. */
	private static final Map<String, String> ALL = new LinkedHashMap<>();

	static {
		ADVANCEMENTS.put("minecraft:story/mine_diamond", "mine a diamond");
		ADVANCEMENTS.put("minecraft:adventure/trade", "trade with a villager");
		ADVANCEMENTS.put("minecraft:husbandry/tame_an_animal", "tame an animal");
		ADVANCEMENTS.put("minecraft:story/enter_the_nether", "enter the Nether");
		ADVANCEMENTS.put("minecraft:nether/find_fortress", "find a Nether fortress");
		ADVANCEMENTS.put("minecraft:nether/find_bastion", "find a bastion");
		ADVANCEMENTS.put("minecraft:nether/obtain_blaze_rod", "get a blaze rod");
		ADVANCEMENTS.put("minecraft:nether/obtain_ancient_debris", "find ancient debris");
		ADVANCEMENTS.put("minecraft:story/follow_ender_eye", "find a stronghold");
		ADVANCEMENTS.put("minecraft:story/enter_the_end", "enter the End");
		ADVANCEMENTS.put("minecraft:end/kill_dragon", "kill the Ender Dragon");
		ADVANCEMENTS.put("minecraft:end/find_end_city", "find an End city");
		ADVANCEMENTS.put("minecraft:end/elytra", "get elytra");
		ADVANCEMENTS.put("minecraft:adventure/totem_of_undying", "cheat death with a totem");
		ADVANCEMENTS.put("minecraft:adventure/hero_of_the_village", "win a raid");
		ADVANCEMENTS.put("minecraft:nether/summon_wither", "summon the Wither");
		ADVANCEMENTS.put("minecraft:nether/netherite_armor", "wear full netherite");
		ADVANCEMENTS.put("minecraft:nether/create_full_beacon", "build a full beacon");
		KILLS.put(EntityTypes.ELDER_GUARDIAN, "kill an elder guardian");
		KILLS.put(EntityTypes.WITHER, "kill the Wither");
		KILLS.put(EntityTypes.WARDEN, "kill a Warden");
		ALL.putAll(ADVANCEMENTS);
		for (Map.Entry<EntityType<?>, String> e : KILLS.entrySet()) ALL.put(killId(e.getKey()), e.getValue());
	}

	private static String killId(EntityType<?> type) {
		return "kill:" + EntityType.getKey(type);
	}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("firsts").executes(Firsts::list));
	}

	/** Called from the mixin when a player completes an advancement. */
	public static void onAdvancement(ServerPlayer p, AdvancementHolder holder) {
		if (Basecamp.data() == null) return;
		String id = holder.id().toString();
		if (ADVANCEMENTS.containsKey(id)) claim(p, id);
	}

	public static void onKill(LivingEntity victim, ServerPlayer killer) {
		if (KILLS.containsKey(victim.getType())) claim(killer, killId(victim.getType()));
	}

	private static void claim(ServerPlayer p, String id) {
		Data data = Basecamp.data();
		if (data.firsts.containsKey(id)) return;
		Data.First f = new Data.First();
		f.player = p.getUUID().toString();
		f.name = p.getPlainTextName();
		f.at = System.currentTimeMillis();
		data.firsts.put(id, f);
		data.dirty = true;

		String what = ALL.get(id);
		Component msg = Component.literal("✦ ").withStyle(ChatFormatting.LIGHT_PURPLE)
			.append(Component.literal("FIRST! ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD))
			.append(Component.literal(f.name).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
			.append(Component.literal(" is the first on the server to " + what + ".").withStyle(ChatFormatting.LIGHT_PURPLE));
		Ui.announce(p.level().getServer(), prefs -> prefs.notifyFirsts, msg);
		Recaps.highlight(f.name + " was the first to " + what);
	}

	/**
	 * Fills in firsts from before Basecamp, using the dates in the advancement files (and boss
	 * kills in the stats files, whose dates are unknown). Nothing is announced.
	 */
	public static void seed(MinecraftServer server) {
		Data data = Basecamp.data();
		Path advDir = server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR);
		DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z", Locale.ROOT);
		if (Files.isDirectory(advDir)) {
			try (Stream<Path> files = Files.list(advDir)) {
				for (Path file : (Iterable<Path>) files::iterator) {
					UUID uuid = uuidOf(file);
					if (uuid == null) continue;
					try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
						JsonObject root = JsonParser.parseReader(r).getAsJsonObject();
						for (String id : ADVANCEMENTS.keySet()) {
							JsonElement el = root.get(id);
							if (el == null || !el.isJsonObject()) continue;
							JsonObject adv = el.getAsJsonObject();
							if (adv.get("done") == null || !adv.get("done").getAsBoolean()) continue;
							// Done when the last criterion was met
							long at = 0;
							JsonObject criteria = adv.getAsJsonObject("criteria");
							if (criteria != null) {
								for (Map.Entry<String, JsonElement> c : criteria.entrySet()) {
									try {
										at = Math.max(at, ZonedDateTime.parse(c.getValue().getAsString(), fmt).toInstant().toEpochMilli());
									} catch (Exception ignored) {
									}
								}
							}
							Data.First existing = data.firsts.get(id);
							// Keep the earliest date if several players have it
							if (existing == null || (at > 0 && (existing.at == 0 || at < existing.at))) {
								data.firsts.put(id, first(server, uuid, at));
								data.dirty = true;
							}
						}
					} catch (Exception e) {
						Basecamp.LOGGER.warn("Could not read advancements file {}", file, e);
					}
				}
			} catch (Exception e) {
				Basecamp.LOGGER.warn("Could not read advancements folder", e);
			}
		}

		Path statsDir = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
		if (!Files.isDirectory(statsDir)) return;
		try (Stream<Path> files = Files.list(statsDir)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				UUID uuid = uuidOf(file);
				if (uuid == null) continue;
				ServerStatsCounter stats = new ServerStatsCounter(server, file);
				for (EntityType<?> type : KILLS.keySet()) {
					String id = killId(type);
					if (!data.firsts.containsKey(id) && stats.getValue(Stats.ENTITY_KILLED, type) > 0) {
						data.firsts.put(id, first(server, uuid, 0));
						data.dirty = true;
					}
				}
			}
		} catch (Exception e) {
			Basecamp.LOGGER.warn("Could not read player stats folder", e);
		}
	}

	private static UUID uuidOf(Path file) {
		String n = file.getFileName().toString();
		if (!n.endsWith(".json")) return null;
		try {
			return UUID.fromString(n.substring(0, n.length() - 5));
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static Data.First first(MinecraftServer server, UUID uuid, long at) {
		Data.First f = new Data.First();
		f.player = uuid.toString();
		Data.PlayerInfo info = Basecamp.data().players.get(f.player);
		f.name = info != null && info.name != null && !info.name.isEmpty() ? info.name
			: server.services().nameToIdCache().get(uuid).map(NameAndId::name).orElse("someone");
		f.at = at;
		return f;
	}

	private static int list(CommandContext<CommandSourceStack> c) {
		ServerPlayer viewer = c.getSource().getPlayer();
		Data data = Basecamp.data();
		int done = 0;
		c.getSource().sendSystemMessage(Ui.header(Ui.Theme.STATS, "✪", "Firsts"));
		for (Map.Entry<String, String> e : ALL.entrySet()) {
			Data.First f = data.firsts.get(e.getKey());
			String what = Character.toUpperCase(e.getValue().charAt(0)) + e.getValue().substring(1);
			MutableComponent row;
			if (f == null) {
				row = Component.literal("○ " + what).withStyle(ChatFormatting.DARK_GRAY)
					.append(Component.literal("  up for grabs").withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC));
			} else {
				done++;
				row = Component.literal("✦ ").withStyle(ChatFormatting.LIGHT_PURPLE)
					.append(Component.literal(what).withStyle(ChatFormatting.WHITE))
					.append(Component.literal("  " + f.name).withStyle(ChatFormatting.LIGHT_PURPLE))
					.append(Component.literal(f.at > 0 ? "  " + When.formatDate(f.at, viewer) : "  before Basecamp").withStyle(ChatFormatting.DARK_GRAY));
			}
			c.getSource().sendSystemMessage(row);
		}
		c.getSource().sendSystemMessage(Component.literal(done + " of " + ALL.size() + " claimed").withStyle(ChatFormatting.GRAY));
		c.getSource().sendSystemMessage(Ui.footer(Ui.Theme.STATS));
		return 1;
	}

	private Firsts() {
	}
}
