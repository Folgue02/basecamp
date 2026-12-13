package dev.folgue.basecamp.mixin;

import dev.folgue.basecamp.Basecamp;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts every XP point a player picks up, for the "XP Gathered" board. */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerXpMixin {
	@Inject(method = "giveExperiencePoints", at = @At("HEAD"))
	private void basecamp$countXp(int amount, CallbackInfo ci) {
		if (amount > 0) Basecamp.onXpGained(((ServerPlayer) (Object) this).getUUID(), amount);
	}
}
