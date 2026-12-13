package dev.folgue.basecamp.fun;

import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.board.Boards;
import dev.folgue.basecamp.session.Recaps;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongFunction;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.ServerStatsCounter;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;

/**
 * Personal records that vanilla doesn't track, measured while you play. Each one is also a
 * sidebar board. Breaking a server record is announced (each player can mute that).
 */
public final class Records {
	/**
	 * @param event   true for records set in one go (a flight, a fall): beating your own server
	 *                record is announced too. Otherwise only taking the record from someone else is.
	 * @param minimum smaller values are never announced
	 */
	public record Kind(String id, String title, String phrase, ChatFormatting color, LongFunction<String> format, boolean event, long minimum) {
	}

	public static final Map<String, Kind> ALL = new LinkedHashMap<>();

	private static void add(Kind k) {
		ALL.put(k.id(), k);
	}

	static {
		add(new Kind("life", "Longest Life", "longest life", ChatFormatting.GREEN, Boards::formatTicks, false, 20 * 60 * 60));
		add(new Kind("flight", "Longest Flight", "longest elytra flight", ChatFormatting.AQUA, Records::blocks, true, 200));
		add(new Kind("deepest", "Deepest Point", "deepest point", ChatFormatting.DARK_AQUA, v -> "Y " + (-v), false, 1));
		add(new Kind("fall", "Biggest Fall Survived", "biggest fall survived", ChatFormatting.GOLD, v -> v + " blocks", true, 15));
		add(new Kind("lifekills", "Kills in One Life", "most kills in one life", ChatFormatting.RED, v -> String.valueOf(v), false, 25));
		add(new Kind("farthest", "Farthest from Spawn", "farthest from 0, 0", ChatFormatting.BLUE, Records::blocks, false, 2000));
	}

	public static String blocks(long b) {
		return b >= 1000 ? String.format("%.1f km", b / 1000.0) : b + " m";
	}

	/** Live tracking, per online player. */
	private static final Map<UUID, Long> lifeTicks = new HashMap<>();
	private static final Map<UUID, Double> flight = new HashMap<>();
	private static final Map<UUID, double[]> lastPos = new HashMap<>();
	private static final Map<UUID, Double> falling = new HashMap<>();

	private static Data.PlayerInfo info(ServerPlayer p) {
		return Basecamp.data().player(p.getUUID().toString());
	}

	/** Current length of this life, in ticks, as of the last tick. */
	public static long lifeTicks(ServerPlayer p) {
		return lifeTicks.getOrDefault(p.getUUID(), 0L);
	}

	/** Seeds "longest life" from a stats file, for players who played before Basecamp. */
	public static void seed(Data.PlayerInfo info, ServerStatsCounter stats) {
		long life = stats.getValue(Stats.CUSTOM, Stats.TIME_SINCE_DEATH);
		if (life > info.records.getOrDefault("life", 0L)) info.records.put("life", life);
	}

	/** Called every tick. */
	public static void tick(MinecraftServer server, int ticks) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			UUID id = p.getUUID();
			lifeTicks.put(id, (long) p.getStats().getValue(Stats.CUSTOM, Stats.TIME_SINCE_DEATH));
			if (p.isCreative() || p.isSpectator() || p.isDeadOrDying()) {
				flight.remove(id);
				falling.remove(id);
				lastPos.remove(id);
				continue;
			}

			// Elytra flight: add up the distance flown until you land
			double[] last = lastPos.put(id, new double[] {p.getX(), p.getY(), p.getZ()});
			if (p.isFallFlying()) {
				if (last != null) {
					double dx = p.getX() - last[0], dy = p.getY() - last[1], dz = p.getZ() - last[2];
					double step = Math.sqrt(dx * dx + dy * dy + dz * dz);
					// Ignore teleports and dimension changes
					if (step < 10) flight.merge(id, step, Double::sum);
				}
			} else {
				Double flown = flight.remove(id);
				if (flown != null) update(p, "flight", Math.round(flown));
			}

			// Falls: remember how far you were falling, and count it when you land alive
			double fall = p.fallDistance;
			if (p.isFallFlying() || p.isPassenger()) {
				// Gliding and riding don't count as falling
				falling.remove(id);
			} else if (fall > 0) {
				falling.put(id, fall);
			} else {
				Double was = falling.remove(id);
				if (was != null && p.onGround() && !p.isInWater()) update(p, "fall", (long) Math.floor(was));
			}

			if (ticks % 20 == 0) {
				Data.PlayerInfo info = info(p);
				update(p, "life", lifeTicks(p));
				update(p, "lifekills", info.lifeKills);
				if (p.level().dimension() == Level.OVERWORLD) {
					update(p, "deepest", -p.getBlockY());
					update(p, "farthest", Math.round(Math.sqrt(p.getX() * p.getX() + p.getZ() * p.getZ())));
				}
			}
		}
	}

	public static void onDisconnect(ServerPlayer p) {
		lifeTicks.remove(p.getUUID());
		flight.remove(p.getUUID());
		falling.remove(p.getUUID());
		lastPos.remove(p.getUUID());
	}

	/** A mob or player died: whoever killed it gets a kill for this life. */
	public static void onKill(LivingEntity victim, ServerPlayer killer) {
		if (victim == killer || !(victim instanceof Mob || victim instanceof ServerPlayer)) return;
		info(killer).lifeKills++;
		Basecamp.data().dirty = true;
	}

	/** Raises a player's record if the new value is higher, and announces a broken server record. */
	public static void update(ServerPlayer p, String id, long value) {
		Kind kind = ALL.get(id);
		Data.PlayerInfo me = info(p);
		long old = me.records.getOrDefault(id, Long.MIN_VALUE);
		if (value <= old) return;
		me.records.put(id, value);
		Basecamp.data().dirty = true;

		// Best of everyone else, to see if this is a server record
		long othersBest = Long.MIN_VALUE;
		String holder = null;
		for (Data.PlayerInfo other : Basecamp.data().players.values()) {
			if (other == me) continue;
			Long v = other.records.get(id);
			if (v != null && v > othersBest) {
				othersBest = v;
				holder = other.name;
			}
		}
		if (value < kind.minimum() || value <= othersBest) {
			// A personal best you set in one go still gets a small note just for you
			if (kind.event() && old != Long.MIN_VALUE && value >= kind.minimum()) {
				p.sendSystemMessage(Component.literal("🏆 Personal best: " + kind.phrase() + " " + kind.format().apply(value)).withStyle(ChatFormatting.YELLOW), true);
			}
			return;
		}
		boolean tookIt = old <= othersBest || old < kind.minimum();
		if (!tookIt && !kind.event()) return;

		String name = p.getPlainTextName();
		MutableComponent msg = Component.literal("🏆 ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal("New record! ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
			.append(Component.literal(name).withStyle(ChatFormatting.WHITE))
			.append(Component.literal(" — " + kind.phrase() + ": ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(kind.format().apply(value)).withStyle(kind.color()));
		if (holder != null && othersBest != Long.MIN_VALUE && tookIt) {
			msg.append(Component.literal(" (beating " + holder + "'s " + kind.format().apply(othersBest) + ")").withStyle(ChatFormatting.DARK_GRAY));
		} else if (!tookIt) {
			msg.append(Component.literal(" (beating their own " + kind.format().apply(old) + ")").withStyle(ChatFormatting.DARK_GRAY));
		}
		msg.append(Component.literal(" [Records]").withStyle(s -> s.withColor(ChatFormatting.YELLOW)
			.withClickEvent(new ClickEvent.RunCommand("/records"))));
		Ui.announce(p.level().getServer(), prefs -> prefs.notifyRecords, msg);
		Recaps.highlight(name + " set a record: " + kind.phrase() + " " + kind.format().apply(value));
	}

	private Records() {
	}
}
