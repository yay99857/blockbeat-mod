package dev.blockbeat.server;

import com.google.gson.JsonObject;
import dev.blockbeat.BlockBeat;
import dev.blockbeat.Scoring;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;

/** Posts server-verified scores to the site (POST /api/v1/scores, HMAC-signed). */
public final class ScoreReporter {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

	private ScoreReporter() {}

	public static void report(String mapId, String diff, String player, UUID uuid, Scoring.Tally t, String mode) {
		if (ServerConfig.serverName.isBlank() || ServerConfig.serverSecret.isBlank() || mapId.startsWith("local")) return;
		JsonObject o = new JsonObject();
		o.addProperty("mapId", mapId);
		o.addProperty("diff", diff);
		o.addProperty("player", player);
		o.addProperty("playerUuid", uuid.toString());
		o.addProperty("score", t.score);
		o.addProperty("accuracy", Math.round(t.accuracy() * 10000) / 10000.0);
		o.addProperty("maxCombo", t.maxCombo);
		JsonObject c = new JsonObject();
		c.addProperty("300", t.counts[0]);
		c.addProperty("100", t.counts[1]);
		c.addProperty("50", t.counts[2]);
		c.addProperty("miss", t.counts[3]);
		o.add("counts", c);
		o.addProperty("rank", t.rank());
		o.addProperty("mode", mode);
		o.addProperty("server", ServerConfig.serverName);
		String body = o.toString();
		String ts = Long.toString(System.currentTimeMillis());
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(ServerConfig.serverSecret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			byte[] sig = mac.doFinal((ts + "." + body).getBytes(StandardCharsets.UTF_8));
			StringBuilder hex = new StringBuilder();
			for (byte b : sig) hex.append(String.format("%02x", b));
			HttpRequest req = HttpRequest.newBuilder(URI.create(ServerConfig.apiUrl.replaceAll("/+$", "") + "/api/v1/scores"))
				.timeout(Duration.ofSeconds(10))
				.header("Content-Type", "application/json")
				.header("X-BB-Server", ServerConfig.serverName)
				.header("X-BB-Timestamp", ts)
				.header("X-BB-Signature", hex.toString())
				.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
			HTTP.sendAsync(req, HttpResponse.BodyHandlers.ofString()).whenComplete((r, e) -> {
				if (e != null) BlockBeat.LOG.warn("Score upload failed: {}", e.toString());
				else if (r.statusCode() >= 300) BlockBeat.LOG.warn("Score upload rejected ({}): {}", r.statusCode(), r.body());
			});
		} catch (Exception e) {
			BlockBeat.LOG.warn("Score upload failed", e);
		}
	}
}
