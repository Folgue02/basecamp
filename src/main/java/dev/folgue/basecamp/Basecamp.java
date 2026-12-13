package dev.folgue.basecamp;

import dev.folgue.basecamp.board.BoardCommand;
import dev.folgue.basecamp.board.Boards;
import dev.folgue.basecamp.board.Sidebar;
import dev.folgue.basecamp.board.StatsCommand;
import dev.folgue.basecamp.fun.FindCommand;
import dev.folgue.basecamp.fun.Firsts;
import dev.folgue.basecamp.fun.LastWords;
import dev.folgue.basecamp.fun.Records;
import dev.folgue.basecamp.fun.RecordsCommand;
import dev.folgue.basecamp.session.Recaps;
import dev.folgue.basecamp.session.When;
import dev.folgue.basecamp.mail.MailCommand;
import dev.folgue.basecamp.settings.ColorCommand;
import dev.folgue.basecamp.settings.SettingsCommand;
import dev.folgue.basecamp.settings.SitCommand;
import dev.folgue.basecamp.settings.Welcome;
import dev.folgue.basecamp.todo.TodoCommand;
import dev.folgue.basecamp.waypoint.CoordsCommand;
import dev.folgue.basecamp.waypoint.Pins;
import dev.folgue.basecamp.waypoint.WaypointCommand;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.stream.Stream;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Basecamp implements ModInitializer {
	public static final String MOD_ID = "basecamp";
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	private static Data data;
	private static Sidebar sidebar;
	private static int ticks;

	public static Data data() {
		return data;
	}

	public static Sidebar sidebar() {
		return sidebar;
	}

	@Override
	public void onInitialize() {
		CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
			BoardCommand.register(dispatcher);
			MailCommand.register(dispatcher);
			WaypointCommand.register(dispatcher);
			CoordsCommand.register(dispatcher);
			StatsCommand.register(dispatcher);
			TodoCommand.register(dispatcher);
			SettingsCommand.register(dispatcher);
			ColorCommand.register(dispatcher);
			SitCommand.register(dispatcher);
			RecordsCommand.register(dispatcher);
			Firsts.register(dispatcher);
			FindCommand.register(dispatcher);
			When.register(dispatcher);
		});

		ServerLifecycleEvents.SERVER_STARTED.register(server -> {
			Path file = server.getWorldPath(LevelResource.ROOT).resolve("basecamp.json");
			// Before the rename the mod was called Server Extras: carry its data over once
			Path legacy = server.getWorldPath(LevelResource.ROOT).resolve("serverextras.json");
			if (!Files.exists(file) && Files.exists(legacy)) {
				try {
					Files.move(legacy, file);
					LOGGER.info("Moved {} to {}", legacy.getFileName(), file.getFileName());
				} catch (IOException e) {
					LOGGER.warn("Could not move {} to {}", legacy, file, e);
				}
			}
			data = Data.load(file);
			Boards.visibleAdvancements(server);
			seedFromStatsFiles(server);
			Firsts.seed(server);
			sidebar = new Sidebar(server, data);
			ticks = 0;
			LOGGER.info("Basecamp loaded: {} known players, {} mails", data.players.size(), data.mail.size());
		});

		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> SitCommand.onEntityLoad(entity));

		ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
			if (data == null) return;
			if (source.getEntity() instanceof ServerPlayer killer) {
				Records.onKill(entity, killer);
				Firsts.onKill(entity, killer);
			}
			if (entity instanceof ServerPlayer p) LastWords.onDeath(p, source);
		});

		ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
			if (data != null) {
				Recaps.finish(server, false);
				data.save();
			}
			data = null;
			sidebar = null;
		});

		ServerTickEvents.END_SERVER_TICK.register(server -> {
			if (sidebar == null) return;
			ticks++;
			Records.tick(server, ticks);
			LastWords.tick(server);
			if (ticks % 20 == 0) {
				sidebar.tick();
				Welcome.tick(server);
				When.tick(server);
			}
			if (ticks % 10 == 0) {
				WaypointCommand.tick(server);
				Pins.tick(server);
				SitCommand.tick(server);
			}
			if (ticks % (20 * 60) == 0 && data.dirty) data.save();
		});

		ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
			if (data == null) return;
			boolean first = !data.players.containsKey(handler.player.getUUID().toString());
			data.player(handler.player.getUUID().toString()).name = handler.player.getPlainTextName();
			// Unread mail and open to-dos are shown in the welcome box, as each player chose in /settings
			Welcome.onJoin(handler.player, first);
			ColorCommand.apply(handler.player);
			Recaps.onJoin(handler.player);
			When.onJoin(handler.player);
		});

		ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
			if (sidebar != null) sidebar.onDisconnect(handler.player);
			if (data != null) data.player(handler.player.getUUID().toString()).lastSeen = System.currentTimeMillis();
			WaypointCommand.onDisconnect(handler.player);
			Welcome.onDisconnect(handler.player);
			Pins.onDisconnect(handler.player);
			SitCommand.onDisconnect(handler.player);
			Records.onDisconnect(handler.player);
			if (data != null) Recaps.onLeave(handler.player, server);
		});
	}

	/** Called from the mixin whenever a player picks up XP. */
	public static void onXpGained(UUID player, int amount) {
		if (data == null || amount <= 0) return;
		data.player(player.toString()).xpGathered += amount;
		data.dirty = true;
	}

	/**
	 * Fills in players who played before the mod was installed (or who are offline), using the
	 * vanilla stats files in the world folder, so the boards aren't empty on day one.
	 */
	private static void seedFromStatsFiles(MinecraftServer server) {
		Path dir = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
		if (!Files.isDirectory(dir)) return;
		try (Stream<Path> files = Files.list(dir)) {
			for (Path file : (Iterable<Path>) files::iterator) {
				String fileName = file.getFileName().toString();
				if (!fileName.endsWith(".json")) continue;
				UUID id;
				try {
					id = UUID.fromString(fileName.substring(0, fileName.length() - 5));
				} catch (IllegalArgumentException e) {
					continue;
				}
				Data.PlayerInfo info = data.player(id.toString());
				if (info.name == null || info.name.isEmpty()) {
					info.name = server.services().nameToIdCache().get(id).map(NameAndId::name).orElse("");
				}
				info.advancements = Boards.countAdvancements(server,
					server.getWorldPath(LevelResource.PLAYER_ADVANCEMENTS_DIR).resolve(fileName));
				ServerStatsCounter stats = new ServerStatsCounter(server, file);
				Records.seed(info, stats);
				for (Boards.Board b : Boards.ALL.values()) {
					info.values.put(b.id(), b.value().applyAsLong(stats, info));
				}
			}
		} catch (IOException e) {
			LOGGER.warn("Could not read player stats folder", e);
		}
	}
}
