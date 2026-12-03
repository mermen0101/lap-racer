package dev.laprace.mixin;

import net.minecraft.client.resources.language.ClientLanguage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Texts a build's extras bring along (not in the lang files): asked first, the game's own otherwise. */
@Mixin(ClientLanguage.class)
public abstract class ClientLanguageMixin {
	@Inject(method = "getOrDefault", at = @At("HEAD"), cancellable = true)
	private void laprace$extraText(String key, String fallback, CallbackInfoReturnable<String> cir) {
		String t = dev.laprace.Extra.get().text(key);
		if (t != null) {
			cir.setReturnValue(t);
		}
	}

	@Inject(method = "has", at = @At("HEAD"), cancellable = true)
	private void laprace$extraHas(String key, CallbackInfoReturnable<Boolean> cir) {
		if (dev.laprace.Extra.get().text(key) != null) {
			cir.setReturnValue(true);
		}
	}
}
