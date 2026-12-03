package dev.laprace.mixin;

import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * A clip rectangle kept inside the picture it is drawn into. The GUI's clip rectangles are turned into pixels with
 * the window's size as it was when the frame was put together; when the window has just been minimised and brought
 * back (or resized) the picture is already the new size, and a rectangle near its edge then reaches past it - the game
 * crashed ("Scissor ... out of bounds for render area"), with the race HUD's clipped panels at the bottom. Clamped,
 * that one frame is merely clipped a little wrong.
 */
@Mixin(GuiRenderer.class)
public abstract class GuiScissorGuardMixin {
	@Redirect(method = "enableScissor", at = @At(value = "INVOKE",
			target = "Lcom/mojang/renderpearl/api/commands/RenderPass;enableScissor(IIII)V"), require = 0)
	private void laprace$clampScissor(RenderPass pass, int x, int y, int w, int h) {
		// the window's size now (the picture is resized with it), not the one the frame was put together with
		var win = Minecraft.getInstance().getWindow();
		int W = win.getWidth(), H = win.getHeight();
		if (W > 0 && H > 0) {
			x = Math.clamp(x, 0, W);
			y = Math.clamp(y, 0, H);
			w = Math.clamp(w, 0, W - x);
			h = Math.clamp(h, 0, H - y);
		}
		pass.enableScissor(x, y, w, h);
	}
}
