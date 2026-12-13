package dev.folgue.basecamp.settings;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityTypes;

/**
 * /sit: sit down where you stand. You ride an invisible display entity (no hitbox, no
 * gravity); pressing Shift stands you up as usual and the seat is removed.
 */
public final class SitCommand {
	public static final String SEAT_TAG = "basecamp_seat";
	/** Tag used before the mod was renamed; seats with it are cleaned up too. */
	private static final String LEGACY_SEAT_TAG = "serverextras_seat";

	/** Seats in use, by seat UUID. */
	private static final Map<UUID, Entity> seats = new HashMap<>();

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("sit").executes(SitCommand::sit));
	}

	private static int sit(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Entity vehicle = p.getVehicle();
		if (vehicle != null && vehicle.entityTags().contains(SEAT_TAG)) {
			p.stopRiding();
			return 1;
		}
		String problem = null;
		if (vehicle != null) problem = "You're already riding something.";
		else if (p.isSleeping()) problem = "You can't sit while sleeping.";
		else if (p.isFallFlying() || p.getAbilities().flying) problem = "You can't sit while flying.";
		else if (p.isInWater() || p.isInLava() || p.isSwimming()) problem = "You can't sit in water or lava.";
		else if (!p.onGround()) problem = "You need to stand on something to sit.";
		if (problem != null) {
			c.getSource().sendFailure(Component.literal(problem));
			return 0;
		}

		ServerLevel level = p.level();
		Display.ItemDisplay seat = new Display.ItemDisplay(EntityTypes.ITEM_DISPLAY, level);
		// Seated players are drawn 0.6 blocks below the seat's attachment point, which puts you on the floor
		seat.setPos(p.getX(), p.getY(), p.getZ());
		seat.setYRot(p.getYRot());
		seat.addTag(SEAT_TAG);
		if (!level.addFreshEntity(seat)) {
			c.getSource().sendFailure(Component.literal("Couldn't sit here."));
			return 0;
		}
		if (!p.startRiding(seat, true, false)) {
			seat.discard();
			c.getSource().sendFailure(Component.literal("Couldn't sit here."));
			return 0;
		}
		seats.put(seat.getUUID(), seat);
		p.sendSystemMessage(Component.literal("Sitting. Press Shift to stand up.").withStyle(ChatFormatting.GRAY), true);
		return 1;
	}

	/** Called every few ticks: removes seats nobody is sitting on. */
	public static void tick(MinecraftServer server) {
		// Seats that came back with a player who logged out while sitting
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			Entity v = p.getVehicle();
			if (v != null && v.entityTags().contains(SEAT_TAG)) seats.putIfAbsent(v.getUUID(), v);
		}
		for (Entity seat : new ArrayList<>(seats.values())) {
			if (seat.isRemoved() || !seat.isVehicle()) {
				seat.discard();
				seats.remove(seat.getUUID());
			}
		}
	}

	/** Seats left over from a crash have nobody on them: remove them as soon as they load. */
	public static void onEntityLoad(Entity entity) {
		if (entity.entityTags().contains(LEGACY_SEAT_TAG)) {
			entity.discard();
			return;
		}
		if (entity.entityTags().contains(SEAT_TAG) && !entity.isVehicle()) seats.put(entity.getUUID(), entity);
	}

	public static void onDisconnect(ServerPlayer p) {
		Entity v = p.getVehicle();
		if (v != null && v.entityTags().contains(SEAT_TAG)) {
			p.stopRiding();
			v.discard();
			seats.remove(v.getUUID());
		}
	}

	private SitCommand() {
	}
}
