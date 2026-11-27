package dev.blockbeat;

import dev.blockbeat.map.BbMap;
import dev.blockbeat.map.MapStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Loads audio for map packages (with a small in-memory cache) and exports raw songs as .bbmap. */
public final class ClientMaps {
	private ClientMaps() {}

	private static final Map<String, AudioData> CACHE = new HashMap<>();

	/** Decoded audio of a package, verified against map.json's sha256. Blocking: call off-thread. */
	public static AudioData loadAudio(MapStore.Entry e) {
		String key = e.map().audioSha256().isEmpty() ? e.path().toString() : e.map().audioSha256();
		synchronized (CACHE) {
			AudioData cached = CACHE.get(key);
			if (cached != null) return cached;
		}
		try {
			byte[] bytes = BbMap.readAudio(e.path(), e.map());
			if (bytes == null) throw new IOException("Package " + e.path().getFileName() + " has no audio (removed at the rights holder's request?)");
			String sha = BbMap.sha256(bytes);
			if (!e.map().audioSha256().isEmpty() && !sha.equalsIgnoreCase(e.map().audioSha256())) {
				throw new IOException("Audio of " + e.path().getFileName() + " doesn't match the map's sha256");
			}
			Path cacheDir = MapStore.root().resolve(".cache");
			Files.createDirectories(cacheDir);
			String ext = e.map().audioFile().toLowerCase(Locale.ROOT).endsWith(".mp3") ? ".mp3" : ".ogg";
			Path file = cacheDir.resolve(sha + ext);
			// write-then-rename: a half-written cache file (crash, or two game instances sharing the folder) must never be decoded
			if (!Files.isRegularFile(file) || Files.size(file) != bytes.length) {
				Path tmp = Files.createTempFile(cacheDir, sha, ext + ".part");
				try {
					Files.write(tmp, bytes);
					Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
				} catch (IOException moveFailed) {
					if (!Files.isRegularFile(file) || Files.size(file) != bytes.length) throw moveFailed; // otherwise another instance won the race
				} finally {
					Files.deleteIfExists(tmp);
				}
			}
			AudioData audio = AudioDecoder.decode(file);
			synchronized (CACHE) {
				CACHE.clear(); // keep only the latest song (they're big)
				CACHE.put(key, audio);
			}
			return audio;
		} catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	static final long MAX_DOWNLOAD = 80L << 20;
	private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newBuilder()
		.connectTimeout(java.time.Duration.ofSeconds(8)).followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build();

	/**
	 * Downloads a map package (either an osu! beatmapset mirror {@code osu-<setId>} or a BlockBeat site map)
	 * and installs it only if its audio matches {@code expectedSha}. Blocking: call off-thread.
	 */
	public static Path download(String apiUrl, String mapId, String expectedSha) throws IOException {
		if (mapId.matches("osu-[0-9]{1,12}")) {
			long setId = Long.parseLong(mapId.substring(4));
			return downloadOsuSet(setId, 0, expectedSha);
		}
		java.net.URI base;
		try {
			base = java.net.URI.create(apiUrl.replaceAll("/+$", ""));
		} catch (IllegalArgumentException ex) {
			throw new IOException("invalid site address");
		}
		String scheme = String.valueOf(base.getScheme()).toLowerCase(Locale.ROOT), host = String.valueOf(base.getHost()).toLowerCase(Locale.ROOT);
		boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
		if (!scheme.equals("https") && !(scheme.equals("http") && local)) throw new IOException("the site must use https");
		if (!mapId.matches("[a-z0-9-]{4,32}")) throw new IOException("invalid map id");
		if (!expectedSha.matches("[0-9a-fA-F]{64}")) throw new IOException("the map has no audio sha256");

		Path dir = MapStore.mapsDir();
		Path tmp = dir.resolve(mapId + ".bbmap.part"), out = dir.resolve(mapId + ".bbmap");
		try {
			var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/api/v1/maps/" + mapId + "/download"))
				.timeout(java.time.Duration.ofMinutes(3)).GET().build();
			streamToFile(req, tmp);
			BbMap map = BbMap.read(tmp);
			byte[] audio = BbMap.readAudio(tmp, map);
			if (audio == null) throw new IOException("the package came without audio");
			if (!BbMap.sha256(audio).equalsIgnoreCase(expectedSha)) throw new IOException("the downloaded audio is not the same as the server's");
			Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			return out;
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	public static Path downloadOsuSet(long setId, double durationHint) throws IOException {
		return downloadOsuSet(setId, durationHint, "");
	}

	public static Path downloadOsuSet(long setId, double durationHint, String expectedSha) throws IOException {
		if (setId <= 0) throw new IOException("invalid osu! set id");
		String mapId = "osu-" + setId;
		Path dir = MapStore.mapsDir();
		Path tmpOsz = dir.resolve(mapId + ".osz.part");
		Path out = dir.resolve(mapId + ".bbmap");
		String[] urls = {
			"https://catboy.best/d/" + setId + "n",
			"https://osu.direct/api/d/" + setId
		};
		try {
			IOException lastErr = null;
			boolean downloaded = false;
			for (String url : urls) {
				try {
					var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(url))
						.header("User-Agent", "BlockBeat/0.1")
						.timeout(java.time.Duration.ofMinutes(3)).GET().build();
					streamToFile(req, tmpOsz);
					downloaded = true;
					break;
				} catch (IOException e) {
					lastErr = e;
					Files.deleteIfExists(tmpOsz);
				}
			}
			if (!downloaded) throw lastErr != null ? lastErr : new IOException("All osu! mirrors failed");
			BbMap map = dev.blockbeat.map.OszConverter.convertToBbMap(tmpOsz, out, mapId, durationHint);
			if (expectedSha != null && !expectedSha.isBlank() && !map.audioSha256().equalsIgnoreCase(expectedSha)) {
				Files.deleteIfExists(out);
				throw new IOException("the downloaded audio is not the same as the server's");
			}
			return out;
		} finally {
			Files.deleteIfExists(tmpOsz);
		}
	}

	private static void streamToFile(java.net.http.HttpRequest req, Path dest) throws IOException {
		try {
			var r = HTTP.send(req, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
			try (java.io.InputStream in = r.body()) {
				if (r.statusCode() == 451) throw new IOException("the audio was removed at the rights holder's request");
				if (r.statusCode() == 404) throw new IOException("beatmap not found on mirror (HTTP 404)");
				if (r.statusCode() != 200) throw new IOException("mirror answered HTTP " + r.statusCode());
				try (java.io.OutputStream o = Files.newOutputStream(dest)) {
					byte[] buf = new byte[1 << 16];
					long total = 0;
					for (int n; (n = in.read(buf)) > 0; ) {
						total += n;
						if (total > MAX_DOWNLOAD) throw new IOException("package too large");
						o.write(buf, 0, n);
					}
				}
			}
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IOException("download interrupted");
		}
	}

	/** Raw song file → .bbmap with auto-generated easy/normal/hard. Blocking. */
	public static Path export(Path song) throws IOException {
		Path playable = AudioDecoder.playableFile(song);
		byte[] bytes = Files.readAllBytes(playable);
		String sha = BbMap.sha256(bytes);
		AudioData audio = AudioDecoder.decode(playable);
		String base = song.getFileName().toString().replaceAll("\\.[^.]+$", "");
		String title = base.replace('-', ' ').replace('_', ' ').trim();
		String ext = playable.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp3") ? "mp3" : "ogg";
		BbMap map = BeatmapGenerator.buildMap("local-" + sha.substring(0, 10), title, "?", audio, "audio." + ext, sha);
		Path out = MapStore.mapsDir().resolve(base.replaceAll("[^A-Za-z0-9._-]", "_") + ".bbmap");
		map.write(out, bytes);
		return out;
	}
}
