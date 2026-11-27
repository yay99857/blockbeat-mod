package dev.blockbeat;

import dev.blockbeat.map.BbMap;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.TreeSet;

/**
 * Mock beatmap: detects onsets (energy flux with pre-emphasis + adaptive threshold) and lays the
 * notes out on a flowing path in front of the player.
 */
public final class BeatmapGenerator {
	private BeatmapGenerator() {}

	public enum Difficulty {
		EASY(0.55, 1.25, 0.45, 6),
		NORMAL(0.36, 1.00, 0.62, 8),
		HARD(0.24, 0.78, 0.80, 10);

		/** minimum gap between notes (s), approach time (s), angular spacing (rad per s), notes per combo */
		public final double minGap, approach, spacing;
		public final int comboLength;

		Difficulty(double minGap, double approach, double spacing, int comboLength) {
			this.minGap = minGap;
			this.approach = approach;
			this.spacing = spacing;
			this.comboLength = comboLength;
		}
	}

	/** Builds a full .bbmap (easy/normal/hard) for a raw song. */
	public static BbMap buildMap(String id, String title, String artist, AudioData audio, String audioFile, String audioSha256) {
		List<BbMap.Diff> diffs = new ArrayList<>();
		for (Difficulty d : Difficulty.values()) {
			String did = d.name().toLowerCase(java.util.Locale.ROOT);
			diffs.add(new BbMap.Diff(did, Character.toUpperCase(did.charAt(0)) + did.substring(1), d.approach, generate(audio, d)));
		}
		return new BbMap(id, title, artist, "BlockBeat auto", audioFile, audioSha256, audio.duration(), audio.duration() * 0.3, 0, diffs);
	}

	public static List<BbMap.Note> generate(AudioData audio, Difficulty d) {
		List<Double> times = detectOnsets(audio, d.minGap);
		if (times.size() < 30) { // fallback: 120 BPM grid
			times = new ArrayList<>();
			double step = d == Difficulty.HARD ? 0.25 : 0.5;
			for (double t = 2; t < audio.duration() - 1; t += step) times.add(t);
		}
		Random r = new Random(4242);
		List<BbMap.Note> out = new ArrayList<>();
		double yaw = 0, pitch = 0.12, dir = r.nextDouble() * Math.PI * 2, prevT = -10;
		int combo = 0;
		final double YMAX = 0.95, PMIN = -0.14, PMAX = 0.55;
		for (double t : times) {
			double gap = t - prevT;
			boolean nc = out.isEmpty() || combo >= d.comboLength || gap > 1.6;
			if (nc) combo = 0;
			combo++;
			if (!out.isEmpty()) {
				double dist = clamp(gap * d.spacing, 0.13, 0.6);
				dir += (r.nextDouble() - 0.5) * 2.2;
				double ny = yaw + Math.cos(dir) * dist, np = pitch + Math.sin(dir) * dist * 0.75;
				if (ny > YMAX || ny < -YMAX) { dir = Math.PI - dir; ny = clamp(ny, -YMAX, YMAX); }
				if (np > PMAX || np < PMIN) { dir = -dir; np = clamp(np, PMIN, PMAX); }
				yaw = ny;
				pitch = np;
			}
			out.add(new BbMap.Note(t, (float) Math.toDegrees(yaw), (float) -Math.toDegrees(pitch), nc));
			prevT = t;
		}
		return out;
	}

	static List<Double> detectOnsets(AudioData a, double minGap) {
		short[] s = a.samples();
		int ch = a.channels(), hop = 512;
		int frames = s.length / ch, n = frames / hop;
		float[] env = new float[n];
		float prev = 0;
		for (int i = 0; i < n; i++) {
			double sum = 0;
			for (int j = 0; j < hop; j++) {
				int f = (i * hop + j) * ch;
				float x = 0;
				for (int c = 0; c < ch; c++) x += s[f + c];
				x /= ch * 32768f;
				float y = x - 0.97f * prev; // pre-emphasis: favours percussive transients
				prev = x;
				sum += y * y;
			}
			env[i] = (float) Math.log1p(200 * Math.sqrt(sum / hop));
		}
		float[] flux = new float[n];
		double globalMean = 0;
		for (int i = 1; i < n; i++) {
			flux[i] = Math.max(0, env[i] - env[i - 1]);
			globalMean += flux[i];
		}
		globalMean /= Math.max(1, n);

		record Peak(double t, float s) {}
		List<Peak> peaks = new ArrayList<>();
		int w = 32;
		for (int i = 4; i < n - 4; i++) {
			float f = flux[i];
			boolean max = true;
			for (int k = -4; k <= 4 && max; k++) if (k != 0 && flux[i + k] > f) max = false;
			if (!max) continue;
			int lo = Math.max(0, i - w), hi = Math.min(n, i + w);
			double m = 0;
			for (int k = lo; k < hi; k++) m += flux[k];
			m /= hi - lo;
			if (f > m * 1.5 + globalMean * 0.4) peaks.add(new Peak(i * hop / (double) a.sampleRate(), f));
		}
		peaks.sort((p, q) -> Float.compare(q.s, p.s)); // strongest first
		TreeSet<Double> accepted = new TreeSet<>();
		for (Peak p : peaks) {
			if (p.t < 1.2) continue;
			Double lo = accepted.floor(p.t), hi = accepted.ceiling(p.t);
			if ((lo == null || p.t - lo >= minGap) && (hi == null || hi - p.t >= minGap)) accepted.add(p.t);
		}
		return new ArrayList<>(accepted);
	}

	private static double clamp(double v, double lo, double hi) {
		return Math.max(lo, Math.min(hi, v));
	}
}
