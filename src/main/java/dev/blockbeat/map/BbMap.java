package dev.blockbeat.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** A parsed .bbmap package (see docs/SPEC.md §1). Only map.json is held in memory; audio is read on demand. */
public record BbMap(String id, String title, String artist, String mapper, String audioFile, String audioSha256,
					double duration, double previewTime, int offsetMs, List<Diff> difficulties) {

	public record Diff(String id, String name, double approach, List<Note> notes) {}

	/**
	 * @param yaw    degrees, positive = right; @param pitch Minecraft degrees, negative = up; @param nc new combo
	 * @param slider null for a plain note
	 */
	public record Note(double t, float yaw, float pitch, boolean nc, Slider slider) {
		public Note(double t, float yaw, float pitch, boolean nc) {
			this(t, yaw, pitch, nc, null);
		}

		/** When the note is fully over (the end of the slider, or t for a plain note). */
		public double end() {
			return slider == null ? t : t + slider.duration();
		}
	}

	/**
	 * A note you have to follow after hitting it (osu!-style). The path is a polyline in the same yaw/pitch degrees
	 * as notes (first point = the head), already sampled from the original curve.
	 *
	 * @param slides   passes over the path (1 = no repeat, 2 = there and back, ...)
	 * @param duration seconds from the head to the end of the last pass
	 * @param ticks    positions 0..1 along the path where a tick is checked on every pass
	 */
	public record Slider(float[] yaw, float[] pitch, int slides, double duration, float[] ticks) {
		public static final int MAX_POINTS = 256;

		/** Cumulative angular length of the polyline (degrees), cum[0] = 0. */
		public double[] cumulative() {
			double[] c = new double[yaw.length];
			for (int i = 1; i < yaw.length; i++) c[i] = c[i - 1] + Math.hypot(yaw[i] - yaw[i - 1], pitch[i] - pitch[i - 1]);
			return c;
		}

		public double slideDuration() {
			return duration / slides;
		}

		/** Position along the path (0..1) of the ball at {@code dt} seconds after the head. */
		public double progressAt(double dt) {
			double sd = slideDuration();
			double el = Math.max(0, Math.min(dt, duration - 1e-6));
			int k = (int) (el / sd);
			double f = (el - k * sd) / sd;
			return k % 2 == 1 ? 1 - f : f;
		}

		/** Which pass the ball is on at {@code dt} (0-based). */
		public int passAt(double dt) {
			return Math.min(slides - 1, (int) (Math.max(0, dt) / slideDuration()));
		}

		/** Interpolated {yaw, pitch} at fraction {@code f} of the path length. */
		public float[] at(double f, double[] cum) {
			int n = yaw.length;
			if (n == 1) return new float[]{yaw[0], pitch[0]};
			double s = Math.max(0, Math.min(1, f)) * cum[n - 1];
			int i = 1;
			while (i < n - 1 && cum[i] < s) i++;
			double seg = cum[i] - cum[i - 1], k = seg <= 0 ? 0 : (s - cum[i - 1]) / seg;
			return new float[]{(float) (yaw[i - 1] + (yaw[i] - yaw[i - 1]) * k), (float) (pitch[i - 1] + (pitch[i] - pitch[i - 1]) * k)};
		}

		/** Checks in time order: ticks of every pass, each repeat, then the end (36 ms early, like osu!stable). */
		public List<Event> events(double head) {
			List<Event> ev = new ArrayList<>();
			double sd = slideDuration();
			for (int s = 0; s < slides; s++) {
				for (int k = 0; k < ticks.length; k++) {
					double f = s % 2 == 0 ? ticks[k] : 1 - ticks[k];
					ev.add(new Event(head + s * sd + f * sd, Event.TICK, k));
				}
				if (s < slides - 1) ev.add(new Event(head + (s + 1) * sd, Event.REPEAT, -1));
			}
			ev.add(new Event(Math.max(head + duration / 2, head + duration - 0.036), Event.END, -1));
			ev.sort((a, b) -> Double.compare(a.t(), b.t()));
			return ev;
		}
	}

	public record Event(double t, int type, int tick) {
		public static final int TICK = 0, REPEAT = 1, END = 2;
	}

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

	public Diff diff(String idOrName) {
		if (idOrName != null) {
			for (Diff d : difficulties) if (d.id.equalsIgnoreCase(idOrName) || d.name.equalsIgnoreCase(idOrName)) return d;
		}
		return difficulties.get(difficulties.size() > 1 ? difficulties.size() / 2 : 0);
	}

	// ------------------------------------------------------------------ reading

	public static BbMap read(Path zip) throws IOException {
		try (ZipFile zf = new ZipFile(zip.toFile())) {
			ZipEntry e = zf.getEntry("map.json");
			if (e == null) throw new IOException("map.json ausente em " + zip.getFileName());
			try (InputStream in = zf.getInputStream(e)) {
				return parse(new String(in.readNBytes(4 << 20), StandardCharsets.UTF_8));
			}
		}
	}

	/** Whether the package actually contains its audio file (packages can ship without it after a takedown). */
	public static boolean hasAudio(Path zip, BbMap map) {
		try (ZipFile zf = new ZipFile(zip.toFile())) {
			return zf.getEntry(map.audioFile) != null;
		} catch (IOException e) {
			return false;
		}
	}

	/** Returns the audio bytes inside the package, or null if the package ships without audio. */
	public static byte[] readAudio(Path zip, BbMap map) throws IOException {
		try (ZipFile zf = new ZipFile(zip.toFile())) {
			ZipEntry e = zf.getEntry(map.audioFile);
			if (e == null) return null;
			try (InputStream in = zf.getInputStream(e)) {
				return in.readAllBytes();
			}
		}
	}

	public static BbMap parse(String json) throws IOException {
		try {
			JsonObject o = JsonParser.parseString(json).getAsJsonObject();
			if (o.has("format") && o.get("format").getAsInt() != 1) throw new IOException("format não suportado: " + o.get("format"));
			JsonObject audio = o.getAsJsonObject("audio");
			List<Diff> diffs = new ArrayList<>();
			for (JsonElement de : o.getAsJsonArray("difficulties")) {
				JsonObject d = de.getAsJsonObject();
				List<Note> notes = new ArrayList<>();
				double last = -1;
				for (JsonElement ne : d.getAsJsonArray("notes")) {
					JsonObject n = ne.getAsJsonObject();
					double t = n.get("t").getAsDouble();
					if (t < last) throw new IOException("notas fora de ordem em " + str(d, "id", "?"));
					last = t;
					float yaw = clamp(n.get("yaw").getAsFloat(), -90, 90), pitch = clamp(n.get("pitch").getAsFloat(), -60, 60);
					notes.add(new Note(t, yaw, pitch, notes.isEmpty() || (n.has("nc") && n.get("nc").getAsBoolean()),
						n.has("slider") ? parseSlider(n.getAsJsonObject("slider"), yaw, pitch) : null));
				}
				diffs.add(new Diff(str(d, "id", "d" + diffs.size()), str(d, "name", str(d, "id", "?")),
					d.has("approach") ? Math.max(0.3, Math.min(3.0, d.get("approach").getAsDouble())) : 1.0, List.copyOf(notes)));
			}
			if (diffs.isEmpty()) throw new IOException("mapa sem dificuldades");
			return new BbMap(str(o, "id", "local"), str(o, "title", "?"), str(o, "artist", "?"), str(o, "mapper", "?"),
				str(audio, "file", "audio.ogg"), str(audio, "sha256", ""), audio.has("duration") ? audio.get("duration").getAsDouble() : 0,
				audio.has("previewTime") ? audio.get("previewTime").getAsDouble() : 0, o.has("offsetMs") ? o.get("offsetMs").getAsInt() : 0,
				List.copyOf(diffs));
		} catch (IOException e) {
			throw e;
		} catch (RuntimeException e) {
			throw new IOException("map.json inválido: " + e.getMessage(), e);
		}
	}

	static Slider parseSlider(JsonObject o, float headYaw, float headPitch) throws IOException {
		JsonArray path = o.getAsJsonArray("path");
		if (path == null || path.size() < 2) throw new IOException("slider sem caminho");
		int n = Math.min(path.size(), Slider.MAX_POINTS);
		float[] ys = new float[n], ps = new float[n];
		for (int i = 0; i < n; i++) {
			JsonArray p = path.get(i).getAsJsonArray();
			ys[i] = clamp(p.get(0).getAsFloat(), -90, 90);
			ps[i] = clamp(p.get(1).getAsFloat(), -60, 60);
		}
		ys[0] = headYaw; // the path always starts at the head
		ps[0] = headPitch;
		int slides = o.has("slides") ? Math.max(1, Math.min(64, o.get("slides").getAsInt())) : 1;
		double dur = o.get("duration").getAsDouble();
		if (!(dur > 0.02 && dur < 120)) throw new IOException("duração de slider inválida: " + dur);
		float[] ticks = new float[0];
		if (o.has("ticks")) {
			JsonArray ta = o.getAsJsonArray("ticks");
			ticks = new float[Math.min(ta.size(), 64)];
			for (int i = 0; i < ticks.length; i++) ticks[i] = clamp(ta.get(i).getAsFloat(), 0, 1);
			java.util.Arrays.sort(ticks);
		}
		return new Slider(ys, ps, slides, dur, ticks);
	}

	private static String str(JsonObject o, String k, String def) {
		return o != null && o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : def;
	}

	private static float clamp(float v, float lo, float hi) {
		return Math.max(lo, Math.min(hi, v));
	}

	// ------------------------------------------------------------------ writing

	public String toJson() {
		JsonObject o = new JsonObject();
		o.addProperty("format", 1);
		o.addProperty("id", id);
		o.addProperty("title", title);
		o.addProperty("artist", artist);
		o.addProperty("mapper", mapper);
		o.addProperty("source", "");
		o.add("tags", new JsonArray());
		JsonObject a = new JsonObject();
		a.addProperty("file", audioFile);
		a.addProperty("sha256", audioSha256);
		a.addProperty("duration", Math.round(duration * 1000) / 1000.0);
		a.addProperty("previewTime", Math.round(previewTime * 1000) / 1000.0);
		o.add("audio", a);
		o.addProperty("offsetMs", offsetMs);
		JsonArray ds = new JsonArray();
		for (Diff d : difficulties) {
			JsonObject dj = new JsonObject();
			dj.addProperty("id", d.id);
			dj.addProperty("name", d.name);
			dj.addProperty("approach", d.approach);
			JsonArray ns = new JsonArray();
			for (Note n : d.notes) {
				JsonObject nj = new JsonObject();
				nj.addProperty("t", Math.round(n.t * 1000) / 1000.0);
				nj.addProperty("yaw", Math.round(n.yaw * 10) / 10.0);
				nj.addProperty("pitch", Math.round(n.pitch * 10) / 10.0);
				if (n.nc) nj.addProperty("nc", true);
				if (n.slider != null) {
					JsonObject sj = new JsonObject();
					JsonArray path = new JsonArray();
					for (int i = 0; i < n.slider.yaw().length; i++) {
						JsonArray p = new JsonArray();
						p.add(Math.round(n.slider.yaw()[i] * 100) / 100.0);
						p.add(Math.round(n.slider.pitch()[i] * 100) / 100.0);
						path.add(p);
					}
					sj.add("path", path);
					sj.addProperty("slides", n.slider.slides());
					sj.addProperty("duration", Math.round(n.slider.duration() * 1000) / 1000.0);
					JsonArray ta = new JsonArray();
					for (float f : n.slider.ticks()) ta.add(Math.round(f * 10000) / 10000.0);
					sj.add("ticks", ta);
					nj.add("slider", sj);
				}
				ns.add(nj);
			}
			dj.add("notes", ns);
			ds.add(dj);
		}
		o.add("difficulties", ds);
		return GSON.toJson(o);
	}

	public void write(Path zip, byte[] audio) throws IOException {
		Files.createDirectories(zip.toAbsolutePath().getParent());
		Path tmp = zip.resolveSibling(zip.getFileName() + ".tmp");
		try (OutputStream fo = Files.newOutputStream(tmp); ZipOutputStream zo = new ZipOutputStream(fo)) {
			zo.putNextEntry(new ZipEntry("map.json"));
			zo.write(toJson().getBytes(StandardCharsets.UTF_8));
			zo.closeEntry();
			if (audio != null) {
				zo.putNextEntry(new ZipEntry(audioFile));
				zo.write(audio);
				zo.closeEntry();
			}
		}
		Files.move(tmp, zip, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
	}

	// ------------------------------------------------------------------ combo derivation

	/** For each note: [colour index 0..3, combo number 1..n]. */
	public static int[][] combos(List<Note> notes) {
		int[][] out = new int[notes.size()][2];
		int color = -1, num = 0;
		for (int i = 0; i < notes.size(); i++) {
			if (i == 0 || notes.get(i).nc) {
				color = (color + 1) % 4;
				num = 0;
			}
			out[i][0] = color;
			out[i][1] = ++num;
		}
		return out;
	}

	public static String sha256(byte[] data) {
		try {
			byte[] h = java.security.MessageDigest.getInstance("SHA-256").digest(data);
			StringBuilder sb = new StringBuilder();
			for (byte b : h) sb.append(String.format("%02x", b));
			return sb.toString();
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
