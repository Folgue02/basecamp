package dev.folgue.basecamp.waypoint;

import net.minecraft.commands.arguments.EntityArgument;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** /waypoint: places shared by everyone on the server, grouped by dimension, with an action-bar compass. */
public final class WaypointCommand {
	public static final String OVERWORLD = "minecraft:overworld";
	public static final String NETHER = "minecraft:the_nether";
	public static final String END = "minecraft:the_end";

	private static final SuggestionProvider<CommandSourceStack> NAMES = (c, b) ->
		SharedSuggestionProvider.suggest(Basecamp.data().waypoints.stream().map(w -> w.name).toList(), b);

	/** Waypoints first, then the other online players. */
	private static final SuggestionProvider<CommandSourceStack> PIN_NAMES = (c, b) -> {
		List<String> names = new ArrayList<>();
		for (Data.Waypoint w : Basecamp.data().waypoints) names.add(w.name);
		for (ServerPlayer other : c.getSource().getServer().getPlayerList().getPlayers()) {
			if (other != c.getSource().getPlayer()) names.add(other.getPlainTextName());
		}
		return SharedSuggestionProvider.suggest(names, b);
	};

	/** Who is following which waypoint right now (not saved). */
	private static final Map<UUID, String> following = new HashMap<>();

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		LiteralCommandNode<CommandSourceStack> root = d.register(Commands.literal("waypoint")
			.executes(WaypointCommand::help)
			.then(Commands.literal("add")
				.then(Commands.argument("name", StringArgumentType.word())
					.executes(c -> add(c, null))
					.then(Commands.argument("pos", BlockPosArgument.blockPos())
						.executes(c -> add(c, BlockPosArgument.getBlockPos(c, "pos"))))))
			// Used by the [Save as waypoint] button of /coords: the name comes last so you just type it
			.then(Commands.literal("save")
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.then(Commands.argument("dimension", DimensionArgument.dimension())
						.then(Commands.argument("name", StringArgumentType.word())
							.executes(c -> add(c.getSource(), StringArgumentType.getString(c, "name"), BlockPosArgument.getBlockPos(c, "pos"),
								DimensionArgument.getDimension(c, "dimension").dimension().identifier().toString()))))))
			.then(Commands.literal("list")
				.executes(c -> list(c, null))
				.then(Commands.literal("overworld").executes(c -> list(c, OVERWORLD)))
				.then(Commands.literal("nether").executes(c -> list(c, NETHER)))
				.then(Commands.literal("end").executes(c -> list(c, END))))
			.then(Commands.literal("go")
				.then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES).executes(WaypointCommand::go)))
			.then(Commands.literal("stop").executes(WaypointCommand::stop))
			.then(Commands.literal("pin")
				.executes(WaypointCommand::showPin)
				.then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES).executes(WaypointCommand::pin)))
			.then(Commands.literal("unpin").executes(WaypointCommand::unpin))
			.then(Commands.literal("pinplayer")
				.then(Commands.argument("player", EntityArgument.player()).executes(WaypointCommand::pinPlayer)))
			// Used by the [Pin] button of /coords: pins coordinates that aren't a saved waypoint
			.then(Commands.literal("pinpos")
				.then(Commands.argument("pos", BlockPosArgument.blockPos())
					.then(Commands.argument("dimension", DimensionArgument.dimension())
						.executes(c -> pinPos(c, null))
						.then(Commands.argument("label", StringArgumentType.greedyString())
							.executes(c -> pinPos(c, StringArgumentType.getString(c, "label")))))))
			.then(Commands.literal("remove")
				.then(Commands.argument("name", StringArgumentType.word()).suggests(NAMES).executes(WaypointCommand::remove))));
		d.register(Commands.literal("waypoints").executes(c -> list(c, null)).redirect(root));
		d.register(Commands.literal("pin").executes(WaypointCommand::showPin)
			.then(Commands.literal("player")
				.then(Commands.argument("player", EntityArgument.player()).executes(WaypointCommand::pinPlayer)))
			// /pin <name> takes a waypoint, or an online player's name if there's no waypoint with it
			.then(Commands.argument("name", StringArgumentType.word()).suggests(PIN_NAMES).executes(WaypointCommand::pin)));
		d.register(Commands.literal("unpin").executes(WaypointCommand::unpin));
		d.register(Commands.literal("wp").executes(c -> list(c, null)).redirect(root));
	}

	private static Data data() {
		return Basecamp.data();
	}

	public static Data.Waypoint find(String name) {
		for (Data.Waypoint w : data().waypoints) if (w.name.equalsIgnoreCase(name)) return w;
		return null;
	}

	public static String dimensionName(String dim) {
		return switch (dim) {
			case OVERWORLD -> "Overworld";
			case NETHER -> "Nether";
			case END -> "End";
			default -> dim.contains(":") ? dim.substring(dim.indexOf(':') + 1) : dim;
		};
	}

	public static ChatFormatting dimensionColor(String dim) {
		return switch (dim) {
			case OVERWORLD -> ChatFormatting.GREEN;
			case NETHER -> ChatFormatting.RED;
			case END -> ChatFormatting.LIGHT_PURPLE;
			default -> ChatFormatting.WHITE;
		};
	}

	private static String coords(Data.Waypoint w) {
		return w.x + ", " + w.y + ", " + w.z;
	}

	private static int help(CommandContext<CommandSourceStack> c) {
		CommandSourceStack s = c.getSource();
		s.sendSystemMessage(Ui.header(Ui.Theme.WAYPOINT, "⚑", "Waypoints"));
		s.sendSystemMessage(Component.literal("Shared with everyone. /wp works too.").withStyle(ChatFormatting.DARK_GRAY));
		s.sendSystemMessage(line("/waypoint add <name>", "Save where you're standing", "/waypoint add "));
		s.sendSystemMessage(line("/waypoint add <name> <x y z>", "Save other coordinates", "/waypoint add "));
		s.sendSystemMessage(line("/waypoint list [overworld|nether|end]", "All waypoints by dimension", "/waypoint list"));
		s.sendSystemMessage(line("/waypoint go <name>", "Compass to it on your screen", "/waypoint go "));
		s.sendSystemMessage(line("/waypoint stop", "Hide the compass", "/waypoint stop"));
		s.sendSystemMessage(line("/pin <name>", "Keep a waypoint or player at the top of your screen", "/pin "));
		s.sendSystemMessage(line("/unpin", "Remove it from your screen", "/unpin"));
		s.sendSystemMessage(line("/waypoint remove <name>", "Delete a waypoint", "/waypoint remove "));
		s.sendSystemMessage(line("/coords [note]", "Share where you are in chat", "/coords"));
		s.sendSystemMessage(Ui.footer(Ui.Theme.WAYPOINT));
		return 1;
	}

	private static MutableComponent line(String cmd, String what, String typed) {
		return Component.literal(cmd).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent.SuggestCommand(typed))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to type it"))))
			.append(Component.literal(" - " + what).withStyle(ChatFormatting.GRAY));
	}

	private static int add(CommandContext<CommandSourceStack> c, BlockPos given) {
		CommandSourceStack src = c.getSource();
		BlockPos pos = given != null ? given : BlockPos.containing(src.getPosition());
		return add(src, StringArgumentType.getString(c, "name"), pos, src.getLevel().dimension().identifier().toString());
	}

	private static int add(CommandSourceStack src, String name, BlockPos pos, String dimension) {
		if (name.length() > 32) {
			src.sendFailure(Component.literal("That name is too long (max 32 characters)."));
			return 0;
		}
		Data.Waypoint existing = find(name);
		if (existing != null) {
			src.sendFailure(Component.literal("There's already a waypoint called \"" + existing.name + "\" in the "
				+ dimensionName(existing.dimension) + " (" + coords(existing) + "). Pick another name or remove it first."));
			return 0;
		}
		Data.Waypoint w = new Data.Waypoint();
		w.name = name;
		w.dimension = dimension;
		w.x = pos.getX();
		w.y = pos.getY();
		w.z = pos.getZ();
		w.createdBy = src.getTextName();
		w.createdAt = System.currentTimeMillis();
		data().waypoints.add(w);
		data().save();
		Ui.announce(src.getServer(), p -> p.notifyWaypoint, Component.literal("⚑ ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(w.createdBy + " added waypoint ").withStyle(ChatFormatting.GRAY))
			.append(entryName(w))
			.append(Component.literal(" in the ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(dimensionName(w.dimension)).withStyle(dimensionColor(w.dimension)))
			.append(Component.literal(" (" + coords(w) + ")").withStyle(ChatFormatting.GRAY)));
		return 1;
	}

	private static int list(CommandContext<CommandSourceStack> c, String onlyDimension) {
		CommandSourceStack src = c.getSource();
		String here = src.getLevel().dimension().identifier().toString();
		Vec3 pos = src.getPosition();
		ServerPlayer viewer = src.getPlayer();
		boolean creative = viewer != null && viewer.isCreative();

		Map<String, List<Data.Waypoint>> byDim = new LinkedHashMap<>();
		// Your own dimension first, then the usual order, then anything modded
		for (String dim : new String[] {here, OVERWORLD, NETHER, END}) byDim.putIfAbsent(dim, new ArrayList<>());
		for (Data.Waypoint w : data().waypoints) {
			if (onlyDimension != null && !onlyDimension.equals(w.dimension)) continue;
			byDim.computeIfAbsent(w.dimension, k -> new ArrayList<>()).add(w);
		}

		int total = byDim.values().stream().mapToInt(List::size).sum();
		if (total == 0) {
			src.sendSystemMessage(Component.literal("⚑ No waypoints" + (onlyDimension != null ? " in the " + dimensionName(onlyDimension) : "")
				+ " yet. Add one with /waypoint add <name>").withStyle(ChatFormatting.GRAY));
			return 0;
		}

		src.sendSystemMessage(Ui.header(Ui.Theme.WAYPOINT, "⚑", "Waypoints (" + total + ")"));
		for (Map.Entry<String, List<Data.Waypoint>> e : byDim.entrySet()) {
			List<Data.Waypoint> list = e.getValue();
			if (list.isEmpty()) continue;
			String dim = e.getKey();
			boolean sameDim = dim.equals(here);
			if (sameDim) {
				list.sort(Comparator.comparingDouble(w -> distance(pos, w)));
			} else {
				list.sort(Comparator.comparing(w -> w.name.toLowerCase()));
			}
			src.sendSystemMessage(Component.literal("■ " + dimensionName(dim)).withStyle(dimensionColor(dim), ChatFormatting.BOLD)
				.append(Component.literal(sameDim ? "  (you're here, nearest first)" : "").withStyle(ChatFormatting.DARK_GRAY)
					.withStyle(x -> x.withBold(false))));
			for (Data.Waypoint w : list) {
				MutableComponent row = Component.literal("  • ").withStyle(ChatFormatting.DARK_GRAY)
					.append(entryName(w))
					.append(Component.literal("  " + coords(w)).withStyle(ChatFormatting.GRAY));
				if (sameDim) row.append(Component.literal("  " + formatDistance(distance(pos, w))).withStyle(ChatFormatting.YELLOW));
				// The [Go] compass button is only offered in creative; /waypoint go still works for everyone
				if (creative) {
					row.append(Component.literal("  [Go]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
						.withClickEvent(new ClickEvent.RunCommand("/waypoint go " + w.name))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("Show a compass to " + w.name)))));
				}
				row.append(Component.literal(creative ? " [Pin]" : "  [Pin]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
					.withClickEvent(new ClickEvent.RunCommand("/waypoint pin " + w.name))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Keep " + w.name + " at the top of your screen")))));
				row.append(Component.literal(" [✖]").withStyle(s -> s.withColor(ChatFormatting.DARK_RED)
					.withClickEvent(new ClickEvent.SuggestCommand("/waypoint remove " + w.name))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Remove " + w.name + " (asks you to press Enter)")))));
				src.sendSystemMessage(row);
			}
		}
		src.sendSystemMessage(Ui.footer(Ui.Theme.WAYPOINT));
		return total;
	}

	/** The waypoint's name, with details on hover. */
	private static MutableComponent entryName(Data.Waypoint w) {
		StringBuilder hover = new StringBuilder();
		hover.append(dimensionName(w.dimension)).append(": ").append(coords(w));
		if (w.dimension.equals(OVERWORLD)) {
			hover.append("\nNether portal spot: ").append(Math.floorDiv(w.x, 8)).append(", ").append(Math.floorDiv(w.z, 8));
		} else if (w.dimension.equals(NETHER)) {
			hover.append("\nOverworld spot: ").append(w.x * 8).append(", ").append(w.z * 8);
		}
		if (w.createdBy != null) hover.append("\nAdded by ").append(w.createdBy).append(", ").append(ago(w.createdAt));
		return Component.literal(w.name).withStyle(s -> s.withColor(ChatFormatting.AQUA)
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover.toString() + "\n\nClick to pin it to your screen")))
			.withClickEvent(new ClickEvent.RunCommand("/waypoint pin " + w.name)));
	}

	private static int go(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Data.Waypoint w = find(StringArgumentType.getString(c, "name"));
		if (w == null) {
			c.getSource().sendFailure(Component.literal("No waypoint called \"" + StringArgumentType.getString(c, "name") + "\". See /waypoint list"));
			return 0;
		}
		following.put(p.getUUID(), w.name);
		p.sendSystemMessage(Component.literal("⚑ Showing the way to ").withStyle(ChatFormatting.GRAY).append(entryName(w))
			.append(Component.literal(". ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal("[Stop]").withStyle(s -> s.withColor(ChatFormatting.RED)
				.withClickEvent(new ClickEvent.RunCommand("/waypoint stop")))));
		updateCompass(p, w);
		return 1;
	}

	private static int pin(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		String wanted = StringArgumentType.getString(c, "name");
		Data.Waypoint w = find(wanted);
		if (w == null) {
			ServerPlayer target = c.getSource().getServer().getPlayerList().getPlayerByName(wanted);
			if (target != null) return pinPlayer(c, p, target);
			c.getSource().sendFailure(Component.literal("No waypoint or online player called \"" + wanted + "\". See /waypoint list"));
			return 0;
		}
		Pins.pin(p, w.name, w.dimension, w.x, w.y, w.z);
		p.sendSystemMessage(Component.literal("⚑ Pinned ").withStyle(ChatFormatting.GRAY).append(entryName(w))
			.append(Component.literal(" to the top of your screen. ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal("[Unpin]").withStyle(s -> s.withColor(ChatFormatting.RED)
				.withClickEvent(new ClickEvent.RunCommand("/unpin")))));
		return 1;
	}

	private static int pinPlayer(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		return pinPlayer(c, c.getSource().getPlayerOrException(), EntityArgument.getPlayer(c, "player"));
	}

	private static int pinPlayer(CommandContext<CommandSourceStack> c, ServerPlayer p, ServerPlayer target) {
		if (target == p) {
			c.getSource().sendFailure(Component.literal("You can't pin yourself."));
			return 0;
		}
		Pins.pinPlayer(p, target);
		p.sendSystemMessage(Component.literal("☺ Pinned " + target.getPlainTextName() + ": the bar at the top follows them. ").withStyle(ChatFormatting.GRAY)
			.append(Component.literal("[Unpin]").withStyle(s -> s.withColor(ChatFormatting.RED)
				.withClickEvent(new ClickEvent.RunCommand("/unpin")))));
		return 1;
	}

	private static int pinPos(CommandContext<CommandSourceStack> c, String label) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		BlockPos pos = BlockPosArgument.getBlockPos(c, "pos");
		String dim = DimensionArgument.getDimension(c, "dimension").dimension().identifier().toString();
		String name = label == null || label.isBlank() ? pos.getX() + ", " + pos.getY() + ", " + pos.getZ() : label.trim();
		if (name.length() > 40) name = name.substring(0, 40);
		Pins.pin(p, name, dim, pos.getX(), pos.getY(), pos.getZ());
		p.sendSystemMessage(Component.literal("⚑ Pinned " + name + " to the top of your screen. ").withStyle(ChatFormatting.GRAY)
			.append(Component.literal("[Unpin]").withStyle(s -> s.withColor(ChatFormatting.RED)
				.withClickEvent(new ClickEvent.RunCommand("/unpin")))));
		return 1;
	}

	private static int unpin(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		p.sendSystemMessage(Component.literal(Pins.unpin(p) ? "⚑ Unpinned." : "⚑ Nothing is pinned.").withStyle(ChatFormatting.GRAY));
		return 1;
	}

	private static int showPin(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Data.Pin pin = Basecamp.data().prefs(p.getUUID().toString()).pin;
		if (pin == null) {
			p.sendSystemMessage(Component.literal("⚑ Nothing pinned. Use /pin <waypoint or player>, or the [Pin] buttons in /waypoint list, /coords and /stats.")
				.withStyle(ChatFormatting.GRAY));
		} else {
			p.sendSystemMessage(Component.literal("⚑ Pinned: " + (pin.player != null ? "player " : "") + pin.label + " (" + pin.x + ", " + pin.y + ", " + pin.z + " in the "
				+ dimensionName(pin.dimension) + ") ").withStyle(ChatFormatting.GRAY)
				.append(Component.literal("[Unpin]").withStyle(s -> s.withColor(ChatFormatting.RED)
					.withClickEvent(new ClickEvent.RunCommand("/unpin")))));
		}
		return 1;
	}

	private static int stop(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		if (following.remove(p.getUUID()) != null) {
			p.sendSystemMessage(Component.empty(), true);
			p.sendSystemMessage(Component.literal("⚑ Compass hidden.").withStyle(ChatFormatting.GRAY));
		} else {
			p.sendSystemMessage(Component.literal("⚑ You aren't following a waypoint.").withStyle(ChatFormatting.GRAY));
		}
		return 1;
	}

	private static int remove(CommandContext<CommandSourceStack> c) {
		Data.Waypoint w = find(StringArgumentType.getString(c, "name"));
		if (w == null) {
			c.getSource().sendFailure(Component.literal("No waypoint called \"" + StringArgumentType.getString(c, "name") + "\"."));
			return 0;
		}
		data().waypoints.remove(w);
		data().save();
		following.values().removeIf(n -> n.equals(w.name));
		Ui.announce(c.getSource().getServer(), p -> p.notifyWaypoint, Component.literal("⚑ ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(c.getSource().getTextName() + " removed waypoint " + w.name + " ("
				+ dimensionName(w.dimension) + ", " + coords(w) + ")").withStyle(ChatFormatting.GRAY)));
		return 1;
	}

	/** Called twice a second: refreshes the action-bar compass of everyone following a waypoint. */
	public static void tick(MinecraftServer server) {
		if (following.isEmpty()) return;
		for (Map.Entry<UUID, String> e : new ArrayList<>(following.entrySet())) {
			ServerPlayer p = server.getPlayerList().getPlayer(e.getKey());
			if (p == null) {
				following.remove(e.getKey());
				continue;
			}
			Data.Waypoint w = find(e.getValue());
			if (w == null) {
				following.remove(e.getKey());
				p.sendSystemMessage(Component.literal("⚑ That waypoint was removed.").withStyle(ChatFormatting.GRAY), true);
				continue;
			}
			updateCompass(p, w);
		}
	}

	/**
	 * Direction and distance from a player to a spot. Between the Overworld and the Nether it
	 * points to the matching spot in your dimension (x/8 or x*8) so you know where to build a portal.
	 */
	public record Guide(boolean reachable, String arrow, double flat, int dy, String via, int tx, int tz) {
	}

	public static Guide guide(ServerPlayer p, String dim, int x, int y, int z) {
		String here = p.level().dimension().identifier().toString();
		double tx = x + 0.5, tz = z + 0.5;
		String via = null;
		if (!here.equals(dim)) {
			if (here.equals(NETHER) && dim.equals(OVERWORLD)) {
				tx = x / 8.0;
				tz = z / 8.0;
				via = "Nether spot";
			} else if (here.equals(OVERWORLD) && dim.equals(NETHER)) {
				tx = x * 8.0;
				tz = z * 8.0;
				via = "Overworld spot";
			} else {
				return new Guide(false, "", 0, 0, null, x, z);
			}
		}
		double dx = tx - p.getX(), dz = tz - p.getZ();
		double flat = Math.sqrt(dx * dx + dz * dz);
		// Minecraft yaw: 0 = south (+Z), 90 = west (-X); positive relative angle = to your right
		double targetYaw = Math.toDegrees(Math.atan2(-dx, dz));
		double rel = ((targetYaw - p.getYRot()) % 360 + 540) % 360 - 180;
		String[] arrows = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
		String arrow = arrows[(int) Math.floorMod(Math.round(rel / 45.0), 8)];
		int dy = via != null ? 0 : (int) Math.round(y - p.getY());
		return new Guide(true, arrow, flat, dy, via, (int) Math.floor(tx), (int) Math.floor(tz));
	}

	public static String heightText(int dy) {
		return Math.abs(dy) < 3 ? "" : (dy > 0 ? "  ▲" + dy : "  ▼" + (-dy));
	}

	private static void updateCompass(ServerPlayer p, Data.Waypoint w) {
		Guide g = guide(p, w.dimension, w.x, w.y, w.z);
		if (!g.reachable()) {
			p.sendSystemMessage(Component.literal("⚑ " + w.name + " is in the " + dimensionName(w.dimension) + " (" + coords(w) + ")")
				.withStyle(dimensionColor(w.dimension)), true);
			return;
		}
		if (g.via() == null && g.flat() < 4 && Math.abs(g.dy()) < 6) {
			following.remove(p.getUUID());
			p.sendSystemMessage(Component.literal("⚑ You've arrived at " + w.name + "!").withStyle(ChatFormatting.GREEN), true);
			return;
		}
		MutableComponent bar = Component.literal(g.arrow() + " ").withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD)
			.append(Component.literal(w.name).withStyle(ChatFormatting.AQUA).withStyle(x -> x.withBold(false)))
			.append(Component.literal("  " + formatDistance(g.flat())).withStyle(ChatFormatting.YELLOW).withStyle(x -> x.withBold(false)))
			.append(Component.literal(heightText(g.dy())).withStyle(ChatFormatting.GRAY).withStyle(x -> x.withBold(false)))
			.append(Component.literal(" " + g.arrow()).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD));
		if (g.via() != null) {
			bar.append(Component.literal("  (" + dimensionName(w.dimension) + " waypoint, " + g.via() + " " + g.tx() + ", " + g.tz() + ")")
				.withStyle(ChatFormatting.GRAY).withStyle(x -> x.withBold(false)));
		}
		p.sendSystemMessage(bar, true);
	}


	public static void onDisconnect(ServerPlayer p) {
		following.remove(p.getUUID());
	}

	private static double distance(Vec3 pos, Data.Waypoint w) {
		double dx = w.x + 0.5 - pos.x, dy = w.y - pos.y, dz = w.z + 0.5 - pos.z;
		return Math.sqrt(dx * dx + dy * dy + dz * dz);
	}

	public static String formatDistance(double blocks) {
		return blocks >= 1000 ? String.format("%.1f km", blocks / 1000) : Math.round(blocks) + " m";
	}

	private static String ago(long millis) {
		long s = (System.currentTimeMillis() - millis) / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		return (s / 86400) + "d ago";
	}

	private WaypointCommand() {
	}
}
