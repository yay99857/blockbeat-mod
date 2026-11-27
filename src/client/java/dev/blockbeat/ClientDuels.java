package dev.blockbeat;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.blockbeat.map.BbMap;
import dev.blockbeat.map.MapStore;
import dev.blockbeat.net.Net;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Client half of duels: server clock sync, spectator rendering of every duelist, scoreboard, hologram panel + pose. */
public final class ClientDuels {
	private ClientDuels() {}

	// ------------------------------------------------------------------ server clock

	/** clientNanos = serverMs * 1e6 + offset, estimated from the lowest-RTT ping of the recent samples. */
	private static long offsetNanos;
	private static long bestRtt = Long.MAX_VALUE;
	private static long bestAt;
	private static int pingsSent;

	static long serverMsToNanos(long serverMs) {
		return serverMs * 1_000_000L + offsetNanos;
	}

	static void onTimeSync(Net.TimeSyncS2C p) {
		long now = System.nanoTime();
		long rtt = now - p.clientNanos();
		// prefer low-RTT samples; let old ones expire so clock drift is followed
		if (rtt <= bestRtt || now - bestAt > 30_000_000_000L) {
			bestRtt = rtt;
			bestAt = now;
			offsetNanos = p.clientNanos() + rtt / 2 - p.serverMs() * 1_000_000L;
		}
	}

	static void ping() {
		if (ClientPlayNetworking.canSend(Net.TimeSyncC2S.TYPE)) {
			ClientPlayNetworking.send(new Net.TimeSyncC2S(System.nanoTime()));
			pingsSent++;
		}
	}

	// ------------------------------------------------------------------ duels being watched

	static final class Side {
		final Net.Participant info;
		final Vec3 anchor;
		final Vec3[] pos;
		final int[][] combos;
		final byte[] results;
		final long[] judgedAt;
		final double[][] cums; // slider path lengths (null for plain notes)
		int score, combo, maxCombo;
		float accuracy = 1;

		Side(Net.Participant info, List<BbMap.Note> notes) {
			this.info = info;
			this.anchor = new Vec3(info.x(), info.y(), info.z());
			this.pos = new Vec3[notes.size()];
			for (int i = 0; i < notes.size(); i++) pos[i] = NoteRenderer.notePos(anchor, info.yaw(), notes.get(i).yaw(), notes.get(i).pitch());
			this.combos = BbMap.combos(notes);
			this.results = info.results().clone();
			this.judgedAt = new long[notes.size()];
			this.cums = new double[notes.size()][];
			for (int i = 0; i < notes.size(); i++) if (notes.get(i).slider() != null) cums[i] = notes.get(i).slider().cumulative();
			this.score = info.score();
			this.combo = info.combo();
		}
	}

	static final class Duel {
		final Net.DuelStartS2C start;
		final long startNanos;
		final Side[] sides;
		SongPlayer music; // spectators who own the map hear it too
		boolean over;
		long overAt;
		String summary;
		UUID winner;

		Duel(Net.DuelStartS2C s) {
			this.start = s;
			this.startNanos = serverMsToNanos(s.startServerMs());
			this.sides = new Side[s.players().size()];
			for (int i = 0; i < sides.length; i++) sides[i] = new Side(s.players().get(i), s.notes());
		}

		double songTime() {
			return (System.nanoTime() - startNanos) / 1e9 - start.offsetMs() / 1000.0;
		}

		Side side(UUID u) {
			for (Side s : sides) if (s.info.uuid().equals(u)) return s;
			return null;
		}
	}

	static final Map<Integer, Duel> DUELS = new HashMap<>();

	public static boolean isDueling(UUID player) {
		for (Duel d : DUELS.values()) if (!d.over && d.side(player) != null) return true;
		return false;
	}

	public static void init() {
		ClientPlayNetworking.registerGlobalReceiver(Net.TimeSyncS2C.TYPE, (p, ctx) -> onTimeSync(p));
		ClientPlayNetworking.registerGlobalReceiver(Net.DuelStartS2C.TYPE, (p, ctx) -> onStart(p));
		ClientPlayNetworking.registerGlobalReceiver(Net.DuelEventS2C.TYPE, (p, ctx) -> onEvent(p));
		ClientPlayNetworking.registerGlobalReceiver(Net.DuelEndS2C.TYPE, (p, ctx) -> onEnd(p));
		ClientPlayNetworking.registerGlobalReceiver(Net.AudioQueryS2C.TYPE, (p, ctx) -> onAudioQuery(p));
		ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> {
			bestRtt = Long.MAX_VALUE;
			pingsSent = 0;
		});
		ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> mc.execute(() -> {
			for (Duel d : DUELS.values()) if (d.music != null) d.music.release();
			DUELS.clear();
		}));
	}

	/** Called every client tick. */
	static void tick(Minecraft mc) {
		if (mc.getConnection() == null) return;
		// a burst of pings right after joining, then one every 2 s
		if (pingsSent < 8 || mc.level.getGameTime() % 40 == 0) ping();
		DUELS.values().removeIf(d -> {
			if (d.over && System.nanoTime() - d.overAt > 8_000_000_000L) {
				if (d.music != null) d.music.release();
				return true;
			}
			return false;
		});
	}

	// ------------------------------------------------------------------ "do you have this song?"

	static void reply(int reqId, byte status, String reason) {
		Minecraft.getInstance().execute(() -> {
			if (ClientPlayNetworking.canSend(Net.AudioStatusC2S.TYPE)) {
				String r = reason == null ? "" : reason;
				ClientPlayNetworking.send(new Net.AudioStatusC2S(reqId, status, r.length() > 250 ? r.substring(0, 250) : r));
			}
		});
	}

	static String why(Throwable t) {
		while (t.getCause() != null && (t instanceof java.util.concurrent.CompletionException || t instanceof java.io.UncheckedIOException)) t = t.getCause();
		return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
	}

	static void onAudioQuery(Net.AudioQueryS2C q) {
		Minecraft mc = Minecraft.getInstance();
		CompletableFuture.runAsync(() -> { // MapStore scans zips: keep it off the render thread
			MapStore.Entry e = MapStore.findPlayableBySha(q.audioSha256());
			switch (q.mode()) {
				case Net.MODE_CHECK -> reply(q.reqId(), e != null ? Net.ST_HAVE : MapStore.findBySha(q.audioSha256()) != null ? Net.ST_NO_AUDIO : Net.ST_MISSING, "");
				case Net.MODE_PRELOAD -> {
					if (e == null) {
						reply(q.reqId(), Net.ST_MISSING, "");
						return;
					}
					try {
						ClientMaps.loadAudio(e); // warms the cache: duel_start then starts instantly
						reply(q.reqId(), Net.ST_HAVE, "");
					} catch (Exception ex) {
						reply(q.reqId(), Net.ST_ERROR, "error loading the song: " + why(ex));
					}
				}
				case Net.MODE_FETCH -> {
					if (e != null) {
						reply(q.reqId(), Net.ST_HAVE, "");
						return;
					}
					if (q.apiUrl().isBlank()) {
						reply(q.reqId(), Net.ST_ERROR, "this map is not on the site");
						return;
					}
					mc.execute(() -> mc.gui.getChat().addMessage(msg("Downloading \"" + q.title() + "\" from " + q.apiUrl() + "…")));
					try {
						ClientMaps.download(q.apiUrl(), q.mapId(), q.audioSha256());
						mc.execute(() -> mc.gui.getChat().addMessage(msg("Song installed: " + q.title())));
						reply(q.reqId(), Net.ST_HAVE, "");
					} catch (Exception ex) {
						String r = why(ex);
						mc.execute(() -> mc.gui.getChat().addMessage(Component.literal("[BlockBeat] Download failed: " + r).withStyle(ChatFormatting.RED)));
						reply(q.reqId(), Net.ST_ERROR, r);
					}
				}
				default -> reply(q.reqId(), Net.ST_ERROR, "unknown request");
			}
		}, Util.backgroundExecutor());
	}

	static void onStart(Net.DuelStartS2C s) {
		Minecraft mc = Minecraft.getInstance();
		Duel old = DUELS.remove(s.duelId());
		if (old != null && old.music != null) old.music.release();
		Duel d = new Duel(s);
		DUELS.put(s.duelId(), d);
		boolean me = mc.player != null && d.side(mc.player.getUUID()) != null;
		MapStore.Entry e = MapStore.findPlayableBySha(s.audioSha256());
		if (me) {
			if (e == null) {
				ClientPlayNetworking.send(new Net.DuelAbortC2S(s.duelId(), "doesn't have the song for \"" + s.title() + "\" (get it with /bbduel fetch " + s.mapId() + ")"));
				return;
			}
			Side mine = d.side(mc.player.getUUID());
			CompletableFuture.supplyAsync(() -> ClientMaps.loadAudio(e), Util.backgroundExecutor()).whenComplete((audio, err) -> mc.execute(() -> {
				if (err != null || audio == null || !DUELS.containsKey(s.duelId())) {
					if (err != null) ClientPlayNetworking.send(new Net.DuelAbortC2S(s.duelId(), "error loading the song"));
					return;
				}
				Game.start(new Game(s.title(), s.diffId(), audio, s.notes(), s.approach(), s.offsetMs(), BlockBeatClient.duelAutoplay,
					mine.anchor, mine.info.yaw(), d.startNanos, true,
					(note, result) -> ClientPlayNetworking.send(new Net.HitC2S(s.duelId(), note, (byte) result))));
			}));
		} else if (e != null) {
			CompletableFuture.supplyAsync(() -> ClientMaps.loadAudio(e), Util.backgroundExecutor()).whenComplete((audio, err) -> mc.execute(() -> {
				if (audio != null && DUELS.get(s.duelId()) == d && !d.over) {
					d.music = new SongPlayer(audio, d.startNanos, 0.6f * mc.options.getSoundSourceVolume(SoundSource.RECORDS), true);
				}
			}));
		}
	}

	static void onEvent(Net.DuelEventS2C ev) {
		Minecraft mc = Minecraft.getInstance();
		Duel d = DUELS.get(ev.duelId());
		if (d == null) return;
		Side s = d.side(ev.player());
		if (s == null || ev.note() < 0 || ev.note() >= s.results.length) return;
		s.results[ev.note()] = ev.result();
		s.judgedAt[ev.note()] = System.nanoTime();
		s.score = ev.score();
		s.combo = ev.combo();
		s.maxCombo = ev.maxCombo();
		s.accuracy = ev.accuracy();
		boolean me = mc.player != null && mc.player.getUUID().equals(ev.player());
		if (me || mc.level == null) return; // our own hits already have local feedback
		Player pl = mc.level.getPlayerByUUID(ev.player());
		if (ev.result() != Scoring.MISS) {
			if (pl != null) pl.swing(InteractionHand.MAIN_HAND);
			Vec3 p = s.pos[ev.note()];
			Game.burst(p, NoteRenderer.BLOCKS[s.combos[ev.note()][0]]);
			mc.level.playLocalSound(p.x, p.y, p.z, SoundEvents.NOTE_BLOCK_HAT.value(), SoundSource.PLAYERS, 0.5f, ev.result() == 0 ? 1.4f : 1.1f, false);
		}
	}

	static void onEnd(Net.DuelEndS2C e) {
		Duel d = DUELS.get(e.duelId());
		if (d == null) return;
		d.over = true;
		d.overAt = System.nanoTime();
		d.summary = e.summary();
		d.winner = e.winner();
		if (d.music != null) {
			d.music.release();
			d.music = null;
		}
		Minecraft mc = Minecraft.getInstance();
		if (Game.current != null && Game.current.duel && e.cancelled()) Game.stop();
	}

	// ------------------------------------------------------------------ rendering

	/** Before Game.renderWorld (which clears depth): everything here is depth-tested against the world. */
	static void renderWorld(WorldRenderContext ctx) {
		if (DUELS.isEmpty()) return;
		Minecraft mc = Minecraft.getInstance();
		Camera cam = ctx.camera();
		float pt = ctx.tickCounter().getGameTimeDeltaPartialTick(false);
		MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
		PoseStack ps = new PoseStack();
		UUID me = mc.player == null ? null : mc.player.getUUID();
		long now = System.nanoTime();
		Skin skin = Skin.active();
		for (Duel d : DUELS.values()) {
			if (d.music != null) d.music.update();
			double t = d.songTime();
			for (Side s : d.sides) {
				boolean mine = s.info.uuid().equals(me);
				Player pl = mc.level.getPlayerByUUID(s.info.uuid());
				// the duelist's notes, as everyone around sees them (our own are drawn by Game)
				if (!mine && !d.over) {
					List<BbMap.Note> notes = d.start.notes();
					for (int i = 0; i < notes.size(); i++) {
						BbMap.Note n = notes.get(i);
						double tt = (n.t() - t) / d.start.approach();
						if (tt > 1) break;
						float fade = 1;
						boolean missed = s.results[i] == Scoring.MISS;
						if (s.results[i] >= 0) {
							if (!missed) continue;
							fade = 1 - (now - s.judgedAt[i]) / 0.25e9f;
							if (fade <= 0) continue;
						} else if (t - n.end() > 1.0) continue; // waiting for the server's verdict
						if (n.slider() != null && !missed) {
							// we don't know their aim: show the ball riding the path as if followed
							NoteRenderer.drawSlider(skin, ps, buffers, cam, s.anchor, s.info.yaw(), n.slider(), s.cums[i], n.t(), t, d.start.approach(),
								s.combos[i][0], null, 0f, t >= n.t(), 1f, true);
							if (t >= n.t()) continue;
						}
						NoteRenderer.drawNote(skin, ps, buffers, cam, s.pos[i], s.info.yaw() + n.yaw(), n.pitch(), s.combos[i][0], s.combos[i][1], tt, missed, fade, 0, 1f, true);
					}
				}
				// name plate + hologram panel on the duelist (not on ourselves in first person)
				if (pl != null && !(mine && mc.options.getCameraType().isFirstPerson())) {
					Vec3 base = pl.getPosition(pt);
					String plate = String.format("%s  %,d  %dx  %.1f%%", s.info.name(), s.score, s.combo, s.accuracy * 100);
					int col = d.over ? (s.info.uuid().equals(d.winner) ? 0xFFFFD23F : 0xFFAAAAAA) : 0xFFFFFFFF;
					NoteRenderer.drawText(ps, buffers, cam, base.add(0, pl.getBbHeight() + 0.75, 0), plate, col, 0.03f, Font.DisplayMode.NORMAL);
					if (!d.over) drawPanel(ps, buffers, cam, pl, pt, d, s, t);
				}
			}
		}
		NoteRenderer.flushLitFromCamera(buffers, cam);
	}

	/** Translucent "screen" the duelist holds: their upcoming notes as a mini sky map + combo. */
	static void drawPanel(PoseStack ps, MultiBufferSource buffers, Camera cam, Player pl, float pt, Duel d, Side s, double t) {
		Vec3 cp = cam.getPosition();
		Vec3 p = pl.getPosition(pt);
		float bodyYaw = Mth.rotLerp(pt, pl.yBodyRotO, pl.yBodyRot);
		ps.pushPose();
		ps.translate(p.x - cp.x, p.y - cp.y + 1.2, p.z - cp.z);
		ps.mulPose(Axis.YP.rotationDegrees(-bodyYaw));
		ps.translate(0, 0, 0.75);
		ps.mulPose(Axis.XP.rotationDegrees(-25)); // tilted towards the player's face
		ps.mulPose(Axis.YP.rotationDegrees(180)); // quad's front faces away from the holder (spectators look at it)
		Matrix4f m = ps.last().pose();
		VertexConsumer vc = buffers.getBuffer(RenderType.debugQuads());
		float hw = 0.6f, hh = 0.38f;
		NoteRenderer.quad(m, vc, -hw, -hh, hw, hh, 110, 230, 255, 115);
		NoteRenderer.drawRectFrame(m, vc, hw, hh, 0.03f, 0xCFF8FF, 1f);
		// mini map: yaw -90..90 → x, pitch -60..60 → y
		List<BbMap.Note> notes = d.start.notes();
		for (int i = 0; i < notes.size(); i++) {
			BbMap.Note n = notes.get(i);
			double tt = (n.t() - t) / d.start.approach();
			if (tt > 1) break;
			if (s.results[i] >= 0 || tt < -0.2) continue;
			float x = -n.yaw() / 90f * (hw - 0.04f); // mirrored: we look at the back of the screen
			float y = -n.pitch() / 60f * (hh - 0.04f);
			float r = 0.035f + (float) Math.max(0, 1 - tt) * 0.02f;
			int rgb = NoteRenderer.COLORS[s.combos[i][0]];
			NoteRenderer.quad(m, vc, x - r, y - r, x + r, y + r, rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, 230);
		}
		ps.translate(0, 0, -0.002);
		ps.scale(0.016f, -0.016f, 0.016f);
		String c = s.combo + "x";
		Minecraft.getInstance().font.drawInBatch(c, -Minecraft.getInstance().font.width(c) / 2f, 12, 0xFFFFFFFF, false, ps.last().pose(), buffers,
			Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
		ps.popPose();
	}

	static void renderHud(GuiGraphics g) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int w = g.guiWidth();
		int y = 6;
		for (Duel d : DUELS.values()) {
			if (d.sides.length < 2) continue;
			Side a = d.sides[0], b = d.sides[1];
			int total = Math.max(1, a.score + b.score);
			int bar = 220, x0 = w / 2 - bar / 2;
			int split = (int) (bar * (a.score / (double) total));
			if (a.score == 0 && b.score == 0) split = bar / 2;
			g.fill(x0 - 1, y + 11, x0 + bar + 1, y + 17, 0xC0000000);
			g.fill(x0, y + 12, x0 + split, y + 16, 0xFFFF5C8A);
			g.fill(x0 + split, y + 12, x0 + bar, y + 16, 0xFF3FC8FF);
			String la = String.format("%s %,d (%dx)", a.info.name(), a.score, a.combo);
			String lb = String.format("(%dx) %,d %s", b.combo, b.score, b.info.name());
			g.drawString(font, la, x0, y, 0xFFFFB3C9, true);
			g.drawString(font, lb, x0 + bar - font.width(lb), y, 0xFFB3ECFF, true);
			double t = d.songTime();
			if (!d.over && t < 0) {
				g.pose().pushPose();
				g.pose().translate(w / 2f, g.guiHeight() / 2f - 40, 0);
				g.pose().scale(3, 3, 1);
				g.drawCenteredString(font, String.valueOf((int) Math.ceil(-t)), 0, 0, 0xFFFFFFFF);
				g.pose().popPose();
			}
			if (d.over && d.summary != null) {
				Side win = d.winner == null ? null : d.side(d.winner);
				String head = win == null ? "DRAW" : win.info.name() + " WINS!";
				g.pose().pushPose();
				g.pose().translate(w / 2f, y + 24, 0);
				g.pose().scale(2, 2, 1);
				g.drawCenteredString(font, head, 0, 0, 0xFFFFD23F);
				g.pose().popPose();
			}
			y += 46;
		}
	}

	static Component msg(String s) {
		return Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD).append(Component.literal(s).withStyle(ChatFormatting.WHITE));
	}
}
