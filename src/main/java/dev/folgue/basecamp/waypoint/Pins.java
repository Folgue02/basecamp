package dev.folgue.basecamp.waypoint;

import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

/**
 * A spot pinned in a boss bar at the top of one player's screen, with live distance and
 * direction, so you can find your way without opening chat. Each player has their own pin.
 */
public final class Pins {
	private static final class Bar {
		final ServerBossEvent event;
		/** Distance when the pin was first shown, so the bar fills up as you get closer. */
		double startDistance = -1;
		String key;
		/** The player object and dimension it was sent to; both change on death and dimension travel. */
		ServerPlayer shownTo;
		String shownIn;

		Bar(ServerBossEvent event) {
			this.event = event;
		}
	}

	private static final Map<UUID, Bar> bars = new HashMap<>();

	private static Data.Prefs prefs(ServerPlayer p) {
		return Basecamp.data().prefs(p.getUUID().toString());
	}

	/** Pins another player: the bar follows them while they're online. */
	public static void pinPlayer(ServerPlayer p, ServerPlayer target) {
		Data.Pin pin = new Data.Pin();
		pin.player = target.getUUID().toString();
		pin.label = target.getPlainTextName();
		copyPosition(pin, target);
		prefs(p).pin = pin;
		Basecamp.data().dirty = true;
		update(p);
		if (prefs(target).notifyPinned) {
			target.sendSystemMessage(Component.literal("⚑ " + p.getPlainTextName() + " pinned you: they can see where you are.").withStyle(ChatFormatting.GRAY));
		}
	}

	private static void copyPosition(Data.Pin pin, ServerPlayer target) {
		pin.dimension = target.level().dimension().identifier().toString();
		pin.x = target.getBlockX();
		pin.y = target.getBlockY();
		pin.z = target.getBlockZ();
	}

	public static void pin(ServerPlayer p, String label, String dimension, int x, int y, int z) {
		Data.Pin pin = new Data.Pin();
		pin.label = label;
		pin.dimension = dimension;
		pin.x = x;
		pin.y = y;
		pin.z = z;
		prefs(p).pin = pin;
		Basecamp.data().dirty = true;
		update(p);
	}

	/** Returns false if nothing was pinned. */
	public static boolean unpin(ServerPlayer p) {
		Data.Prefs prefs = prefs(p);
		boolean had = prefs.pin != null;
		prefs.pin = null;
		Basecamp.data().dirty = true;
		remove(p);
		return had;
	}

	public static void onDisconnect(ServerPlayer p) {
		remove(p);
	}

	private static void remove(ServerPlayer p) {
		Bar bar = bars.remove(p.getUUID());
		if (bar != null) bar.event.removeAllPlayers();
	}

	/** Called twice a second. */
	public static void tick(MinecraftServer server) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (prefs(p).pin != null || bars.containsKey(p.getUUID())) update(p);
		}
	}

	private static void update(ServerPlayer p) {
		Data.Pin pin = prefs(p).pin;
		if (pin == null) {
			remove(p);
			return;
		}
		Bar bar = bars.get(p.getUUID());
		if (bar == null) {
			bar = new Bar(new ServerBossEvent(UUID.randomUUID(), Component.empty(), BossEvent.BossBarColor.GREEN, BossEvent.BossBarOverlay.NOTCHED_10));
			bars.put(p.getUUID(), bar);
		}
		// Re-send after respawning (new player object) or changing dimension (the client clears boss bars)
		String dimNow = p.level().dimension().identifier().toString();
		if (bar.shownTo != p || !dimNow.equals(bar.shownIn)) {
			bar.event.removeAllPlayers();
			bar.event.addPlayer(p);
			bar.shownTo = p;
			bar.shownIn = dimNow;
		}
		// A pinned player: follow them while they're online, otherwise keep where they were last
		ServerPlayer target = null;
		if (pin.player != null) {
			target = p.level().getServer().getPlayerList().getPlayer(UUID.fromString(pin.player));
			if (target != null) {
				copyPosition(pin, target);
				pin.label = target.getPlainTextName();
			}
		}

		// A new pin restarts the progress (a moving player keeps the same key)
		String key = pin.player != null ? "player|" + pin.player
			: pin.label + "|" + pin.dimension + "|" + pin.x + "|" + pin.y + "|" + pin.z;
		if (!key.equals(bar.key)) {
			bar.key = key;
			bar.startDistance = -1;
		}

		String coords = pin.x + ", " + pin.y + ", " + pin.z;
		bar.event.setColor(switch (pin.dimension) {
			case WaypointCommand.NETHER -> BossEvent.BossBarColor.RED;
			case WaypointCommand.END -> BossEvent.BossBarColor.PURPLE;
			default -> BossEvent.BossBarColor.GREEN;
		});

		WaypointCommand.Guide g = WaypointCommand.guide(p, pin.dimension, pin.x, pin.y, pin.z);
		MutableComponent name = Component.literal(pin.player != null ? "☺ " : "⚑ ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(pin.label).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD));
		if (pin.player != null && target == null) {
			name.append(Component.literal("  offline, last seen at").withStyle(ChatFormatting.DARK_GRAY));
		}

		if (!g.reachable()) {
			name.append(Component.literal("  " + coords + " in the " + WaypointCommand.dimensionName(pin.dimension)).withStyle(ChatFormatting.GRAY));
			bar.event.setName(name);
			bar.event.setProgress(0);
			return;
		}

		boolean arrived = g.via() == null && g.flat() < 4 && Math.abs(g.dy()) < 6;
		if (arrived) {
			name.append(Component.literal("  " + coords).withStyle(ChatFormatting.GRAY))
				.append(Component.literal(pin.player != null && target != null ? "  ✔ Right next to you" : "  ✔ You're here").withStyle(ChatFormatting.GREEN));
		} else {
			name.append(Component.literal("  " + coords).withStyle(ChatFormatting.GRAY));
			if (g.via() != null) {
				name.append(Component.literal("  (" + g.via() + " " + g.tx() + ", " + g.tz() + ")").withStyle(ChatFormatting.DARK_GRAY));
			}
			name.append(Component.literal("   " + WaypointCommand.formatDistance(g.flat())).withStyle(ChatFormatting.YELLOW))
				.append(Component.literal(" " + g.arrow()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
				.append(Component.literal(WaypointCommand.heightText(g.dy())).withStyle(ChatFormatting.GRAY));
		}
		bar.event.setName(name);

		if (bar.startDistance < 0 || g.flat() > bar.startDistance) bar.startDistance = Math.max(g.flat(), 1);
		bar.event.setProgress(arrived ? 1f : (float) Math.max(0, Math.min(1, 1 - g.flat() / bar.startDistance)));
	}

	private Pins() {
	}
}
