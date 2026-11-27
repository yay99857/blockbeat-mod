package dev.blockbeat.map;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Converts osu! beatmap archives (.osz) into BlockBeat packages (.bbmap),
 * matching the coordinate projection and slider rules of scripts/osu2bbmap.js.
 */
public final class OszConverter {
	private static final double DEG_PER_PX = (0.75 / 256.0) * (180.0 / Math.PI);
	private static final double PITCH0 = -11.46;
	private static final int MAX_AUDIO_BYTES = 80 << 20;

	public record Result(BbMap map, byte[] audioBytes) {}

	private OszConverter() {}

	public static BbMap convertToBbMap(Path oszFile, Path outBbMap, String idOverride, double durationHint) throws IOException {
		Result res = convert(oszFile, idOverride, durationHint);
		Files.createDirectories(outBbMap.toAbsolutePath().getParent());
		Path tmp = outBbMap.resolveSibling(outBbMap.getFileName() + ".part");
		try {
			res.map().write(tmp, res.audioBytes());
			BbMap validated = BbMap.read(tmp);
			Files.move(tmp, outBbMap, StandardCopyOption.REPLACE_EXISTING);
			return validated;
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	public static Result convert(Path oszFile, String idOverride, double durationHint) throws IOException {
		try (ZipFile zf = new ZipFile(oszFile.toFile())) {
			List<ZipEntry> osuEntries = new ArrayList<>();
			Map<String, ZipEntry> byNorm = new HashMap<>();
			var en = zf.entries();
			while (en.hasMoreElements()) {
				ZipEntry ze = en.nextElement();
				if (ze.isDirectory()) continue;
				String norm = normalizeEntryName(ze.getName());
				byNorm.put(norm, ze);
				if (norm.endsWith(".osu")) osuEntries.add(ze);
			}
			if (osuEntries.isEmpty()) throw new IOException("No .osu files inside " + oszFile.getFileName());

			List<ParsedOsu> maps = new ArrayList<>();
			for (ZipEntry ze : osuEntries) {
				try (InputStream in = zf.getInputStream(ze)) {
					String txt = new String(in.readNBytes(8 << 20), StandardCharsets.UTF_8);
					ParsedOsu parsed = parseOsu(txt);
					String mode = parsed.general.getOrDefault("Mode", "0").trim();
					if ((mode.isEmpty() || "0".equals(mode)) && !parsed.objects.isEmpty()) {
						maps.add(parsed);
					}
				}
			}
			if (maps.isEmpty()) throw new IOException("No osu!standard difficulties in " + oszFile.getFileName());
			maps.sort(Comparator.comparingInt(m -> m.objects.size()));

			// Locate audio entry
			String wantAudio = maps.get(0).general.getOrDefault("AudioFilename", "");
			ZipEntry audioEntry = findAudioEntry(byNorm, wantAudio);
			if (audioEntry == null) throw new IOException("Audio \"" + wantAudio + "\" not found in " + oszFile.getFileName());
			if (audioEntry.getSize() > MAX_AUDIO_BYTES) throw new IOException("Audio too large");

			byte[] audioBytes;
			try (InputStream in = zf.getInputStream(audioEntry)) {
				audioBytes = in.readNBytes(MAX_AUDIO_BYTES + 1);
			}
			if (audioBytes.length == 0) throw new IOException("Empty audio in " + oszFile.getFileName());
			if (audioBytes.length > MAX_AUDIO_BYTES) throw new IOException("Audio too large");

			String ext = detectAudioExt(audioBytes, audioEntry.getName());
			String sha = BbMap.sha256(audioBytes);

			List<BbMap.Diff> diffs = new ArrayList<>();
			Set<String> usedIds = new HashSet<>();
			double maxNoteEnd = 0;
			for (ParsedOsu m : maps) {
				BbMap.Diff d = convertDifficulty(m);
				if (d.notes().isEmpty()) continue;
				String did = d.id();
				int n = 2;
				while (usedIds.contains(did)) {
					did = d.id().substring(0, Math.min(d.id().length(), 28)) + "-" + (n++);
				}
				usedIds.add(did);
				if (!did.equals(d.id())) d = new BbMap.Diff(did, d.name(), d.approach(), d.notes());
				diffs.add(d);
				maxNoteEnd = Math.max(maxNoteEnd, d.notes().get(d.notes().size() - 1).end());
			}
			if (diffs.isEmpty()) throw new IOException("No playable notes in " + oszFile.getFileName());

			ParsedOsu m0 = maps.get(0);
			String id = (idOverride != null && !idOverride.isBlank()) ? idOverride : deriveMapId(m0, sha, diffs);
			String title = str(m0.meta, "Title", "Untitled");
			String artist = str(m0.meta, "Artist", "?");
			String mapper = str(m0.meta, "Creator", "?");
			double previewSec = Math.max(0.0, parseDouble(m0.general.get("PreviewTime"), 0.0) / 1000.0);
			double duration = Math.max(durationHint, maxNoteEnd > 0 ? maxNoteEnd + 3.0 : 0.0);

			BbMap bb = new BbMap(id, title, artist, mapper, "audio." + ext, sha, duration, previewSec, 0, List.copyOf(diffs));
			return new Result(bb, audioBytes);
		}
	}

	private static String deriveMapId(ParsedOsu m0, String sha, List<BbMap.Diff> diffs) {
		String setRaw = m0.meta.getOrDefault("BeatmapSetID", "").trim();
		if (setRaw.matches("[0-9]{1,12}")) {
			long val = Long.parseLong(setRaw);
			if (val > 0) return "osu-" + val;
		}
		StringBuilder sb = new StringBuilder(sha);
		for (BbMap.Diff d : diffs) sb.append(d.id());
		String h = BbMap.sha256(sb.toString().getBytes(StandardCharsets.UTF_8));
		return "osz-" + h.substring(0, 10);
	}

	private static String normalizeEntryName(String name) {
		return name.replace('\\', '/').toLowerCase(Locale.ROOT);
	}

	private static ZipEntry findAudioEntry(Map<String, ZipEntry> byNorm, String audioFilename) {
		if (audioFilename != null && !audioFilename.isBlank()) {
			String target = normalizeEntryName(audioFilename.trim());
			ZipEntry exact = byNorm.get(target);
			if (exact != null) return exact;
			for (var e : byNorm.entrySet()) {
				if (e.getKey().endsWith("/" + target)) return e.getValue();
			}
		}
		for (var e : byNorm.entrySet()) {
			if (e.getKey().endsWith(".mp3") || e.getKey().endsWith(".ogg")) return e.getValue();
		}
		return null;
	}

	private static String detectAudioExt(byte[] b, String name) {
		if (b.length >= 4 && b[0] == 'O' && b[1] == 'g' && b[2] == 'g' && b[3] == 'S') return "ogg";
		if (b.length >= 3 && b[0] == 'I' && b[1] == 'D' && b[2] == '3') return "mp3";
		int lim = Math.min(b.length - 1, 4096);
		for (int i = 0; i < lim; i++) {
			if ((b[i] & 0xFF) == 0xFF && (b[i + 1] & 0xE0) == 0xE0) return "mp3";
		}
		return name.toLowerCase(Locale.ROOT).endsWith(".ogg") ? "ogg" : "mp3";
	}

	// ------------------------------------------------------------------ .osu parser

	private record Pt(double x, double y) {}
	private record TimingPoint(double t, double bl, boolean unin) {}

	private static final class HitObj {
		final double x, y, t;
		final boolean nc;
		final int kind; // 0 = circle, 1 = slider, 2 = spinner
		String curve = "L";
		List<Pt> pts = List.of();
		int slides = 1;
		double length;

		HitObj(double x, double y, double t, boolean nc, int kind) {
			this.x = x;
			this.y = y;
			this.t = t;
			this.nc = nc;
			this.kind = kind;
		}
	}

	private static final class ParsedOsu {
		final Map<String, String> general = new HashMap<>();
		final Map<String, String> meta = new HashMap<>();
		final Map<String, String> diff = new HashMap<>();
		final List<TimingPoint> timing = new ArrayList<>();
		final List<HitObj> objects = new ArrayList<>();
	}

	private static ParsedOsu parseOsu(String raw) {
		if (!raw.isEmpty() && raw.charAt(0) == '\uFEFF') raw = raw.substring(1);
		ParsedOsu out = new ParsedOsu();
		String sec = "";
		for (String line : raw.split("\\r?\\n")) {
			String trimmed = line.trim();
			if (trimmed.isEmpty() || trimmed.startsWith("//")) continue;
			if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
				sec = trimmed.substring(1, trimmed.length() - 1);
				continue;
			}
			switch (sec) {
				case "General" -> putKv(out.general, line);
				case "Metadata" -> putKv(out.meta, line);
				case "Difficulty" -> putKv(out.diff, line);
				case "TimingPoints" -> {
					String[] p = line.split(",");
					if (p.length >= 2) {
						double t = parseDouble(p[0], Double.NaN);
						double bl = parseDouble(p[1], Double.NaN);
						boolean unin = p.length < 7 || "1".equals(p[6].trim());
						if (Double.isFinite(t) && Double.isFinite(bl)) out.timing.add(new TimingPoint(t, bl, unin));
					}
				}
				case "HitObjects" -> {
					String[] p = line.split(",");
					if (p.length >= 4) {
						double x = parseDouble(p[0], Double.NaN);
						double y = parseDouble(p[1], Double.NaN);
						double t = parseDouble(p[2], Double.NaN);
						int type = (int) parseDouble(p[3], -1);
						if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(t) || type < 0) continue;
						boolean nc = (type & 4) != 0;
						if ((type & 1) != 0) {
							out.objects.add(new HitObj(x, y, t, nc, 0));
						} else if ((type & 2) != 0) {
							HitObj o = new HitObj(x, y, t, nc, 1);
							String[] cp = (p.length > 5 ? p[5] : "L").split("\\|");
							o.curve = cp.length > 0 ? cp[0].trim() : "L";
							List<Pt> pts = new ArrayList<>();
							pts.add(new Pt(x, y));
							for (int i = 1; i < cp.length; i++) {
								String[] ab = cp[i].split(":");
								if (ab.length >= 2) {
									double px = parseDouble(ab[0], x), py = parseDouble(ab[1], y);
									if (Double.isFinite(px) && Double.isFinite(py)) pts.add(new Pt(px, py));
								}
							}
							o.pts = pts;
							o.slides = Math.max(1, Math.min(64, (int) parseDouble(p.length > 6 ? p[6] : "1", 1)));
							o.length = Math.max(0.0, parseDouble(p.length > 7 ? p[7] : "0", 0));
							out.objects.add(o);
						} else if ((type & 8) != 0) {
							out.objects.add(new HitObj(x, y, t, nc, 2));
						}
					}
				}
				default -> {}
			}
		}
		out.timing.sort(Comparator.comparingDouble(a -> a.t));
		out.objects.sort(Comparator.comparingDouble(a -> a.t));
		return out;
	}

	private static void putKv(Map<String, String> map, String line) {
		int idx = line.indexOf(':');
		if (idx > 0) map.put(line.substring(0, idx).trim(), line.substring(idx + 1).trim());
	}

	// ------------------------------------------------------------------ curves (osu! pixels)

	private record PolyPath(List<Pt> pts, double[] cum, double len) {}

	private static double polyLen(List<Pt> p) {
		double s = 0;
		for (int i = 1; i < p.size(); i++) s += Math.hypot(p.get(i).x - p.get(i - 1).x, p.get(i).y - p.get(i - 1).y);
		return s;
	}

	private static void bezier(List<Pt> p, List<Pt> out) {
		int n = (int) clamp(Math.ceil(polyLen(p) / 3.0), 2, 400);
		int m = p.size();
		double[] qx = new double[m], qy = new double[m];
		for (int i = 0; i <= n; i++) {
			double t = i / (double) n;
			for (int j = 0; j < m; j++) {
				qx[j] = p.get(j).x;
				qy[j] = p.get(j).y;
			}
			for (int k = m - 1; k > 0; k--) {
				for (int j = 0; j < k; j++) {
					qx[j] += (qx[j + 1] - qx[j]) * t;
					qy[j] += (qy[j + 1] - qy[j]) * t;
				}
			}
			out.add(new Pt(qx[0], qy[0]));
		}
	}

	private static void arc(Pt a, Pt b, Pt c, List<Pt> out) {
		double d = 2.0 * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y));
		if (Math.abs(d) < 1e-2) {
			bezier(List.of(a, b, c), out);
			return;
		}
		double aa = a.x * a.x + a.y * a.y, bb = b.x * b.x + b.y * b.y, cc = c.x * c.x + c.y * c.y;
		double ux = (aa * (b.y - c.y) + bb * (c.y - a.y) + cc * (a.y - b.y)) / d;
		double uy = (aa * (c.x - b.x) + bb * (a.x - c.x) + cc * (b.x - a.x)) / d;
		double r = Math.hypot(a.x - ux, a.y - uy);
		double tau = Math.PI * 2.0;
		double t0 = Math.atan2(a.y - uy, a.x - ux);
		double t1 = Math.atan2(b.y - uy, b.x - ux);
		double t2 = Math.atan2(c.y - uy, c.x - ux);
		double d1 = normAng(t1 - t0, tau), d2 = normAng(t2 - t0, tau);
		double span = d1 < d2 ? d2 : -normAng(t0 - t2, tau);
		int n = (int) clamp(Math.ceil(Math.abs(span) * r / 3.0), 2, 400);
		for (int i = 0; i <= n; i++) {
			double th = t0 + span * i / n;
			out.add(new Pt(ux + Math.cos(th) * r, uy + Math.sin(th) * r));
		}
	}

	private static double normAng(double v, double tau) {
		double r = v % tau;
		return r < 0 ? r + tau : r;
	}

	private static void catmull(List<Pt> p, List<Pt> out) {
		for (int i = 0; i < p.size() - 1; i++) {
			Pt p0 = i > 0 ? p.get(i - 1) : p.get(i);
			Pt p1 = p.get(i);
			Pt p2 = p.get(i + 1);
			Pt p3 = i + 2 < p.size() ? p.get(i + 2) : p2;
			for (int s = 0; s <= 20; s++) {
				double t = s / 20.0, t2 = t * t, t3 = t2 * t;
				double x = 0.5 * (2 * p1.x + (-p0.x + p2.x) * t + (2 * p0.x - 5 * p1.x + 4 * p2.x - p3.x) * t2 + (-p0.x + 3 * p1.x - 3 * p2.x + p3.x) * t3);
				double y = 0.5 * (2 * p1.y + (-p0.y + p2.y) * t + (2 * p0.y - 5 * p1.y + 4 * p2.y - p3.y) * t2 + (-p0.y + 3 * p1.y - 3 * p2.y + p3.y) * t3);
				out.add(new Pt(x, y));
			}
		}
	}

	private static PolyPath buildPath(HitObj o) {
		List<Pt> p = o.pts;
		List<Pt> raw = new ArrayList<>();
		if (p.size() < 2) {
			Pt p0 = p.isEmpty() ? new Pt(o.x, o.y) : p.get(0);
			raw.add(p0);
			raw.add(p0);
		} else if ("L".equals(o.curve) || p.size() == 2) {
			raw.addAll(p);
		} else if ("P".equals(o.curve) && p.size() == 3) {
			arc(p.get(0), p.get(1), p.get(2), raw);
		} else if ("C".equals(o.curve)) {
			catmull(p, raw);
		} else {
			List<Pt> seg = new ArrayList<>();
			seg.add(p.get(0));
			for (int i = 1; i < p.size(); i++) {
				seg.add(p.get(i));
				boolean red = i < p.size() - 1 && p.get(i).x == p.get(i + 1).x && p.get(i).y == p.get(i + 1).y;
				if (red || i == p.size() - 1) {
					if (seg.size() > 1) bezier(seg, raw);
					seg.clear();
					seg.add(p.get(i));
					if (red) i++;
				}
			}
		}
		if (raw.isEmpty()) {
			raw.add(new Pt(o.x, o.y));
			raw.add(new Pt(o.x, o.y));
		}

		List<Pt> pts = new ArrayList<>();
		pts.add(raw.get(0));
		List<Double> cumList = new ArrayList<>();
		cumList.add(0.0);
		double len = 0;
		for (int i = 1; i < raw.size(); i++) {
			Pt a = pts.get(pts.size() - 1), b = raw.get(i);
			double d = Math.hypot(b.x - a.x, b.y - a.y);
			if (d < 1e-6) continue;
			if (o.length > 0 && len + d >= o.length) {
				double f = (o.length - len) / d;
				pts.add(new Pt(a.x + (b.x - a.x) * f, a.y + (b.y - a.y) * f));
				len = o.length;
				cumList.add(len);
				break;
			}
			pts.add(b);
			len += d;
			cumList.add(len);
		}
		if (o.length > len && pts.size() >= 2) {
			Pt a = pts.get(pts.size() - 2), b = pts.get(pts.size() - 1);
			double d = Math.hypot(b.x - a.x, b.y - a.y);
			if (d < 1e-6) d = 1.0;
			double e = o.length - len;
			pts.add(new Pt(b.x + (b.x - a.x) / d * e, b.y + (b.y - a.y) / d * e));
			len = o.length;
			cumList.add(len);
		}
		double[] cum = new double[cumList.size()];
		for (int i = 0; i < cum.length; i++) cum[i] = cumList.get(i);
		return new PolyPath(pts, cum, len);
	}

	private static Pt pathAt(PolyPath path, double f) {
		double s = f * path.len;
		double[] c = path.cum;
		int lo = 0, hi = c.length - 1;
		if (hi <= 0) return path.pts.get(0);
		while (hi - lo > 1) {
			int m = (lo + hi) >> 1;
			if (c[m] <= s) lo = m;
			else hi = m;
		}
		Pt a = path.pts.get(lo), b = path.pts.get(hi);
		double span = c[hi] - c[lo];
		double k = span <= 0 ? 0 : clamp((s - c[lo]) / span, 0, 1);
		return new Pt(a.x + (b.x - a.x) * k, a.y + (b.y - a.y) * k);
	}

	private static double[] timingAt(List<TimingPoint> timing, double t) {
		double bl = 500.0, sv = 1.0;
		for (TimingPoint p : timing) {
			if (p.unin) {
				bl = p.bl > 0 ? p.bl : 500.0;
				break;
			}
		}
		for (TimingPoint p : timing) {
			if (p.t > t + 1.0) break;
			if (p.unin) {
				if (p.bl > 0) bl = p.bl;
				sv = 1.0;
			} else if (p.bl < 0) {
				sv = clamp(-100.0 / p.bl, 0.1, 10.0);
			}
		}
		return new double[]{bl, sv};
	}

	// ------------------------------------------------------------------ difficulty conversion

	private static final class WorkObj {
		double t, x, y, end;
		boolean nc;
		int stack;
		PolyPath path;
		int slides;
		double slideTotalDur;
		float[] ticks;
	}

	private static BbMap.Diff convertDifficulty(ParsedOsu osu) {
		double cs = parseDouble(osu.diff.get("CircleSize"), 4.0);
		double od = parseDouble(osu.diff.get("OverallDifficulty"), 5.0);
		double ar = parseDouble(osu.diff.get("ApproachRate"), od);
		double sm = Math.max(0.1, parseDouble(osu.diff.get("SliderMultiplier"), 1.4));
		double tr = Math.max(0.25, parseDouble(osu.diff.get("SliderTickRate"), 1.0));
		double sl = clamp(parseDouble(osu.general.get("StackLeniency"), 0.7), 0.0, 1.0);

		double preempt = clamp((ar < 5 ? 1200.0 + 600.0 * (5.0 - ar) / 5.0 : 1200.0 - 750.0 * (ar - 5.0) / 5.0) / 1000.0, 0.3, 3.0);
		double rPx = 54.4 - 4.48 * cs;

		List<WorkObj> objs = new ArrayList<>();
		double lastT = 0.0;
		for (HitObj o : osu.objects) {
			if (o.kind == 2) continue; // spinners ignored
			WorkObj n = new WorkObj();
			n.t = Math.max(lastT, Math.max(0.0, o.t / 1000.0));
			lastT = n.t;
			n.x = o.x;
			n.y = o.y;
			n.nc = o.nc || objs.isEmpty();
			n.end = n.t;
			if (o.kind == 1) {
				PolyPath p = buildPath(o);
				double[] bsv = timingAt(osu.timing, o.t);
				double bl = bsv[0], sv = bsv[1];
				if (p.len > 1.0 && p.pts.size() >= 2) {
					double slideDur = Math.max(0.05, p.len / (sm * 100.0 * sv) * bl / 1000.0);
					double totalDur = clamp(slideDur * o.slides, 0.05, 119.0);
					double pxPerSec = p.len / slideDur;
					double tickDist = sm * 100.0 * sv / tr;
					List<Float> tList = new ArrayList<>();
					if (tickDist > 1.0) {
						for (double dd = tickDist; dd < p.len - pxPerSec * 0.01 && tList.size() < 32; dd += tickDist) {
							tList.add((float) clamp(dd / p.len, 0.0, 1.0));
						}
					}
					float[] ticks = new float[tList.size()];
					for (int i = 0; i < ticks.length; i++) ticks[i] = tList.get(i);
					Arrays.sort(ticks);
					n.path = p;
					n.slides = o.slides;
					n.slideTotalDur = totalDur;
					n.ticks = ticks;
					n.end = n.t + totalDur;
				}
			}
			objs.add(n);
		}

		for (int i = 1; i < objs.size(); i++) {
			WorkObj a = objs.get(i - 1), b = objs.get(i);
			if (Math.hypot(a.x - b.x, a.y - b.y) < 3.0 && b.t - a.end < preempt * sl) {
				b.stack = a.stack + 1;
			}
		}

		List<BbMap.Note> notes = new ArrayList<>(objs.size());
		for (WorkObj n : objs) {
			double off = n.stack * rPx * 0.1;
			double x = n.x - off, y = n.y - off;
			float yaw = (float) round2(toYaw(x));
			float pitch = (float) round2(toPitch(y));
			BbMap.Slider slider = null;
			if (n.path != null) {
				int count = (int) clamp(Math.ceil(n.path.len / 4.0), 2, 64);
				float[] ys = new float[count], ps = new float[count];
				for (int i = 0; i < count; i++) {
					Pt q = pathAt(n.path, i / (double) (count - 1));
					ys[i] = (float) round2(toYaw(q.x - off));
					ps[i] = (float) round2(toPitch(q.y - off));
				}
				ys[0] = yaw;
				ps[0] = pitch;
				slider = new BbMap.Slider(ys, ps, n.slides, Math.round(n.slideTotalDur * 1000.0) / 1000.0, n.ticks);
			}
			notes.add(new BbMap.Note(Math.round(n.t * 1000.0) / 1000.0, yaw, pitch, n.nc, slider));
		}

		String name = str(osu.meta, "Version", "osu!");
		String norm = Normalizer.normalize(name, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
			.replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
		if (norm.length() > 32) norm = norm.substring(0, 32).replaceAll("-$", "");
		String id = norm.isEmpty() ? "diff" : norm;
		return new BbMap.Diff(id, name, Math.round(preempt * 1000.0) / 1000.0, List.copyOf(notes));
	}

	private static double toYaw(double x) {
		return clamp((x - 256.0) * DEG_PER_PX, -90.0, 90.0);
	}

	private static double toPitch(double y) {
		return clamp(PITCH0 + (y - 192.0) * DEG_PER_PX, -60.0, 60.0);
	}

	private static double clamp(double v, double lo, double hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	private static double round2(double v) {
		return Math.round(v * 100.0) / 100.0;
	}

	private static double parseDouble(String raw, double def) {
		if (raw == null || raw.isBlank()) return def;
		try {
			double v = Double.parseDouble(raw.trim());
			return Double.isFinite(v) ? v : def;
		} catch (NumberFormatException e) {
			return def;
		}
	}

	private static String str(Map<String, String> m, String k, String def) {
		String v = m.get(k);
		return v != null && !v.isBlank() ? v : def;
	}
}
