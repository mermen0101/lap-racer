package dev.laprace.mixin;

import dev.laprace.car.CarRenderer;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In the F1 car the camera sits lower (the driver sits deep in the cockpit), as the avatar's camera height. */
@Mixin(Camera.class)
public abstract class CameraMixin {
	@Shadow
	private Entity entity;

	@Shadow
	public abstract Vec3 position();

	@Shadow
	protected abstract void setPosition(Vec3 pos);

	@Shadow
	private boolean detached;

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	/** A judges' replay on the TV camera: its own zoom. */
	@Inject(method = "calculateFov", at = @At("RETURN"), cancellable = true)
	private void laprace$replayFov(float partial, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Float> cir) {
		float f = dev.laprace.replay.Replay.fov(partial);
		if (f > 0) {
			cir.setReturnValue(f);
		}
	}

	@Inject(method = "alignWithEntity", at = @At("TAIL"), require = 1)
	private void laprace$carCamera(float partial, CallbackInfo ci) {
		// a judges' replay: the camera leaves the player for the replay's view (detached: no hand drawn, the player seen)
		double[] c = dev.laprace.replay.Replay.camera(partial);
		if (c != null) {
			setPosition(new Vec3(c[0], c[1], c[2]));
			setRotation((float) c[3], (float) c[4]);
			detached = true;
			return;
		}
		// the black flag: parked in the box (or pit crew), the camera over the execution room
		double[] e = dev.laprace.ExecutionCam.camera();
		if (e != null) {
			setPosition(new Vec3(e[0], e[1], e[2]));
			setRotation((float) e[3], (float) e[4]);
			detached = true;
			return;
		}
		double drop = CarRenderer.cameraDrop(entity);
		if (drop != 0) {
			setPosition(position().add(0, drop, 0));
		}
	}
}
