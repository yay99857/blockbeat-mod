package dev.blockbeat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Visual & audio skin definition + registry.
 * Ships 5 built-in presets (Clean, WhiteCat, Neon Block, Minecraft+, Classic)
 * and automatically loads custom skin folders from {@code blockbeat/skins/<name>/}.
 */
public final class Skin {
	public enum NoteShape { CIRCLE, ROUNDED_SQUARE, NEON_CUBE, BLOCK_BORDERED, BLOCK_CLASSIC }
	public enum SliderStyle { RIBBON, CUBES }
	public enum HitEffect { RING, SPARKS, BLOCKS, NONE }

	private static final BlockState[] REFINED_BLOCKS = {
		Blocks.PINK_CONCRETE.defaultBlockState(), Blocks.LIGHT_BLUE_CONCRETE.defaultBlockState(),
		Blocks.YELLOW_CONCRETE.defaultBlockState(), Blocks.LIME_CONCRETE.defaultBlockState()
	};
	private static final BlockState[] CLASSIC_BLOCKS = {
		Blocks.PINK_CONCRETE.defaultBlockState(), Blocks.LIGHT_BLUE_CONCRETE.defaultBlockState(),
		Blocks.YELLOW_CONCRETE.defaultBlockState(), Blocks.ORANGE_CONCRETE.defaultBlockState()
	};
	private static final BlockState[] CLASSIC_RAIL = {
		Blocks.PINK_STAINED_GLASS.defaultBlockState(), Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(),
		Blocks.YELLOW_STAINED_GLASS.defaultBlockState(), Blocks.ORANGE_STAINED_GLASS.defaultBlockState()
	};

	private final String id;
	private final String displayName;
	private final boolean builtin;
	private final NoteShape shape;
	private final SliderStyle sliderStyle;
	private final HitEffect hitEffect;
	private final int[] colors;
	private final BlockState[] blocks;
	private final BlockState[] railBlocks;
	private final int sliderTrackRgb;
	private final float sliderTrackAlpha;
	private final int sliderBorderRgb;
	private final float sliderBorderAlpha;
	private final boolean sliderCoreLine;
	private final boolean approachWhite;
	private final boolean whiteSliderBall;
	private final String defaultCrosshair;
	private final ResourceLocation bodyTex;
	private final ResourceLocation overlayTex;
	private final ResourceLocation approachTex;
	private final ResourceLocation sliderBallTex;
	private final ResourceLocation reverseArrowTex;
	private final ResourceLocation customCursorTex;
	private final Map<String, Path> customAudio;

	private Skin(String id, String displayName, boolean builtin, NoteShape shape, SliderStyle sliderStyle, HitEffect hitEffect,
				 int[] colors, BlockState[] blocks, BlockState[] railBlocks,
				 int sliderTrackRgb, float sliderTrackAlpha, int sliderBorderRgb, float sliderBorderAlpha,
				 boolean sliderCoreLine, boolean approachWhite, boolean whiteSliderBall, String defaultCrosshair,
				 ResourceLocation bodyTex, ResourceLocation overlayTex, ResourceLocation approachTex,
				 ResourceLocation sliderBallTex, ResourceLocation reverseArrowTex, ResourceLocation customCursorTex,
				 Map<String, Path> customAudio) {
		this.id = id;
		this.displayName = displayName;
		this.builtin = builtin;
		this.shape = shape;
		this.sliderStyle = sliderStyle;
		this.hitEffect = hitEffect;
		this.colors = colors;
		this.blocks = blocks;
		this.railBlocks = railBlocks;
		this.sliderTrackRgb = sliderTrackRgb;
		this.sliderTrackAlpha = sliderTrackAlpha;
		this.sliderBorderRgb = sliderBorderRgb;
		this.sliderBorderAlpha = sliderBorderAlpha;
		this.sliderCoreLine = sliderCoreLine;
		this.approachWhite = approachWhite;
		this.whiteSliderBall = whiteSliderBall;
		this.defaultCrosshair = defaultCrosshair;
		this.bodyTex = bodyTex;
		this.overlayTex = overlayTex;
		this.approachTex = approachTex;
		this.sliderBallTex = sliderBallTex;
		this.reverseArrowTex = reverseArrowTex;
		this.customCursorTex = customCursorTex;
		this.customAudio = customAudio;
	}

	public String id() { return id; }
	public String displayName() { return displayName; }
	public boolean builtin() { return builtin; }
	public NoteShape shape() { return shape; }
	public SliderStyle sliderStyle() { return sliderStyle; }
	public HitEffect hitEffect() { return hitEffect; }
	public int[] colors() { return colors; }
	public int color(int idx) { return colors[Math.floorMod(idx, colors.length)]; }
	public BlockState block(int idx) { return blocks[Math.floorMod(idx, blocks.length)]; }
	public BlockState railBlock(int idx) { return railBlocks[Math.floorMod(idx, railBlocks.length)]; }
	public int sliderTrackRgb() { return sliderTrackRgb; }
	public float sliderTrackAlpha() { return sliderTrackAlpha; }
	public int sliderBorderRgb() { return sliderBorderRgb; }
	public float sliderBorderAlpha() { return sliderBorderAlpha; }
	public boolean sliderCoreLine() { return sliderCoreLine; }
	public boolean approachWhite() { return approachWhite; }
	public boolean whiteSliderBall() { return whiteSliderBall; }
	public String defaultCrosshair() { return defaultCrosshair; }
	public ResourceLocation bodyTex() { return bodyTex; }
	public ResourceLocation overlayTex() { return overlayTex; }
	public ResourceLocation approachTex() { return approachTex; }
	public ResourceLocation sliderBallTex() { return sliderBallTex; }
	public ResourceLocation reverseArrowTex() { return reverseArrowTex; }
	public ResourceLocation customCursorTex() { return customCursorTex; }
	public Path hitsoundFile(String key) { return customAudio.get(key); }

	public boolean isFlatBillboard() {
		return shape == NoteShape.CIRCLE || shape == NoteShape.ROUNDED_SQUARE;
	}

	// ------------------------------------------------------------------ registry

	private static final Map<String, Skin> SKINS = new LinkedHashMap<>();
	private static boolean loaded;

	public static Path skinsDir() {
		Path dir = BlockBeatClient.songsDir.resolve("skins");
		try {
			Files.createDirectories(dir);
		} catch (IOException ignored) {}
		return dir;
	}

	public static synchronized void ensureLoaded() {
		if (loaded) return;
		reload();
	}

	public static synchronized void reload() {
		SkinTextures.ensureBuiltins();
		SkinTextures.clearCustom();
		SKINS.clear();

		// 1. Clean (new default)
		register(new Skin(
			"clean", "Clean", true,
			NoteShape.ROUNDED_SQUARE, SliderStyle.RIBBON, HitEffect.RING,
			new int[]{0xFF6B9D, 0x4CC9F0, 0xF9C74F, 0x90BE6D},
			REFINED_BLOCKS, CLASSIC_RAIL,
			0x12151E, 0.72f, 0xFFFFFF, 0.92f,
			false, false, false, "cross",
			SkinTextures.CLEAN_BODY, SkinTextures.CLEAN_OVERLAY, SkinTextures.CLEAN_APPROACH,
			SkinTextures.CLEAN_SLIDERBALL, SkinTextures.REVERSE_ARROW, null, Map.of()
		));

		// 2. WhiteCat (pro osu! circle aesthetic)
		register(new Skin(
			"whitecat", "WhiteCat", true,
			NoteShape.CIRCLE, SliderStyle.RIBBON, HitEffect.RING,
			new int[]{0x7FD8FF, 0xFFA3C2, 0xFFE89E, 0xA8F0C6},
			REFINED_BLOCKS, CLASSIC_RAIL,
			0x101218, 0.76f, 0xFFFFFF, 0.96f,
			false, true, true, "ring",
			SkinTextures.WHITECAT_BODY, SkinTextures.WHITECAT_OVERLAY, SkinTextures.WHITECAT_APPROACH,
			SkinTextures.WHITECAT_SLIDERBALL, SkinTextures.REVERSE_ARROW, null, Map.of()
		));

		// 3. Neon Block (Beat Saber inspired matte charcoal cube + crisp glowing edges)
		register(new Skin(
			"neon", "Neon Block", true,
			NoteShape.NEON_CUBE, SliderStyle.RIBBON, HitEffect.SPARKS,
			new int[]{0xFF4D8D, 0x38BDF8, 0xFACC15, 0xA78BFA},
			REFINED_BLOCKS, CLASSIC_RAIL,
			0x0F1117, 0.78f, -1, 0.92f, // -1 border = use combo colour
			true, false, false, "dot",
			SkinTextures.CLEAN_BODY, SkinTextures.CLEAN_OVERLAY, SkinTextures.CLEAN_APPROACH,
			SkinTextures.CLEAN_SLIDERBALL, SkinTextures.REVERSE_ARROW, null, Map.of()
		));

		// 4. Minecraft+ (Minecraft blocks with crisp reading border & ribbon sliders)
		register(new Skin(
			"minecraft", "Minecraft+", true,
			NoteShape.BLOCK_BORDERED, SliderStyle.RIBBON, HitEffect.RING,
			new int[]{0xFF6B9D, 0x4CC9F0, 0xF9C74F, 0x90BE6D},
			REFINED_BLOCKS, CLASSIC_RAIL,
			0x12151E, 0.70f, 0xFFFFFF, 0.90f,
			false, false, false, "cross",
			SkinTextures.CLEAN_BODY, SkinTextures.CLEAN_OVERLAY, SkinTextures.CLEAN_APPROACH,
			SkinTextures.CLEAN_SLIDERBALL, SkinTextures.REVERSE_ARROW, null, Map.of()
		));

		// 5. Classic (v0.1.0 concrete & stained glass)
		register(new Skin(
			"classic", "Classic", true,
			NoteShape.BLOCK_CLASSIC, SliderStyle.CUBES, HitEffect.BLOCKS,
			new int[]{0xFF5C8A, 0x3FC8FF, 0xFFD23F, 0xFF9A3C},
			CLASSIC_BLOCKS, CLASSIC_RAIL,
			0x12151E, 0.70f, 0xFFFFFF, 0.90f,
			false, false, false, "vanilla",
			SkinTextures.CLEAN_BODY, SkinTextures.CLEAN_OVERLAY, SkinTextures.CLEAN_APPROACH,
			SkinTextures.CLEAN_SLIDERBALL, SkinTextures.REVERSE_ARROW, null, Map.of()
		));

		// Custom skins from blockbeat/skins/<folder>/
		Path dir = skinsDir();
		try (Stream<Path> s = Files.list(dir)) {
			for (Path sub : s.filter(Files::isDirectory).sorted().toList()) {
				Skin custom = loadCustom(sub);
				if (custom != null) register(custom);
			}
		} catch (IOException e) {
			BlockBeatClient.LOG.warn("Could not scan skins folder {}: {}", dir, e.toString());
		}

		loaded = true;
		Hitsounds.reloadForSkin(active());
	}

	private static void register(Skin s) {
		SKINS.put(s.id.toLowerCase(Locale.ROOT), s);
	}

	public static List<Skin> list() {
		ensureLoaded();
		return new ArrayList<>(SKINS.values());
	}

	public static Skin get(String id) {
		ensureLoaded();
		if (id == null) return SKINS.get("clean");
		Skin s = SKINS.get(id.toLowerCase(Locale.ROOT));
		return s != null ? s : SKINS.get("clean");
	}

	public static Skin active() {
		return get(Config.skin);
	}

	public static boolean exists(String id) {
		ensureLoaded();
		return id != null && SKINS.containsKey(id.toLowerCase(Locale.ROOT));
	}

	public static boolean select(String id) {
		ensureLoaded();
		if (id == null) return false;
		Skin s = SKINS.get(id.toLowerCase(Locale.ROOT));
		if (s == null) return false;
		Config.skin = s.id;
		Hitsounds.reloadForSkin(s);
		return true;
	}

	// ------------------------------------------------------------------ custom folder loader

	private static Skin loadCustom(Path dir) {
		String folder = dir.getFileName().toString();
		String id = folder.toLowerCase(Locale.ROOT);
		if (SKINS.containsKey(id)) id = "custom_" + id;
		String safe = id.replaceAll("[^a-z0-9._-]", "_");

		JsonObject o = new JsonObject();
		Path json = dir.resolve("skin.json");
		if (Files.isRegularFile(json)) {
			try {
				o = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8)).getAsJsonObject();
			} catch (Exception e) {
				BlockBeatClient.LOG.warn("Bad {}/skin.json: {}", folder, e.toString());
			}
		}

		String baseId = o.has("base") ? o.get("base").getAsString() : "whitecat";
		Skin base = SKINS.getOrDefault(baseId.toLowerCase(Locale.ROOT), SKINS.get("whitecat"));

		String displayName = o.has("name") ? o.get("name").getAsString() : folder;
		NoteShape shape = parseEnum(o, "shape", NoteShape.class, base.shape);
		SliderStyle sliderStyle = parseEnum(o, "sliderStyle", SliderStyle.class, base.sliderStyle);
		HitEffect hitEffect = parseEnum(o, "hitEffect", HitEffect.class, base.hitEffect);

		int[] colors = base.colors;
		if (o.has("colors") && o.get("colors").isJsonArray()) {
			JsonArray arr = o.getAsJsonArray("colors");
			List<Integer> parsed = new ArrayList<>();
			for (JsonElement el : arr) {
				Integer c = parseHex(el.getAsString());
				if (c != null) parsed.add(c);
			}
			if (!parsed.isEmpty()) colors = parsed.stream().mapToInt(Integer::intValue).toArray();
		}

		int trackRgb = o.has("sliderTrack") && parseHex(o.get("sliderTrack").getAsString()) != null
			? parseHex(o.get("sliderTrack").getAsString()) : base.sliderTrackRgb;
		float trackAlpha = o.has("sliderTrackAlpha") ? o.get("sliderTrackAlpha").getAsFloat() : base.sliderTrackAlpha;
		int borderRgb = base.sliderBorderRgb;
		if (o.has("sliderBorder")) {
			String sb = o.get("sliderBorder").getAsString();
			if ("combo".equalsIgnoreCase(sb)) borderRgb = -1;
			else {
				Integer c = parseHex(sb);
				if (c != null) borderRgb = c;
			}
		}
		float borderAlpha = o.has("sliderBorderAlpha") ? o.get("sliderBorderAlpha").getAsFloat() : base.sliderBorderAlpha;
		boolean coreLine = o.has("sliderCoreLine") ? o.get("sliderCoreLine").getAsBoolean() : base.sliderCoreLine;
		boolean approachWhite = o.has("approachWhite") ? o.get("approachWhite").getAsBoolean() : base.approachWhite;
		boolean whiteBall = o.has("whiteSliderBall") ? o.get("whiteSliderBall").getAsBoolean() : base.whiteSliderBall;
		String crosshair = o.has("crosshair") ? o.get("crosshair").getAsString() : base.defaultCrosshair;

		ResourceLocation bodyTex = loadOr(safe, "hitcircle", dir.resolve("hitcircle.png"),
			shape == NoteShape.CIRCLE ? SkinTextures.WHITECAT_BODY : SkinTextures.CLEAN_BODY);
		ResourceLocation overlayTex = loadOr(safe, "hitcircleoverlay", dir.resolve("hitcircleoverlay.png"),
			shape == NoteShape.CIRCLE ? SkinTextures.WHITECAT_OVERLAY : SkinTextures.CLEAN_OVERLAY);
		ResourceLocation approachTex = loadOr(safe, "approachcircle", dir.resolve("approachcircle.png"),
			shape == NoteShape.CIRCLE ? SkinTextures.WHITECAT_APPROACH : SkinTextures.CLEAN_APPROACH);
		ResourceLocation ballTex = loadOr(safe, "sliderball", dir.resolve("sliderball.png"),
			shape == NoteShape.CIRCLE ? SkinTextures.WHITECAT_SLIDERBALL : SkinTextures.CLEAN_SLIDERBALL);
		ResourceLocation revTex = loadOr(safe, "reversearrow", dir.resolve("reversearrow.png"), base.reverseArrowTex);
		ResourceLocation cursorTex = loadOr(safe, "cursor", dir.resolve("cursor.png"), null);

		Map<String, Path> audio = new HashMap<>();
		for (String k : List.of("hitnormal", "slidertick", "sliderreverse", "combobreak")) {
			for (String ext : List.of(".ogg", ".mp3", ".wav")) {
				Path f = dir.resolve(k + ext);
				if (Files.isRegularFile(f)) {
					audio.put(k, f);
					break;
				}
			}
		}

		return new Skin(id, displayName, false, shape, sliderStyle, hitEffect, colors, base.blocks, base.railBlocks,
			trackRgb, trackAlpha, borderRgb, borderAlpha, coreLine, approachWhite, whiteBall, crosshair,
			bodyTex, overlayTex, approachTex, ballTex, revTex, cursorTex, audio);
	}

	private static ResourceLocation loadOr(String safeId, String key, Path file, ResourceLocation fallback) {
		if (!Files.isRegularFile(file)) return fallback;
		ResourceLocation loc = ResourceLocation.fromNamespaceAndPath("blockbeat", "custom_skin/" + safeId + "/" + key);
		ResourceLocation loaded = SkinTextures.loadPng(loc, file);
		return loaded != null ? loaded : fallback;
	}

	private static <E extends Enum<E>> E parseEnum(JsonObject o, String key, Class<E> cls, E fallback) {
		if (!o.has(key)) return fallback;
		String raw = o.get(key).getAsString().trim().toUpperCase(Locale.ROOT).replace('-', '_');
		try {
			return Enum.valueOf(cls, raw);
		} catch (IllegalArgumentException e) {
			return fallback;
		}
	}

	private static Integer parseHex(String s) {
		if (s == null) return null;
		String clean = s.trim();
		if (clean.startsWith("#")) clean = clean.substring(1);
		if (clean.startsWith("0x") || clean.startsWith("0X")) clean = clean.substring(2);
		try {
			return Integer.parseInt(clean, 16) & 0xFFFFFF;
		} catch (NumberFormatException e) {
			return null;
		}
	}
}
