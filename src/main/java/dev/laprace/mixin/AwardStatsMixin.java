package dev.laprace.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundAwardStatsPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A server's statistics arrived: the odometer takes the boat distance from them once ({@link dev.laprace.Odometer}). */
@Mixin(ClientPacketListener.class)
public abstract class AwardStatsMixin {
	@Inject(method = "handleAwardStats", at = @At("TAIL"))
	private void laprace$stats(ClientboundAwardStatsPacket packet, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.isSameThread()) {
			dev.laprace.Odometer.statsArrived(mc);
		}
	}
}
