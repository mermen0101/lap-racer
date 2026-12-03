package dev.laprace.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The world number as Xaero's Minimap / World Map get it from the server (see {@link dev.laprace.WorldId}): read off
 * their own handler, so their channel stays theirs. Without them installed this does nothing (the targets are absent).
 */
@Pseudo
@Mixin(targets = {"xaero.hud.packet.LevelMapPropertiesConsumer", "xaero.map.message.LevelMapPropertiesConsumer"}, remap = false)
public abstract class XaeroLevelIdMixin {
	@Inject(method = {"accept(Lxaero/common/server/level/LevelMapProperties;)V", "accept(Lxaero/map/server/level/LevelMapProperties;)V"},
			at = @At("HEAD"), require = 0, remap = false)
	private void laprace$levelId(@Coerce Object props, CallbackInfo ci) {
		try {
			Object n = props.getClass().getMethod("getId").invoke(props);
			if (n instanceof Integer i) {
				dev.laprace.WorldId.got(i, "xaero");
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			dev.laprace.LapRaceClient.LOG.debug("world number from Xaero: {}", e.toString());
		}
	}
}
