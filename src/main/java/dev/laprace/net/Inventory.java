package dev.laprace.net;

import dev.laprace.LapRaceClient;
import dev.laprace.ServerRace;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The race rules on what a driver may carry (the regulations): no weapons, no tools, nothing that explodes, no splash or
 * lingering potions, no blocks, no lava or water buckets, nothing to throw. A driver of a server race with any of it
 * does not start: on the grid their spot is not "ok" (the lights wait), and while the race is on their throttle does
 * nothing until it is gone; the server is told (the judges see it).
 */
public final class Inventory {
	/** Item ids (the path, "minecraft:" left out) that are not allowed, beyond blocks. */
	private static final Set<String> BANNED = Set.of("bow", "crossbow", "trident", "mace", "shears", "flint_and_steel", "fishing_rod", "tnt_minecart", "fire_charge",
			"end_crystal", "wind_charge", "splash_potion", "lingering_potion", "lava_bucket", "water_bucket", "powder_snow_bucket", "snowball", "egg", "blue_egg",
			"brown_egg", "ender_pearl", "experience_bottle", "firework_rocket", "arrow", "spectral_arrow", "tipped_arrow", "carrot_on_a_stick", "warped_fungus_on_a_stick");
	/** Item id endings that are weapons or tools. */
	private static final String[] BANNED_END = {"_sword", "_axe", "_pickaxe", "_shovel", "_hoe", "_spear", "_bucket"};
	private static long checkedAt;
	private static List<String> bad = List.of();
	private static long toldRace = -1;
	private static String told = "";

	private Inventory() {
	}

	/** Whether this item breaks the rules. */
	static boolean banned(Item item) {
		if (item instanceof BlockItem) {
			return true; // (any block)
		}
		String id = BuiltInRegistries.ITEM.getKey(item).getPath();
		if (BANNED.contains(id)) {
			return true;
		}
		for (String e : BANNED_END) {
			if (id.endsWith(e) && !"bucket".equals(id) && !"milk_bucket".equals(id)) {
				return true;
			}
		}
		return false;
	}

	/** What we carry that breaks the rules (item names, each once), looked at a few times a second. */
	public static List<String> bad(Minecraft mc) {
		long now = System.currentTimeMillis();
		if (now - checkedAt < 250 || mc.player == null) {
			return bad;
		}
		checkedAt = now;
		Set<String> out = new LinkedHashSet<>();
		var inv = mc.player.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack st = inv.getItem(i);
			if (!st.isEmpty() && banned(st.getItem())) {
				out.add(st.getHoverName().getString());
			}
		}
		bad = List.copyOf(out);
		return bad;
	}

	/** A server race of ours is forming or on, and we carry what is not allowed: we do not start. */
	public static boolean blocked(Minecraft mc) {
		ServerRace r = ServerRace.current();
		if (r == null || !r.mine() || r.quali || !("grid".equals(r.status) || "countdown".equals(r.status) || "formation".equals(r.status) || "running".equals(r.status))) {
			return false;
		}
		return !bad(mc).isEmpty();
	}

	/** The throttle's push: none while we may not start. */
	public static float thrust() {
		ServerRace r = ServerRace.current();
		// (on the grid the autopilot must still reach the spot: there the lights wait instead)
		return r != null && !"grid".equals(r.status) && blocked(Minecraft.getInstance()) ? 0f : 1f;
	}

	/** Every tick: in a race with banned items, the driver told what to put away, the server told once per race (and on a change). */
	public static void tick(Minecraft mc) {
		if (!blocked(mc)) {
			return;
		}
		ServerRace r = ServerRace.current();
		List<String> b = bad(mc);
		String key = String.join(",", b);
		if (r.id != toldRace || !key.equals(told)) {
			toldRace = r.id;
			told = key;
			com.google.gson.JsonObject m = new com.google.gson.JsonObject();
			m.addProperty("t", "race-inv");
			com.google.gson.JsonArray a = new com.google.gson.JsonArray();
			b.forEach(a::add);
			m.add("items", a);
			Backend.sendRace(m);
			LapRaceClient.LOG.info("race: banned items in the inventory: {}", b);
		}
		if (mc.level != null && mc.level.getGameTime() % 40 == 0) {
			List<String> shown = new ArrayList<>(b.subList(0, Math.min(3, b.size())));
			if (b.size() > 3) {
				shown.add("…");
			}
			dev.laprace.RaceSession.INSTANCE.message(net.minecraft.network.chat.Component.translatable("laprace.msg.inventory", String.join(", ", shown)).getString(),
					0xFFFF4A40, 45);
		}
	}
}
