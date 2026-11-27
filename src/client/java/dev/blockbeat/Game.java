package dev.blockbeat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import dev.blockbeat.map.BbMap;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;

import java.util.ArrayList;
import java.util.List;

/** One local run of a chart: solo, autoplay, or this player's side of a duel. */
public final class Game {
	public static Game current;
	public static int offsetMs = 0;
	/** Note size for solo play (/blockbeat size); duels ignore it. */
	public static double soloSize = NoteRenderer.DEFAULT_SIZE;

	/** Aim tolerance, proportional to the note size (1.1 blocks for a 1.4 block note). */
	static double hitRadius() {
		return NoteRenderer.SIZE * (1.1 / 1.4);
	}

	/** Notified for every judgement (duel mode reports them to the server). */
	public interface Listener {
		void onJudge(int note, int result);
	}

	final String title, label;
	final double approach;
	final int mapOffsetMs;
	final boolean auto, duel;
	final SongPlayer player;
	final Listener listener;
	final List<Live> notes = new ArrayList<>();
	final List<Popup> popups = new ArrayList<>();
	final List<HitBurst> bursts = new ArrayList<>();
	final List<HitError> hitErrors = new ArrayList<>();
	final Vec3 anchor;
	final float baseYaw;
	final Scoring.Tally tally = new Scoring.Tally();
	final HumanBot bot; // dev: human-like autoplay (-Dblockbeat.human)
	int nextSpawn, nextJudge;
	public boolean finished;
	long finishedAt, lastFrame = System.nanoTime(), lastComboAt;
	float dimAnim;
	double errorSumMs, errorSqSumMs;
	int errorCount;
	// key overlay: K1 = Z / left click, K2 = X / right click
	final int[] keyCount = new int[2];
	final long[] keyPressedAt = new long[2];
	final float[] keyAnim = new float[2];
	long keyHudFrame = System.nanoTime();
	int lastAutoKey = 1;

	static final class Live {
		final int index;
		final BbMap.Note note;
		final Vec3 pos;
		final int color, number;
		boolean spawned, judged, missed;
		long judgedAt;
		double shake;
		// sliders
		final double[] cum;
		final List<BbMap.Event> events;
		final boolean[] tickHit;
		boolean headDone, tracking;
		float followAnim;
		int ev, parts;
		Vec3 ball;

		Live(int index, BbMap.Note note, Vec3 pos, int color, int number) {
			this.index = index;
			this.note = note;
			this.pos = pos;
			this.color = color;
			this.number = number;
			this.ball = pos;
			BbMap.Slider s = note.slider();
			this.cum = s == null ? null : s.cumulative();
			this.events = s == null ? List.of() : s.events(note.t());
			this.tickHit = s == null ? new boolean[0] : new boolean[s.ticks().length];
		}

		boolean isSlider() {
			return note.slider() != null;
		}

		/** Where to aim right now: the ball while a slider runs, the note otherwise. */
		Vec3 target() {
			return isSlider() && headDone ? ball : pos;
		}
	}

	record Popup(Vec3 pos, String text, int color, long born) {}
	record HitBurst(Vec3 pos, int color, long born) {}
	record HitError(double ms, int result, long born) {}

	Game(String title, String label, AudioData audio, List<BbMap.Note> chart, double approach, int mapOffsetMs, boolean auto,
		 Vec3 anchor, float baseYaw, long startNanos, boolean duel, Listener listener) {
		Minecraft mc = Minecraft.getInstance();
		this.title = title;
		this.label = label;
		this.approach = approach;
		this.mapOffsetMs = mapOffsetMs;
		this.auto = auto;
		this.duel = duel;
		this.listener = listener;
		this.anchor = anchor;
		this.baseYaw = baseYaw;
		this.bot = auto ? HumanBot.fromSystemProperty() : null;
		int[][] combos = BbMap.combos(chart);
		for (int i = 0; i < chart.size(); i++) {
			BbMap.Note n = chart.get(i);
			notes.add(new Live(i, n, NoteRenderer.notePos(anchor, baseYaw, n.yaw(), n.pitch()), combos[i][0], combos[i][1]));
		}
		float gain = mc.options.getSoundSourceVolume(net.minecraft.sounds.SoundSource.RECORDS);
		this.player = new SongPlayer(audio, startNanos, Math.max(0.05f, gain), true);
		mc.getMusicManager().stopPlaying();
	}

	/** Solo game anchored where the player is looking now, starting after a 2 s lead-in. */
	static Game solo(String title, String label, AudioData audio, BbMap.Diff diff, int mapOffsetMs, boolean auto) {
		Minecraft mc = Minecraft.getInstance();
		return new Game(title, label, audio, diff.notes(), diff.approach(), mapOffsetMs, auto, mc.gameRenderer.getMainCamera().getPosition(),
			mc.player.getYRot(), System.nanoTime() + 2_000_000_000L, false, null);
	}

	public static void start(Game g) {
		stop();
		current = g;
		NoteRenderer.SIZE = g.duel ? NoteRenderer.DEFAULT_SIZE : soloSize;
		Hitsounds.reloadForSkin(Skin.active());
	}

	public static void stop() {
		if (current != null) {
			current.player.release();
			current = null;
		}
		NoteRenderer.SIZE = NoteRenderer.DEFAULT_SIZE;
	}

	public static boolean active() {
		return current != null && !current.finished;
	}

	double songTime() {
		return player.time() - (offsetMs + mapOffsetMs) / 1000.0;
	}

	double songTimeAt(long nanos) {
		return player.timeAt(nanos) - (offsetMs + mapOffsetMs) / 1000.0;
	}

	// ------------------------------------------------------------------ input (GLFW callbacks via mixins)

	public static boolean handleMouse(long window, int button, int action) {
		Minecraft mc = Minecraft.getInstance();
		Game g = current;
		if (g == null || g.finished || window != mc.getWindow().getWindow() || mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) return false;
		if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT && button != GLFW.GLFW_MOUSE_BUTTON_RIGHT) return false;
		if (action != GLFW.GLFW_PRESS) return false;
		if (!g.auto) {
			g.keyPress(button == GLFW.GLFW_MOUSE_BUTTON_LEFT ? 0 : 1);
			g.tryHit(g.songTimeAt(System.nanoTime()));
		}
		return true; // never let the click break/place blocks while playing
	}

	public static boolean handleKey(long window, int key, int action) {
		Minecraft mc = Minecraft.getInstance();
		Game g = current;
		if (g == null || window != mc.getWindow().getWindow() || mc.screen != null || action != GLFW.GLFW_PRESS) return false;
		if (key == GLFW.GLFW_KEY_R && !g.duel) {
			BlockBeatClient.restart();
			return true;
		}
		if (g.finished) return false;
		if (key == GLFW.GLFW_KEY_Z || key == GLFW.GLFW_KEY_X) {
			if (!g.auto) {
				g.keyPress(key == GLFW.GLFW_KEY_Z ? 0 : 1);
				g.tryHit(g.songTimeAt(System.nanoTime()));
			}
			return true;
		}
		return false;
	}

	void keyPress(int k) {
		keyCount[k]++;
		keyPressedAt[k] = System.nanoTime();
	}

	/** Autoplay/bot taps alternate K1/K2 like a real player. */
	void autoTap() {
		lastAutoKey ^= 1;
		keyPress(lastAutoKey);
	}

	/** Is key k down right now: physical keys, or a short tap / slider hold for autoplay. */
	boolean keyDown(int k, long now) {
		if (auto) {
			if (keyPressedAt[k] == 0) return false;
			if (now - keyPressedAt[k] < 90_000_000L) return true;
			return k == lastAutoKey && (bot != null ? bot.holding : sliderRunning());
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) return false;
		long w = mc.getWindow().getWindow();
		return GLFW.glfwGetKey(w, k == 0 ? GLFW.GLFW_KEY_Z : GLFW.GLFW_KEY_X) == GLFW.GLFW_PRESS
			|| GLFW.glfwGetMouseButton(w, k == 0 ? GLFW.GLFW_MOUSE_BUTTON_LEFT : GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
	}

	private boolean sliderRunning() {
		if (nextJudge >= notes.size()) return false;
		Live l = notes.get(nextJudge);
		return l.isSlider() && l.headDone;
	}

	void tryHit(double t) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null || player.isPaused()) return;
		Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
		Vec3 look = Vec3.directionFromRotation(p.getXRot(), p.getYRot());
		Live best = null;
		for (int i = nextJudge; i < nextSpawn; i++) {
			Live l = notes.get(i);
			if (l.judged || l.headDone) continue;
			Vec3 to = l.pos.subtract(eye);
			double along = to.dot(look);
			if (along <= 0) continue;
			if (to.subtract(look.scale(along)).length() < hitRadius()) {
				best = l;
				break;
			}
		}
		if (best == null) return;
		double dt = t - best.note.t();
		int r = Scoring.judge(dt);
		if (r >= 0) {
			recordError(dt * 1000.0, r);
			if (best.isSlider()) sliderHead(best, true);
			else judge(best, r);
		} else if (dt < 0) best.shake = 0.25;
	}

	private void recordError(double ms, int res) {
		hitErrors.add(new HitError(ms, res, System.nanoTime()));
		if (hitErrors.size() > 64) hitErrors.remove(0);
		errorSumMs += ms;
		errorSqSumMs += ms * ms;
		errorCount++;
	}

	// ------------------------------------------------------------------ sliders

	/** Mouse button or Z/X held right now (read from GLFW, so it works between ticks). */
	boolean held() {
		if (bot != null) return bot.holding;
		if (auto) return true;
		Minecraft mc = Minecraft.getInstance();
		if (mc.screen != null || !mc.mouseHandler.isMouseGrabbed()) return false;
		long w = mc.getWindow().getWindow();
		return GLFW.glfwGetMouseButton(w, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
			|| GLFW.glfwGetMouseButton(w, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS
			|| GLFW.glfwGetKey(w, GLFW.GLFW_KEY_Z) == GLFW.GLFW_PRESS || GLFW.glfwGetKey(w, GLFW.GLFW_KEY_X) == GLFW.GLFW_PRESS;
	}

	/** osu!-style follow: be on the ball to start, then the follow area grows to 2.4x. */
	boolean onBall(Live l) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (p == null || !held()) return false;
		Vec3 eye = mc.gameRenderer.getMainCamera().getPosition();
		Vec3 look = Vec3.directionFromRotation(p.getXRot(), p.getYRot());
		Vec3 to = l.ball.subtract(eye);
		double along = to.dot(look);
		return along > 0 && to.subtract(look.scale(along)).length() < hitRadius() * (l.tracking ? 2.4 : 1.25);
	}

	void sliderHead(Live l, boolean hit) {
		l.headDone = true;
		if (hit) {
			l.parts++;
			Hitsounds.playSliderHead();
			spawnHitEffect(l.pos, l.color);
		} else {
			popups.add(new Popup(l.pos, "✖", 0xF87171, System.nanoTime()));
		}
	}

	void updateSlider(Live l, double t, float dt) {
		BbMap.Slider s = l.note.slider();
		if (t < l.note.t()) return;
		float[] yp = s.at(s.progressAt(t - l.note.t()), l.cum);
		l.ball = NoteRenderer.pathPos(anchor, baseYaw, yp[0], yp[1], NoteRenderer.DIST);
		l.tracking = l.headDone && onBall(l);
		float targetFollow = l.tracking ? 1f : 0f;
		l.followAnim += (targetFollow - l.followAnim) * Math.min(1f, dt * 18f);
		while (l.ev < l.events.size() && t >= l.events.get(l.ev).t()) {
			BbMap.Event e = l.events.get(l.ev++);
			if (e.type() == BbMap.Event.REPEAT) java.util.Arrays.fill(l.tickHit, false);
			boolean ok = onBall(l);
			if (ok) {
				l.parts++;
				if (e.type() == BbMap.Event.TICK) {
					l.tickHit[e.tick()] = true;
					Hitsounds.playTick();
				} else if (e.type() == BbMap.Event.REPEAT) {
					Hitsounds.playReverse();
				} else {
					Hitsounds.playHit(Scoring.R300);
				}
			} else if (e.type() != BbMap.Event.END) {
				popups.add(new Popup(l.ball, "✖", 0xF472B6, System.nanoTime()));
			}
		}
		if (l.ev >= l.events.size() && l.headDone && t >= l.note.end()) {
			judge(l, Scoring.sliderResult(l.parts, 1 + l.events.size()), l.ball);
		}
	}

	void judge(Live l, int res) {
		judge(l, res, l.pos);
	}

	void judge(Live l, int res, Vec3 at) {
		l.judged = true;
		l.judgedAt = System.nanoTime();
		int comboBefore = tally.combo;
		tally.add(res);
		if (res != Scoring.MISS) lastComboAt = System.nanoTime();
		while (nextJudge < notes.size() && notes.get(nextJudge).judged) nextJudge++;
		if (listener != null) listener.onJudge(l.index, res);
		if (res == Scoring.MISS) {
			l.missed = true;
			if (comboBefore >= 5) Hitsounds.playComboBreak();
			popups.add(new Popup(at, "✖", 0xF87171, System.nanoTime()));
			return;
		}
		if (!(res == Scoring.R300 && Config.hide300)) {
			int base = Scoring.base(res);
			int col = res == Scoring.R300 ? 0x7FD8FF : res == Scoring.R100 ? 0x6EE787 : 0xFBBF24;
			popups.add(new Popup(at, String.valueOf(base), col, System.nanoTime()));
		}
		Hitsounds.playHit(res);
		spawnHitEffect(at, l.color);
	}

	private void spawnHitEffect(Vec3 pos, int color) {
		Skin skin = Skin.active();
		if (skin.hitEffect() == Skin.HitEffect.BLOCKS) {
			burst(pos, skin.block(color));
		} else if (skin.hitEffect() != Skin.HitEffect.NONE) {
			bursts.add(new HitBurst(pos, color, System.nanoTime()));
		}
	}

	static void burst(Vec3 pos, BlockState state) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) return;
		BlockParticleOption opt = new BlockParticleOption(ParticleTypes.BLOCK, state);
		var rnd = mc.level.random;
		for (int i = 0; i < 28; i++) {
			double ox = (rnd.nextDouble() - 0.5) * NoteRenderer.SIZE, oy = (rnd.nextDouble() - 0.5) * NoteRenderer.SIZE, oz = (rnd.nextDouble() - 0.5) * NoteRenderer.SIZE;
			mc.level.addParticle(opt, pos.x + ox, pos.y + oy, pos.z + oz, ox * 3, oy * 3 + 1.5, oz * 3);
		}
	}

	// ------------------------------------------------------------------ per-frame update

	void frame() {
		Minecraft mc = Minecraft.getInstance();
		long now = System.nanoTime();
		float dt = (float) Math.min(0.05, (now - lastFrame) / 1e9);
		lastFrame = now;
		if (finished) return;

		if (!duel) {
			if (mc.isPaused() || mc.screen != null) player.pause();
			else player.resume();
		}
		player.update();

		float targetDim = player.isPaused() ? 0f : (duel ? Config.duelDim : Config.bgDim);
		dimAnim += (targetDim - dimAnim) * Math.min(1f, dt * 6f);

		if (player.isPaused()) return;

		double t = songTime();
		while (nextSpawn < notes.size() && notes.get(nextSpawn).note.t() - approach <= t) notes.get(nextSpawn++).spawned = true;
		if (bot != null && mc.player != null) bot.frame(this, mc.player, t, dt);
		else if (auto) autopilot(mc, t, dt);
		for (int i = nextJudge; i < nextSpawn; i++) {
			Live l = notes.get(i);
			if (l.judged) continue;
			l.shake = Math.max(0, l.shake - dt);
			if (l.isSlider()) {
				if (!l.headDone && t - l.note.t() > Scoring.W50) sliderHead(l, false);
				updateSlider(l, t, dt);
			} else if (t - l.note.t() > Scoring.W50) judge(l, Scoring.MISS);
		}
		if (t > player.duration + 0.5) finish(mc);
	}

	void autopilot(Minecraft mc, double t, float dt) {
		LocalPlayer p = mc.player;
		if (p == null || nextJudge >= notes.size()) return;
		Live next = notes.get(nextJudge);
		float ty = baseYaw + next.note.yaw(), tp = next.note.pitch();
		double k;
		if (next.isSlider() && next.headDone) {
			float[] yp = next.note.slider().at(next.note.slider().progressAt(t - next.note.t()), next.cum);
			ty = baseYaw + yp[0];
			tp = yp[1];
			k = 1;
		} else {
			double remain = Math.max(0.08, next.note.t() - t);
			k = 1 - Math.exp(-dt * Mth.clamp(5 / remain, 4, 40));
		}
		float dy = Mth.wrapDegrees(ty - p.getYRot()), dp = tp - p.getXRot();
		p.turn(dy * k / 0.15, dp * k / 0.15);
		if (next.spawned && !next.headDone && t >= next.note.t() - 0.004) {
			autoTap();
			tryHit(t);
		}
	}

	void finish(Minecraft mc) {
		finished = true;
		finishedAt = System.nanoTime();
		player.release();
		if (mc.player != null && !duel) {
			mc.player.displayClientMessage(Component.literal("[BlockBeat] ").withStyle(ChatFormatting.GOLD)
				.append(Component.literal(title + " [" + label + "]" + (auto ? " (autoplay)" : "") + "  ").withStyle(ChatFormatting.WHITE))
				.append(Component.literal(tally.rank() + "  ").withStyle(ChatFormatting.YELLOW, ChatFormatting.BOLD))
				.append(Component.literal(String.format("%,d pts · %.2f%% · %dx max · 300:%d 100:%d 50:%d miss:%d",
					tally.score, tally.accuracy() * 100, tally.maxCombo, tally.counts[0], tally.counts[1], tally.counts[2], tally.counts[3]))
					.withStyle(ChatFormatting.GRAY)), false);
		}
	}

	// ------------------------------------------------------------------ world rendering (WorldRenderEvents.LAST)

	void renderWorld(WorldRenderContext ctx) {
		if (finished) return;
		Minecraft mc = Minecraft.getInstance();
		Camera cam = ctx.camera();
		Skin skin = Skin.active();
		double t = songTime();
		long now = System.nanoTime();

		RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX); // notes always on top of terrain
		NoteRenderer.drawBackgroundDim(dimAnim);

		MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
		PoseStack ps = new PoseStack();

		int fromIdx = Math.max(0, nextJudge - 8);
		// Follow points underneath notes
		if (Config.followPoints) {
			for (int i = Math.max(0, fromIdx); i + 1 < nextSpawn; i++) {
				Live a = notes.get(i), b = notes.get(i + 1);
				if (a.judged && !a.missed) continue;
				if (b.number <= 1) continue; // only within the same combo
				NoteRenderer.drawFollowPoints(cam, anchor, baseYaw, a.note, b.note, t, approach);
			}
		}

		// Painter's order: draw later notes first so the next note to hit is always on top
		boolean flat = skin.isFlatBillboard();
		for (int i = nextSpawn - 1; i >= fromIdx; i--) {
			Live l = notes.get(i);
			float missFade = 1;
			if (l.judged) {
				if (!l.missed) continue;
				missFade = 1 - (now - l.judgedAt) / 0.25e9f;
				if (missFade <= 0) continue;
			}
			if (l.isSlider() && !l.judged) {
				NoteRenderer.drawSlider(skin, ps, buffers, cam, anchor, baseYaw, l.note.slider(), l.cum, l.note.t(), t, approach, l.color,
					l.tickHit, l.followAnim, l.headDone, 1f, !flat);
				if (l.headDone) continue;
			}
			NoteRenderer.drawNote(skin, ps, buffers, cam, l.pos, baseYaw + l.note.yaw(), l.note.pitch(), l.color, l.number,
				(l.note.t() - t) / approach, l.missed, missFade, l.shake, 1f, !flat);
		}

		// Hit bursts
		bursts.removeIf(b -> now - b.born > 0.26e9);
		for (HitBurst b : bursts) {
			NoteRenderer.drawHitBurst(skin, cam, b.pos, b.color, (now - b.born) / 1e9f);
		}

		// Judgement popups
		popups.removeIf(p -> now - p.born > 0.55e9);
		for (Popup p : popups) {
			float age = (now - p.born) / 1e9f;
			Vec3 pos = p.pos.add(cam.getPosition().subtract(p.pos).normalize().scale(NoteRenderer.SIZE * 0.8)).add(0, age * 0.9, 0);
			int alpha = (int) (255 * Mth.clamp(1 - (age - 0.30f) / 0.25f, 0.05f, 1f));
			NoteRenderer.drawText(ps, buffers, cam, pos, p.text, (alpha << 24) | p.color, 0.048f * (1 + Math.max(0, 0.12f - age) * 3.5f), Font.DisplayMode.SEE_THROUGH);
		}
		NoteRenderer.flushLitFromCamera(buffers, cam);
	}

	// ------------------------------------------------------------------ HUD

	void renderHud(GuiGraphics g) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();
		long now = System.nanoTime();

		if (finished) {
			renderResults(g, font, w, h);
			return;
		}

		// Custom crosshair
		Skin skin = Skin.active();
		String cs = Config.effectiveCrosshairStyle(skin);
		if (!"vanilla".equals(cs)) {
			renderCrosshair(g, w / 2f, h / 2f, skin, cs);
		}

		// Top progress bar (2px sleek line)
		double t = songTime();
		g.fill(0, 0, w, 2, 0x45000000);
		g.fill(0, 0, (int) (w * Mth.clamp(t / player.duration, 0, 1)), 2, 0xFF7FD8FF);

		// Score & accuracy (top right)
		String sc = String.format("%08d", tally.score);
		g.pose().pushPose();
		g.pose().translate(w - 8 - font.width(sc) * 1.8f, 8, 0);
		g.pose().scale(1.8f, 1.8f, 1);
		g.drawString(font, sc, 0, 0, 0xFFFFFFFF, true);
		g.pose().popPose();
		String acc = String.format("%.2f%%", tally.accuracy() * 100);
		g.drawString(font, acc, w - 8 - font.width(acc), 26, 0xFFD4DCE8, true);

		// Combo (bottom left, subtle pulse on increment)
		float pulse = Math.max(0f, 1f - (now - lastComboAt) / 0.12e9f);
		float comboScale = 2.6f + 0.35f * pulse;
		String cb = tally.combo + "x";
		g.pose().pushPose();
		g.pose().translate(10, h - 30, 0);
		g.pose().scale(comboScale, comboScale, 1);
		g.drawString(font, cb, 0, 0, 0xFFFFFFFF, true);
		g.pose().popPose();

		// Hit error bar (bottom center)
		if (Config.hitErrorBar) {
			renderHitErrorBar(g, w, h, now);
		}

		if (Config.keyOverlay) {
			renderKeyOverlay(g, font, w, h, now);
		}

		if (auto && bot == null) g.drawCenteredString(font, "AUTOPLAY", w / 2, duel ? 30 : 8, 0xFFFACC15);
		if (t < 0) {
			g.pose().pushPose();
			g.pose().translate(w / 2f, h / 2f - 40, 0);
			g.pose().scale(3, 3, 1);
			g.drawCenteredString(font, String.valueOf((int) Math.ceil(-t)), 0, 0, 0xFFFFFFFF);
			g.pose().popPose();
		}

		// Off-screen next-note indicator
		LocalPlayer p = mc.player;
		if (p != null && nextJudge < nextSpawn) {
			Live next = notes.get(nextJudge);
			Vec3 to = next.target().subtract(mc.gameRenderer.getMainCamera().getPosition());
			float dy = Mth.wrapDegrees((float) (Mth.atan2(-to.x, to.z) * Mth.RAD_TO_DEG) - p.getYRot());
			float dp = (float) (-Mth.atan2(to.y, Math.sqrt(to.x * to.x + to.z * to.z)) * Mth.RAD_TO_DEG) - p.getXRot();
			double vfov = mc.options.fov().get();
			double hfov = Math.toDegrees(2 * Math.atan(Math.tan(Math.toRadians(vfov / 2)) * w / (double) h));
			if (Math.abs(dy) > hfov / 2 - 4 || Math.abs(dp) > vfov / 2 - 4) {
				double ang = Math.atan2(dp, dy);
				int mx = (int) (w / 2 + Math.cos(ang) * (w / 2 - 18)), my = (int) (h / 2 + Math.sin(ang) * (h / 2 - 18));
				g.fill(mx - 6, my - 6, mx + 6, my + 6, 0xFFFFFFFF);
				g.fill(mx - 5, my - 5, mx + 5, my + 5, 0xFF000000 | skin.color(next.color));
				g.drawCenteredString(font, "!", mx, my - 4, 0xFFFFFFFF);
			}
		}
	}

	private void renderCrosshair(GuiGraphics g, float cx, float cy, Skin skin, String style) {
		ResourceLocation tex = skin.customCursorTex();
		if (tex == null || !"skin".equals(Config.crosshairStyle)) {
			tex = switch (style) {
				case "dot" -> SkinTextures.CURSOR_DOT;
				case "ring" -> SkinTextures.CURSOR_RING;
				default -> SkinTextures.CURSOR_CROSS;
			};
		}
		int sz = Math.max(8, Math.round(16f * Config.crosshairSize));
		float half = sz / 2f;
		int c = Config.crosshairColor;
		float r = ((c >> 16) & 255) / 255f, gr = ((c >> 8) & 255) / 255f, b = (c & 255) / 255f;
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.setShaderColor(r, gr, b, 0.96f);
		g.pose().pushPose();
		g.pose().translate(cx - half, cy - half, 0);
		g.blit(tex, 0, 0, 0f, 0f, sz, sz, sz, sz);
		g.pose().popPose();
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.disableBlend();
	}

	private void renderKeyOverlay(GuiGraphics g, Font font, int w, int h, long now) {
		float dt = Math.min(0.05f, (now - keyHudFrame) / 1e9f);
		keyHudFrame = now;
		int size = 24, gap = 4;
		int x = w - size - 6;
		int y0 = h / 2 - size - gap / 2;
		String[] labels = {"K1", "K2"};
		for (int k = 0; k < 2; k++) {
			// snap in on press, ease out on release
			keyAnim[k] = keyDown(k, now) ? 1f : Math.max(0f, keyAnim[k] - dt * 8f);
			float a = keyAnim[k];
			float sc = 1f - 0.08f * a;
			int hs = size / 2;
			g.pose().pushPose();
			g.pose().translate(x + hs, y0 + k * (size + gap) + hs, 0);
			g.pose().scale(sc, sc, 1);
			g.fill(-hs - 1, -hs - 1, hs + 1, hs + 1, 0x90FFFFFF);
			g.fill(-hs, -hs, hs, hs, lerpColor(0xB0090B10, 0xF07FD8FF, a));
			String txt = keyCount[k] > 0 ? String.valueOf(keyCount[k]) : labels[k];
			float ts = font.width(txt) > size - 6 ? (size - 6f) / font.width(txt) : 1f;
			g.pose().scale(ts, ts, 1);
			g.drawString(font, txt, -font.width(txt) / 2, -4, lerpColor(0xFFFFFFFF, 0xFF0B1220, a), a < 0.5f);
			g.pose().popPose();
		}
	}

	private static int lerpColor(int c0, int c1, float t) {
		int r = 0;
		for (int sh = 0; sh < 32; sh += 8) {
			int a = (c0 >>> sh) & 255, b = (c1 >>> sh) & 255;
			r |= (Math.round(a + (b - a) * t) & 255) << sh;
		}
		return r;
	}

	private void renderHitErrorBar(GuiGraphics g, int w, int h, long now) {
		int cx = w / 2, y = h - 14;
		int halfW = 76;
		double maxMs = Scoring.W50 * 1000.0;
		int w100 = (int) Math.round(halfW * (Scoring.W100 * 1000.0 / maxMs));
		int w300 = (int) Math.round(halfW * (Scoring.W300 * 1000.0 / maxMs));

		// Subtle backing + proportional timing zones
		g.fill(cx - halfW - 1, y - 2, cx + halfW + 1, y + 3, 0x80090B10);
		g.fill(cx - halfW, y, cx + halfW, y + 2, 0xB0D97706); // 50 zone (amber)
		g.fill(cx - w100, y, cx + w100, y + 2, 0xC022C55E);   // 100 zone (green)
		g.fill(cx - w300, y, cx + w300, y + 2, 0xD038BDF8);   // 300 zone (sky)
		g.fill(cx, y - 3, cx + 1, y + 4, 0xFFFFFFFF);         // center line

		hitErrors.removeIf(e -> now - e.born > 4_500_000_000L);
		for (HitError e : hitErrors) {
			float life = 1f - (now - e.born) / 4.5e9f;
			int a = Math.round(Mth.clamp(life, 0f, 1f) * 230f);
			int x = cx + (int) Math.round(Mth.clamp(e.ms / maxMs, -1.0, 1.0) * halfW);
			int col = e.result == Scoring.R300 ? 0x7FD8FF : e.result == Scoring.R100 ? 0x6EE787 : 0xFBBF24;
			g.fill(x, y - 3, x + 1, y + 4, (a << 24) | col);
		}
		if (errorCount > 0) {
			double avg = errorSumMs / errorCount;
			int ax = cx + (int) Math.round(Mth.clamp(avg / maxMs, -1.0, 1.0) * halfW);
			g.fill(ax - 1, y - 5, ax + 2, y - 3, 0xFFFFFFFF);
		}
	}

	private void renderResults(GuiGraphics g, Font font, int w, int h) {
		float age = (System.nanoTime() - finishedAt) / 1e9f;
		if (age > 10) {
			current = null;
			return;
		}
		int x0 = w / 2 - 122, y0 = h / 2 - 76, x1 = w / 2 + 122, y1 = h / 2 + 72;
		g.fill(x0, y0, x1, y1, 0xDC0E1117);
		g.renderOutline(x0, y0, x1 - x0, y1 - y0, 0x48FFFFFF);

		String rank = tally.rank();
		int rankCol = switch (rank) {
			case "SS", "S" -> 0xFFFDE047;
			case "A" -> 0xFF4ADE80;
			case "B" -> 0xFF60A5FA;
			case "C" -> 0xFFC084FC;
			default -> 0xFFF87171;
		};
		g.pose().pushPose();
		g.pose().translate(w / 2f, y0 + 12, 0);
		g.pose().scale(3.6f, 3.6f, 1);
		g.drawCenteredString(font, rank, 0, 0, rankCol);
		g.pose().popPose();

		String timingLine;
		if (errorCount > 0) {
			double mean = errorSumMs / errorCount;
			double var = Math.max(0.0, errorSqSumMs / errorCount - mean * mean);
			int ur = (int) Math.round(Math.sqrt(var) * 10.0);
			timingLine = String.format("Offset %+.1f ms  ·  UR %d", mean, ur);
		} else {
			timingLine = "No timed hits";
		}

		String[] lines = {
			String.format("Score  %,d", tally.score),
			String.format("Accuracy  %.2f%%   ·   Max %dx", tally.accuracy() * 100, tally.maxCombo),
			"300: " + tally.counts[0] + "   100: " + tally.counts[1] + "   50: " + tally.counts[2] + "   Miss: " + tally.counts[3],
			timingLine,
			duel ? "" : "Press R to play again"
		};
		for (int i = 0; i < lines.length; i++) {
			int col = i == 3 ? 0xFFA5B4CB : i == 4 ? 0xFF7FD8FF : 0xFFFFFFFF;
			g.drawCenteredString(font, lines[i], w / 2, y0 + 54 + i * 15, col);
		}
	}
}
