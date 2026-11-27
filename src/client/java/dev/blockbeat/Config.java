package dev.blockbeat;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.Mth;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Client preferences persisted in {@code blockbeat/client.json}.
 * Also honours {@code -Dblockbeat.skin=<id>} on startup for dev/autotest runs.
 */
public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final List<String> HITSOUND_KITS = List.of("crisp", "soft", "drum", "minecraft", "off");
	public static final List<String> CROSSHAIR_STYLES = List.of("skin", "dot", "ring", "cross", "vanilla");
	public static final int[] CROSSHAIR_COLORS = {0xFFFFFF, 0x7FD8FF, 0xFF5C8A, 0x6EE787, 0xFACC15};

	public static String apiUrl = "https://yay99857.github.io/blockbeat";
	public static int offsetMs = 0;
	public static double noteSize = NoteRenderer.DEFAULT_SIZE;
	public static String skin = "clean";
	public static float bgDim = 0.65f;
	public static float duelDim = 0.35f;
	public static boolean hideHand = true;
	public static boolean hideVanillaHud = true;
	public static boolean hide300 = true;
	public static boolean followPoints = true;
	public static boolean hitErrorBar = true;
	public static boolean keyOverlay = true;
	public static String hitsoundKit = "crisp";
	public static float hitsoundVolume = 0.65f;
	public static String crosshairStyle = "skin";
	public static float crosshairSize = 1.0f;
	public static int crosshairColor = 0xFFFFFF;

	private static Path configPath;

	private Config() {}

	public static void load(Path file) {
		configPath = file;
		try {
			if (Files.isRegularFile(file)) {
				JsonObject o = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
				if (o.has("apiUrl")) apiUrl = o.get("apiUrl").getAsString();
				if (o.has("offsetMs")) offsetMs = Mth.clamp(o.get("offsetMs").getAsInt(), -300, 300);
				if (o.has("noteSize")) noteSize = Mth.clamp(o.get("noteSize").getAsDouble(), NoteRenderer.MIN_SIZE, NoteRenderer.MAX_SIZE);
				if (o.has("skin")) skin = o.get("skin").getAsString();
				if (o.has("bgDim")) bgDim = Mth.clamp(o.get("bgDim").getAsFloat(), 0f, 1f);
				if (o.has("duelDim")) duelDim = Mth.clamp(o.get("duelDim").getAsFloat(), 0f, 1f);
				if (o.has("hideHand")) hideHand = o.get("hideHand").getAsBoolean();
				if (o.has("hideVanillaHud")) hideVanillaHud = o.get("hideVanillaHud").getAsBoolean();
				if (o.has("hide300")) hide300 = o.get("hide300").getAsBoolean();
				if (o.has("followPoints")) followPoints = o.get("followPoints").getAsBoolean();
				if (o.has("hitErrorBar")) hitErrorBar = o.get("hitErrorBar").getAsBoolean();
				if (o.has("keyOverlay")) keyOverlay = o.get("keyOverlay").getAsBoolean();
				if (o.has("hitsoundKit")) {
					String k = o.get("hitsoundKit").getAsString();
					if (HITSOUND_KITS.contains(k)) hitsoundKit = k;
				}
				if (o.has("hitsoundVolume")) hitsoundVolume = Mth.clamp(o.get("hitsoundVolume").getAsFloat(), 0f, 1f);
				if (o.has("crosshairStyle")) {
					String cs = o.get("crosshairStyle").getAsString();
					if (CROSSHAIR_STYLES.contains(cs)) crosshairStyle = cs;
				}
				if (o.has("crosshairSize")) crosshairSize = Mth.clamp(o.get("crosshairSize").getAsFloat(), 0.5f, 2.0f);
				if (o.has("crosshairColor")) crosshairColor = o.get("crosshairColor").getAsInt() & 0xFFFFFF;
			}
		} catch (Exception e) {
			BlockBeatClient.LOG.warn("Bad {}: {}", file.getFileName(), e.toString());
		}
		String propSkin = System.getProperty("blockbeat.skin");
		if (propSkin != null && !propSkin.isBlank()) skin = propSkin.trim();
		syncToGame();
	}

	public static void save() {
		if (configPath != null) save(configPath);
	}

	public static void save(Path file) {
		configPath = file;
		syncToGame();
		JsonObject o = new JsonObject();
		o.addProperty("apiUrl", apiUrl);
		o.addProperty("offsetMs", offsetMs);
		o.addProperty("noteSize", noteSize);
		o.addProperty("skin", skin);
		o.addProperty("bgDim", bgDim);
		o.addProperty("duelDim", duelDim);
		o.addProperty("hideHand", hideHand);
		o.addProperty("hideVanillaHud", hideVanillaHud);
		o.addProperty("hide300", hide300);
		o.addProperty("followPoints", followPoints);
		o.addProperty("hitErrorBar", hitErrorBar);
		o.addProperty("keyOverlay", keyOverlay);
		o.addProperty("hitsoundKit", hitsoundKit);
		o.addProperty("hitsoundVolume", hitsoundVolume);
		o.addProperty("crosshairStyle", crosshairStyle);
		o.addProperty("crosshairSize", crosshairSize);
		o.addProperty("crosshairColor", crosshairColor);
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(o), StandardCharsets.UTF_8);
		} catch (IOException e) {
			BlockBeatClient.LOG.warn("Could not save client config", e);
		}
	}

	public static void resetDefaults() {
		offsetMs = 0;
		noteSize = NoteRenderer.DEFAULT_SIZE;
		skin = "clean";
		bgDim = 0.65f;
		duelDim = 0.35f;
		hideHand = true;
		hideVanillaHud = true;
		hide300 = true;
		followPoints = true;
		hitErrorBar = true;
		keyOverlay = true;
		hitsoundKit = "crisp";
		hitsoundVolume = 0.65f;
		crosshairStyle = "skin";
		crosshairSize = 1.0f;
		crosshairColor = 0xFFFFFF;
		syncToGame();
	}

	public static void syncToGame() {
		Game.offsetMs = offsetMs;
		Game.soloSize = noteSize;
		if (Game.current != null && !Game.current.duel) NoteRenderer.SIZE = noteSize;
	}

	public static String effectiveCrosshairStyle(Skin activeSkin) {
		if ("skin".equals(crosshairStyle) && activeSkin != null) return activeSkin.defaultCrosshair();
		return crosshairStyle;
	}
}
