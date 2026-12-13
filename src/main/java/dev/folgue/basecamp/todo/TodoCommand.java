package dev.folgue.basecamp.todo;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.tree.LiteralCommandNode;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;

/** /todo: one shared to-do list, grouped by tags like "building" or "dragon". */
public final class TodoCommand {
	private static final long DAY = 24L * 3600 * 1000;
	private static final int MAX_TEXT = 120;
	private static final ChatFormatting[] TAG_COLORS = {
		ChatFormatting.AQUA, ChatFormatting.GREEN, ChatFormatting.YELLOW, ChatFormatting.LIGHT_PURPLE,
		ChatFormatting.GOLD, ChatFormatting.RED, ChatFormatting.DARK_AQUA, ChatFormatting.DARK_GREEN, ChatFormatting.BLUE
	};

	/** Existing tags, plus "general" so there's always one to pick. */
	private static final SuggestionProvider<CommandSourceStack> TAGS = (c, b) -> SharedSuggestionProvider.suggest(tags(true), b);
	private static final SuggestionProvider<CommandSourceStack> OPEN_IDS = (c, b) -> SharedSuggestionProvider.suggest(
		data().tasks.stream().filter(t -> !t.done).map(t -> String.valueOf(t.id)).toList(), b);
	private static final SuggestionProvider<CommandSourceStack> DONE_IDS = (c, b) -> SharedSuggestionProvider.suggest(
		data().tasks.stream().filter(t -> t.done).map(t -> String.valueOf(t.id)).toList(), b);
	private static final SuggestionProvider<CommandSourceStack> ALL_IDS = (c, b) -> SharedSuggestionProvider.suggest(
		data().tasks.stream().map(t -> String.valueOf(t.id)).toList(), b);

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		LiteralCommandNode<CommandSourceStack> root = d.register(Commands.literal("todo")
			.executes(c -> list(c, null))
			.then(Commands.literal("help").executes(TodoCommand::help))
			.then(Commands.literal("add")
				.then(Commands.argument("tag", StringArgumentType.word()).suggests(TAGS)
					.then(Commands.argument("task", StringArgumentType.greedyString()).executes(TodoCommand::add))))
			.then(Commands.literal("list")
				.executes(c -> list(c, null))
				.then(Commands.argument("tag", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(tags(false), b))
					.executes(c -> list(c, StringArgumentType.getString(c, "tag").toLowerCase()))))
			.then(Commands.literal("tags").executes(TodoCommand::tagList))
			.then(Commands.literal("done")
				.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(OPEN_IDS).executes(TodoCommand::done)))
			.then(Commands.literal("reopen")
				.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(DONE_IDS).executes(TodoCommand::reopen)))
			.then(Commands.literal("claim")
				.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(OPEN_IDS).executes(TodoCommand::claim)))
			.then(Commands.literal("tag")
				.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(ALL_IDS)
					.then(Commands.argument("tag", StringArgumentType.word()).suggests(TAGS).executes(TodoCommand::retag))))
			.then(Commands.literal("remove")
				.then(Commands.argument("id", IntegerArgumentType.integer(1)).suggests(ALL_IDS).executes(TodoCommand::remove))));
		d.register(Commands.literal("todos").executes(c -> list(c, null)).redirect(root));
	}

	private static Data data() {
		return Basecamp.data();
	}

	private static List<String> tags(boolean withGeneral) {
		Set<String> tags = new LinkedHashSet<>();
		if (withGeneral) tags.add("general");
		for (Data.Task t : data().tasks) tags.add(t.tag);
		return new ArrayList<>(tags);
	}

	private static Data.Task find(int id) {
		for (Data.Task t : data().tasks) if (t.id == id) return t;
		return null;
	}

	public static ChatFormatting tagColor(String tag) {
		return TAG_COLORS[Math.floorMod(tag.hashCode(), TAG_COLORS.length)];
	}

	private static MutableComponent tagChip(String tag) {
		return Component.literal("#" + tag).withStyle(s -> s.withColor(tagColor(tag))
			.withClickEvent(new ClickEvent.RunCommand("/todo list " + tag))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Show only #" + tag))));
	}

	private static void broadcast(CommandSourceStack src, MutableComponent body) {
		Ui.announce(src.getServer(), p -> p.notifyTodo, Component.literal("☑ ").withStyle(ChatFormatting.BLUE).append(body));
	}

	private static MutableComponent gray(String s) {
		return Component.literal(s).withStyle(ChatFormatting.GRAY);
	}

	private static String cleanTag(String raw) {
		String tag = raw.toLowerCase().replaceFirst("^#", "");
		return tag.matches("[a-z0-9_\\-]{1,20}") ? tag : null;
	}

	// ---- commands ----

	private static int help(CommandContext<CommandSourceStack> c) {
		CommandSourceStack s = c.getSource();
		s.sendSystemMessage(Ui.header(Ui.Theme.TODO, "☑", "To-Do"));
		s.sendSystemMessage(Component.literal("One list shared by everyone, grouped by tag.").withStyle(ChatFormatting.DARK_GRAY));
		s.sendSystemMessage(line("/todo", "Show the list", "/todo"));
		s.sendSystemMessage(line("/todo add <tag> <task>", "Add a task, e.g. /todo add dragon get ender pearls", "/todo add "));
		s.sendSystemMessage(line("/todo list <tag>", "Only one tag", "/todo list "));
		s.sendSystemMessage(line("/todo tags", "All tags and how many tasks each has", "/todo tags"));
		s.sendSystemMessage(line("/todo done <#>", "Tick a task off", "/todo done "));
		s.sendSystemMessage(line("/todo claim <#>", "Say you're on it (again to unclaim)", "/todo claim "));
		s.sendSystemMessage(line("/todo tag <#> <tag>", "Move a task to another tag", "/todo tag "));
		s.sendSystemMessage(line("/todo reopen <#>", "Undo a done task", "/todo reopen "));
		s.sendSystemMessage(line("/todo remove <#>", "Delete a task", "/todo remove "));
		s.sendSystemMessage(Ui.footer(Ui.Theme.TODO));
		return 1;
	}

	private static MutableComponent line(String cmd, String what, String typed) {
		return Component.literal(cmd).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent.SuggestCommand(typed))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to type it"))))
			.append(Component.literal(" - " + what).withStyle(ChatFormatting.GRAY));
	}

	private static int add(CommandContext<CommandSourceStack> c) {
		CommandSourceStack src = c.getSource();
		String tag = cleanTag(StringArgumentType.getString(c, "tag"));
		if (tag == null) {
			src.sendFailure(Component.literal("Tags can only use letters, numbers, - and _ (max 20), like: building, dragon, nether_hub"));
			return 0;
		}
		String text = StringArgumentType.getString(c, "task").trim();
		if (text.isEmpty() || text.length() > MAX_TEXT) {
			src.sendFailure(Component.literal("The task needs 1 to " + MAX_TEXT + " characters."));
			return 0;
		}
		Data.Task t = new Data.Task();
		t.id = data().nextTaskId++;
		t.tag = tag;
		t.text = text;
		t.createdBy = src.getTextName();
		t.createdAt = System.currentTimeMillis();
		data().tasks.add(t);
		data().save();
		broadcast(src, gray(t.createdBy + " added ").append(tagChip(tag)).append(gray(" " + t.id + ". "))
			.append(Component.literal(text).withStyle(ChatFormatting.WHITE))
			.append(Component.literal("  [View]").withStyle(s -> s.withColor(ChatFormatting.BLUE)
				.withClickEvent(new ClickEvent.RunCommand("/todo list " + tag)))));
		return 1;
	}

	private static int list(CommandContext<CommandSourceStack> c, String onlyTag) {
		CommandSourceStack src = c.getSource();
		long now = System.currentTimeMillis();
		ServerPlayer viewer = src.getPlayer();
		String me = viewer != null ? viewer.getPlainTextName() : src.getTextName();

		// Open tasks, plus ones finished in the last day (shown crossed out)
		Map<String, List<Data.Task>> byTag = new TreeMap<>();
		int open = 0;
		for (Data.Task t : data().tasks) {
			if (onlyTag != null && !onlyTag.equals(t.tag)) continue;
			if (t.done && now - t.doneAt > DAY) continue;
			byTag.computeIfAbsent(t.tag, k -> new ArrayList<>()).add(t);
			if (!t.done) open++;
		}
		// "general" first, then alphabetical
		Map<String, List<Data.Task>> ordered = new LinkedHashMap<>();
		if (byTag.containsKey("general")) ordered.put("general", byTag.remove("general"));
		ordered.putAll(byTag);

		if (ordered.isEmpty()) {
			src.sendSystemMessage(Component.literal("☑ ").withStyle(ChatFormatting.BLUE)
				.append(gray(onlyTag != null ? "Nothing to do in #" + onlyTag + ". " : "The to-do list is empty. "))
				.append(Component.literal("[Add a task]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
					.withClickEvent(new ClickEvent.SuggestCommand("/todo add " + (onlyTag != null ? onlyTag : "general") + " ")))));
			return 0;
		}

		src.sendSystemMessage(Ui.header(Ui.Theme.TODO, "☑", (onlyTag != null ? "#" + onlyTag : "To-Do") + " (" + open + " open)"));
		for (Map.Entry<String, List<Data.Task>> e : ordered.entrySet()) {
			String tag = e.getKey();
			List<Data.Task> tasks = e.getValue();
			// Open first (claimed ones on top), then done
			tasks.sort((a, b) -> {
				if (a.done != b.done) return a.done ? 1 : -1;
				return Long.compare(a.id, b.id);
			});
			long openHere = tasks.stream().filter(t -> !t.done).count();
			src.sendSystemMessage(Component.literal("■ ").withStyle(tagColor(tag))
				.append(tagChip(tag).withStyle(ChatFormatting.BOLD))
				.append(Component.literal("  " + openHere + " open").withStyle(ChatFormatting.DARK_GRAY))
				.append(Component.literal("  [+]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
					.withClickEvent(new ClickEvent.SuggestCommand("/todo add " + tag + " "))
					.withHoverEvent(new HoverEvent.ShowText(Component.literal("Add a task to #" + tag))))));
			for (Data.Task t : tasks) src.sendSystemMessage(row(t, me));
		}
		src.sendSystemMessage(Ui.footer(Ui.Theme.TODO));
		return open;
	}

	public static MutableComponent row(Data.Task t, String me) {
		String info = "Added by " + t.createdBy + ", " + ago(t.createdAt)
			+ (t.claimedBy != null && !t.done ? "\n" + t.claimedBy + " is working on it" : "")
			+ (t.done ? "\nDone by " + t.doneBy + ", " + ago(t.doneAt) : "");
		MutableComponent row = Component.literal("  " + t.id + ". ").withStyle(ChatFormatting.DARK_GRAY);
		if (t.done) {
			row.append(Component.literal(t.text).withStyle(s -> s.withColor(ChatFormatting.DARK_GRAY).withStrikethrough(true)
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(info)))));
			row.append(Component.literal("  ✔ " + t.doneBy).withStyle(ChatFormatting.DARK_GREEN));
			row.append(Component.literal("  [↺]").withStyle(s -> s.withColor(ChatFormatting.GRAY)
				.withClickEvent(new ClickEvent.RunCommand("/todo reopen " + t.id))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Not done after all? Reopen it")))));
			return row;
		}
		row.append(Component.literal(t.text).withStyle(s -> s.withColor(ChatFormatting.WHITE)
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(info)))));
		if (t.claimedBy != null) row.append(Component.literal("  ⚒ " + t.claimedBy).withStyle(ChatFormatting.YELLOW));
		row.append(Component.literal("  [✔]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
			.withClickEvent(new ClickEvent.RunCommand("/todo done " + t.id))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Mark as done")))));
		boolean mine = t.claimedBy != null && t.claimedBy.equalsIgnoreCase(me);
		row.append(Component.literal(mine ? " [Unclaim]" : " [I'm on it]").withStyle(s -> s.withColor(ChatFormatting.YELLOW)
			.withClickEvent(new ClickEvent.RunCommand("/todo claim " + t.id))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal(mine ? "Stop working on it" : "Tell everyone you're doing this")))));
		row.append(Component.literal(" [✖]").withStyle(s -> s.withColor(ChatFormatting.DARK_RED)
			.withClickEvent(new ClickEvent.SuggestCommand("/todo remove " + t.id))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("Delete (asks you to press Enter)")))));
		return row;
	}

	private static int tagList(CommandContext<CommandSourceStack> c) {
		CommandSourceStack src = c.getSource();
		Map<String, int[]> counts = new TreeMap<>(); // tag -> {open, done}
		for (Data.Task t : data().tasks) counts.computeIfAbsent(t.tag, k -> new int[2])[t.done ? 1 : 0]++;
		if (counts.isEmpty()) {
			src.sendSystemMessage(gray("☑ No tags yet. They're made when you add a task: /todo add building finish the roof"));
			return 0;
		}
		src.sendSystemMessage(Ui.header(Ui.Theme.TODO, "☑", "Tags"));
		for (Map.Entry<String, int[]> e : counts.entrySet()) {
			src.sendSystemMessage(Component.literal("  ").append(tagChip(e.getKey()))
				.append(Component.literal("  " + e.getValue()[0] + " open").withStyle(ChatFormatting.WHITE))
				.append(Component.literal(e.getValue()[1] > 0 ? ", " + e.getValue()[1] + " done" : "").withStyle(ChatFormatting.DARK_GRAY)));
		}
		src.sendSystemMessage(Ui.footer(Ui.Theme.TODO));
		return counts.size();
	}

	private static Data.Task require(CommandContext<CommandSourceStack> c) {
		int id = IntegerArgumentType.getInteger(c, "id");
		Data.Task t = find(id);
		if (t == null) c.getSource().sendFailure(Component.literal("There's no task " + id + ". See /todo"));
		return t;
	}

	private static int done(CommandContext<CommandSourceStack> c) {
		Data.Task t = require(c);
		if (t == null) return 0;
		if (t.done) {
			c.getSource().sendFailure(Component.literal("Task " + t.id + " is already done."));
			return 0;
		}
		t.done = true;
		t.doneBy = c.getSource().getTextName();
		t.doneAt = System.currentTimeMillis();
		t.claimedBy = null;
		data().save();
		long left = data().tasks.stream().filter(x -> !x.done && x.tag.equals(t.tag)).count();
		broadcast(c.getSource(), Component.literal(t.doneBy + " finished ").withStyle(ChatFormatting.GREEN)
			.append(tagChip(t.tag)).append(gray(" " + t.text))
			.append(Component.literal(left == 0 ? "  (#" + t.tag + " is all done!)" : "  (" + left + " left)").withStyle(ChatFormatting.DARK_GRAY)));
		return 1;
	}

	private static int reopen(CommandContext<CommandSourceStack> c) {
		Data.Task t = require(c);
		if (t == null) return 0;
		if (!t.done) {
			c.getSource().sendFailure(Component.literal("Task " + t.id + " isn't done."));
			return 0;
		}
		t.done = false;
		t.doneBy = null;
		data().save();
		broadcast(c.getSource(), gray(c.getSource().getTextName() + " reopened ").append(tagChip(t.tag)).append(gray(" " + t.id + ". " + t.text)));
		return 1;
	}

	private static int claim(CommandContext<CommandSourceStack> c) {
		Data.Task t = require(c);
		if (t == null) return 0;
		if (t.done) {
			c.getSource().sendFailure(Component.literal("Task " + t.id + " is already done."));
			return 0;
		}
		String me = c.getSource().getTextName();
		if (me.equalsIgnoreCase(t.claimedBy)) {
			t.claimedBy = null;
			broadcast(c.getSource(), gray(me + " is no longer working on ").append(tagChip(t.tag)).append(gray(" " + t.text)));
		} else {
			t.claimedBy = me;
			broadcast(c.getSource(), Component.literal(me + " is working on ").withStyle(ChatFormatting.YELLOW)
				.append(tagChip(t.tag)).append(gray(" " + t.text)));
		}
		data().save();
		return 1;
	}

	private static int retag(CommandContext<CommandSourceStack> c) {
		Data.Task t = require(c);
		if (t == null) return 0;
		String tag = cleanTag(StringArgumentType.getString(c, "tag"));
		if (tag == null) {
			c.getSource().sendFailure(Component.literal("Tags can only use letters, numbers, - and _ (max 20)."));
			return 0;
		}
		String old = t.tag;
		t.tag = tag;
		data().save();
		broadcast(c.getSource(), gray(c.getSource().getTextName() + " moved \"" + t.text + "\" from ")
			.append(tagChip(old)).append(gray(" to ")).append(tagChip(tag)));
		return 1;
	}

	private static int remove(CommandContext<CommandSourceStack> c) {
		Data.Task t = require(c);
		if (t == null) return 0;
		data().tasks.remove(t);
		data().save();
		broadcast(c.getSource(), gray(c.getSource().getTextName() + " deleted ").append(tagChip(t.tag)).append(gray(" " + t.text)));
		return 1;
	}

	private static String ago(long millis) {
		long s = (System.currentTimeMillis() - millis) / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		return (s / 86400) + "d ago";
	}

	private TodoCommand() {
	}
}
