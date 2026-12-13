package dev.folgue.basecamp.settings;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.folgue.basecamp.Data;
import dev.folgue.basecamp.Basecamp;
import dev.folgue.basecamp.Ui;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.ServerScoreboard;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.TeamColor;

/**
 * /color: your name color in chat, the Tab list and above your head. It uses one scoreboard
 * team per color (basecamp_color_aqua, ...), which is how vanilla colors names.
 */
public final class ColorCommand {
	private static final String TEAM_PREFIX = "basecamp_color_";
	/** Prefix used before the mod was renamed; those teams also count as ours. */
	private static final String LEGACY_PREFIX = "se_color_";

	private static boolean ours(PlayerTeam team) {
		return team != null && (team.getName().startsWith(TEAM_PREFIX) || team.getName().startsWith(LEGACY_PREFIX));
	}

	/** Every team color except black, which is unreadable on the dark chat background. */
	private static List<TeamColor> choices() {
		List<TeamColor> list = new ArrayList<>(TeamColor.VALUES);
		list.remove(TeamColor.BLACK);
		return list;
	}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("color")
			.executes(ColorCommand::palette)
			.then(Commands.literal("reset").executes(c -> set(c, null)))
			.then(Commands.argument("color", StringArgumentType.word())
				.suggests((c, b) -> SharedSuggestionProvider.suggest(choices().stream().map(TeamColor::getSerializedName).toList(), b))
				.executes(c -> {
					String name = StringArgumentType.getString(c, "color").toLowerCase();
					TeamColor color = TeamColor.byName(name);
					if (color == null || color == TeamColor.BLACK) {
						c.getSource().sendFailure(Component.literal("Unknown color \"" + name + "\". Type /color to pick one."));
						return 0;
					}
					return set(c, color);
				})));
	}

	private static String pretty(TeamColor color) {
		String[] words = color.getSerializedName().split("_");
		StringBuilder out = new StringBuilder();
		for (String w : words) out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
		return out.toString();
	}

	private static ChatFormatting format(TeamColor color) {
		return ChatFormatting.valueOf(color.name());
	}

	private static int palette(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		String current = Basecamp.data().prefs(p.getUUID().toString()).nameColor;
		p.sendSystemMessage(Ui.header(Ui.Theme.SETTINGS, "✎", "Name Color"));
		p.sendSystemMessage(Component.literal("Click a color. It shows in chat, the Tab list and above your head.").withStyle(ChatFormatting.DARK_GRAY));
		MutableComponent row = Component.empty();
		int i = 0;
		for (TeamColor color : choices()) {
			boolean selected = color.getSerializedName().equals(current);
			row.append(Component.literal(selected ? "[" + p.getPlainTextName() + "]" : p.getPlainTextName()).withStyle(s -> s
				.withColor(format(color)).withBold(selected)
				.withClickEvent(new ClickEvent.RunCommand("/color " + color.getSerializedName()))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(pretty(color)).withStyle(format(color))))));
			row.append("  ");
			// A few names per line so they don't wrap awkwardly
			if (++i % 4 == 0) {
				p.sendSystemMessage(row);
				row = Component.empty();
			}
		}
		if (i % 4 != 0) p.sendSystemMessage(row);
		p.sendSystemMessage(Component.literal(current == null ? "Default (white) " : "[Reset to default]").withStyle(s -> s
			.withColor(ChatFormatting.GRAY)
			.withClickEvent(new ClickEvent.RunCommand("/color reset"))));
		p.sendSystemMessage(Ui.footer(Ui.Theme.SETTINGS));
		return 1;
	}

	private static int set(CommandContext<CommandSourceStack> c, TeamColor color) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		Data.Prefs prefs = Basecamp.data().prefs(p.getUUID().toString());
		prefs.nameColor = color == null ? null : color.getSerializedName();
		Basecamp.data().dirty = true;
		boolean movedFromOtherTeam = apply(p);
		if (color == null) {
			p.sendSystemMessage(Component.literal("✎ Name color reset.").withStyle(ChatFormatting.GRAY));
		} else {
			p.sendSystemMessage(Component.literal("✎ Your name is now ").withStyle(ChatFormatting.GRAY)
				.append(Component.literal(p.getPlainTextName()).withStyle(format(color)))
				.append(Component.literal(movedFromOtherTeam ? " (this took you out of your previous scoreboard team)" : "").withStyle(ChatFormatting.DARK_GRAY)));
		}
		return 1;
	}

	/**
	 * Puts the player in the team for their chosen color (or takes them out of ours). Called on
	 * join too. Returns true if they had to leave a team that wasn't ours.
	 */
	public static boolean apply(ServerPlayer p) {
		ServerScoreboard board = p.level().getServer().getScoreboard();
		String name = p.getScoreboardName();
		String wanted = Basecamp.data().prefs(p.getUUID().toString()).nameColor;
		PlayerTeam currentTeam = board.getPlayersTeam(name);

		if (wanted == null) {
			if (ours(currentTeam)) board.removePlayerFromTeam(name, currentTeam);
			return false;
		}
		TeamColor color = TeamColor.byName(wanted);
		if (color == null) return false;

		String teamName = TEAM_PREFIX + wanted;
		PlayerTeam team = board.getPlayerTeam(teamName);
		if (team == null) {
			team = board.addPlayerTeam(teamName);
			team.setDisplayName(Component.literal(pretty(color)));
			team.setColor(Optional.of(color));
		}
		if (currentTeam == team) return false;
		boolean leftOther = currentTeam != null && !ours(currentTeam);
		board.addPlayerToTeam(name, team);
		return leftOther;
	}

	private ColorCommand() {
	}
}
