package dev.blockbeat;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Generates crisp 256x256 SDF billboard textures (circles, rounded squares, rings, chevrons, cursors)
 * with proper premultiplied compositing and linear filtering, and loads custom skin PNG overrides.
 */
public final class SkinTextures {
	private static final int SIZE = 256;
	private static final float AA = 2.0f / SIZE;

	public static final ResourceLocation WHITECAT_BODY = id("textures/skin/whitecat_body.png");
	public static final ResourceLocation WHITECAT_OVERLAY = id("textures/skin/whitecat_overlay.png");
	public static final ResourceLocation WHITECAT_APPROACH = id("textures/skin/whitecat_approach.png");
	public static final ResourceLocation WHITECAT_SLIDERBALL = id("textures/skin/whitecat_sliderball.png");

	public static final ResourceLocation CLEAN_BODY = id("textures/skin/clean_body.png");
	public static final ResourceLocation CLEAN_OVERLAY = id("textures/skin/clean_overlay.png");
	public static final ResourceLocation CLEAN_APPROACH = id("textures/skin/clean_approach.png");
	public static final ResourceLocation CLEAN_SLIDERBALL = id("textures/skin/clean_sliderball.png");

	public static final ResourceLocation REVERSE_ARROW = id("textures/skin/reverse_arrow.png");
	public static final ResourceLocation HIT_RING = id("textures/skin/hit_ring.png");
	public static final ResourceLocation SOFT_DOT = id("textures/skin/soft_dot.png");
	public static final ResourceLocation CURSOR_DOT = id("textures/skin/cursor_dot.png");
	public static final ResourceLocation CURSOR_RING = id("textures/skin/cursor_ring.png");
	public static final ResourceLocation CURSOR_CROSS = id("textures/skin/cursor_cross.png");

	private static boolean builtinsRegistered;
	private static final Map<ResourceLocation, DynamicTexture> customLoaded = new HashMap<>();

	private SkinTextures() {}

	private static ResourceLocation id(String path) {
		return ResourceLocation.fromNamespaceAndPath("blockbeat", path);
	}

	/** NativeImage.setPixelRGBA expects little-endian RGBA bytes -> 0xAABBGGRR. */
	static int packAbgr(int r, int g, int b, int a) {
		return ((a & 0xFF) << 24) | ((b & 0xFF) << 16) | ((g & 0xFF) << 8) | (r & 0xFF);
	}

	public static void ensureBuiltins() {
		if (builtinsRegistered) return;
		builtinsRegistered = true;

		register(WHITECAT_BODY, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float cov = 1f - smoothstep(0.855f - AA, 0.855f + AA, r);
			if (cov <= 0.001f) return 0;
			// Clean subtle radial shading so combo colors feel rich without noisy gradients
			float shade = 1.0f - 0.14f * smoothstep(0.35f, 0.86f, r);
			int v = Math.round(shade * 255f);
			return packAbgr(v, v, v, Math.round(cov * 0.95f * 255f));
		}));

		register(WHITECAT_OVERLAY, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float shadow = band(r, 0.775f, 0.965f, AA) * 0.55f;
			float ring = band(r, 0.805f, 0.935f, AA);
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, ring);
		}));

		register(WHITECAT_APPROACH, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float shadow = band(r, 0.855f, 0.97f, AA) * 0.42f;
			float ring = band(r, 0.875f, 0.945f, AA);
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, ring);
		}));

		register(WHITECAT_SLIDERBALL, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float shadow = Math.max(band(r, 0.57f, 0.89f, AA), 1f - smoothstep(0.18f - AA, 0.18f + AA, r)) * 0.5f;
			float ring = Math.max(band(r, 0.61f, 0.85f, AA), 1f - smoothstep(0.14f - AA, 0.14f + AA, r));
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, ring);
		}));

		register(CLEAN_BODY, generate((x, y) -> {
			float d = sdRoundedBox(x, y, 0.82f, 0.82f, 0.24f);
			float cov = 1f - smoothstep(-AA, AA, d);
			if (cov <= 0.001f) return 0;
			float shade = 1.0f - 0.12f * smoothstep(-0.45f, 0.0f, d);
			int v = Math.round(shade * 255f);
			return packAbgr(v, v, v, Math.round(cov * 0.95f * 255f));
		}));

		register(CLEAN_OVERLAY, generate((x, y) -> {
			float d = sdRoundedBox(x, y, 0.84f, 0.84f, 0.25f);
			float shadow = (1f - smoothstep(0.082f - AA, 0.082f + AA, Math.abs(d))) * 0.50f;
			float frame = 1f - smoothstep(0.056f - AA, 0.056f + AA, Math.abs(d));
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, frame);
		}));

		register(CLEAN_APPROACH, generate((x, y) -> {
			float d = sdRoundedBox(x, y, 0.89f, 0.89f, 0.26f);
			float shadow = (1f - smoothstep(0.056f - AA, 0.056f + AA, Math.abs(d))) * 0.42f;
			float frame = 1f - smoothstep(0.036f - AA, 0.036f + AA, Math.abs(d));
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, frame);
		}));

		register(CLEAN_SLIDERBALL, generate((x, y) -> {
			float d = sdRoundedBox(x, y, 0.72f, 0.72f, 0.22f);
			float r = (float) Math.hypot(x, y);
			float shadow = Math.max(1f - smoothstep(0.11f - AA, 0.11f + AA, Math.abs(d)), 1f - smoothstep(0.18f - AA, 0.18f + AA, r)) * 0.5f;
			float shape = Math.max(1f - smoothstep(0.08f - AA, 0.08f + AA, Math.abs(d)), 1f - smoothstep(0.14f - AA, 0.14f + AA, r));
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, shape);
		}));

		// Crisp geometric chevron pointing along +X
		register(REVERSE_ARROW, generate((x, y) -> {
			float d1 = sdSegment(x, y, -0.22f, 0.46f, 0.40f, 0.0f);
			float d2 = sdSegment(x, y, -0.22f, -0.46f, 0.40f, 0.0f);
			float d = Math.min(d1, d2);
			float shadow = (1f - smoothstep(0.15f - AA, 0.15f + AA, d)) * 0.65f;
			float fill = 1f - smoothstep(0.10f - AA, 0.10f + AA, d);
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, fill);
		}));

		register(HIT_RING, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float ring = band(r, 0.80f, 0.92f, AA);
			int a = Math.round(ring * 255f);
			return a == 0 ? 0 : packAbgr(255, 255, 255, a);
		}));

		register(SOFT_DOT, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float cov = 1f - smoothstep(0.70f - AA * 2f, 0.70f + AA * 2f, r);
			int a = Math.round(cov * 255f);
			return a == 0 ? 0 : packAbgr(255, 255, 255, a);
		}));

		register(CURSOR_DOT, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float shadow = (1f - smoothstep(0.36f - AA, 0.36f + AA, r)) * 0.72f;
			float dot = 1f - smoothstep(0.24f - AA, 0.24f + AA, r);
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, dot);
		}));

		register(CURSOR_RING, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float dotShadow = (1f - smoothstep(0.21f - AA, 0.21f + AA, r)) * 0.7f;
			float ringShadow = band(r, 0.45f, 0.62f, AA) * 0.7f;
			float dot = 1f - smoothstep(0.15f - AA, 0.15f + AA, r);
			float ring = band(r, 0.49f, 0.58f, AA);
			return compositeOver(0f, 0f, 0f, Math.max(dotShadow, ringShadow), 1f, 1f, 1f, Math.max(dot, ring));
		}));

		register(CURSOR_CROSS, generate((x, y) -> {
			float r = (float) Math.hypot(x, y);
			float hBar = sdBox(Math.abs(x) - 0.52f, y, 0.26f, 0.055f);
			float vBar = sdBox(x, Math.abs(y) - 0.52f, 0.055f, 0.26f);
			float d = Math.min(Math.min(hBar, vBar), r - 0.09f);
			float shadow = (1f - smoothstep(0.055f - AA, 0.055f + AA, d)) * 0.7f;
			float fill = 1f - smoothstep(-AA, AA, d);
			return compositeOver(0f, 0f, 0f, shadow, 1f, 1f, 1f, fill);
		}));
	}

	/** Loads a PNG from disk and registers it under {@code loc}. Returns null on error. */
	public static ResourceLocation loadPng(ResourceLocation loc, Path file) {
		if (file == null || !Files.isRegularFile(file)) return null;
		try (InputStream in = Files.newInputStream(file)) {
			NativeImage img = NativeImage.read(in);
			Minecraft mc = Minecraft.getInstance();
			DynamicTexture prev = customLoaded.remove(loc);
			if (prev != null) {
				mc.getTextureManager().release(loc);
				prev.close();
			}
			DynamicTexture tex = new DynamicTexture(img);
			tex.setFilter(true, false);
			mc.getTextureManager().register(loc, tex);
			customLoaded.put(loc, tex);
			return loc;
		} catch (Exception e) {
			BlockBeatClient.LOG.warn("Failed to load skin texture {}: {}", file.getFileName(), e.toString());
			return null;
		}
	}

	public static void clearCustom() {
		Minecraft mc = Minecraft.getInstance();
		for (var e : customLoaded.entrySet()) {
			mc.getTextureManager().release(e.getKey());
			e.getValue().close();
		}
		customLoaded.clear();
	}

	private static void register(ResourceLocation loc, NativeImage img) {
		DynamicTexture tex = new DynamicTexture(img);
		tex.setFilter(true, false);
		Minecraft.getInstance().getTextureManager().register(loc, tex);
	}

	@FunctionalInterface
	private interface PixelFn {
		int sample(float x, float y);
	}

	private static NativeImage generate(PixelFn fn) {
		NativeImage img = new NativeImage(SIZE, SIZE, true);
		for (int py = 0; py < SIZE; py++) {
			float y = (py + 0.5f) / SIZE * 2f - 1f;
			for (int px = 0; px < SIZE; px++) {
				float x = (px + 0.5f) / SIZE * 2f - 1f;
				img.setPixelRGBA(px, py, fn.sample(x, y));
			}
		}
		return img;
	}

	private static float smoothstep(float e0, float e1, float x) {
		float t = Mth.clamp((x - e0) / (e1 - e0), 0f, 1f);
		return t * t * (3f - 2f * t);
	}

	private static float band(float r, float inner, float outer, float aa) {
		return smoothstep(inner - aa, inner + aa, r) * (1f - smoothstep(outer - aa, outer + aa, r));
	}

	private static float sdBox(float px, float py, float bx, float by) {
		float qx = Math.abs(px) - bx, qy = Math.abs(py) - by;
		return (float) Math.hypot(Math.max(qx, 0f), Math.max(qy, 0f)) + Math.min(Math.max(qx, qy), 0f);
	}

	private static float sdRoundedBox(float px, float py, float bx, float by, float r) {
		return sdBox(px, py, bx - r, by - r) - r;
	}

	private static float sdSegment(float px, float py, float ax, float ay, float bx, float by) {
		float pax = px - ax, pay = py - ay;
		float bax = bx - ax, bay = by - ay;
		float h = Mth.clamp((pax * bax + pay * bay) / (bax * bax + bay * bay), 0f, 1f);
		return (float) Math.hypot(pax - bax * h, pay - bay * h);
	}

	private static int compositeOver(float br, float bg, float bb, float ba, float fr, float fg, float fb, float fa) {
		float pr = fr * fa + br * ba * (1f - fa);
		float pg = fg * fa + bg * ba * (1f - fa);
		float pb = fb * fa + bb * ba * (1f - fa);
		float pa = fa + ba * (1f - fa);
		if (pa <= 0.002f) return 0;
		return packAbgr(
			Math.round(Mth.clamp(pr / pa, 0f, 1f) * 255f),
			Math.round(Mth.clamp(pg / pa, 0f, 1f) * 255f),
			Math.round(Mth.clamp(pb / pa, 0f, 1f) * 255f),
			Math.round(Mth.clamp(pa, 0f, 1f) * 255f));
	}
}
