package dev.laprace.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A kill-a-car sees whom it hunts glowing, through walls ({@link dev.laprace.net.Hunt#glows}). */
@Mixin(Minecraft.class)
public abstract class HuntGlowMixin {
	@Inject(method = "shouldEntityAppearGlowing", at = @At("HEAD"), cancellable = true)
	private void laprace$hunted(Entity entity, CallbackInfoReturnable<Boolean> cir) {
		if (dev.laprace.net.Hunt.glows(entity)) {
			cir.setReturnValue(true);
		}
	}
}
