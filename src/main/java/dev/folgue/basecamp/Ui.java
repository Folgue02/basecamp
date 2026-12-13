package dev.folgue.basecamp;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import java.util.function.Predicate;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Decorated top and bottom bars that frame every list the mod prints, so you can see
 * where one message starts and ends. The bars are struck-through spaces, which draw a
 * clean solid line in any chat width and font.
 */
public final class Ui {
	/** Each feature has its own colors. */
	public enum Theme {
		BOARD(ChatFormatting.GOLD, ChatFormatting.YELLOW),
		STATS(ChatFormatting.DARK_PURPLE, ChatFormatting.LIGHT_PURPLE),
		MAIL(ChatFormatting.DARK_AQUA, ChatFormatting.AQUA),
		WAYPOINT(ChatFormatting.DARK_GREEN, ChatFormatting.GREEN),
		TODO(ChatFormatting.BLUE, ChatFormatting.WHITE),
		WELCOME(ChatFormatting.GOLD, ChatFormatting.WHITE),
		SETTINGS(ChatFormatting.DARK_GRAY, ChatFormatting.WHITE),
		SESSION(ChatFormatting.DARK_AQUA, ChatFormatting.YELLOW);

		final ChatFormatting dark;
		final ChatFormatting light;

		Theme(ChatFormatting dark, ChatFormatting light) {
			this.dark = dark;
			this.light = light;
		}
	}

	/** Width of a bar in spaces (a space is 4 pixels; default chat is 320 pixels wide). */
	private static final int WIDTH = 64;

	private static MutableComponent bar(int spaces, ChatFormatting color) {
		return Component.literal(" ".repeat(Math.max(0, spaces))).withStyle(color, ChatFormatting.STRIKETHROUGH);
	}

	/** ━━━━━━━━ ✦ ★ Title ✦ ━━━━━━━━ */
	public static MutableComponent header(Theme theme, String icon, String title) {
		String text = " ✦ " + icon + " " + title + " ✦ ";
		// Rough pixel width of bold text (6 px per character) converted to spaces
		int textSpaces = (text.length() * 6 + 3) / 4;
		int side = Math.max(6, (WIDTH - textSpaces) / 2);
		int outer = side / 2;
		int inner = side - outer;
		return Component.empty()
			.append(bar(outer, ChatFormatting.DARK_GRAY))
			.append(bar(inner, theme.dark))
			.append(Component.literal(" ✦ ").withStyle(theme.light))
			.append(Component.literal(icon + " " + title).withStyle(theme.light, ChatFormatting.BOLD))
			.append(Component.literal(" ✦ ").withStyle(theme.light))
			.append(bar(inner, theme.dark))
			.append(bar(outer, ChatFormatting.DARK_GRAY));
	}

	/** ━━━━━━━━━━━━━━━━ ✦ ━━━━━━━━━━━━━━━━ */
	public static MutableComponent footer(Theme theme) {
		int half = (WIDTH - 3) / 2;
		int outer = half / 2;
		int inner = half - outer;
		return Component.empty()
			.append(bar(outer, ChatFormatting.DARK_GRAY))
			.append(bar(inner, theme.dark))
			.append(Component.literal(" ✦ ").withStyle(theme.light))
			.append(bar(inner, theme.dark))
			.append(bar(outer, ChatFormatting.DARK_GRAY));
	}

	/**
	 * Sends an announcement to every online player whose settings allow it, and to the
	 * server console. Players who muted that kind of message don't get it.
	 */
	public static void announce(MinecraftServer server, Predicate<Data.Prefs> wants, Component message) {
		server.sendSystemMessage(message);
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			if (wants.test(Basecamp.data().prefs(p.getUUID().toString()))) p.sendSystemMessage(message);
		}
	}

	private Ui() {
	}
}
