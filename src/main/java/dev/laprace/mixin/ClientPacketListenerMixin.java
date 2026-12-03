package dev.laprace.mixin;

import dev.laprace.replay.ChunkMemory;
import dev.laprace.replay.ChunkSwap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundChunksBiomesPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheRadiusPacket;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The judges' replays anywhere ({@link ChunkSwap}, {@link ChunkMemory}): every chunk the server sends is kept, and a
 * copy of one the game lets go (with its changes); while a replay holds the map, the server's map packets wait. Only on
 * the game's thread (each handler first runs on the network thread and hands itself over).
 */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerMixin {
	@Shadow
	private ClientLevel level;

	private static boolean laprace$held(Packet<?> p, CallbackInfo ci) {
		if (Minecraft.getInstance().isSameThread() && ChunkSwap.holding()) {
			ChunkSwap.hold(p);
			ci.cancel();
			return true;
		}
		return false;
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("HEAD"), cancellable = true)
	private void laprace$chunk(ClientboundLevelChunkWithLightPacket p, CallbackInfo ci) {
		if (!laprace$held(p, ci) && Minecraft.getInstance().isSameThread() && !ChunkSwap.internal) {
			ChunkMemory.put(p);
		}
	}

	@Inject(method = "handleForgetLevelChunk", at = @At("HEAD"), cancellable = true)
	private void laprace$forget(ClientboundForgetLevelChunkPacket p, CallbackInfo ci) {
		if (!laprace$held(p, ci) && Minecraft.getInstance().isSameThread() && !ChunkSwap.internal && level != null) {
			// as it is now, with every change since it came
			LevelChunk c = level.getChunkSource().getChunk(p.pos().x(), p.pos().z(), false);
			if (c != null) {
				ChunkMemory.put(new ClientboundLevelChunkWithLightPacket(c, level.getLightEngine(), null, null));
			}
		}
	}

	@Inject(method = "handleSetChunkCacheCenter", at = @At("HEAD"), cancellable = true)
	private void laprace$center(ClientboundSetChunkCacheCenterPacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleSetChunkCacheRadius", at = @At("HEAD"), cancellable = true)
	private void laprace$radius(ClientboundSetChunkCacheRadiusPacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("HEAD"), cancellable = true)
	private void laprace$blocks(ClientboundSectionBlocksUpdatePacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleBlockUpdate", at = @At("HEAD"), cancellable = true)
	private void laprace$block(ClientboundBlockUpdatePacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleLightUpdatePacket", at = @At("HEAD"), cancellable = true)
	private void laprace$light(ClientboundLightUpdatePacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleBlockEntityData", at = @At("HEAD"), cancellable = true)
	private void laprace$blockEntity(ClientboundBlockEntityDataPacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}

	@Inject(method = "handleChunksBiomes", at = @At("HEAD"), cancellable = true)
	private void laprace$biomes(ClientboundChunksBiomesPacket p, CallbackInfo ci) {
		laprace$held(p, ci);
	}
}
