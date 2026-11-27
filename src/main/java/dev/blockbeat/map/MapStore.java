package dev.blockbeat.map;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Map packages live in &lt;game dir&gt;/blockbeat/maps on both client and server. */
public final class MapStore {
	private MapStore() {}

	public static Path root() {
		String override = System.getProperty("blockbeat.dir"); // dev/testing: several game instances sharing one folder
		return override != null ? Path.of(override) : FabricLoader.getInstance().getGameDir().resolve("blockbeat");
	}

	public static Path mapsDir() {
		Path p = root().resolve("maps");
		try {
			Files.createDirectories(p);
		} catch (IOException ignored) {
		}
		return p;
	}

	public record Entry(Path path, BbMap map) {}

	public static List<Entry> list() {
		List<Entry> out = new ArrayList<>();
		try (Stream<Path> s = Files.list(mapsDir())) {
			for (Path p : s.filter(p -> p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".bbmap")).sorted().toList()) {
				try {
					out.add(new Entry(p, BbMap.read(p)));
				} catch (IOException ignored) {
					// broken package: skip
				}
			}
		} catch (IOException ignored) {
		}
		return out;
	}

	/** Finds a map by id, file name (with or without .bbmap) or title. */
	public static Entry find(String key) {
		String k = key.toLowerCase(Locale.ROOT);
		for (Entry e : list()) {
			String file = e.path.getFileName().toString().toLowerCase(Locale.ROOT);
			if (e.map.id().equalsIgnoreCase(key) || file.equals(k) || file.equals(k + ".bbmap") || e.map.title().equalsIgnoreCase(key)) return e;
		}
		return null;
	}

	public static Entry findBySha(String sha) {
		for (Entry e : list()) if (e.map.audioSha256().equalsIgnoreCase(sha)) return e;
		return null;
	}

	/** Like {@link #findBySha} but only packages that really carry the audio (skips audio-less ones). */
	public static Entry findPlayableBySha(String sha) {
		if (sha == null || sha.isEmpty()) return null;
		for (Entry e : list()) if (e.map.audioSha256().equalsIgnoreCase(sha) && BbMap.hasAudio(e.path, e.map)) return e;
		return null;
	}

	/** Maps exported locally ("local-…") never went through the site, so nobody can download them. */
	public static boolean onSite(BbMap map) {
		return !map.id().startsWith("local-") && map.id().matches("[a-z0-9-]{4,32}");
	}
}
