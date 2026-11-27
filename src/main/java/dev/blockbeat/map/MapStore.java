package dev.blockbeat.map;

import dev.blockbeat.BlockBeat;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** Map packages live in &lt;game dir&gt;/blockbeat/maps on both client and server. Dropped .osz files convert automatically. */
public final class MapStore {
	private static final Set<String> FAILED_OSZ = new HashSet<>();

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
		convertPendingOsz();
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

	/** Converts any .osz files dropped in blockbeat/maps/ or blockbeat/ into .bbmap packages (once). */
	public static synchronized int convertPendingOsz() {
		int converted = 0;
		for (Path dir : List.of(mapsDir(), root())) {
			try (Stream<Path> s = Files.list(dir)) {
				for (Path osz : s.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".osz")).sorted().toList()) {
					String name = osz.getFileName().toString();
					String stem = name.substring(0, name.length() - 4).replaceAll("[^A-Za-z0-9._-]", "_");
					Path out = mapsDir().resolve(stem + ".bbmap");
					String key = osz.toAbsolutePath().toString();
					if (Files.exists(out) || FAILED_OSZ.contains(key)) continue;
					try {
						BbMap m = OszConverter.convertToBbMap(osz, out, null, 0);
						converted++;
						BlockBeat.LOG.info("Converted {} -> {} ({})", name, out.getFileName(), m.id());
					} catch (Exception e) {
						FAILED_OSZ.add(key);
						BlockBeat.LOG.warn("Could not convert {}: {}", name, e.toString());
					}
				}
			} catch (IOException ignored) {
			}
		}
		return converted;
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

	/** Maps converted from an osu! beatmapset mirror ("osu-<setId>"). */
	public static boolean isOsu(BbMap map) {
		return map.id().matches("osu-[0-9]{1,12}");
	}

	/** Maps exported locally ("local-...", "osz-...", or "osu-...") are not on the BlockBeat site. */
	public static boolean onSite(BbMap map) {
		return !map.id().startsWith("local-") && !map.id().startsWith("osz-") && !isOsu(map) && map.id().matches("[a-z0-9-]{4,32}");
	}
}
