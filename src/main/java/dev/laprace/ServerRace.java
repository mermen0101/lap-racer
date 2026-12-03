package dev.laprace;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The race our server runs (one at a time), as it last told us: who is in, its state. Created, joined and started from
 * {@link RaceScreen}; when it counts down and we are in it, the race session here counts down with it and times our
 * laps as race laps (the server takes them once checked).
 */
public final class ServerRace {
	/** spot: on the grid, "ok" or why the car is not on its spot (null: not on the grid); spotD: the nose off the mark. */
	public record Driver(String uuid, String name, int pos, int laps, long time, long best, boolean finished, int pits, String spot, double spotD,
			String team, int box, boolean ownBox, String out, int offline, int dt) {
	}

	/** An amateur race: a player asked by a driver to be their pit crew for it, not answered yet. */
	public record CrewAsk(String uuid, String name, String driver) {
	}

	/** A team driving in the race: its pit crew (lower-case names) and whether each stands in the team's box now. */
	public record Crew(String team, String name, int box, List<String> drivers, List<String> members, List<Boolean> inBox) {
		public boolean has(String player) {
			return player != null && members.stream().anyMatch(m -> m.equalsIgnoreCase(player));
		}

		public boolean inBox(String player) {
			for (int i = 0; i < members.size(); i++) {
				if (members.get(i).equalsIgnoreCase(player)) {
					return inBox.get(i);
				}
			}
			return false;
		}
	}

	/** Asked in by the host: pending (not answered yet) or declined. */
	public record Invite(String uuid, String name, boolean pending) {
	}

	/** A player connected to our server (to invite). */
	public record Player(String uuid, String name) {
	}

	public static final String ROLLING = "rolling";

	public long id;
	public String kind, track, start, host, hostName, status;
	/** laps: for a qualifying its minutes. */
	public int laps;
	public boolean quali;
	/** race / quali / weekend (a qualifying, a break, its race) / time (a time trial); a weekend's session. */
	public String format = "race";
	public boolean chained;
	/** The host's settings, as the server has them. */
	public JsonObject opts = new JsonObject();
	/** A weekend's break: when it is over (our clock, ms), 0 = none. A race by time: when its time is up. */
	public long breakEnd, timeEnd;
	/** Start lights: ms from when the message came to the first light (-1 = a countdown); when it came. */
	public long lightsIn = -1, receivedAt;
	/** A qualifying: when its time is up (our clock, ms), 0 = not running. */
	public long endAt;
	public List<Driver> drivers = List.of();
	/** The red flag is out (the race stopped: slowly to the pit lane), since when (our clock, ms); restarts so far. */
	public boolean red;
	public long redSince;
	public int restarts;
	/**
	 * The black flag (a public execution, the race stopped meanwhile): whom (null: none), since when (our clock, ms);
	 * who votes how he goes (names, lower case), who has voted, the votes so far (way -> how many).
	 */
	public String blackUuid, blackName;
	public long blackSince;
	public List<String> voters = List.of(), voted = List.of();
	public java.util.Map<String, Integer> votes = java.util.Map.of();
public List<Invite> invited = List.of();
	public List<Crew> crews = List.of();
	public List<CrewAsk> crewAsks = List.of();

	/** The current one, or null. */
	private static volatile ServerRace current;
	/** The last error the server answered a request of ours with (a translation key's tail), and when (ms). */
	private static volatile String error;
	private static volatile long errorAt;
	/** The race whose countdown our session runs (id), -1 = none. */
	private static long runningHere = -1;

	private ServerRace() {
	}

	public static ServerRace current() {
		return current;
	}

	public static String error() {
		return System.currentTimeMillis() - errorAt < 6000 ? error : null;
	}

	public int opt(String k, int d) {
		try {
			return opts.has(k) ? opts.get(k).getAsInt() : d;
		} catch (Exception e) {
			return d;
		}
	}

	public boolean optOn(String k) {
		try {
			return opts.has(k) && opts.get(k).getAsBoolean();
		} catch (Exception e) {
			return false;
		}
	}

	/** The server's event we are in burns fuel (its rule, whatever our own setting). */
	public static boolean fuelRule() {
		ServerRace r = current;
		return r != null && r.optOn("fuel") && !"open".equals(r.status) && r.mine();
	}

	/** The server's race we are in forbids the racing line (its creator's choice). */
	public static boolean lineForbidden() {
		ServerRace r = current;
		try {
			return r != null && r.mine() && !"open".equals(r.status) && r.opts.has("line") && !r.opts.get("line").getAsBoolean();
		} catch (Exception e) {
			return false;
		}
	}

	/** The event's fuel rate while we race in it (0: none set, ours then). */
	public static double fuelRateRule() {
		return fuelRule() ? current.opt("fuelRate10", 10) / 10.0 : 0;
	}

	/** A race by time (minutes, then a lap). */
	public boolean byTime() {
		return !quali && optOn("byTime");
	}

	public boolean tour() {
		return "tour".equals(kind);
	}

	public boolean in(String name) {
		return name != null && drivers.stream().anyMatch(d -> d.name.equalsIgnoreCase(name));
	}

	public boolean mine() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && in(mc.player.getGameProfile().name());
	}

	/** We are asked in and have not answered yet. */
	public boolean invitedMe() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && invited.stream().anyMatch(i -> i.pending && i.name.equalsIgnoreCase(mc.player.getGameProfile().name()));
	}

	/** Our own driver row, or null. */
	public Driver me() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player == null ? null : drivers.stream().filter(d -> d.name.equalsIgnoreCase(mc.player.getGameProfile().name())).findFirst().orElse(null);
	}

	/** A team's name: the judges' one, or its drivers' nicks as they write them (a team for this race only). */
	public String teamTitle(Crew c) {
		if (c.name() != null) {
			return c.name();
		}
		List<String> n = new ArrayList<>();
		for (String d : c.drivers()) {
			n.add(drivers.stream().filter(x -> x.name().equalsIgnoreCase(d)).map(Driver::name).findFirst().orElse(d));
		}
		return String.join(", ", n);
	}

	/** The driver who asked us to be their pit crew for this race (not answered yet), or null. */
	public String crewAskedMe() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			return null;
		}
		String me = mc.player.getGameProfile().name();
		return crewAsks.stream().filter(a -> a.name().equalsIgnoreCase(me)).map(CrewAsk::driver).findFirst().orElse(null);
	}

	/** Our own team in the race (judges' or the one-race one), or null. */
	public Crew myTeam() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			return null;
		}
		String me = mc.player.getGameProfile().name().toLowerCase(Locale.ROOT);
		return crews.stream().filter(c -> c.drivers().contains(me)).findFirst().orElse(null);
	}

	/** We drive in an amateur race whose box is ours to take (no judges' box) and it has not started yet. */
	public boolean boxIsMine() {
		Driver d = me();
		return d != null && !tour() && (d.box() == 0 || d.ownBox())
				&& ("open".equals(status) || "break".equals(status) || "grid".equals(status) || "formation".equals(status));
	}

	/** We drive in an amateur race and may ask a crew for it (our team has no judges' crew). */
	public boolean crewIsMine() {
		if (!mine() || tour() || !("open".equals(status) || "break".equals(status))) {
			return false;
		}
		Crew t = myTeam();
		return t == null || t.team().startsWith("race-") || t.members().isEmpty();
	}

	/** The boxes other teams in the race have (taken: not ours to take). */
	public java.util.Set<Integer> takenBoxes() {
		Crew mine = myTeam();
		java.util.Set<Integer> s = new java.util.HashSet<>();
		for (Driver d : drivers) {
			if (d.box() > 0 && (mine == null || d.team() == null || !d.team().equals(mine.team()))) {
				s.add(d.box());
			}
		}
		Driver me = me();
		if (me != null) {
			s.remove(me.box());
		}
		return s;
	}

	/** Under way (the grid, the formation, the countdown, running). */
	public boolean live() {
		return !quali && ("grid".equals(status) || "formation".equals(status) || "countdown".equals(status) || "running".equals(status));
	}

	/** The team whose pit crew we are in this race, or null (we drive, or are no one's crew here). */
	public Crew myCrew() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mine()) {
			return null;
		}
		String me = mc.player.getGameProfile().name();
		return crews.stream().filter(c -> c.has(me)).findFirst().orElse(null);
	}

	/** In the server's race we drive in: our team's box on this track (1..11), or 0 (no team box: our own choice). */
	public static int teamBox(String track) {
		ServerRace r = current;
		if (r == null || track == null || !track.equals(r.track) || "done".equals(r.status) || "cancelled".equals(r.status)) {
			return 0;
		}
		Driver d = r.me();
		return d == null ? 0 : d.box;
	}

	public boolean hosting() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && hostName != null && hostName.equalsIgnoreCase(mc.player.getGameProfile().name());
	}

	/** {"t":"race","race":{...}|null} from the server (network thread): taken over on the game's thread. */
	public static void onMessage(JsonObject m) {
		ServerRace r = null;
		long goIn = 0;
		if (m.has("race") && !m.get("race").isJsonNull()) {
			JsonObject o = m.getAsJsonObject("race");
			r = new ServerRace();
			r.id = o.get("id").getAsLong();
			r.kind = o.get("kind").getAsString();
			r.track = o.get("track").getAsString();
			r.laps = o.get("laps").getAsInt();
			r.start = o.get("start").getAsString();
			r.host = o.get("host").getAsString();
			r.hostName = o.get("hostName").getAsString();
			r.status = o.get("status").getAsString();
			r.quali = o.has("quali") && o.get("quali").getAsBoolean();
			r.format = o.has("format") ? o.get("format").getAsString() : r.quali ? "quali" : "race";
			r.chained = o.has("chained") && o.get("chained").getAsBoolean();
			if (o.has("opts") && o.get("opts").isJsonObject()) {
				r.opts = o.getAsJsonObject("opts");
			}
			long nowMs = System.currentTimeMillis();
			r.breakEnd = o.has("breakIn") ? nowMs + o.get("breakIn").getAsLong() : 0;
			r.timeEnd = o.has("timeIn") ? nowMs + o.get("timeIn").getAsLong() : 0;
			r.lightsIn = o.has("lightsIn") ? o.get("lightsIn").getAsLong() : -1;
			r.receivedAt = nowMs;
			r.endAt = o.has("endIn") ? System.currentTimeMillis() + o.get("endIn").getAsLong() : 0;
			r.red = o.has("red") && o.get("red").getAsBoolean();
			r.redSince = r.red && o.has("redFor") ? nowMs - o.get("redFor").getAsLong() : 0;
			r.restarts = o.has("restarts") ? o.get("restarts").getAsInt() : 0;
			if (o.has("black") && o.get("black").isJsonObject()) {
				JsonObject b = o.getAsJsonObject("black");
				r.blackUuid = b.get("uuid").getAsString();
				r.blackName = b.get("name").getAsString();
				r.blackSince = nowMs - (b.has("for") ? b.get("for").getAsLong() : 0);
				List<String> vs = new ArrayList<>(), vd = new ArrayList<>();
				b.getAsJsonArray("voters").forEach(x -> vs.add(x.getAsString()));
				b.getAsJsonArray("voted").forEach(x -> vd.add(x.getAsString()));
				r.voters = List.copyOf(vs);
				r.voted = List.copyOf(vd);
				java.util.Map<String, Integer> c = new java.util.LinkedHashMap<>();
				for (var e : b.getAsJsonObject("votes").entrySet()) {
					c.put(e.getKey(), e.getValue().getAsInt());
				}
				r.votes = c;
			}
			goIn = o.has("goIn") ? o.get("goIn").getAsLong() : 0;
			List<Driver> ds = new ArrayList<>();
			for (var e : o.getAsJsonArray("drivers")) {
				JsonObject d = e.getAsJsonObject();
				ds.add(new Driver(d.get("uuid").getAsString(), d.get("name").getAsString(), d.get("pos").getAsInt(), d.get("laps").getAsInt(),
						d.get("time").getAsLong(), d.get("best").getAsLong(), d.get("finished").getAsBoolean(), d.has("pits") ? d.get("pits").getAsInt() : 0,
						d.has("spot") ? d.get("spot").getAsString() : null, d.has("spotD") ? d.get("spotD").getAsDouble() : 0,
						d.has("team") ? d.get("team").getAsString() : null, d.has("box") ? d.get("box").getAsInt() : 0,
								d.has("ownBox") && d.get("ownBox").getAsBoolean(), d.has("out") ? d.get("out").getAsString() : null,
								d.has("offline") ? d.get("offline").getAsInt() : -1, d.has("dt") ? d.get("dt").getAsInt() : -1));
			}
			r.drivers = List.copyOf(ds);
			List<Crew> cs = new ArrayList<>();
			if (o.has("crews") && o.get("crews").isJsonArray()) {
				for (var e : o.getAsJsonArray("crews")) {
					JsonObject c = e.getAsJsonObject();
					List<String> dn = new ArrayList<>(), mn = new ArrayList<>();
					List<Boolean> in = new ArrayList<>();
					c.getAsJsonArray("drivers").forEach(x -> dn.add(x.getAsString()));
					for (var x : c.getAsJsonArray("crew")) {
						mn.add(x.getAsJsonObject().get("name").getAsString());
						in.add(x.getAsJsonObject().get("inBox").getAsBoolean());
					}
					cs.add(new Crew(c.get("team").getAsString(), c.has("name") && !c.get("name").isJsonNull() ? c.get("name").getAsString() : null,
							c.get("box").getAsInt(), List.copyOf(dn), List.copyOf(mn), List.copyOf(in)));
				}
			}
			r.crews = List.copyOf(cs);
			List<CrewAsk> as = new ArrayList<>();
			if (o.has("crewAsks") && o.get("crewAsks").isJsonArray()) {
				for (var e : o.getAsJsonArray("crewAsks")) {
					JsonObject a = e.getAsJsonObject();
					as.add(new CrewAsk(a.get("uuid").getAsString(), a.get("name").getAsString(), a.get("driver").getAsString()));
				}
			}
			r.crewAsks = List.copyOf(as);
			List<Invite> is = new ArrayList<>();
			if (o.has("invited") && o.get("invited").isJsonArray()) {
				for (var e : o.getAsJsonArray("invited")) {
					JsonObject i = e.getAsJsonObject();
					is.add(new Invite(i.get("uuid").getAsString(), i.get("name").getAsString(), "pending".equals(i.get("state").getAsString())));
				}
			}
			r.invited = List.copyOf(is);
		}
		ServerRace nr = r;
		long gi = goIn;
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> taken(mc, nr, gi));
	}

	public static void onError(String e) {
		error = e;
		errorAt = System.currentTimeMillis();
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> Notify.show(mc, Component.translatable("laprace.race.err." + e)));
	}

	private static void taken(Minecraft mc, ServerRace r, long goIn) {
		ServerRace was = current;
		current = "done".equals(r == null ? null : r.status) || "cancelled".equals(r == null ? null : r.status) ? null : r;
		RaceSession s = RaceSession.INSTANCE;
		if (r == null) {
			dev.laprace.cruise.RaceStart.release(mc);
			if (runningHere >= 0 && s.serverRace) {
				s.endServerRace();
			}
			runningHere = -1;
			return;
		}
		boolean mine = r.mine();
		if (!mine && runningHere == r.id) {
			// taken off the race (or left it) before the start: the car is ours again
			dev.laprace.cruise.RaceStart.release(mc);
			if (s.serverRace) {
				s.endServerRace();
			}
			runningHere = -1;
		}
		boolean asked = r.invitedMe();
		if (asked && inviteSaid != r.id) {
			// asked in: the HUD's invitation plate (Hud.inviteBanner) until we answer, and a chime (the race screen on R
			// takes the answer)
			inviteSaid = r.id;
			inviteAt = System.currentTimeMillis();
			if (LapConfig.INSTANCE.sounds && r.tour()) {
				// a tournament: a fanfare
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.0f));
			} else if (LapConfig.INSTANCE.sounds) {
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL, 1.2f));
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_CHIME, 1.6f));
			}
		} else if (!asked && inviteSaid == r.id && !mine && was != null && was.id == r.id && was.invitedMe()) {
			inviteSaid = -1; // (the invitation taken back: a new one is said again)
		}
		crewTold(mc, r);
		if (r.mine() && !r.tour() && boxSent != r.id && "open".equals(r.status) && r.me() != null && r.me().box() == 0) {
			boxSent = r.id;
			Integer saved = LapConfig.INSTANCE.pitBoxes.get(r.track);
			if (saved != null && saved > 0) {
				box(saved); // (the box we chose on this track before: taken for this race if free)
			}
		}
		String asker = r.crewAskedMe();
		if (asker != null && !asker.equals(crewAskSaid)) {
			crewAskSaid = asker;
			Notify.show(mc, Component.translatable("laprace.crew.asked", asker, net.minecraft.network.chat.Component.keybind("key.laprace.race").getString()));
		} else if (asker == null) {
			crewAskSaid = null;
		}
		if (r.quali) {
			qualiTaken(mc, r, mine);
		}
		redTaken(mc, r, mine, was);
		blackTaken(mc, r, was);
		// the race of ours leaves the lobby (started): its window shuts by itself - nothing to wait for in it
		if (mine && startedOut(r) && !(was != null && was.id == r.id && startedOut(was)) && mc.gui.screen() instanceof RaceScreen) {
			mc.gui.setScreen(null);
		}
		boolean live = !r.quali && ("grid".equals(r.status) || "formation".equals(r.status) || "countdown".equals(r.status) || "running".equals(r.status));
		if (live && mine) {
			List<String> names = r.drivers.stream().map(d -> d.name.toLowerCase(Locale.ROOT)).toList();
			java.util.Set<String> set = java.util.Set.copyOf(names);
			boolean fresh = runningHere != r.id;
			if (!fresh && r.restarts > restartHere && "grid".equals(r.status)) {
				// after the red flag: a standing restart, everyone's laps as the server counted them
				restartHere = r.restarts;
				java.util.Map<String, Integer> laps = new java.util.HashMap<>();
				for (Driver d : r.drivers) {
					laps.put(d.name.toLowerCase(Locale.ROOT), d.laps);
				}
				s.restartServerRace(mc, laps);
				String me = mc.player.getGameProfile().name();
				int index = 0;
				for (int i = 0; i < r.drivers.size(); i++) {
					if (r.drivers.get(i).name.equalsIgnoreCase(me)) {
						index = i;
					}
				}
				dev.laprace.cruise.RaceStart.grid(mc, index, set, true);
			}
			s.raceEndWall = r.timeEnd;
			if (fresh) {
				runningHere = r.id;
				restartHere = r.restarts;
				if (r.optOn("fuel")) {
					Engine.fuel = Engine.MAX_FUEL * r.opt("fuelStart", 100) / 100.0; // the tank at the start, as the host set it
				}
				if (!s.prepareServerRace(mc, r.track, r.laps, names)) {
					return;
				}
				if ("grid".equals(r.status)) {
					String me = mc.player.getGameProfile().name();
					int index = 0;
					for (int i = 0; i < r.drivers.size(); i++) {
						if (r.drivers.get(i).name.equalsIgnoreCase(me)) {
							index = i;
						}
					}
					dev.laprace.cruise.RaceStart.grid(mc, index, set);
				} else if ("formation".equals(r.status)) {
					dev.laprace.cruise.RaceStart.rolling(mc, set, r.opt("rollKmh", 80));
				}
			}
			if ("countdown".equals(r.status) && r.lightsIn >= 0) {
				long late = System.currentTimeMillis() - r.receivedAt;
				s.serverLights(r.lightsIn - late, goIn - late);
			} else if ("countdown".equals(r.status)) {
				s.serverCountdown(goIn);
			} else if ("running".equals(r.status) && ROLLING.equals(r.start)) {
				s.serverGo(mc); // the first car over the line started it
			} else if ("running".equals(r.status) && fresh) {
				s.serverCountdown(goIn); // joined late in our session: the lights went out goIn ago (or now)
			}
		}
		if ("cancelled".equals(r.status)) {
			dev.laprace.cruise.RaceStart.release(mc);
			if (runningHere == r.id) {
				s.endServerRace();
				runningHere = -1;
			}
			if (mine || r.hosting()) {
				Notify.show(mc, Component.translatable("laprace.race.cancelled"));
			}
		}
		if ("break".equals(r.status) && mine && breakSaid != r.id) {
			breakSaid = r.id;
			Notify.show(mc, Component.translatable("laprace.race.break", clockOf(Math.max(0, r.breakEnd - System.currentTimeMillis()) / 1000)));
		}
		if ("done".equals(r.status)) {
			if (runningHere == r.id && s.serverRace && (s.self == null || !s.self.finished)) {
				s.endServerRace(); // (a race by time: its end is the server's)
			}
			runningHere = -1;
			s.serverRace = false;
		}
		// (a new race is no longer told to everyone: only those the host invites hear of it)
	}

	private static long breakSaid = -1, inviteSaid = -1, boxSent = -1;
	/** The restarts our session has lined up for. */
	private static int restartHere;

	/** The red flag out or in: told (a plate on the HUD meanwhile, Hud.redBanner), laps not counted meanwhile. */
	/** Out of the lobby: on the grid, the formation lap, the countdown or under way (a qualifying too). */
	private static boolean startedOut(ServerRace r) {
		return "grid".equals(r.status) || "formation".equals(r.status) || "countdown".equals(r.status) || "running".equals(r.status);
	}

	private static void redTaken(Minecraft mc, ServerRace r, boolean mine, ServerRace was) {
		boolean wasRed = was != null && was.id == r.id && was.red;
		RaceSession.INSTANCE.redFlag = r.red && mine && runningHere == r.id;
		if (r.red && !wasRed && (mine || r.myCrew() != null)) {
			Notify.show(mc, Component.translatable("laprace.red.out"));
			if (LapConfig.INSTANCE.sounds) {
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(), 0.5f, 1.0f));
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BASS.value(), 0.5f, 1.0f));
			}
		} else if (!r.red && wasRed && (mine || r.myCrew() != null)) {
			Notify.show(mc, Component.translatable(r.quali ? "laprace.red.resume_quali" : "laprace.red.resume"));
		}
	}

	/** The black flag came out (our clock, ms; 0: not now): the full-screen flag for the drivers, then the autopilot to the box. */
	public static long blackShownAt;
	/** The full-screen flag lasts this long (ms), then the autopilot takes the car to the box. */
	public static final long BLACK_FULL_MS = 3000;

	/** The black flag out or in: everyone in the race (and its crews) told whom; those who vote, how. */
	private static void blackTaken(Minecraft mc, ServerRace r, ServerRace was) {
		String before = was != null && was.id == r.id ? was.blackUuid : null;
		if (r.blackUuid != null && !r.blackUuid.equals(before) && r.mine() && r.me() != null && r.me().out() == null && !r.me().finished()) {
			blackShownAt = System.currentTimeMillis(); // (every driver: the flag full screen, then into the box)
		}
		if (r.blackUuid == null) {
			blackShownAt = 0;
		}
		if (r.blackUuid != null && !r.blackUuid.equals(before) && (r.mine() || r.myCrew() != null)) {
			Notify.show(mc, Component.translatable("laprace.black.out", r.blackName));
			if (r.votesMe()) {
				Notify.show(mc, Component.translatable("laprace.black.vote_hint", Component.keybind("key.laprace.race").getString()));
			}
			if (LapConfig.INSTANCE.sounds) {
				mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BASS.value(), 0.4f, 0.6f));
			}
		}
	}

	/** We vote how the black-flagged driver goes (we are one of those he wronged). */
	public boolean votesMe() {
		Minecraft mc = Minecraft.getInstance();
		return blackUuid != null && mc.player != null && voters.contains(mc.player.getGameProfile().name().toLowerCase(java.util.Locale.ROOT));
	}

	/** We have voted already (the vote can still be changed). */
	public boolean votedMe() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && voted.contains(mc.player.getGameProfile().name().toLowerCase(java.util.Locale.ROOT));
	}

	/** Our vote on how he goes: "zombie", "lava" or "tnt". */
	public static void vote(String way) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-vote");
		m.addProperty("way", way);
		dev.laprace.net.Backend.sendRace(m);
	}

	/** A judge: the black flag for this driver (500 all-time points). */
	public static void black(String uuid) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-black");
		m.addProperty("uuid", uuid);
		dev.laprace.net.Backend.sendRace(m);
	}

	/** A drive-through we owe in the race we drive in: laps left to serve it, or -1. */
	public static int dtForMe() {
		ServerRace r = current;
		Driver me = r == null || !r.mine() ? null : r.me();
		return me == null ? -1 : me.dt();
	}

	/** The red flag of the race we drive in is out. */
	public static boolean redForMe() {
		ServerRace r = current;
		return r != null && r.red && r.mine() && !r.quali;
	}
	private static String crewAskSaid;

	/** What we last told about our pit-crew role: "race id|in box", or "" (not crew). */
	private static String crewSaid = "";

	/** We are pit crew of a team in this race: told once when it goes live, and each time we step into or out of the box. */
	private static void crewTold(Minecraft mc, ServerRace r) {
		Crew c = r.myCrew();
		boolean live = "grid".equals(r.status) || "formation".equals(r.status) || "countdown".equals(r.status) || "running".equals(r.status);
		if (c == null || !live) {
			crewSaid = "";
			return;
		}
		boolean in = c.inBox(mc.player.getGameProfile().name());
		String now = r.id + "|" + in;
		if (now.equals(crewSaid)) {
			return;
		}
		boolean first = !crewSaid.startsWith(r.id + "|");
		crewSaid = now;
		String team = r.teamTitle(c);
		if (first) {
			Notify.show(mc, c.box() > 0 ? Component.translatable("laprace.crew.role", team, c.box()) : Component.translatable("laprace.crew.role_nobox", team));
		}
		if (c.box() > 0 && (!first || in)) {
			Notify.show(mc, Component.translatable(in ? "laprace.crew.in_box" : "laprace.crew.out_box", c.box()));
		}
	}
	private static volatile long inviteAt;

	/** When the invitation we have not answered yet came (ms). */
	public static long inviteAt() {
		return inviteAt;
	}

	// ------------------------------------------------------------------ the players to invite

	private static volatile List<Player> players = List.of();
	private static volatile long playersAt;

	/** Everyone connected to our server but us, as last asked ({@link #askPlayers}). */
	public static List<Player> players() {
		return players;
	}

	public static long playersAt() {
		return playersAt;
	}

	public static void askPlayers() {
		simple("players");
	}

	/** {"t":"race-players","players":[{uuid,name}]} (network thread). */
	public static void onPlayers(JsonObject m) {
		List<Player> ps = new ArrayList<>();
		for (var e : m.getAsJsonArray("players")) {
			JsonObject p = e.getAsJsonObject();
			ps.add(new Player(p.get("uuid").getAsString(), p.get("name").getAsString()));
		}
		players = List.copyOf(ps);
		playersAt = System.currentTimeMillis();
	}

	/** The host asks these players in. */
	public static void invite(java.util.Collection<String> uuids) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-invite");
		com.google.gson.JsonArray a = new com.google.gson.JsonArray();
		uuids.forEach(a::add);
		m.add("uuids", a);
		dev.laprace.net.Backend.sendRace(m);
	}

	/** The host takes an invitation back, or a driver off the race (before it is under way). */
	/** An amateur race: we take this box for it (0: none). */
	public static void box(int n) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-box");
		m.addProperty("box", n);
		dev.laprace.net.Backend.sendRace(m);
	}

	/** An amateur race: we ask these players to be our pit crew for it. */
	public static void crewInvite(java.util.Collection<String> uuids) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-crew");
		com.google.gson.JsonArray a = new com.google.gson.JsonArray();
		uuids.forEach(a::add);
		m.add("uuids", a);
		dev.laprace.net.Backend.sendRace(m);
	}

	public static void uninvite(String uuid) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-uninvite");
		m.addProperty("uuid", uuid);
		dev.laprace.net.Backend.sendRace(m);
	}

	/** On the grid: whether our car stands on its spot, and if not why (and how far the nose is off the mark). */
	public static void spot(boolean ok, String why, double d) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-spot");
		m.addProperty("ok", ok);
		m.addProperty("why", why);
		m.addProperty("d", Math.round(d * 100) / 100.0);
		dev.laprace.net.Backend.sendRace(m);
	}

	public static String clockOf(long sec) {
		return sec / 60 + ":" + String.format(Locale.ROOT, "%02d", sec % 60);
	}

	// ------------------------------------------------------------------ qualifying

	/** The qualifying whose start / last minute / flag we have said (id). */
	private static long qualiSaid = -1, qualiMinuteSaid = -1, qualiFlagSaid = -1;

	private static void qualiTaken(Minecraft mc, ServerRace r, boolean mine) {
		if ("running".equals(r.status) && mine && qualiSaid != r.id) {
			qualiSaid = r.id;
			Notify.show(mc, Component.translatable("laprace.quali.started", r.laps, Track.displayName(r.track)));
		}
	}

	/** Our laps on the qualifying's track while it runs (and the laps begun before the flag): qualifying laps. */
	public static boolean qualiOn(String track) {
		ServerRace r = current;
		return r != null && r.quali && "running".equals(r.status) && r.track.equals(track) && r.mine();
	}

	/** Every tick: the qualifying's last minute and its flag, said once. */
	public static void tick(Minecraft mc) {
		if (blackShownAt > 0 && System.currentTimeMillis() - blackShownAt >= BLACK_FULL_MS) {
			blackShownAt = 0;
			dev.laprace.cruise.Cruise.toBox(mc); // (the black flag: everyone into their box)
		}
		ServerRace r = current;
		if (r == null || !r.quali || !"running".equals(r.status) || r.endAt == 0 || !r.mine()) {
			return;
		}
		long left = r.endAt - System.currentTimeMillis();
		if (left <= 60_000 && left > 0 && qualiMinuteSaid != r.id) {
			qualiMinuteSaid = r.id;
			Notify.show(mc, Component.translatable("laprace.quali.minute"));
		}
		if (left <= 0 && qualiFlagSaid != r.id) {
			qualiFlagSaid = r.id;
			Notify.show(mc, Component.translatable("laprace.quali.flag"));
		}
	}

	// ------------------------------------------------------------------ requests

	/** An event with all the host's settings (see the server's Lobby.Opts). */
	public static void create(String kind, String track, JsonObject opts) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-create");
		m.addProperty("kind", kind);
		m.addProperty("track", track);
		m.add("opts", opts);
		dev.laprace.net.Backend.sendRace(m);
	}

	public static void createQuali(String kind, String track, int minutes) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-create");
		m.addProperty("format", "quali");
		m.addProperty("kind", kind);
		m.addProperty("track", track);
		m.addProperty("minutes", minutes);
		dev.laprace.net.Backend.sendRace(m);
	}

	public static void create(String kind, String track, int laps, String start) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-create");
		m.addProperty("kind", kind);
		m.addProperty("track", track);
		m.addProperty("laps", laps);
		m.addProperty("start", start);
		dev.laprace.net.Backend.sendRace(m);
	}

	public static void simple(String what) {
		JsonObject m = new JsonObject();
		m.addProperty("t", "race-" + what);
		dev.laprace.net.Backend.sendRace(m);
	}
}
