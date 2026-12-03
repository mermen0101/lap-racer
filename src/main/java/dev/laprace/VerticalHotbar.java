package dev.laprace;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * In a boat (with our HUD on) the hotbar stands upright at the lower right, slot 1 at the top: the cockpit takes the
 * bottom of the screen. The game's own hotbar and selection pictures, turned; the items upright in them. On foot
 * it is the game's hotbar as always.
 */
public final class VerticalHotbar {
	private static final Identifier HOTBAR = Identifier.withDefaultNamespace("hud/hotbar");
	private static final Identifier SELECTION = Identifier.withDefaultNamespace("hud/hotbar_selection");
	private static final int LONG = 182, SHORT = 22;

	private VerticalHotbar() {
	}

	public static void register() {
		HudElementRegistry.replaceElement(VanillaHudElements.HOTBAR, game -> (g, delta) -> {
			if (upright()) {
				draw(g);
			} else {
				game.extractRenderState(g, delta);
			}
		});
	}

	private static boolean upright() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && !mc.player.isSpectator() && LapConfig.INSTANCE.showHud && RaceSession.boatOf(mc.player) != null;
	}

	private static void draw(GuiGraphicsExtractor g) {
		Minecraft mc = Minecraft.getInstance();
		Player p = mc.player;
		int x = g.guiWidth() - SHORT - 3; // (the left is the chat's and the leaderboard's)
		int y = g.guiHeight() - LONG - 26;
		var pose = g.pose();
		pose.pushMatrix();
		pose.translate(x + SHORT, y);
		pose.rotate((float) (Math.PI / 2)); // (the picture's length runs down the screen)
		g.blitSprite(RenderPipelines.GUI_TEXTURED, HOTBAR, 0, 0, LONG, SHORT);
		g.blitSprite(RenderPipelines.GUI_TEXTURED, SELECTION, -1 + p.getInventory().getSelectedSlot() * 20, -1, 24, 23);
		pose.popMatrix();
		for (int i = 0; i < 9; i++) {
			ItemStack st = p.getInventory().getItem(i);
			if (!st.isEmpty()) {
				int ix = x + 3, iy = y + 3 + i * 20;
				g.item(p, st, ix, iy, i + 1);
				g.itemDecorations(mc.font, st, ix, iy);
			}
		}
	}
}
