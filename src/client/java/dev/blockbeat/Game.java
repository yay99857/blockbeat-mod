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
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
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
	final Vec3 anchor;
	final float baseYaw;
	final Scoring.Tally tally = new Scoring.Tally();
	final HumanBot bot; // dev: human-like autoplay (-Dblockbeat.human)
	int nextSpawn, nextJudge;
	boolean finished;
	long finishedAt, lastFrame = System.nanoTime();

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
		if (!g.auto) g.tryHit(g.songTimeAt(System.nanoTime()));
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
			if (!g.auto) g.tryHit(g.songTimeAt(System.nanoTime()));
			return true;
		}
		return false;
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
			if (best.isSlider()) sliderHead(best, true);
			else judge(best, r);
		} else if (dt < 0) best.shake = 0.25;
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

	/** osu!-style follow: be on the ball to start, then the follow area grows to 2.4×. */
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
		Minecraft mc = Minecraft.getInstance();
		l.headDone = true;
		if (hit) {
			l.parts++;
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.3f, 0.6f));
			burst(l.pos, NoteRenderer.BLOCKS[l.color]);
		} else {
			popups.add(new Popup(l.pos, "✖", 0xFF4D4D, System.nanoTime()));
		}
	}

	void updateSlider(Live l, double t) {
		BbMap.Slider s = l.note.slider();
		if (t < l.note.t()) return;
		float[] yp = s.at(s.progressAt(t - l.note.t()), l.cum);
		l.ball = NoteRenderer.pathPos(anchor, baseYaw, yp[0], yp[1], NoteRenderer.DIST);
		l.tracking = l.headDone && onBall(l);
		Minecraft mc = Minecraft.getInstance();
		while (l.ev < l.events.size() && t >= l.events.get(l.ev).t()) {
			BbMap.Event e = l.events.get(l.ev++);
			if (e.type() == BbMap.Event.REPEAT) java.util.Arrays.fill(l.tickHit, false); // ticks come back for the next pass
			boolean ok = onBall(l);
			if (ok) {
				l.parts++;
				if (e.type() == BbMap.Event.TICK) {
					l.tickHit[e.tick()] = true;
					mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.8f, 0.35f));
				} else {
					mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), 1.5f, 0.55f));
				}
			} else if (e.type() != BbMap.Event.END) {
				popups.add(new Popup(l.ball, "✖", 0xFF9EF0, System.nanoTime()));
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
		Minecraft mc = Minecraft.getInstance();
		l.judged = true;
		l.judgedAt = System.nanoTime();
		int comboBefore = tally.combo;
		tally.add(res);
		while (nextJudge < notes.size() && notes.get(nextJudge).judged) nextJudge++;
		if (listener != null) listener.onJudge(l.index, res);
		if (res == Scoring.MISS) {
			l.missed = true;
			if (comboBefore >= 5) mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_BASEDRUM.value(), 0.6f, 0.9f));
			popups.add(new Popup(at, "✖", 0xFF4D4D, System.nanoTime()));
			return;
		}
		int base = Scoring.base(res);
		popups.add(new Popup(at, String.valueOf(base), res == 0 ? 0x7FDCFF : res == 1 ? 0x8CFF5C : 0xFFD23F, System.nanoTime()));
		BlockState state = NoteRenderer.BLOCKS[l.color];
		mc.getSoundManager().play(SimpleSoundInstance.forUI(state.getSoundType().getBreakSound(), 1.0f, 0.55f));
		mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_HAT.value(), res == 0 ? 1.4f : 1.1f, 0.7f));
		burst(at, state);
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
				updateSlider(l, t);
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
		if (next.isSlider() && next.headDone) { // on a slider: stay exactly on the ball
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
		if (next.spawned && !next.headDone && t >= next.note.t() - 0.004) tryHit(t);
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
		double t = songTime();
		long now = System.nanoTime();

		RenderSystem.clear(GL11.GL_DEPTH_BUFFER_BIT, Minecraft.ON_OSX); // notes always on top of terrain
		MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
		PoseStack ps = new PoseStack();
		for (int i = Math.max(0, nextJudge - 8); i < nextSpawn; i++) {
			Live l = notes.get(i);
			float missFade = 1;
			if (l.judged) {
				if (!l.missed) continue;
				missFade = 1 - (now - l.judgedAt) / 0.25e9f;
				if (missFade <= 0) continue;
			}
			if (l.isSlider() && !l.judged) {
				NoteRenderer.drawSlider(ps, buffers, cam, anchor, baseYaw, l.note.slider(), l.cum, l.note.t(), t, approach, l.color,
					l.tickHit, l.tracking, l.headDone, 1f);
				if (l.headDone) continue; // the head is gone once hit (or missed)
			}
			NoteRenderer.drawNote(ps, buffers, cam, l.pos, baseYaw + l.note.yaw(), l.note.pitch(), l.color, l.number,
				(l.note.t() - t) / approach, l.missed, missFade, l.shake, 1f);
		}
		popups.removeIf(p -> now - p.born > 0.6e9);
		for (Popup p : popups) {
			float age = (now - p.born) / 1e9f;
			Vec3 pos = p.pos.add(cam.getPosition().subtract(p.pos).normalize().scale(NoteRenderer.SIZE)).add(0, age * 1.2, 0);
			int alpha = (int) (255 * Mth.clamp(1 - (age - 0.35f) / 0.25f, 0.05f, 1f));
			NoteRenderer.drawText(ps, buffers, cam, pos, p.text, (alpha << 24) | p.color, 0.05f * (1 + Math.max(0, 0.15f - age) * 4), Font.DisplayMode.NORMAL);
		}
		NoteRenderer.flushLitFromCamera(buffers, cam);
	}

	// ------------------------------------------------------------------ HUD

	void renderHud(GuiGraphics g) {
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		int w = g.guiWidth(), h = g.guiHeight();

		if (finished) {
			float age = (System.nanoTime() - finishedAt) / 1e9f;
			if (age > 10) {
				current = null;
				return;
			}
			g.fill(w / 2 - 110, h / 2 - 70, w / 2 + 110, h / 2 + 62, 0xB0000000);
			g.pose().pushPose();
			g.pose().translate(w / 2f, h / 2f - 58, 0);
			g.pose().scale(4, 4, 1);
			g.drawCenteredString(font, tally.rank(), 0, 0, 0xFFFFD23F);
			g.pose().popPose();
			String[] lines = {
				String.format("Score  %,d", tally.score), String.format("Accuracy  %.2f%%", tally.accuracy() * 100), "Max combo  " + tally.maxCombo + "x",
				"300: " + tally.counts[0] + "   100: " + tally.counts[1] + "   50: " + tally.counts[2] + "   miss: " + tally.counts[3],
				duel ? "" : "R = play again"};
			for (int i = 0; i < lines.length; i++) g.drawCenteredString(font, lines[i], w / 2, h / 2 - 12 + i * 13, i == 4 ? 0xFFAAAAAA : 0xFFFFFFFF);
			return;
		}

		double t = songTime();
		g.fill(0, 0, (int) (w * Mth.clamp(t / player.duration, 0, 1)), 3, 0xFF7DFF5C);
		String sc = String.format("%08d", tally.score);
		g.pose().pushPose();
		g.pose().translate(w - 6 - font.width(sc) * 2, 8, 0);
		g.pose().scale(2, 2, 1);
		g.drawString(font, sc, 0, 0, 0xFFFFFFFF, true);
		g.pose().popPose();
		String acc = String.format("%.2f%%", tally.accuracy() * 100);
		g.drawString(font, acc, w - 6 - font.width(acc), 28, 0xFFDDDDDD, true);
		String cb = tally.combo + "x";
		g.pose().pushPose();
		g.pose().translate(8, h - 34, 0);
		g.pose().scale(3, 3, 1);
		g.drawString(font, cb, 0, 0, 0xFFFFFFFF, true);
		g.pose().popPose();

		if (auto && bot == null) g.drawCenteredString(font, "AUTOPLAY", w / 2, duel ? 30 : 8, 0xFFFFD23F);
		if (t < 0) {
			g.pose().pushPose();
			g.pose().translate(w / 2f, h / 2f - 40, 0);
			g.pose().scale(3, 3, 1);
			g.drawCenteredString(font, String.valueOf((int) Math.ceil(-t)), 0, 0, 0xFFFFFFFF);
			g.pose().popPose();
		}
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
				g.fill(mx - 6, my - 6, mx + 6, my + 6, 0xFF000000);
				g.fill(mx - 5, my - 5, mx + 5, my + 5, 0xFF000000 | NoteRenderer.COLORS[next.color]);
				g.drawCenteredString(font, "!", mx, my - 4, 0xFFFFFFFF);
			}
		}
	}
}
