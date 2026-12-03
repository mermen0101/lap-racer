package dev.laprace.mixin;

import dev.laprace.replay.Replay;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A judges' replay shows only what was there: its own cars - not the players, boats or mobs round us now. */
@Mixin(EntityRenderDispatcher.class)
public abstract class ReplayHideMixin {
	@Inject(method = "shouldRender", at = @At("HEAD"), cancellable = true)
	private <E extends Entity> void laprace$replayOnly(E e, Frustum f, double x, double y, double z, float partial, CallbackInfoReturnable<Boolean> cir) {
		if (Replay.active() && !Replay.isReplayBoat(e)) {
			cir.setReturnValue(false);
		}
	}
}
