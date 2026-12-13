package dev.folgue.basecamp.fun;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.folgue.basecamp.Ui;
import dev.folgue.basecamp.waypoint.WaypointCommand;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * /find <item>: looks through the chests, barrels, shulker boxes (and items inside shulker
 * boxes) in loaded chunks around you, and lists where the item is with a [Pin] button.
 */
public final class FindCommand {
	/** How far to look, in chunks. Only chunks that are loaded are searched. */
	private static final int RADIUS_CHUNKS = 8;
	private static final int MAX_RESULTS = 10;

	private static final class Hit {
		final BlockPos pos;
		final Component block;
		final Map<String, Integer> items = new LinkedHashMap<>();
		int total;
		boolean inShulker;
		double distance;

		Hit(BlockPos pos, Component block) {
			this.pos = pos;
			this.block = block;
		}
	}

	public static void register(CommandDispatcher<CommandSourceStack> d) {
		d.register(Commands.literal("find")
			.then(Commands.argument("item", StringArgumentType.word())
				.suggests((c, b) -> SharedSuggestionProvider.suggest(
					BuiltInRegistries.ITEM.keySet().stream().map(Identifier::getPath).sorted().toList(), b))
				.executes(FindCommand::find)));
	}

	/** Exact item id if there is one ("diamond"), otherwise every item whose id contains the text ("shulker"). */
	private static List<Item> matching(String query) {
		String q = query.toLowerCase().replace("minecraft:", "");
		List<Item> exact = new ArrayList<>();
		List<Item> partial = new ArrayList<>();
		for (Item item : BuiltInRegistries.ITEM) {
			String path = BuiltInRegistries.ITEM.getKey(item).getPath();
			if (path.equals("air")) continue;
			if (path.equals(q)) exact.add(item);
			else if (path.contains(q)) partial.add(item);
		}
		return exact.isEmpty() ? partial : exact;
	}

	private static int find(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		ServerPlayer p = c.getSource().getPlayerOrException();
		String query = StringArgumentType.getString(c, "item");
		List<Item> items = matching(query);
		if (items.isEmpty()) {
			c.getSource().sendFailure(Component.literal("No item called \"" + query + "\"."));
			return 0;
		}

		ServerLevel level = p.level();
		int cx = p.getBlockX() >> 4, cz = p.getBlockZ() >> 4;
		List<Hit> hits = new ArrayList<>();
		for (int x = cx - RADIUS_CHUNKS; x <= cx + RADIUS_CHUNKS; x++) {
			for (int z = cz - RADIUS_CHUNKS; z <= cz + RADIUS_CHUNKS; z++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
				if (chunk == null) continue;
				for (BlockEntity be : chunk.getBlockEntities().values()) {
					if (!(be instanceof Container container)) continue;
					// Unopened loot chests would generate their loot if we looked inside: skip them
					if (be instanceof RandomizableContainer r && r.getLootTable() != null) continue;
					Hit hit = null;
					for (int slot = 0; slot < container.getContainerSize(); slot++) {
						ItemStack stack = container.getItem(slot);
						if (stack.isEmpty()) continue;
						if (items.contains(stack.getItem())) {
							if (hit == null) hit = new Hit(be.getBlockPos(), be.getBlockState().getBlock().getName());
							hit.items.merge(stack.getHoverName().getString(), stack.getCount(), Integer::sum);
							hit.total += stack.getCount();
						}
						// Look inside shulker boxes (and anything else that holds items)
						ItemContainerContents inside = stack.get(DataComponents.CONTAINER);
						if (inside == null) continue;
						for (ItemStack in : (Iterable<ItemStack>) inside.nonEmptyItemCopyStream()::iterator) {
							if (!items.contains(in.getItem())) continue;
							if (hit == null) hit = new Hit(be.getBlockPos(), be.getBlockState().getBlock().getName());
							hit.items.merge(in.getHoverName().getString() + " (in " + stack.getHoverName().getString() + ")", in.getCount(), Integer::sum);
							hit.total += in.getCount();
							hit.inShulker = true;
						}
					}
					if (hit != null) {
						hit.distance = Math.sqrt(p.blockPosition().distSqr(hit.pos));
						hits.add(hit);
					}
				}
			}
		}

		int ender = 0;
		for (ItemStack s : p.getEnderChestInventory()) if (!s.isEmpty() && items.contains(s.getItem())) ender += s.getCount();

		String title = items.size() == 1 ? new ItemStack(items.get(0)).getHoverName().getString() : "\"" + query + "\"";
		p.sendSystemMessage(Ui.header(Ui.Theme.WAYPOINT, "🔍", "Find: " + title));
		if (hits.isEmpty()) {
			p.sendSystemMessage(Component.literal("Not in any container within " + RADIUS_CHUNKS * 16 + " blocks.").withStyle(ChatFormatting.GRAY));
		} else {
			hits.sort((a, b) -> Double.compare(a.distance, b.distance));
			String dim = level.dimension().identifier().toString();
			for (Hit h : hits.subList(0, Math.min(MAX_RESULTS, hits.size()))) {
				StringBuilder hover = new StringBuilder();
				for (Map.Entry<String, Integer> e : h.items.entrySet()) hover.append(e.getValue()).append("× ").append(e.getKey()).append('\n');
				String coords = h.pos.getX() + ", " + h.pos.getY() + ", " + h.pos.getZ();
				String label = h.block.getString() + ": " + title.replace("\"", "");
				if (label.length() > 40) label = label.substring(0, 40);
				String pinCommand = "/waypoint pinpos " + h.pos.getX() + " " + h.pos.getY() + " " + h.pos.getZ() + " " + dim + " " + label;
				MutableComponent row = Component.literal("• ").withStyle(ChatFormatting.DARK_GRAY)
					.append(Component.literal(h.total + "× ").withStyle(ChatFormatting.YELLOW))
					.append(Component.literal("").append(h.block).withStyle(s -> s.withColor(ChatFormatting.WHITE)
						.withHoverEvent(new HoverEvent.ShowText(Component.literal(hover.toString().trim())))))
					.append(Component.literal(h.inShulker ? " (in a box)" : "").withStyle(ChatFormatting.DARK_GRAY))
					.append(Component.literal("  " + coords).withStyle(ChatFormatting.GRAY))
					.append(Component.literal("  " + WaypointCommand.formatDistance(h.distance)).withStyle(ChatFormatting.DARK_GRAY))
					.append(Component.literal("  [Pin]").withStyle(s -> s.withColor(ChatFormatting.GOLD)
						.withClickEvent(new ClickEvent.RunCommand(pinCommand))
						.withHoverEvent(new HoverEvent.ShowText(Component.literal("Show this container at the top of your screen")))));
				p.sendSystemMessage(row);
			}
			if (hits.size() > MAX_RESULTS) {
				p.sendSystemMessage(Component.literal("…and " + (hits.size() - MAX_RESULTS) + " more further away").withStyle(ChatFormatting.DARK_GRAY));
			}
		}
		if (ender > 0) p.sendSystemMessage(Component.literal("✦ Your ender chest has " + ender).withStyle(ChatFormatting.DARK_PURPLE));
		p.sendSystemMessage(Component.literal("Searched loaded chunks within " + RADIUS_CHUNKS * 16 + " blocks. Hover a container for details.")
			.withStyle(ChatFormatting.DARK_GRAY));
		p.sendSystemMessage(Ui.footer(Ui.Theme.WAYPOINT));
		return 1;
	}

	private FindCommand() {
	}
}
