package dev.folgue.basecamp.fun;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Ui;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** /records: the server record for each personal record, and where you stand. */
public final class RecordsCommand {
	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("records").executes(RecordsCommand::show));
	}

	private static int show(CommandContext<CommandSourceStack> c) {
		ServerPlayer viewer = c.getSource().getPlayer();
		Data data = Basecamp.data();
		Data.PlayerInfo me = viewer != null ? data.player(viewer.getUUID().toString()) : null;
		c.getSource().sendSystemMessage(Ui.header(Ui.Theme.STATS, "🏆", "Records"));
		for (Records.Kind k : Records.ALL.values()) {
			Data.PlayerInfo best = null;
			long bestValue = Long.MIN_VALUE;
			for (Data.PlayerInfo info : data.players.values()) {
				Long v = info.records.get(k.id());
				if (v != null && v > bestValue && info.name != null && !info.name.isEmpty()) {
					bestValue = v;
					best = info;
				}
			}
			MutableComponent row = Component.literal(k.title()).withStyle(s -> s.withColor(k.color())
				.withClickEvent(new ClickEvent.RunCommand("/board set " + k.id()))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to show this board in your sidebar"))));
			row.append(Component.literal(": ").withStyle(ChatFormatting.GRAY));
			if (best == null) {
				row.append(Component.literal("nobody yet").withStyle(ChatFormatting.DARK_GRAY));
			} else {
				row.append(Component.literal(k.format().apply(bestValue)).withStyle(ChatFormatting.WHITE, ChatFormatting.BOLD))
					.append(Component.literal(" by " + best.name).withStyle(ChatFormatting.GRAY));
				if (me != null && best != me) {
					Long mine = me.records.get(k.id());
					row.append(Component.literal("  (you: " + (mine == null ? "—" : k.format().apply(mine)) + ")").withStyle(ChatFormatting.DARK_GRAY));
				} else if (best == me) {
					row.append(Component.literal("  ★ yours").withStyle(ChatFormatting.YELLOW));
				}
			}
			c.getSource().sendSystemMessage(row);
		}
		c.getSource().sendSystemMessage(Component.literal("Counted since Basecamp was installed (longest life also before). Click a record to show it in your sidebar.")
			.withStyle(ChatFormatting.DARK_GRAY));
		c.getSource().sendSystemMessage(Ui.footer(Ui.Theme.STATS));
		return 1;
	}

	private RecordsCommand() {
	}
}
