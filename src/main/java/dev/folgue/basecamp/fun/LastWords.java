package dev.folgue.basecamp.fun;

import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.board.Boards;
import dev.folgue.basecamp.session.Recaps;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;

/**
 * Adds a line under each player death message: a quip about how they died, how long that
 * life lasted and how it ranks against their other lives.
 */
public final class LastWords {
	private static final Map<String, String[]> BY_CAUSE = Map.ofEntries(
		Map.entry("lava", new String[] {"Lava: 1, %s: 0.", "That was not a hot tub.", "The items went first, at least."}),
		Map.entry("inFire", new String[] {"Stop, drop and roll next time.", "Toasty."}),
		Map.entry("onFire", new String[] {"Stop, drop and roll next time.", "Well done. Extra well done."}),
		Map.entry("fall", new String[] {"Gravity remains undefeated.", "Forgot the water bucket.", "The ground came up fast."}),
		Map.entry("drown", new String[] {"Turns out breathing matters.", "Should have brought a door."}),
		Map.entry("outOfWorld", new String[] {"The void says thanks for the gear.", "Gone, reduced to atoms."}),
		Map.entry("starve", new String[] {"Should have packed a snack.", "Forgot to eat. Again."}),
		Map.entry("freeze", new String[] {"Chilled to the bone.", "Leather boots exist for a reason."}),
		Map.entry("cactus", new String[] {"Hugged the wrong plant."}),
		Map.entry("sweetBerryBush", new String[] {"Hugged the wrong plant."}),
		Map.entry("wither", new String[] {"Withered away."}),
		Map.entry("lightningBolt", new String[] {"Struck by an unlucky number."}),
		Map.entry("flyIntoWall", new String[] {"The wall did not move.", "Kinetic energy: 1, face: 0."}),
		Map.entry("player", new String[] {"Friendly fire.", "Trust issues incoming."}),
		Map.entry("explosion", new String[] {"Kaboom.", "Went out with a bang."}),
		Map.entry("explosion.player", new String[] {"Kaboom.", "Went out with a bang."}));

	private static final Map<EntityType<?>, String[]> BY_KILLER = Map.of(
		EntityTypes.CREEPER, new String[] {"Ssssurprise.", "That hiss meant something."},
		EntityTypes.SKELETON, new String[] {"Took an arrow to more than the knee."},
		EntityTypes.WARDEN, new String[] {"Should have been quieter."},
		EntityTypes.ENDERMAN, new String[] {"Never look them in the eyes."},
		EntityTypes.PHANTOM, new String[] {"Should have slept."},
		EntityTypes.ZOMBIE, new String[] {"Braaains. Yours, specifically."});

	private static final String[] ANY = {
		"Respawning in 3… 2… 1…", "Rest in pieces.", "At least the items are still there. Probably.",
		"That's going in the recap.", "Skill issue.", "F."
	};

	private record Pending(ServerPlayer player, Component line) {
	}

	/** Sent one tick later, so the line lands under the vanilla death message. */
	private static final List<Pending> pending = new ArrayList<>();

	public static void onDeath(ServerPlayer p, DamageSource source) {
		Data.PlayerInfo info = Basecamp.data().player(p.getUUID().toString());
		long life = Records.lifeTicks(p);
		long kills = info.lifeKills;
		Records.update(p, "life", life);
		info.lives.add(life);
		info.lifeKills = 0;
		Basecamp.data().dirty = true;
		Recaps.onDeath(p, source.getLocalizedDeathMessage(p).getString());

		// 1 = the longest of all their recorded lives
		int rank = 1;
		for (long l : info.lives) if (l > life) rank++;
		int count = info.lives.size();

		String name = p.getPlainTextName();
		MutableComponent line = Component.literal("☠ ").withStyle(ChatFormatting.DARK_GRAY)
			.append(Component.literal(quip(source, name)).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC))
			.append(Component.literal("  " + name + " lived " + Boards.formatTicks(life)).withStyle(ChatFormatting.DARK_GRAY));
		if (count >= 3) {
			String ranking = rank == 1 ? "their longest life yet!" : "their " + ordinal(rank) + " longest of " + count;
			line.append(Component.literal(", " + ranking).withStyle(rank == 1 ? ChatFormatting.YELLOW : ChatFormatting.DARK_GRAY));
		}
		if (kills > 0) line.append(Component.literal(" · " + kills + " kill" + (kills == 1 ? "" : "s")).withStyle(ChatFormatting.DARK_GRAY));
		pending.add(new Pending(p, line));
	}

	public static void tick(MinecraftServer server) {
		if (pending.isEmpty()) return;
		for (Pending d : pending) Ui.announce(server, prefs -> prefs.notifyDeaths, d.line());
		pending.clear();
	}

	private static String quip(DamageSource source, String name) {
		Entity killer = source.getEntity();
		String[] pool = killer != null ? BY_KILLER.get(killer.getType()) : null;
		if (pool == null) pool = BY_CAUSE.get(source.getMsgId());
		// Now and then use a generic one even when there's a specific one
		if (pool == null || ThreadLocalRandom.current().nextInt(4) == 0) pool = ANY;
		return String.format(pool[ThreadLocalRandom.current().nextInt(pool.length)], name);
	}

	private static String ordinal(int n) {
		if (n % 100 >= 11 && n % 100 <= 13) return n + "th";
		return n + switch (n % 10) {
			case 1 -> "st";
			case 2 -> "nd";
			case 3 -> "rd";
			default -> "th";
		};
	}

	private LastWords() {
	}
}
