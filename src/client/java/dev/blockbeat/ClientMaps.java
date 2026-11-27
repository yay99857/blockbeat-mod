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
			if (bytes == null) throw new IOException("O pacote " + e.path().getFileName() + " não tem áudio (removido a pedido do detentor dos direitos?)");
			String sha = BbMap.sha256(bytes);
			if (!e.map().audioSha256().isEmpty() && !sha.equalsIgnoreCase(e.map().audioSha256())) {
				throw new IOException("Áudio de " + e.path().getFileName() + " não confere com o sha256 do mapa");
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
	 * Downloads a map package from a BlockBeat site and installs it only if its audio matches {@code expectedSha}.
	 * The server picks the site, so everything it sends is checked: https only (http just for localhost), a plain map id,
	 * a size cap, a valid package and the exact audio hash. Blocking: call off-thread. Returns the installed file.
	 */
	public static Path download(String apiUrl, String mapId, String expectedSha) throws IOException {
		java.net.URI base;
		try {
			base = java.net.URI.create(apiUrl.replaceAll("/+$", ""));
		} catch (IllegalArgumentException ex) {
			throw new IOException("endereço do site inválido");
		}
		String scheme = String.valueOf(base.getScheme()).toLowerCase(Locale.ROOT), host = String.valueOf(base.getHost()).toLowerCase(Locale.ROOT);
		boolean local = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]") || host.equals("::1");
		if (!scheme.equals("https") && !(scheme.equals("http") && local)) throw new IOException("o site precisa usar https");
		if (!mapId.matches("[a-z0-9-]{4,32}")) throw new IOException("id de mapa inválido");
		if (!expectedSha.matches("[0-9a-fA-F]{64}")) throw new IOException("o mapa não tem sha256 de áudio");

		Path dir = MapStore.mapsDir();
		Path tmp = dir.resolve(mapId + ".bbmap.part"), out = dir.resolve(mapId + ".bbmap");
		try {
			var req = java.net.http.HttpRequest.newBuilder(java.net.URI.create(base + "/api/v1/maps/" + mapId + "/download"))
				.timeout(java.time.Duration.ofMinutes(3)).GET().build();
			var r = HTTP.send(req, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
			try (java.io.InputStream in = r.body()) {
				if (r.statusCode() == 451) throw new IOException("o áudio foi removido do site a pedido do detentor dos direitos");
				if (r.statusCode() == 404) throw new IOException("o mapa não existe no site " + host);
				if (r.statusCode() != 200) throw new IOException("o site respondeu HTTP " + r.statusCode());
				try (java.io.OutputStream o = Files.newOutputStream(tmp)) {
					byte[] buf = new byte[1 << 16];
					long total = 0;
					for (int n; (n = in.read(buf)) > 0; ) {
						total += n;
						if (total > MAX_DOWNLOAD) throw new IOException("pacote grande demais");
						o.write(buf, 0, n);
					}
				}
			}
			BbMap map = BbMap.read(tmp);
			byte[] audio = BbMap.readAudio(tmp, map);
			if (audio == null) throw new IOException("o pacote veio sem áudio");
			if (!BbMap.sha256(audio).equalsIgnoreCase(expectedSha)) throw new IOException("o áudio baixado não é o mesmo do servidor");
			Files.move(tmp, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			return out;
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new IOException("download interrompido");
		} finally {
			Files.deleteIfExists(tmp);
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
