package dev.blockbeat;

/** Judgement windows and scoring from docs/SPEC.md, shared by client and server. */
public final class Scoring {
	public static final double W300 = 0.060, W100 = 0.120, W50 = 0.170;
	public static final int R300 = 0, R100 = 1, R50 = 2, MISS = 3;

	private Scoring() {}

	public static int judge(double deltaSeconds) {
		double a = Math.abs(deltaSeconds);
		if (a <= W300) return R300;
		if (a <= W100) return R100;
		if (a <= W50) return R50;
		return -1;
	}

	/**
	 * A slider is one judged object: the fraction of its parts you got (head, ticks, repeats, end) decides it,
	 * like osu!stable — all = 300, at least half = 100, any = 50, none = miss.
	 */
	public static int sliderResult(int hit, int total) {
		if (total <= 0) return MISS;
		double r = hit / (double) total;
		return r >= 1 ? R300 : r >= 0.5 ? R100 : r > 0 ? R50 : MISS;
	}

	public static int base(int result) {
		return result == R300 ? 300 : result == R100 ? 100 : result == R50 ? 50 : 0;
	}

	/** Running totals for one player. */
	public static final class Tally {
		public final int[] counts = new int[4];
		public int score, combo, maxCombo;

		public void add(int result) {
			counts[result]++;
			if (result == MISS) {
				combo = 0;
				return;
			}
			combo++;
			maxCombo = Math.max(maxCombo, combo);
			score += (int) Math.round(base(result) * (1 + Math.min(combo, 200) / 25.0));
		}

		public int total() {
			return counts[0] + counts[1] + counts[2] + counts[3];
		}

		public double accuracy() {
			int t = total();
			return t == 0 ? 1 : (300.0 * counts[0] + 100.0 * counts[1] + 50.0 * counts[2]) / (300.0 * t);
		}

		public String rank() {
			double a = accuracy();
			if (a >= 1) return "SS";
			if (a > 0.95 && counts[MISS] == 0) return "S";
			if (a > 0.9) return "A";
			if (a > 0.8) return "B";
			if (a > 0.7) return "C";
			return "D";
		}
	}
}
