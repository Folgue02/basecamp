package dev.folgue.basecamp.board;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** /board: each player controls their own leaderboard sidebar. Nothing here affects other players. */
public final class BoardCommand {
	private static final SuggestionProvider<CommandSourceStack> BOARDS = (c, b) -> SharedSuggestionProvider.suggest(Boards.ALL.keySet(), b);

	private interface Action {
		int run(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings prefs) throws CommandSyntaxException;
	}

	/** Runs an action with the calling player's own settings, then redraws their sidebar. */
	private static com.mojang.brigadier.Command<CommandSourceStack> mine(Action action) {
		return c -> {
			ServerPlayer p = c.getSource().getPlayerOrException();
			Data.BoardSettings prefs = Basecamp.sidebar().prefs(p);
			int result = action.run(c, p, prefs);
			Basecamp.data().dirty = true;
			Basecamp.sidebar().refresh(p);
			return result;
		};
	}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("board")
			.executes(mine(BoardCommand::help))
			.then(Commands.literal("list").executes(mine(BoardCommand::list)))
			.then(Commands.literal("show").executes(mine((c, p, s) -> visible(p, s, true))))
			.then(Commands.literal("hide").executes(mine((c, p, s) -> visible(p, s, false))))
			.then(Commands.literal("set")
				.then(Commands.argument("board", StringArgumentType.word()).suggests(BOARDS).executes(mine(BoardCommand::set))))
			.then(Commands.literal("lines")
				.then(Commands.argument("count", IntegerArgumentType.integer(1, 15)).executes(mine(BoardCommand::lines))))
			.then(Commands.literal("rotate")
				.executes(mine((c, p, s) -> rotate(p, s, !s.rotate, null)))
				.then(Commands.literal("on").executes(mine((c, p, s) -> rotate(p, s, true, null)))
					.then(Commands.argument("seconds", IntegerArgumentType.integer(3, 3600))
						.executes(mine((c, p, s) -> rotate(p, s, true, IntegerArgumentType.getInteger(c, "seconds"))))))
				.then(Commands.literal("off").executes(mine((c, p, s) -> rotate(p, s, false, null))))
				.then(Commands.literal("add")
					.then(Commands.argument("board", StringArgumentType.word()).suggests(BOARDS).executes(mine((c, p, s) -> rotationEdit(c, p, s, true)))))
				.then(Commands.literal("remove")
					.then(Commands.argument("board", StringArgumentType.word())
						.suggests((c, b) -> {
							ServerPlayer p = c.getSource().getPlayer();
							return SharedSuggestionProvider.suggest(p == null ? List.of() : Basecamp.sidebar().prefs(p).rotation, b);
						})
						.executes(mine((c, p, s) -> rotationEdit(c, p, s, false)))))
				.then(Commands.literal("all").executes(mine(BoardCommand::rotationAll)))));
	}

	private static void tell(ServerPlayer p, String text) {
		p.sendSystemMessage(Component.literal("★ ").withStyle(ChatFormatting.GOLD).append(Component.literal(text).withStyle(ChatFormatting.GRAY)));
	}

	private static int help(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s) {
		Boards.Board b = Sidebar.currentBoard(s);
		p.sendSystemMessage(Ui.header(Ui.Theme.BOARD, "★", "Your Leaderboard"));
		p.sendSystemMessage(Component.literal(s.visible
			? "Showing " + b.title() + (s.rotate ? ", rotating every " + s.rotateSeconds + "s" : "")
			: "Hidden").withStyle(ChatFormatting.WHITE)
			.append(Component.literal("  (only changes what you see)").withStyle(ChatFormatting.DARK_GRAY)));
		p.sendSystemMessage(line("/board list", "All boards you can show"));
		p.sendSystemMessage(line("/board set <board>", "Show one board (stops rotation)"));
		p.sendSystemMessage(line("/board rotate on [seconds]", "Cycle through boards"));
		p.sendSystemMessage(line("/board rotate off", "Stop cycling"));
		p.sendSystemMessage(line("/board rotate add|remove <board>", "Choose which boards rotate"));
		p.sendSystemMessage(line("/board rotate all", "Rotate through every board"));
		p.sendSystemMessage(line("/board hide | show", "Hide or show the sidebar"));
		p.sendSystemMessage(line("/board lines <1-15>", "How many players to list"));
		p.sendSystemMessage(Ui.footer(Ui.Theme.BOARD));
		return 1;
	}

	private static MutableComponent line(String cmd, String what) {
		String typed = cmd.replaceAll(" [<\\[].*", " ").replaceAll(" \\S+\\|.*", " ");
		return Component.literal(cmd).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent.SuggestCommand(typed))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to type it"))))
			.append(Component.literal(" - " + what).withStyle(ChatFormatting.GRAY));
	}

	private static int list(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s) {
		List<String> rotation = Sidebar.rotationList(s);
		String current = Sidebar.currentBoard(s).id();
		p.sendSystemMessage(Ui.header(Ui.Theme.BOARD, "★", "Boards"));
		p.sendSystemMessage(Component.literal("Click one to show it").withStyle(ChatFormatting.DARK_GRAY));
		for (Boards.Board b : Boards.ALL.values()) {
			MutableComponent row = Component.literal(b.id().equals(current) ? " ▶ " : "   ").withStyle(ChatFormatting.GOLD)
				.append(Component.literal(b.id()).withStyle(x -> x.withColor(b.color())
					.withClickEvent(new ClickEvent.RunCommand("/board set " + b.id()))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to show " + b.title()
						+ (b.info() != null ? "\n\n" + b.info() : ""))))))
				.append(Component.literal(" - " + b.title()).withStyle(ChatFormatting.GRAY));
			if (b.info() != null) row.append(Component.literal(" (hover for points)").withStyle(ChatFormatting.DARK_GRAY));
			if (s.rotate && rotation.contains(b.id())) row.append(Component.literal(" ↻").withStyle(ChatFormatting.DARK_AQUA));
			p.sendSystemMessage(row);
		}
		p.sendSystemMessage(Ui.footer(Ui.Theme.BOARD));
		return Boards.ALL.size();
	}

	private static int visible(ServerPlayer p, Data.BoardSettings s, boolean show) {
		s.visible = show;
		tell(p, show ? "Leaderboard shown." : "Leaderboard hidden. /board show brings it back.");
		return 1;
	}

	private static int set(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s) {
		String id = StringArgumentType.getString(c, "board");
		Boards.Board b = Boards.ALL.get(id);
		if (b == null) {
			c.getSource().sendFailure(Component.literal("No board called \"" + id + "\". See /board list."));
			return 0;
		}
		s.current = id;
		s.rotate = false;
		s.visible = true;
		tell(p, "Now showing " + b.title() + ".");
		return 1;
	}

	private static int lines(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s) {
		s.lines = IntegerArgumentType.getInteger(c, "count");
		tell(p, "Showing up to " + s.lines + " players.");
		return 1;
	}

	private static int rotate(ServerPlayer p, Data.BoardSettings s, boolean on, Integer seconds) {
		s.rotate = on;
		if (seconds != null) s.rotateSeconds = seconds;
		if (on) s.visible = true;
		tell(p, on ? "Rotating every " + s.rotateSeconds + "s through " + Sidebar.rotationList(s).size() + " boards." : "Rotation off.");
		return 1;
	}

	private static int rotationEdit(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s, boolean add) {
		String id = StringArgumentType.getString(c, "board");
		if (!Boards.ALL.containsKey(id)) {
			c.getSource().sendFailure(Component.literal("No board called \"" + id + "\". See /board list."));
			return 0;
		}
		if (add) {
			if (!s.rotation.contains(id)) s.rotation.add(id);
		} else if (!s.rotation.remove(id)) {
			c.getSource().sendFailure(Component.literal(id + " isn't in your rotation list."
				+ (s.rotation.isEmpty() ? " (Your list is empty, which means all boards rotate.)" : "")));
			return 0;
		}
		tell(p, "Rotating: " + String.join(", ", Sidebar.rotationList(s)) + (s.rotate ? "" : "  (turn it on with /board rotate on)"));
		return 1;
	}

	private static int rotationAll(CommandContext<CommandSourceStack> c, ServerPlayer p, Data.BoardSettings s) {
		s.rotation.clear();
		tell(p, "Rotating through all boards" + (s.rotate ? "." : "  (turn it on with /board rotate on)"));
		return 1;
	}

	private BoardCommand() {
	}
}
