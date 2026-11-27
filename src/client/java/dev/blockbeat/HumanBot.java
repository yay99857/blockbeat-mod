package dev.blockbeat;

import dev.blockbeat.map.BbMap;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

import java.util.Random;

/**
 * Dev-only autoplay that plays like a person (for trailers and tests): reaction time, a mouse that accelerates,
 * overshoots and settles, hand tremor, clicks spread around the beat, the odd missed note and dropped slider.
 * Enabled with -Dblockbeat.human=good|average (together with autoplay).
 */
final class HumanBot {
	record Profile(double clickBias, double clickSd, double reaction, double missChance, double breakChance, double hz, double tremor) {}

	static final Profile GOOD = new Profile(0.004, 0.016, 0.11, 0.012, 0.03, 6.5, 0.12);
	static final Profile AVERAGE = new Profile(-0.006, 0.027, 0.15, 0.035, 0.08, 5.0, 0.22);

	static HumanBot fromSystemProperty() {
		String p = System.getProperty("blockbeat.human");
		if (p == null) return null;
		return new HumanBot(p.equalsIgnoreCase("average") ? AVERAGE : GOOD, p.hashCode() * 31L + System.nanoTime());
	}

	final Profile prof;
	final Random rnd;
	// aim state (degrees, relative to the game's base yaw) and its velocity
	double yaw, pitch, vy, vp;
	boolean init;
	// plan for the note currently being played
	int planned = -1;
	double clickAt, startAt, aimOffYaw, aimOffPitch;
	boolean clicked, dropSlider;
	double dropAt;
	boolean holding;

	HumanBot(Profile prof, long seed) {
		this.prof = prof;
		this.rnd = new Random(seed);
	}

	/** Notes this bot already clicked (hit or not): a person moves on instead of staring at a missed note. */
	private boolean[] done;

	/** The note to play now: the slider being followed, else the first note not clicked yet. */
	private Game.Live pick(Game g, double t) {
		if (done == null) done = new boolean[g.notes.size()];
		for (int i = g.nextJudge; i < g.notes.size(); i++) {
			Game.Live l = g.notes.get(i);
			if (l.judged) continue;
			if (l.isSlider() && l.headDone) {
				if (t < l.note.end()) return l;
				continue;
			}
			if (done[i]) continue;
			return l;
		}
		return null;
	}

	private void plan(Game g, Game.Live l, double t) {
		planned = l.index;
		clicked = false;
		holding = false;
		// reaction counts from when the note shows up; if we were busy with the previous one, go straight away
		double appear = l.note.t() - g.approach;
		startAt = Math.max(t, appear + Math.max(0.05, prof.reaction() + rnd.nextGaussian() * 0.03));
		clickAt = l.note.t() + prof.clickBias() + rnd.nextGaussian() * prof.clickSd();
		// where on the note we aim: usually near the centre, sometimes off it entirely (a miss)
		double r = Game.hitRadius() / NoteRenderer.DIST * Mth.RAD_TO_DEG;
		double spread = rnd.nextDouble() < prof.missChance() ? r * (1.5 + rnd.nextDouble()) : r * 0.35 * Math.abs(rnd.nextGaussian());
		double ang = rnd.nextDouble() * Math.PI * 2;
		aimOffYaw = Math.cos(ang) * spread;
		aimOffPitch = Math.sin(ang) * spread;
		dropSlider = l.isSlider() && rnd.nextDouble() < prof.breakChance();
		dropAt = l.isSlider() ? l.note.t() + l.note.slider().duration() * (0.3 + rnd.nextDouble() * 0.6) : 0;
	}

	void frame(Game g, LocalPlayer p, double t, float dt) {
		if (!init) {
			yaw = Mth.wrapDegrees(p.getYRot() - g.baseYaw);
			pitch = p.getXRot();
			init = true;
		}
		Game.Live l = pick(g, t);
		if (l == null) return;
		if (l.index != planned) plan(g, l, t);

		// target: the note (with this note's personal aim error), or the ball a little behind on a slider
		double ty, tp;
		boolean sliding = l.isSlider() && l.headDone;
		if (sliding) {
			BbMap.Slider s = l.note.slider();
			float[] yp = s.at(s.progressAt(t - l.note.t() - 0.04), l.cum);
			ty = yp[0] + aimOffYaw * 0.5;
			tp = yp[1] + aimOffPitch * 0.5;
			holding = !(dropSlider && t >= dropAt);
		} else if (t >= startAt) {
			ty = l.note.yaw() + aimOffYaw;
			tp = l.note.pitch() + aimOffPitch;
		} else { // still reacting: keep drifting where we were
			ty = yaw;
			tp = pitch;
		}

		// damped spring = a hand: accelerates, slightly overshoots, settles. Stiffer when the note is close.
		double remain = l.note.t() - t;
		double hz = sliding ? prof.hz() * 1.6 : Mth.clamp(prof.hz() * (remain < 0.25 ? 1.5 : 1.0), 3, 12);
		double w = 2 * Math.PI * hz, zeta = 0.72;
		int steps = Math.max(1, (int) Math.ceil(dt / 0.004));
		double h = dt / steps;
		for (int i = 0; i < steps; i++) {
			vy += (w * w * Mth.wrapDegrees((float) (ty - yaw)) - 2 * zeta * w * vy) * h;
			vp += (w * w * (tp - pitch) - 2 * zeta * w * vp) * h;
			yaw += vy * h;
			pitch += vp * h;
		}
		double tremT = t * 9.3;
		double jy = Math.sin(tremT) * prof.tremor() * 0.6 + Math.sin(tremT * 2.7 + 1) * prof.tremor() * 0.4;
		double jp = Math.cos(tremT * 1.3) * prof.tremor() * 0.6 + Math.sin(tremT * 3.1) * prof.tremor() * 0.3;

		float targetYaw = (float) (g.baseYaw + yaw + jy), targetPitch = (float) Mth.clamp(pitch + jp, -90, 90);
		p.turn(Mth.wrapDegrees(targetYaw - p.getYRot()) / 0.15, (targetPitch - p.getXRot()) / 0.15);

		if (!clicked && l.spawned && !l.headDone && !l.judged && t >= clickAt) {
			clicked = true;
			done[l.index] = true;
			holding = l.isSlider();
			g.autoTap();
			g.tryHit(t); // may well miss: the aim decides
			if (l.isSlider() && !l.headDone) holding = true; // missed the head: still try to follow
		}
	}
}
