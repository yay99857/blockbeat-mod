package dev.blockbeat.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.blockbeat.BlockBeat;
import dev.blockbeat.map.MapStore;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** blockbeat/server.json (site API credentials) and blockbeat/arenas.json. */
public final class ServerConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	public static String apiUrl = "https://yay99857.github.io/blockbeat";
	public static String serverName = "";
	public static String serverSecret = "";

	public record Arena(String name, String dimension, double x, double y, double z, float yaw) {}

	public static final Map<String, Arena> ARENAS = new LinkedHashMap<>();

	private ServerConfig() {}

	static Path file(String name) {
		return MapStore.root().resolve(name);
	}

	public static void load() {
		try {
			Path p = file("server.json");
			if (Files.isRegularFile(p)) {
				JsonObject o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
				if (o.has("apiUrl")) apiUrl = o.get("apiUrl").getAsString();
				if (o.has("serverName")) serverName = o.get("serverName").getAsString();
				if (o.has("serverSecret")) serverSecret = o.get("serverSecret").getAsString();
			} else {
				JsonObject o = new JsonObject();
				o.addProperty("apiUrl", apiUrl);
				o.addProperty("serverName", "");
				o.addProperty("serverSecret", "");
				o.addProperty("_help", "Scores are only reported to a self-hosted blockbeat-web: register this server in its admin panel to get serverName/serverSecret.");
				Files.createDirectories(p.getParent());
				Files.writeString(p, GSON.toJson(o), StandardCharsets.UTF_8);
			}
			ARENAS.clear();
			Path a = file("arenas.json");
			if (Files.isRegularFile(a)) {
				for (var e : JsonParser.parseString(Files.readString(a, StandardCharsets.UTF_8)).getAsJsonArray()) {
					Arena ar = GSON.fromJson(e, Arena.class);
					ARENAS.put(ar.name(), ar);
				}
			}
		} catch (IOException | RuntimeException e) {
			BlockBeat.LOG.error("Failed to load BlockBeat server config", e);
		}
	}

	public static void saveArenas() {
		JsonArray arr = new JsonArray();
		for (Arena a : ARENAS.values()) arr.add(GSON.toJsonTree(a));
		try {
			Files.createDirectories(file("arenas.json").getParent());
			Files.writeString(file("arenas.json"), GSON.toJson(arr), StandardCharsets.UTF_8);
		} catch (IOException e) {
			BlockBeat.LOG.error("Failed to save arenas", e);
		}
	}
}
