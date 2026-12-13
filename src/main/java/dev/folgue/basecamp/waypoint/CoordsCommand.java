package dev.folgue.basecamp.waypoint;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** /coords [note]: shares where you are in chat, with a button to save it as a waypoint. */
public final class CoordsCommand {
	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("coords")
			.executes(c -> share(c, null))
			.then(Commands.argument("note", StringArgumentType.greedyString())
				.executes(c -> share(c, StringArgumentType.getString(c, "note")))));
	}

	private static int share(CommandContext<CommandSourceStack> c, String note) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		BlockPos pos = p.blockPosition();
		String dim = p.level().dimension().identifier().toString();
		String xyz = pos.getX() + " " + pos.getY() + " " + pos.getZ();

		StringBuilder hover = new StringBuilder(WaypointCommand.dimensionName(dim) + ": " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
		if (dim.equals(WaypointCommand.OVERWORLD)) {
			hover.append("\nNether portal spot: ").append(Math.floorDiv(pos.getX(), 8)).append(", ").append(Math.floorDiv(pos.getZ(), 8));
		} else if (dim.equals(WaypointCommand.NETHER)) {
			hover.append("\nOverworld spot: ").append(pos.getX() * 8).append(", ").append(pos.getZ() * 8);
		}
		String hoverText = hover.toString();

		MutableComponent msg = Component.literal("⌖ ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal(p.getPlainTextName()).withStyle(ChatFormatting.AQUA))
			.append(Component.literal(" is at ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(pos.getX() + ", " + pos.getY() + ", " + pos.getZ()).withStyle(s -> s.withColor(ChatFormatting.WHITE)
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(hoverText + "\n\nClick to copy")))
				.withClickEvent(new ClickEvent.CopyToClipboard(xyz))))
			.append(Component.literal(" in the ").withStyle(ChatFormatting.GRAY))
			.append(Component.literal(WaypointCommand.dimensionName(dim)).withStyle(WaypointCommand.dimensionColor(dim)));
		if (note != null && !note.isBlank()) {
			msg.append(Component.literal(": ").withStyle(ChatFormatting.GRAY))
				.append(Component.literal(note.length() > 200 ? note.substring(0, 200) : note).withStyle(ChatFormatting.WHITE));
		}
		msg.append(Component.literal("  [Save as waypoint]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
			.withClickEvent(new ClickEvent.SuggestCommand("/waypoint save " + xyz + " " + dim + " "))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click, type a name, press Enter")))));
		String pinLabel = note != null && !note.isBlank() ? note.trim() : p.getPlainTextName() + "'s spot";
		if (pinLabel.length() > 40) pinLabel = pinLabel.substring(0, 40);
		final String label = pinLabel;
		msg.append(Component.literal(" [Pin]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
			.withClickEvent(new ClickEvent.RunCommand("/waypoint pinpos " + xyz + " " + dim + " " + label))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Keep these coordinates at the top of your screen")))));

		c.getSource().getServer().getPlayerList().broadcastSystemMessage(msg, false);
		return 1;
	}

	private CoordsCommand() {
	}
}
