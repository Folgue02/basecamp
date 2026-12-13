package dev.folgue.basecamp.mail;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.NameAndId;

/** /mail: messages that wait until the other player reads them, even if they were offline. */
public final class MailCommand {
	private static final int MAX_LENGTH = 500;

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("mail")
			.executes(MailCommand::help)
			.then(Commands.literal("send")
				.then(Commands.argument("player", StringArgumentType.word())
					.suggests((c, b) -> SharedSuggestionProvider.suggest(knownNames(), b))
					.then(Commands.argument("message", StringArgumentType.greedyString())
						.executes(MailCommand::send))))
			.then(Commands.literal("read").executes(MailCommand::read))
			.then(Commands.literal("inbox").executes(MailCommand::inbox))
			.then(Commands.literal("sent").executes(MailCommand::sent))
			.then(Commands.literal("clear").executes(MailCommand::clear)));
	}

	private static Data data() {
		return Basecamp.data();
	}

	private static List<String> knownNames() {
		List<String> names = new ArrayList<>();
		for (Data.PlayerInfo p : data().players.values()) if (p.name != null && !p.name.isEmpty()) names.add(p.name);
		return names;
	}

	private static int help(CommandContext<CommandSourceStack> c) {
		CommandSourceStack s = c.getSource();
		s.sendSystemMessage(Ui.header(Ui.Theme.MAIL, "✉", "Mail"));
		s.sendSystemMessage(line("/mail send <player> <message>", "Send mail, even if they're offline"));
		s.sendSystemMessage(line("/mail read", "Read your unread mail"));
		s.sendSystemMessage(line("/mail inbox", "Your last 10 mails"));
		s.sendSystemMessage(line("/mail sent", "Mail you sent, and whether it was read"));
		s.sendSystemMessage(line("/mail clear", "Delete mail you've already read"));
		s.sendSystemMessage(Ui.footer(Ui.Theme.MAIL));
		return 1;
	}

	static MutableComponent line(String cmd, String what) {
		return Component.literal(cmd).withStyle(s -> s.withColor(ChatFormatting.YELLOW)
				.withClickEvent(new ClickEvent.SuggestCommand(cmd.replaceAll(" <.*", " ")))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to type it"))))
			.append(Component.literal(" - " + what).withStyle(ChatFormatting.GRAY));
	}

	private static int send(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer sender = c.getSource().getPlayerOrException();
		MinecraftServer server = c.getSource().getServer();
		String targetName = StringArgumentType.getString(c, "player");
		String text = StringArgumentType.getString(c, "message").trim();

		if (text.isEmpty()) {
			c.getSource().sendFailure(Component.literal("Write a message after the player's name."));
			return 0;
		}
		if (text.length() > MAX_LENGTH) {
			c.getSource().sendFailure(Component.literal("That message is too long (max " + MAX_LENGTH + " characters)."));
			return 0;
		}

		Optional<NameAndId> target = resolve(server, targetName);
		if (target.isEmpty()) {
			c.getSource().sendFailure(Component.literal("Unknown player \"" + targetName + "\". They need to have joined this server at least once."));
			return 0;
		}
		NameAndId to = target.get();

		Data data = data();
		Data.Mail m = new Data.Mail();
		m.id = data.nextMailId++;
		m.from = sender.getUUID().toString();
		m.fromName = sender.getPlainTextName();
		m.to = to.id().toString();
		m.toName = to.name();
		m.text = text;
		m.sentAt = System.currentTimeMillis();
		data.mail.add(m);
		data.save();

		ServerPlayer online = server.getPlayerList().getPlayer(to.id());
		c.getSource().sendSystemMessage(Component.literal("✉ Mail sent to " + to.name()
			+ (online != null ? "." : ". They'll get it next time they join.")).withStyle(ChatFormatting.GREEN));
		if (online != null) notifyUnread(online);
		return 1;
	}

	private static Optional<NameAndId> resolve(MinecraftServer server, String name) {
		for (Map.Entry<String, Data.PlayerInfo> e : data().players.entrySet()) {
			if (name.equalsIgnoreCase(e.getValue().name)) return Optional.of(new NameAndId(UUID.fromString(e.getKey()), e.getValue().name));
		}
		ServerPlayer online = server.getPlayerList().getPlayerByName(name);
		if (online != null) return Optional.of(online.nameAndId());
		return server.services().nameToIdCache().get(name);
	}

	private static int read(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		MinecraftServer server = c.getSource().getServer();
		String me = player.getUUID().toString();
		List<Data.Mail> unread = data().mail.stream().filter(m -> m.to.equals(me) && !m.read).toList();
		if (unread.isEmpty()) {
			player.sendSystemMessage(Component.literal("✉ No unread mail.").withStyle(ChatFormatting.GRAY));
			return 0;
		}
		player.sendSystemMessage(Ui.header(Ui.Theme.MAIL, "✉", unread.size() + " Unread Mail" + (unread.size() == 1 ? "" : "s")));
		for (Data.Mail m : unread) {
			player.sendSystemMessage(format(m, true));
			m.read = true;
			ServerPlayer sender = server.getPlayerList().getPlayer(UUID.fromString(m.from));
			if (sender != null && !sender.getUUID().equals(player.getUUID()) && data().prefs(m.from).readReceipts) {
				sender.sendSystemMessage(Component.literal("✉ " + player.getPlainTextName() + " read your mail: ")
					.withStyle(ChatFormatting.GRAY)
					.append(Component.literal(preview(m.text)).withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC)));
			}
		}
		player.sendSystemMessage(Ui.footer(Ui.Theme.MAIL));
		data().save();
		return unread.size();
	}

	private static int inbox(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		String me = player.getUUID().toString();
		List<Data.Mail> mine = data().mail.stream().filter(m -> m.to.equals(me)).toList();
		if (mine.isEmpty()) {
			player.sendSystemMessage(Component.literal("✉ Your inbox is empty.").withStyle(ChatFormatting.GRAY));
			return 0;
		}
		List<Data.Mail> last = mine.subList(Math.max(0, mine.size() - 10), mine.size());
		player.sendSystemMessage(Ui.header(Ui.Theme.MAIL, "✉", "Inbox (" + last.size() + " of " + mine.size() + ")"));
		for (Data.Mail m : last) player.sendSystemMessage(format(m, true));
		long unread = mine.stream().filter(m -> !m.read).count();
		if (unread > 0) player.sendSystemMessage(readButton(unread));
		player.sendSystemMessage(Ui.footer(Ui.Theme.MAIL));
		return last.size();
	}

	private static int sent(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		String me = player.getUUID().toString();
		List<Data.Mail> mine = data().mail.stream().filter(m -> m.from.equals(me)).toList();
		if (mine.isEmpty()) {
			player.sendSystemMessage(Component.literal("✉ You haven't sent any mail.").withStyle(ChatFormatting.GRAY));
			return 0;
		}
		List<Data.Mail> last = mine.subList(Math.max(0, mine.size() - 10), mine.size());
		player.sendSystemMessage(Ui.header(Ui.Theme.MAIL, "✉", "Sent (last " + last.size() + ")"));
		for (Data.Mail m : last) player.sendSystemMessage(format(m, false));
		player.sendSystemMessage(Ui.footer(Ui.Theme.MAIL));
		return last.size();
	}

	private static int clear(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		String me = player.getUUID().toString();
		int before = data().mail.size();
		data().mail.removeIf(m -> m.to.equals(me) && m.read);
		int removed = before - data().mail.size();
		data().save();
		player.sendSystemMessage(Component.literal("✉ Deleted " + removed + " read mail" + (removed == 1 ? "" : "s") + ".")
			.withStyle(ChatFormatting.GRAY));
		return removed;
	}

	/** Tells a player about unread mail, with a clickable button. Used on join and when new mail arrives. */
	public static void notifyUnread(ServerPlayer player) {
		String me = player.getUUID().toString();
		long unread = data().mail.stream().filter(m -> m.to.equals(me) && !m.read).count();
		if (unread > 0) player.sendSystemMessage(readButton(unread));
	}

	private static MutableComponent readButton(long unread) {
		return Component.literal("✉ You have " + unread + " unread mail" + (unread == 1 ? "" : "s") + ". ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal("[Read]").withStyle(s -> s.withColor(ChatFormatting.GREEN).withBold(true)
				.withClickEvent(new ClickEvent.RunCommand("/mail read"))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Click to read")))));
	}

	private static MutableComponent format(Data.Mail m, boolean incoming) {
		MutableComponent head = Component.literal("[" + ago(m.sentAt) + "] ").withStyle(ChatFormatting.DARK_GRAY);
		if (incoming) {
			head.append(Component.literal(m.fromName).withStyle(ChatFormatting.AQUA));
			if (!m.read) head.append(Component.literal(" (new)").withStyle(ChatFormatting.YELLOW));
		} else {
			head.append(Component.literal("to " + m.toName).withStyle(ChatFormatting.AQUA))
				.append(Component.literal(m.read ? " ✔ read" : " • not read yet").withStyle(m.read ? ChatFormatting.GREEN : ChatFormatting.GRAY));
		}
		head.append(Component.literal(": ").withStyle(ChatFormatting.DARK_GRAY));
		head.append(Component.literal(m.text).withStyle(ChatFormatting.WHITE));
		if (incoming) {
			head.append(Component.literal(" [Reply]").withStyle(s -> s.withColor(ChatFormatting.GREEN)
				.withClickEvent(new ClickEvent.SuggestCommand("/mail send " + m.fromName + " "))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal("Reply to " + m.fromName)))));
		}
		return head;
	}

	private static String preview(String text) {
		return text.length() > 40 ? "\"" + text.substring(0, 40) + "…\"" : "\"" + text + "\"";
	}

	private static String ago(long millis) {
		long s = (System.currentTimeMillis() - millis) / 1000;
		if (s < 60) return "just now";
		if (s < 3600) return (s / 60) + "m ago";
		if (s < 86400) return (s / 3600) + "h ago";
		return (s / 86400) + "d ago";
	}

	private MailCommand() {
	}
}
