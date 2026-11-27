package dev.blockbeat.server;

import dev.blockbeat.BlockBeat;
import dev.blockbeat.Scoring;
import dev.blockbeat.map.BbMap;
import dev.blockbeat.map.MapStore;
import dev.blockbeat.net.Net;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Server-side 1v1 duels. The server is authoritative for timing windows (loosely, to tolerate ping),
 * note bookkeeping and scores; it relays every judgement to everyone watching.
 */
public final class DuelManager {
	static final double PAD_SPACING = 13;   // each duelist stands this far from the arena centre (note clouds don't overlap)
	static final double VIEW_RADIUS = 96;
	static final long COUNTDOWN_MS = 7000;
	static final long INVITE_MS = 60_000;
	/** Dev/testing: cut duels short (-Dblockbeat.duel.maxSeconds=50). */
	static final double MAX_SECONDS = Double.parseDouble(System.getProperty("blockbeat.duel.maxSeconds", "1e9"));

	static final long QUERY_MS = 5_000, PRELOAD_MS = 45_000, FETCH_MS = 180_000;
	static final long RETURN_DELAY_MS = 5_000;

	/** needsFetch: the challenged player doesn't have the song yet; accepting downloads it first. */
	record Invite(UUID from, UUID to, String mapKey, String diff, String arena, long expires, boolean needsFetch) {}

	/** Where a duelist was before being teleported to the arena. */
	record Origin(ServerLevel level, Vec3 pos, float yRot, float xRot) {
		static Origin of(ServerPlayer p) {
			return new Origin(p.serverLevel(), p.position(), p.getYRot(), p.getXRot());
		}
	}

	record PendingReturn(UUID player, Origin origin, long at) {}

	static final class Side {
		final UUID uuid;
		final String name;
		final Vec3 pad;
		final Vec3 anchor;
		final Origin origin;
		final Scoring.Tally tally = new Scoring.Tally();
		final byte[] results;

		Side(UUID uuid, String name, Vec3 pad, Origin origin, int notes) {
			this.uuid = uuid;
			this.name = name;
			this.pad = pad;
			this.anchor = pad.add(0, 1.62, 0);
			this.origin = origin;
			this.results = new byte[notes];
			Arrays.fill(results, (byte) -1);
		}
	}

	/** An outstanding "do you have this song?" question to one client. */
	record Query(int id, UUID player, long deadline, BiConsumer<Byte, String> callback) {}

	static final class Duel {
		final int id;
		final BbMap map;
		final BbMap.Diff diff;
		final ServerLevel level;
		final Vec3 center;
		final float yaw;
		final long startMs;
		final List<Side> sides = new ArrayList<>();
		final Set<UUID> watchers = new HashSet<>();
		int ticks;

		Duel(int id, BbMap map, BbMap.Diff diff, ServerLevel level, Vec3 center, float yaw, long startMs) {
			this.id = id;
			this.map = map;
			this.diff = diff;
			this.level = level;
			this.center = center;
			this.yaw = yaw;
			this.startMs = startMs;
		}

		double noteTime(int i) {
			return diff.notes().get(i).t() + map.offsetMs() / 1000.0;
		}

		/** End of the note: sliders are judged (and reported) only when they finish. */
		double noteEnd(int i) {
			return diff.notes().get(i).end() + map.offsetMs() / 1000.0;
		}

		double lastEnd() {
			double m = 0;
			for (int i = 0; i < diff.notes().size(); i++) m = Math.max(m, noteEnd(i));
			return m;
		}

		double songTime() {
			return (now() - startMs) / 1000.0;
		}

		Side side(UUID u) {
			for (Side s : sides) if (s.uuid.equals(u)) return s;
			return null;
		}
	}

	static final Map<Integer, Duel> DUELS = new HashMap<>();
	static final Map<UUID, Invite> INVITES = new HashMap<>();
	static final Map<Integer, Query> QUERIES = new HashMap<>();
	/** Players between "challenge" and the duel actually starting (checking / downloading / loading the song). */
	static final Set<UUID> PREPARING = new HashSet<>();
	static final List<PendingReturn> RETURNS = new ArrayList<>();
	static int nextId = 1, nextQuery = 1;

	private DuelManager() {}

	public static long now() {
		return System.nanoTime() / 1_000_000L;
	}

	static boolean inDuel(UUID u) {
		for (Duel d : DUELS.values()) if (d.side(u) != null) return true;
		return false;
	}

	static boolean busy(UUID u) {
		return inDuel(u) || PREPARING.contains(u);
	}

	// ------------------------------------------------------------------ audio queries

	static void ask(ServerPlayer p, byte mode, BbMap map, long timeoutMs, BiConsumer<Byte, String> callback) {
		int id = nextQuery++;
		QUERIES.put(id, new Query(id, p.getUUID(), now() + timeoutMs, callback));
		String api = MapStore.isOsu(map) ? "https://catboy.best" : MapStore.onSite(map) ? ServerConfig.apiUrl : "";
		ServerPlayNetworking.send(p, new Net.AudioQueryS2C(id, mode, map.id(), map.audioSha256(), map.artist() + " - " + map.title(), api));
	}

	/** Asks both players at once and calls back when both answered (or timed out). */
	static void askBoth(ServerPlayer a, ServerPlayer b, byte mode, BbMap map, long timeoutMs, BothCallback callback) {
		byte[] st = {-1, -1};
		String[] why = {"", ""};
		ServerPlayer[] ps = {a, b};
		for (int i = 0; i < 2; i++) {
			int k = i;
			ask(ps[i], mode, map, timeoutMs, (s, r) -> {
				st[k] = s;
				why[k] = r;
				if (st[0] >= 0 && st[1] >= 0) callback.done(st[0], why[0], st[1], why[1]);
			});
		}
	}

	interface BothCallback {
		void done(byte statusA, String reasonA, byte statusB, String reasonB);
	}

	public static void onAudioStatus(ServerPlayer p, Net.AudioStatusC2S s) {
		Query q = QUERIES.get(s.reqId());
		if (q == null || !q.player().equals(p.getUUID())) return;
		QUERIES.remove(q.id());
		q.callback().accept(s.status(), s.reason());
	}

	static String describe(byte status, String reason) {
		return switch (status) {
			case Net.ST_HAVE -> "has the song";
			case Net.ST_MISSING -> "doesn't have the song";
			case Net.ST_NO_AUDIO -> "has the map but not its audio";
			case Net.ST_TIMEOUT -> "didn't answer (outdated mod?)";
			default -> reason.isEmpty() ? "error" : reason;
		};
	}

	/** Same as {@link #describe} but for "You ...". */
	static String describeYou(byte status, String reason) {
		return switch (status) {
			case Net.ST_HAVE -> "have the song";
			case Net.ST_MISSING -> "don't have the song";
			case Net.ST_NO_AUDIO -> "have the map but not its audio";
			case Net.ST_TIMEOUT -> "didn't answer (outdated mod?)";
			default -> reason.isEmpty() ? "hit an error" : "hit an error: " + reason;
		};
	}

	static boolean hasQueries(ServerPlayer p) {
		return ServerPlayNetworking.canSend(p, Net.AudioQueryS2C.TYPE);
	}

	// ------------------------------------------------------------------ commands

	public static int challenge(ServerPlayer from, ServerPlayer to, String mapKey, String diff, String arena) {
		if (from == to) return fail(from, "You can't challenge yourself.");
		if (busy(from.getUUID()) || busy(to.getUUID())) return fail(from, "Someone is already in a duel (or getting one ready).");
		if (!ServerPlayNetworking.canSend(to, Net.DuelStartS2C.TYPE)) return fail(from, to.getName().getString() + " doesn't have BlockBeat installed.");
		if (!ServerPlayNetworking.canSend(from, Net.DuelStartS2C.TYPE)) return fail(from, "You need BlockBeat installed.");
		if (!hasQueries(to)) return fail(from, to.getName().getString() + " has an old version of BlockBeat (they need to update the mod).");
		if (!hasQueries(from)) return fail(from, "Your BlockBeat is outdated: please update the mod.");
		MapStore.Entry e = MapStore.find(mapKey);
		if (e == null) return fail(from, "Map not found on the server: " + mapKey + " (server's blockbeat/maps folder)");
		if (arena != null && !ServerConfig.ARENAS.containsKey(arena)) return fail(from, "No such arena: " + arena);
		BbMap map = e.map();
		BbMap.Diff d = map.diff(diff);
		boolean downloadable = MapStore.isOsu(map) || (MapStore.onSite(map) && !ServerConfig.apiUrl.isBlank());
		String sourceHost = MapStore.isOsu(map) ? "osu! mirror" : host(ServerConfig.apiUrl);
		UUID fromId = from.getUUID(), toId = to.getUUID();
		PREPARING.add(fromId);
		PREPARING.add(toId);
		from.sendSystemMessage(msg("Checking that you both have the song…"));
		askBoth(from, to, Net.MODE_CHECK, map, QUERY_MS, (sf, rf, st, rt) -> {
			PREPARING.remove(fromId);
			PREPARING.remove(toId);
			MinecraftServer server = from.server;
			ServerPlayer f = server.getPlayerList().getPlayer(fromId), t = server.getPlayerList().getPlayer(toId);
			if (f == null) return;
			if (t == null) {
				fail(f, "The challenged player left.");
				return;
			}
			if (sf != Net.ST_HAVE) {
				if (downloadable) {
					f.sendSystemMessage(Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD)
						.append(Component.literal("You " + describeYou(sf, rf) + " for this map. ").withStyle(ChatFormatting.RED))
						.append(button("[Download]", "/bbduel fetch " + map.id(), ChatFormatting.GREEN)));
				} else {
					fail(f, "You " + describeYou(sf, rf) + ", and this map only exists on this server, so it can't be downloaded.");
				}
				return;
			}
			boolean needsFetch = st != Net.ST_HAVE;
			if (needsFetch && !downloadable) {
				fail(f, t.getName().getString() + " " + describe(st, rt) + ", and this map only exists on this server — "
					+ "there's no way for them to get it. Pick an osu! map or one both players already have.");
				return;
			}
			if (busy(fromId) || busy(toId)) {
				fail(f, "Someone joined another duel in the meantime.");
				return;
			}
			INVITES.put(toId, new Invite(fromId, toId, map.id(), d.id(), arena, now() + INVITE_MS, needsFetch));
			f.sendSystemMessage(msg("Challenge sent to " + t.getName().getString() + "."
				+ (needsFetch ? " They don't have the song yet: if they accept, the mod downloads it before starting." : "")));
			var text = msg(f.getName().getString() + " challenged you: " + map.artist() + " - " + map.title() + " [" + d.name() + "] ");
			if (needsFetch) {
				text.append(Component.literal("(you don't have this song yet — accepting downloads it from " + sourceHost + ") ")
					.withStyle(ChatFormatting.GRAY));
				text.append(button("[Download & accept]", "/bbduel accept", ChatFormatting.GREEN));
			} else {
				text.append(button("[Accept]", "/bbduel accept", ChatFormatting.GREEN));
			}
			t.sendSystemMessage(text.append(" ").append(button("[Decline]", "/bbduel decline", ChatFormatting.RED)));
		});
		return 1;
	}

	public static int decline(ServerPlayer p) {
		Invite inv = INVITES.remove(p.getUUID());
		if (inv == null) return fail(p, "No pending challenge.");
		ServerPlayer from = p.server.getPlayerList().getPlayer(inv.from());
		if (from != null) from.sendSystemMessage(msg(p.getName().getString() + " declined the challenge."));
		p.sendSystemMessage(msg("Challenge declined."));
		return 1;
	}

	public static int accept(ServerPlayer p) {
		Invite inv = INVITES.remove(p.getUUID());
		if (inv == null || inv.expires() < now()) return fail(p, "No pending challenge (or it expired).");
		MinecraftServer server = p.server;
		ServerPlayer from = server.getPlayerList().getPlayer(inv.from());
		if (from == null) return fail(p, "The challenger left.");
		if (busy(from.getUUID()) || busy(p.getUUID())) return fail(p, "Someone is already in a duel.");
		MapStore.Entry e = MapStore.find(inv.mapKey());
		if (e == null) return fail(p, "The map is gone from the server.");
		BbMap map = e.map();
		UUID fromId = from.getUUID(), toId = p.getUUID();
		PREPARING.add(fromId);
		PREPARING.add(toId);
		if (inv.needsFetch()) {
			from.sendSystemMessage(msg(p.getName().getString() + " accepted! Downloading the song for them…"));
			p.sendSystemMessage(msg("Downloading the song…"));
			ask(p, Net.MODE_FETCH, map, FETCH_MS, (s, r) -> {
				if (s != Net.ST_HAVE) {
					abortPreparing(server, fromId, toId, p.getName().getString() + " couldn't download the song: " + describe(s, r));
					return;
				}
				preload(server, fromId, toId, map, inv);
			});
		} else {
			preload(server, fromId, toId, map, inv);
		}
		return 1;
	}

	/** Both clients decode the song before anyone gets teleported, so a failure costs nothing. */
	static void preload(MinecraftServer server, UUID fromId, UUID toId, BbMap map, Invite inv) {
		ServerPlayer from = server.getPlayerList().getPlayer(fromId), to = server.getPlayerList().getPlayer(toId);
		if (from == null || to == null) {
			abortPreparing(server, fromId, toId, (from == null ? "The challenger" : "The challenged player") + " left.");
			return;
		}
		askBoth(from, to, Net.MODE_PRELOAD, map, PRELOAD_MS, (sa, ra, sb, rb) -> {
			if (sa != Net.ST_HAVE || sb != Net.ST_HAVE) {
				String who = sa != Net.ST_HAVE ? from.getName().getString() + ": " + describe(sa, ra) : to.getName().getString() + ": " + describe(sb, rb);
				abortPreparing(server, fromId, toId, "Couldn't load the song (" + who + ").");
				return;
			}
			PREPARING.remove(fromId);
			PREPARING.remove(toId);
			ServerPlayer f = server.getPlayerList().getPlayer(fromId), t = server.getPlayerList().getPlayer(toId);
			if (f == null || t == null) {
				abortPreparing(server, fromId, toId, "One of the players left.");
				return;
			}
			MapStore.Entry e = MapStore.find(map.id());
			if (e == null) {
				abortPreparing(server, fromId, toId, "The map is gone from the server.");
				return;
			}
			startDuel(f, t, e.map(), e.map().diff(inv.diff()), inv.arena());
		});
	}

	static void abortPreparing(MinecraftServer server, UUID a, UUID b, String reason) {
		PREPARING.remove(a);
		PREPARING.remove(b);
		for (UUID u : new UUID[]{a, b}) {
			ServerPlayer pl = server.getPlayerList().getPlayer(u);
			if (pl != null) fail(pl, reason + " Duel cancelled.");
		}
	}

	static void startDuel(ServerPlayer from, ServerPlayer p, BbMap map, BbMap.Diff diff, String arenaName) {
		MinecraftServer server = p.server;
		ServerLevel level;
		Vec3 center;
		float yaw;
		ServerConfig.Arena a = arenaName == null ? null : ServerConfig.ARENAS.get(arenaName);
		if (a != null) {
			level = null;
			for (ServerLevel l : server.getAllLevels()) if (l.dimension().location().toString().equals(a.dimension())) level = l;
			if (level == null) {
				abortPreparing(server, from.getUUID(), p.getUUID(), "The arena's dimension isn't loaded.");
				return;
			}
			center = new Vec3(a.x(), a.y(), a.z());
			yaw = a.yaw();
		} else { // ad-hoc arena where the challenger stands
			level = from.serverLevel();
			center = from.position();
			yaw = Math.round(from.getYRot() / 90f) * 90f;
		}
		double r = Math.toRadians(yaw + 90);
		Vec3 right = new Vec3(-Math.sin(r), 0, Math.cos(r));

		Duel duel = new Duel(nextId++, map, diff, level, center, yaw, now() + COUNTDOWN_MS);
		ServerPlayer[] players = {from, p};
		for (int i = 0; i < 2; i++) {
			Vec3 pad = center.add(right.scale(i == 0 ? -PAD_SPACING : PAD_SPACING));
			ServerPlayer pl = players[i];
			Origin origin = Origin.of(pl);
			pl.teleportTo(level, pad.x, pad.y, pad.z, yaw, 0);
			duel.sides.add(new Side(pl.getUUID(), pl.getName().getString(), pad, origin, diff.notes().size()));
		}
		DUELS.put(duel.id, duel);
		updateWatchers(duel);
		broadcast(duel, Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD)
			.append(Component.literal("Duel: " + from.getName().getString() + " vs " + p.getName().getString() + " — "
				+ map.artist() + " - " + map.title() + " [" + diff.name() + "]").withStyle(ChatFormatting.WHITE)));
	}

	/** /bbduel fetch &lt;map&gt;: download a server map's song from the site (the server tells the client where). */
	public static int fetch(ServerPlayer p, String mapKey) {
		if (!hasQueries(p)) return fail(p, "Your BlockBeat is outdated: please update the mod.");
		MapStore.Entry e = MapStore.find(mapKey);
		if (e == null) return fail(p, "Map not found on the server: " + mapKey);
		boolean downloadable = MapStore.isOsu(e.map()) || (MapStore.onSite(e.map()) && !ServerConfig.apiUrl.isBlank());
		if (!downloadable) return fail(p, "This map only exists on this server (it can't be auto-downloaded).");
		p.sendSystemMessage(msg("Downloading " + e.map().title() + "…"));
		ask(p, Net.MODE_FETCH, e.map(), FETCH_MS, (s, r) -> {
			ServerPlayer pl = p.server.getPlayerList().getPlayer(p.getUUID());
			if (pl == null) return;
			if (s == Net.ST_HAVE) pl.sendSystemMessage(msg("Done: you have the song for " + e.map().title() + "."));
			else fail(pl, "Couldn't download: " + describe(s, r));
		});
		return 1;
	}

	static String host(String url) {
		try {
			String h = java.net.URI.create(url).getHost();
			return h == null ? url : h;
		} catch (Exception ex) {
			return url;
		}
	}

	public static int leave(ServerPlayer p) {
		for (Duel d : List.copyOf(DUELS.values())) {
			if (d.side(p.getUUID()) != null) {
				finish(d, p.getName().getString() + " gave up.", other(d, p.getUUID()));
				return 1;
			}
		}
		return fail(p, "You're not in a duel.");
	}

	// ------------------------------------------------------------------ network

	public static void onHit(ServerPlayer p, Net.HitC2S hit) {
		Duel d = DUELS.get(hit.duelId());
		if (d == null) return;
		Side s = d.side(p.getUUID());
		if (s == null || hit.note() < 0 || hit.note() >= s.results.length || s.results[hit.note()] != -1) return;
		if (hit.result() < 0 || hit.result() > 3) return;
		// loose server-side sanity window: the client judges precisely, the server rejects impossible timings
		double st = d.songTime(), early = st - d.noteTime(hit.note()), late = st - d.noteEnd(hit.note());
		if (hit.result() != Scoring.MISS && (early < -2.0 || late > 5.0)) {
			BlockBeat.LOG.warn("[duel {}] rejected hit from {} on note {} ({}s from the head, {}s after the end)", d.id, s.name, hit.note(), early, late);
			return;
		}
		judge(d, s, hit.note(), hit.result());
	}

	public static void onAbort(ServerPlayer p, Net.DuelAbortC2S abort) {
		Duel d = DUELS.get(abort.duelId());
		if (d == null || d.side(p.getUUID()) == null) return;
		cancel(d, p.getName().getString() + " can't play: " + abort.reason());
	}

	static void judge(Duel d, Side s, int note, int result) {
		s.results[note] = (byte) result;
		s.tally.add(result);
		send(d, new Net.DuelEventS2C(d.id, s.uuid, note, (byte) result, s.tally.score, s.tally.combo, s.tally.maxCombo, (float) s.tally.accuracy()));
	}

	// ------------------------------------------------------------------ tick

	public static void tick(MinecraftServer server) {
		long t = now();
		INVITES.values().removeIf(i -> i.expires() < t);
		// clients that never answered a query
		for (Query q : List.copyOf(QUERIES.values())) {
			if (q.deadline() < t && QUERIES.remove(q.id()) != null) q.callback().accept(Net.ST_TIMEOUT, "");
		}
		// send duelists back to where they were
		for (Iterator<PendingReturn> it = RETURNS.iterator(); it.hasNext(); ) {
			PendingReturn r = it.next();
			if (r.at() > t) continue;
			it.remove();
			ServerPlayer pl = server.getPlayerList().getPlayer(r.player());
			if (pl == null || busy(r.player())) continue; // offline, or already in the next duel
			Origin o = r.origin();
			if (server.getLevel(o.level().dimension()) != null) {
				pl.teleportTo(o.level(), o.pos().x, o.pos().y, o.pos().z, o.yRot(), o.xRot());
				BlockBeat.LOG.info("[duel] {} returned to {}", pl.getName().getString(), o.pos());
			}
		}
		for (Iterator<Duel> it = DUELS.values().iterator(); it.hasNext(); ) {
			Duel d = it.next();
			d.ticks++;
			// forfeit if a duelist left
			for (Side s : d.sides) {
				if (server.getPlayerList().getPlayer(s.uuid) == null) {
					Side o = d.sides.get(0) == s ? d.sides.get(1) : d.sides.get(0);
					it.remove();
					endDuel(server, d, s.name + " left the game.", o.uuid, false);
					break;
				}
			}
			if (!DUELS.containsKey(d.id)) continue;
			// keep duelists on their pads
			for (Side s : d.sides) {
				ServerPlayer pl = server.getPlayerList().getPlayer(s.uuid);
				if (pl != null && (pl.level() != d.level || pl.position().distanceToSqr(s.pad) > 1.5 * 1.5)) {
					pl.teleportTo(d.level, s.pad.x, s.pad.y, s.pad.z, pl.getYRot(), pl.getXRot());
				}
			}
			if (d.ticks % 20 == 0) updateWatchers(d);
			// notes nobody reported (client crashed / lagging) become misses after a grace period
			double st = d.songTime();
			for (Side s : d.sides) {
				for (int i = 0; i < s.results.length; i++) {
					if (s.results[i] == -1 && st - d.noteEnd(i) > 3.0) judge(d, s, i, Scoring.MISS);
				}
			}
			if (st > Math.min(d.map.duration() + 3.0, MAX_SECONDS) || (st > 0 && allJudged(d) && st > d.lastEnd() + 3.0)) {
				it.remove();
				Side a = d.sides.get(0), b = d.sides.get(1);
				int cmp = a.tally.score != b.tally.score ? Integer.compare(a.tally.score, b.tally.score) : Double.compare(a.tally.accuracy(), b.tally.accuracy());
				UUID winner = cmp > 0 ? a.uuid : cmp < 0 ? b.uuid : null;
				for (Side s : d.sides) ScoreReporter.report(d.map.id(), d.diff.id(), s.name, s.uuid, s.tally, "duel");
				endDuel(server, d, null, winner, false);
			}
		}
	}

	static boolean allJudged(Duel d) {
		for (Side s : d.sides) for (byte r : s.results) if (r == -1) return false;
		return true;
	}

	static UUID other(Duel d, UUID u) {
		for (Side s : d.sides) if (!s.uuid.equals(u)) return s.uuid;
		return null;
	}

	static void finish(Duel d, String reason, UUID winner) {
		DUELS.remove(d.id);
		endDuel(d.level.getServer(), d, reason, winner, false);
	}

	static void cancel(Duel d, String reason) {
		DUELS.remove(d.id);
		endDuel(d.level.getServer(), d, reason, null, true);
	}

	static void endDuel(MinecraftServer server, Duel d, String reason, UUID winner, boolean cancelled) {
		StringBuilder sb = new StringBuilder();
		if (reason != null) sb.append(reason).append(" ");
		if (cancelled) sb.append("Duel cancelled.");
		else {
			Side w = winner == null ? null : d.side(winner);
			sb.append(w == null ? "Draw! " : "Winner: " + w.name + "! ");
			for (Side s : d.sides) {
				sb.append(String.format("%s %,d (%.2f%%, %dx, %s)  ", s.name, s.tally.score, s.tally.accuracy() * 100, s.tally.maxCombo, s.tally.rank()));
			}
		}
		String summary = sb.toString().trim();
		long back = now() + (cancelled ? 0 : RETURN_DELAY_MS); // finished: a few seconds to see the result first
		for (Side s : d.sides) RETURNS.add(new PendingReturn(s.uuid, s.origin, back));
		send(d, new Net.DuelEndS2C(d.id, cancelled, winner, summary));
		broadcast(d, Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD).append(Component.literal(summary).withStyle(ChatFormatting.YELLOW)));
		BlockBeat.LOG.info("[duel {}] {}", d.id, summary);
	}

	// ------------------------------------------------------------------ watchers

	static void updateWatchers(Duel d) {
		for (ServerPlayer pl : d.level.players()) {
			boolean near = d.side(pl.getUUID()) != null || pl.position().distanceToSqr(d.center) < VIEW_RADIUS * VIEW_RADIUS;
			if (near && !d.watchers.contains(pl.getUUID()) && ServerPlayNetworking.canSend(pl, Net.DuelStartS2C.TYPE)) {
				d.watchers.add(pl.getUUID());
				ServerPlayNetworking.send(pl, startPayload(d));
			}
		}
	}

	static Net.DuelStartS2C startPayload(Duel d) {
		List<Net.Participant> ps = new ArrayList<>();
		for (Side s : d.sides) ps.add(new Net.Participant(s.uuid, s.name, s.anchor.x, s.anchor.y, s.anchor.z, d.yaw, s.tally.score, s.tally.combo, s.results.clone()));
		return new Net.DuelStartS2C(d.id, d.map.id(), d.map.artist() + " - " + d.map.title(), d.diff.id(), d.map.audioSha256(), d.diff.approach(),
			d.map.offsetMs(), d.map.duration(), d.startMs, d.diff.notes(), ps);
	}

	static void send(Duel d, CustomPacketPayload payload) {
		MinecraftServer server = d.level.getServer();
		for (UUID u : d.watchers) {
			ServerPlayer pl = server.getPlayerList().getPlayer(u);
			if (pl != null) ServerPlayNetworking.send(pl, payload);
		}
	}

	static void broadcast(Duel d, Component c) {
		MinecraftServer server = d.level.getServer();
		Set<UUID> to = new HashSet<>(d.watchers);
		for (Side s : d.sides) to.add(s.uuid);
		for (UUID u : to) {
			ServerPlayer pl = server.getPlayerList().getPlayer(u);
			if (pl != null) pl.sendSystemMessage(c);
		}
	}

	// ------------------------------------------------------------------ chat helpers

	static Component msgC(String s) {
		return msg(s);
	}

	static net.minecraft.network.chat.MutableComponent msg(String s) {
		return Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD).append(Component.literal(s).withStyle(ChatFormatting.WHITE));
	}

	static Component button(String label, String command, ChatFormatting color) {
		return Component.literal(label).withStyle(Style.EMPTY.withColor(color).withBold(true)
			.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
			.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
	}

	static int fail(ServerPlayer p, String s) {
		p.sendSystemMessage(Component.literal("[BlockBeat] " + s).withStyle(ChatFormatting.RED));
		return 0;
	}
}
