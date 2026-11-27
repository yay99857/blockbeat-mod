package dev.blockbeat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.blaze3d.vertex.VertexSorting;
import com.mojang.math.Axis;
import dev.blockbeat.map.BbMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/**
 * Draws background dim, notes (all 5 skin shapes), continuous ribbon sliders,
 * follow points, hit bursts, and popups.
 */
public final class NoteRenderer {
	public static final double DIST = 14;
	/** Block edge of a note. Duels always use the default so everyone aims at the same targets. */
	public static final double DEFAULT_SIZE = 1.65, MIN_SIZE = 1.0, MAX_SIZE = 2.5;
	public static double SIZE = DEFAULT_SIZE;
	public static final int[] COLORS = {0xFF5C8A, 0x3FC8FF, 0xFFD23F, 0xFF9A3C};
	public static final BlockState[] BLOCKS = {
		Blocks.PINK_CONCRETE.defaultBlockState(), Blocks.LIGHT_BLUE_CONCRETE.defaultBlockState(),
		Blocks.YELLOW_CONCRETE.defaultBlockState(), Blocks.ORANGE_CONCRETE.defaultBlockState()};
	public static final BlockState MISS_BLOCK = Blocks.RED_CONCRETE.defaultBlockState();
	static final BlockState TICK = Blocks.WHITE_CONCRETE.defaultBlockState();
	static final double RAIL_STEP = 0.5;

	private NoteRenderer() {}

	public static Vec3 notePos(Vec3 anchor, float baseYaw, float yaw, float pitch) {
		return anchor.add(Vec3.directionFromRotation(pitch, baseYaw + yaw).scale(DIST));
	}

	public static Vec3 pathPos(Vec3 anchor, float baseYaw, float yaw, float pitch, double dist) {
		return anchor.add(Vec3.directionFromRotation(pitch, baseYaw + yaw).scale(dist));
	}

	// ------------------------------------------------------------------ background dim

	/** Fullscreen translucent dim behind all gameplay notes, preserving world visibility at 0..1. */
	public static void drawBackgroundDim(float alpha) {
		if (alpha <= 0.005f) return;
		int a = Math.round(Mth.clamp(alpha, 0f, 0.96f) * 255f);
		RenderSystem.backupProjectionMatrix();
		RenderSystem.getModelViewStack().pushMatrix();
		RenderSystem.getModelViewStack().identity();
		RenderSystem.applyModelViewMatrix();
		RenderSystem.setProjectionMatrix(new Matrix4f(), VertexSorting.ORTHOGRAPHIC_Z);

		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.setShader(GameRenderer::getPositionColorShader);

		BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
		bb.addVertex(-1f, -1f, 0f).setColor(6, 8, 12, a);
		bb.addVertex(1f, -1f, 0f).setColor(6, 8, 12, a);
		bb.addVertex(1f, 1f, 0f).setColor(6, 8, 12, a);
		bb.addVertex(-1f, 1f, 0f).setColor(6, 8, 12, a);
		MeshData mesh = bb.build();
		if (mesh != null) BufferUploader.drawWithShader(mesh);

		RenderSystem.restoreProjectionMatrix();
		RenderSystem.getModelViewStack().popMatrix();
		RenderSystem.applyModelViewMatrix();
		RenderSystem.depthMask(true);
		RenderSystem.enableDepthTest();
		RenderSystem.enableCull();
		RenderSystem.disableBlend();
	}

	// ------------------------------------------------------------------ billboard textured quads

	public static void drawTexBillboard(Camera cam, Vec3 pos, float rollDeg, float half, ResourceLocation tex,
										int rgb, float alpha, boolean depthTested) {
		if (half <= 0.002f || alpha <= 0.004f || tex == null) return;
		Vec3 cp = cam.getPosition();
		PoseStack ps = new PoseStack();
		ps.translate(pos.x - cp.x, pos.y - cp.y, pos.z - cp.z);
		ps.mulPose(cam.rotation());
		if (rollDeg != 0f) ps.mulPose(Axis.ZP.rotationDegrees(rollDeg));
		Matrix4f m = ps.last().pose();

		int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255, a = Math.round(Mth.clamp(alpha, 0f, 1f) * 255f);
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		if (depthTested) RenderSystem.enableDepthTest();
		else RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
		RenderSystem.setShaderTexture(0, tex);

		BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
		bb.addVertex(m, -half, -half, 0f).setUv(0f, 1f).setColor(r, g, b, a);
		bb.addVertex(m, half, -half, 0f).setUv(1f, 1f).setColor(r, g, b, a);
		bb.addVertex(m, half, half, 0f).setUv(1f, 0f).setColor(r, g, b, a);
		bb.addVertex(m, -half, half, 0f).setUv(0f, 0f).setColor(r, g, b, a);
		MeshData mesh = bb.build();
		if (mesh != null) BufferUploader.drawWithShader(mesh);

		RenderSystem.depthMask(true);
		RenderSystem.enableDepthTest();
		RenderSystem.enableCull();
		RenderSystem.disableBlend();
	}

	// ------------------------------------------------------------------ notes

	/** Overload preserving existing call signatures (uses active skin, depth-tested = true). */
	public static void drawNote(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 pos, float yawWorld, float pitch,
								int color, int number, double tt, boolean missed, float missFade, double shake, float scale) {
		drawNote(Skin.active(), ps, buffers, cam, pos, yawWorld, pitch, color, number, tt, missed, missFade, shake, scale, true);
	}

	public static void drawNote(Skin skin, PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 pos, float yawWorld, float pitch,
								int color, int number, double tt, boolean missed, float missFade, double shake, float scale, boolean depthTested) {
		if (skin == null) skin = Skin.active();
		Minecraft mc = Minecraft.getInstance();
		Vec3 cp = cam.getPosition();
		double now = System.nanoTime() / 1e9;
		float appear = (float) Mth.clamp((1 - tt) / 0.2, 0, 1);
		float pop = easeOutBack(appear) * (missed ? missFade : 1);
		float s = (float) SIZE * pop * scale;
		Vec3 p = pos.add(shake > 0 ? Math.sin(now * 70) * shake * 0.5 : 0, missed ? -(1 - missFade) * 0.6 : 0, 0);
		int comboRgb = skin.color(color);

		if (skin.isFlatBillboard()) {
			float half = s * 0.54f;
			int bodyRgb = missed ? 0xE5484D : comboRgb;
			float bodyAlpha = missed ? missFade * 0.85f : appear;
			drawTexBillboard(cam, p, 0f, half, skin.bodyTex(), bodyRgb, bodyAlpha, depthTested);
			if (!missed) {
				drawTexBillboard(cam, p, 0f, half, skin.overlayTex(), 0xFFFFFF, appear, depthTested);
				if (tt > -0.05) {
					float frameAlpha = (float) Mth.clamp((1 - tt) / 0.16, 0, 1) * 0.92f;
					float appHalf = (float) (SIZE * scale * 0.54 * (1 + Math.max(0, tt) * 2.15));
					int appRgb = skin.approachWhite() ? 0xFFFFFF : comboRgb;
					drawTexBillboard(cam, p, 0f, appHalf, skin.approachTex(), appRgb, frameAlpha, depthTested);
				}
				if (appear > 0.25f) {
					drawBillboardNumber(ps, buffers, cam, p, number, 0.068f * pop * scale, appear, !depthTested);
				}
			}
			return;
		}

		// 3D cube / block skins
		double rx = p.x - cp.x, ry = p.y - cp.y, rz = p.z - cp.z;
		if (s > 0.01f) {
			if (skin.shape() == Skin.NoteShape.NEON_CUBE) {
				drawNeonCube(cam, p, yawWorld, pitch, (float) Math.sin(now * 2 + number) * 3f, s, missed ? 0xE5484D : comboRgb, missed ? missFade : appear);
			} else {
				ps.pushPose();
				ps.translate(rx, ry, rz);
				ps.mulPose(Axis.YP.rotationDegrees(-yawWorld));
				ps.mulPose(Axis.XP.rotationDegrees(pitch));
				ps.mulPose(Axis.ZP.rotationDegrees((float) Math.sin(now * 2 + number) * 4));
				ps.scale(s, s, s);
				ps.translate(-0.5f, -0.5f, -0.5f);
				mc.getBlockRenderer().renderSingleBlock(missed ? MISS_BLOCK : skin.block(color), ps, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
				ps.popPose();
				if (!depthTested && buffers instanceof MultiBufferSource.BufferSource bs) {
					flushLitFromCamera(bs, cam);
				}
			}
		}
		if (missed) return;

		Vec3 toCam = cp.subtract(p).normalize().scale(SIZE * 0.78 * scale);
		Vec3 front = p.add(toCam);
		if (skin.shape() == Skin.NoteShape.BLOCK_BORDERED || skin.shape() == Skin.NoteShape.NEON_CUBE) {
			if (skin.shape() == Skin.NoteShape.BLOCK_BORDERED) {
				drawTexBillboard(cam, front, 0f, s * 0.54f, SkinTextures.CLEAN_OVERLAY, 0xFFFFFF, appear, depthTested);
			}
			float frameAlpha = (float) Mth.clamp((1 - tt) / 0.16, 0, 1) * 0.92f;
			float appHalf = (float) (SIZE * scale * 0.54 * (1 + Math.max(0, tt) * 2.25));
			drawTexBillboard(cam, front, 0f, appHalf, SkinTextures.CLEAN_APPROACH, comboRgb, frameAlpha, depthTested);
			if (appear > 0.3f) {
				drawBillboardNumber(ps, buffers, cam, front, number, 0.068f * pop * scale, appear, !depthTested);
			}
		} else {
			// Classic concrete look
			ps.pushPose();
			ps.translate(front.x - cp.x, front.y - cp.y, front.z - cp.z);
			ps.mulPose(cam.rotation());
			float frameAlpha = (float) Mth.clamp((1 - tt) / 0.15, 0, 1) * 0.95f;
			float half = (float) (SIZE * scale * 0.55 * (1 + Math.max(0, tt) * 2.4));
			drawSquareFrame(ps.last().pose(), buffers.getBuffer(RenderType.debugQuads()), half, 0.07f * scale, comboRgb, frameAlpha);
			if (appear > 0.3f) {
				float ts = 0.075f * pop * scale;
				ps.scale(ts, -ts, ts);
				String num = String.valueOf(number);
				mc.font.drawInBatch(num, -mc.font.width(num) / 2f, -3.5f, 0xFFFFFFFF, true, ps.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
			}
			ps.popPose();
		}
	}

	private static void drawBillboardNumber(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 pos, int number,
											float scale, float alpha, boolean flushImmediately) {
		Minecraft mc = Minecraft.getInstance();
		Vec3 cp = cam.getPosition();
		int a = Math.round(Mth.clamp(alpha, 0f, 1f) * 255f);
		if (a < 8) return;
		ps.pushPose();
		ps.translate(pos.x - cp.x, pos.y - cp.y, pos.z - cp.z);
		ps.mulPose(cam.rotation());
		ps.scale(scale, -scale, scale);
		String num = String.valueOf(number);
		if (flushImmediately) RenderSystem.disableDepthTest();
		mc.font.drawInBatch(num, -mc.font.width(num) / 2f, -3.5f, (a << 24) | 0xFFFFFF, true, ps.last().pose(), buffers,
			flushImmediately ? Font.DisplayMode.SEE_THROUGH : Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
		ps.popPose();
		if (flushImmediately && buffers instanceof MultiBufferSource.BufferSource bs) {
			bs.endBatch();
			RenderSystem.enableDepthTest();
		}
	}

	/** Matte charcoal 3D cube with crisp combo-colored edge strips along all 12 edges. */
	private static void drawNeonCube(Camera cam, Vec3 pos, float yawWorld, float pitch, float roll, float size, int rgb, float alpha) {
		Vec3 cp = cam.getPosition();
		PoseStack ps = new PoseStack();
		ps.translate(pos.x - cp.x, pos.y - cp.y, pos.z - cp.z);
		ps.mulPose(Axis.YP.rotationDegrees(-yawWorld));
		ps.mulPose(Axis.XP.rotationDegrees(pitch));
		ps.mulPose(Axis.ZP.rotationDegrees(roll));
		ps.scale(size, size, size);
		Matrix4f m = ps.last().pose();

		int er = (rgb >> 16) & 255, eg = (rgb >> 8) & 255, eb = rgb & 255;
		int ea = Math.round(Mth.clamp(alpha, 0f, 1f) * 255f);
		// Subtle dark obsidian faces slightly tinted on the front face
		int br = 18 + er / 18, bg = 20 + eg / 18, bb = 26 + eb / 18;
		int fr = 24 + er / 10, fg = 26 + eg / 10, fb = 34 + eb / 10;
		int fa = Math.round(Mth.clamp(alpha * 0.95f, 0f, 1f) * 255f);

		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.enableDepthTest();
		RenderSystem.depthMask(true);
		RenderSystem.enableCull();
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.setShader(GameRenderer::getPositionColorShader);

		BufferBuilder buf = Tesselator.getInstance().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
		float h = 0.495f;
		// 6 cube faces
		faceQuad(buf, m, -h, -h, h,  h, -h, h,  h,  h, h, -h,  h, h, fr, fg, fb, fa); // front (+Z)
		faceQuad(buf, m,  h, -h, -h, -h, -h, -h, -h,  h, -h,  h,  h, -h, br, bg, bb, fa); // back (-Z)
		faceQuad(buf, m, -h,  h,  h,  h,  h,  h,  h,  h, -h, -h,  h, -h, br, bg, bb, fa); // top (+Y)
		faceQuad(buf, m, -h, -h, -h,  h, -h, -h,  h, -h,  h, -h, -h,  h, br, bg, bb, fa); // bottom (-Y)
		faceQuad(buf, m,  h, -h,  h,  h, -h, -h,  h,  h, -h,  h,  h,  h, br, bg, bb, fa); // right (+X)
		faceQuad(buf, m, -h, -h, -h, -h, -h,  h, -h,  h,  h, -h,  h, -h, br, bg, bb, fa); // left (-X)

		// 12 crisp glowing edge strips slightly outside the dark faces
		float e = 0.502f, t = 0.045f;
		// front (+Z) frame
		faceQuad(buf, m, -e, e - t, e,  e, e - t, e,  e, e, e, -e, e, e, er, eg, eb, ea);
		faceQuad(buf, m, -e, -e, e,     e, -e, e,     e, -e + t, e, -e, -e + t, e, er, eg, eb, ea);
		faceQuad(buf, m, -e, -e, e,    -e + t, -e, e, -e + t, e, e, -e, e, e, er, eg, eb, ea);
		faceQuad(buf, m, e - t, -e, e,  e, -e, e,      e, e, e, e - t, e, e, er, eg, eb, ea);
		// side edges connecting front to back on left/right/top/bottom
		faceQuad(buf, m, -e, e, -e, -e, e, e, -e + t, e, e, -e + t, e, -e, er, eg, eb, ea);
		faceQuad(buf, m, e - t, e, -e, e - t, e, e, e, e, e, e, e, -e, er, eg, eb, ea);
		faceQuad(buf, m, -e, -e, e, -e, -e, -e, -e + t, -e, -e, -e + t, -e, e, er, eg, eb, ea);
		faceQuad(buf, m, e - t, -e, e, e - t, -e, -e, e, -e, -e, e, -e, e, er, eg, eb, ea);

		faceQuad(buf, m, -e, -e, -e, -e, e, -e, -e, e, -e + t, -e, -e, -e + t, er, eg, eb, ea);
		faceQuad(buf, m, e, -e, -e + t, e, e, -e + t, e, e, -e, e, -e, -e, er, eg, eb, ea);
		faceQuad(buf, m, -e, e - t, -e, -e, e, -e, -e, e, e, -e, e - t, e, er, eg, eb, ea);
		faceQuad(buf, m, e, e - t, e, e, e, e, e, e, -e, e, e - t, -e, er, eg, eb, ea);

		MeshData mesh = buf.build();
		if (mesh != null) BufferUploader.drawWithShader(mesh);
		RenderSystem.disableBlend();
	}

	private static void faceQuad(BufferBuilder bb, Matrix4f m,
								 float x0, float y0, float z0, float x1, float y1, float z1,
								 float x2, float y2, float z2, float x3, float y3, float z3,
								 int r, int g, int b, int a) {
		bb.addVertex(m, x0, y0, z0).setColor(r, g, b, a);
		bb.addVertex(m, x1, y1, z1).setColor(r, g, b, a);
		bb.addVertex(m, x2, y2, z2).setColor(r, g, b, a);
		bb.addVertex(m, x3, y3, z3).setColor(r, g, b, a);
	}

	// ------------------------------------------------------------------ sliders

	static void cube(PoseStack ps, MultiBufferSource buffers, Vec3 cp, Vec3 pos, float yawWorld, float pitch, BlockState state, float size, float roll) {
		if (size <= 0.01f) return;
		ps.pushPose();
		ps.translate(pos.x - cp.x, pos.y - cp.y, pos.z - cp.z);
		ps.mulPose(Axis.YP.rotationDegrees(-yawWorld));
		ps.mulPose(Axis.XP.rotationDegrees(pitch));
		ps.mulPose(Axis.ZP.rotationDegrees(roll));
		ps.scale(size, size, size);
		ps.translate(-0.5f, -0.5f, -0.5f);
		Minecraft.getInstance().getBlockRenderer().renderSingleBlock(state, ps, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
		ps.popPose();
	}

	public static Vec3 drawSlider(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 anchor, float baseYaw, BbMap.Slider s, double[] cum,
								  double head, double t, double approach, int color, boolean[] tickHit, boolean tracking, boolean headDone, float scale) {
		return drawSlider(Skin.active(), ps, buffers, cam, anchor, baseYaw, s, cum, head, t, approach, color, tickHit, tracking ? 1f : 0f, headDone, scale, true);
	}

	public static Vec3 drawSlider(Skin skin, PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 anchor, float baseYaw, BbMap.Slider s, double[] cum,
								  double head, double t, double approach, int color, boolean[] tickHit, float followExpand, boolean headDone, float scale, boolean depthTested) {
		if (skin == null) skin = Skin.active();
		Vec3 cp = cam.getPosition();
		double now = System.nanoTime() / 1e9;
		double total = cum[cum.length - 1];
		double a = 0, b = Mth.clamp((t - (head - approach)) / (approach / 3), 0, 1);
		int pass = 0;
		double f = 0;
		if (t >= head) {
			pass = s.passAt(t - head);
			f = s.progressAt(t - head);
			if (pass == s.slides() - 1) {
				if (pass % 2 == 0) a = f;
				else b = f;
			}
		}
		float appear = (float) Mth.clamp((t - (head - approach)) / (approach * 0.2), 0, 1);

		if (skin.sliderStyle() == Skin.SliderStyle.CUBES) {
			drawSliderCubes(skin, ps, buffers, cam, anchor, baseYaw, s, cum, total, a, b, appear, color, tickHit, scale);
		} else {
			drawSliderRibbon(skin, cam, anchor, baseYaw, s, cum, total, a, b, appear, color, tickHit, scale, depthTested);
		}

		// End caps / reverse chevrons
		boolean moreReverses = pass < s.slides() - 1;
		if (moreReverses && b > 0.999 && pass % 2 == 0) {
			float[] e = s.at(1, cum);
			float[] ePrev = s.at(0.97, cum);
			Vec3 ep = pathPos(anchor, baseYaw, e[0], e[1], DIST + 0.12);
			Vec3 inDir = pathPos(anchor, baseYaw, ePrev[0], ePrev[1], DIST + 0.12).subtract(ep);
			float pulse = 1f + 0.08f * (float) Math.sin(now * 14);
			drawReverseChevron(skin, cam, ep, inDir, (float) (SIZE * 0.34 * scale * appear * pulse), appear, depthTested);
		}
		if (moreReverses && headDone && a < 0.001 && pass % 2 == 1) {
			float[] h0 = s.at(0, cum);
			float[] hNext = s.at(0.03, cum);
			Vec3 hp = pathPos(anchor, baseYaw, h0[0], h0[1], DIST + 0.12);
			Vec3 inDir = pathPos(anchor, baseYaw, hNext[0], hNext[1], DIST + 0.12).subtract(hp);
			float pulse = 1f + 0.08f * (float) Math.sin(now * 14);
			drawReverseChevron(skin, cam, hp, inDir, (float) (SIZE * 0.34 * scale * appear * pulse), appear, depthTested);
		}

		// Slider ball + follow ring
		float[] bp = s.at(f, cum);
		Vec3 ball = pathPos(anchor, baseYaw, bp[0], bp[1], DIST);
		if (t >= head && t < head + s.duration()) {
			int comboRgb = skin.color(color);
			if (skin.sliderStyle() == Skin.SliderStyle.CUBES) {
				cube(ps, buffers, cp, ball, baseYaw + bp[0], bp[1], skin.block(color), (float) (SIZE * 0.8 * scale), (float) (now * 220 % 360));
			} else {
				int ballRgb = skin.whiteSliderBall() ? 0xFFFFFF : comboRgb;
				drawTexBillboard(cam, ball, 0f, (float) (SIZE * 0.44 * scale), skin.sliderBallTex(), ballRgb, 0.96f, depthTested);
			}
			float followHalf = (float) (SIZE * scale * 0.54 * Mth.lerp(followExpand, 1.05f, 2.05f));
			float followAlpha = Mth.lerp(followExpand, 0.38f, 0.92f);
			int followRgb = skin.approachWhite() ? 0xFFFFFF : (followExpand > 0.5f ? 0xFFFFFF : comboRgb);
			drawTexBillboard(cam, ball, 0f, followHalf, skin.approachTex(), followRgb, followAlpha, depthTested);
		}
		return ball;
	}

	private static void drawReverseChevron(Skin skin, Camera cam, Vec3 pos, Vec3 inDir, float half, float alpha, boolean depthTested) {
		Vector3f right = new Vector3f(1f, 0f, 0f).rotate(cam.rotation());
		Vector3f up = new Vector3f(0f, 1f, 0f).rotate(cam.rotation());
		double dx = inDir.x * right.x + inDir.y * right.y + inDir.z * right.z;
		double dy = inDir.x * up.x + inDir.y * up.y + inDir.z * up.z;
		float deg = (float) Math.toDegrees(Math.atan2(dy, dx));
		drawTexBillboard(cam, pos, deg, half, skin.reverseArrowTex(), 0xFFFFFF, alpha, depthTested);
	}

	private static void drawSliderCubes(Skin skin, PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 anchor, float baseYaw,
										BbMap.Slider s, double[] cum, double total, double a, double b, float appear, int color,
										boolean[] tickHit, float scale) {
		Vec3 cp = cam.getPosition();
		double stepDeg = Math.toDegrees(RAIL_STEP / DIST);
		int cubes = Math.max(2, (int) Math.ceil(total / stepDeg) + 1);
		float railSize = (float) (SIZE * 0.45 * scale * appear);
		for (int i = 0; i < cubes; i++) {
			double fi = i / (double) (cubes - 1);
			if (fi < a - 1e-6 || fi > b + 1e-6) continue;
			float[] yp = s.at(fi, cum);
			cube(ps, buffers, cp, pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.6), baseYaw + yp[0], yp[1], skin.railBlock(color), railSize, 0);
		}
		float[] ticks = s.ticks();
		for (int k = 0; k < ticks.length; k++) {
			if (tickHit != null && k < tickHit.length && tickHit[k]) continue;
			if (ticks[k] < a - 1e-6 || ticks[k] > b + 1e-6) continue;
			float[] yp = s.at(ticks[k], cum);
			cube(ps, buffers, cp, pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.3), baseYaw + yp[0], yp[1], TICK, (float) (SIZE * 0.3 * scale * appear), 45);
		}
		if (b > 0.999) {
			float[] e = s.at(1, cum);
			cube(ps, buffers, cp, pathPos(anchor, baseYaw, e[0], e[1], DIST + 0.2), baseYaw + e[0], e[1], skin.block(color), (float) (SIZE * 0.75 * scale * appear), 0);
		}
	}

	/** Continuous smooth ribbon slider with outer border, translucent inner track, rounded caps, and crisp tick dots. */
	private static void drawSliderRibbon(Skin skin, Camera cam, Vec3 anchor, float baseYaw, BbMap.Slider s, double[] cum,
										 double total, double a, double b, float appear, int color, boolean[] tickHit,
										 float scale, boolean depthTested) {
		if (b - a < 1e-4 || appear <= 0.01f) return;
		Vec3 cp = cam.getPosition();
		int segs = Mth.clamp((int) Math.ceil((b - a) * total / 1.5), 14, 96);
		Vec3[] pts = new Vec3[segs + 1];
		Vec3[] tangents = new Vec3[segs + 1];
		Vec3[] normals = new Vec3[segs + 1];
		for (int i = 0; i <= segs; i++) {
			double fi = Mth.lerp(i / (double) segs, a, b);
			float[] yp = s.at(fi, cum);
			pts[i] = pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.28).subtract(cp);
		}
		Vec3 fallbackN = new Vec3(0, 1, 0);
		for (int i = 0; i <= segs; i++) {
			Vec3 tVec = i == 0 ? pts[1].subtract(pts[0])
				: i == segs ? pts[segs].subtract(pts[segs - 1])
				: pts[i + 1].subtract(pts[i - 1]);
			double tl = tVec.length();
			tangents[i] = tl > 1e-6 ? tVec.scale(1.0 / tl) : (i > 0 ? tangents[i - 1] : new Vec3(1, 0, 0));
			Vec3 vDir = pts[i].lengthSqr() > 1e-6 ? pts[i].normalize() : new Vec3(0, 0, 1);
			Vec3 n = tangents[i].cross(vDir);
			double nl = n.length();
			if (nl > 1e-5) {
				normals[i] = n.scale(1.0 / nl);
				fallbackN = normals[i];
			} else {
				normals[i] = fallbackN;
			}
		}

		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		if (depthTested) RenderSystem.enableDepthTest();
		else RenderSystem.disableDepthTest();
		RenderSystem.depthMask(false);
		RenderSystem.disableCull();
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.setShader(GameRenderer::getPositionColorShader);

		int comboRgb = skin.color(color);
		int borderRgb = skin.sliderBorderRgb() < 0 ? comboRgb : skin.sliderBorderRgb();
		float borderW = (float) (SIZE * 0.45 * scale * appear);
		float trackW = (float) (SIZE * 0.37 * scale * appear);

		drawRibbonMesh(pts, tangents, normals, borderW, borderRgb, skin.sliderBorderAlpha() * appear);
		drawRibbonMesh(pts, tangents, normals, trackW, skin.sliderTrackRgb(), skin.sliderTrackAlpha() * appear);
		if (skin.sliderCoreLine()) {
			drawRibbonMesh(pts, tangents, normals, (float) (SIZE * 0.055 * scale * appear), comboRgb, 0.9f * appear);
		}

		RenderSystem.depthMask(true);
		RenderSystem.enableDepthTest();
		RenderSystem.enableCull();
		RenderSystem.disableBlend();

		// Ticks on top of the ribbon
		float[] ticks = s.ticks();
		float tickHalf = (float) (SIZE * 0.14 * scale * appear);
		for (int k = 0; k < ticks.length; k++) {
			if (tickHit != null && k < tickHit.length && tickHit[k]) continue;
			if (ticks[k] < a - 1e-6 || ticks[k] > b + 1e-6) continue;
			float[] yp = s.at(ticks[k], cum);
			Vec3 tp = pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.16);
			drawTexBillboard(cam, tp, 0f, tickHalf, SkinTextures.SOFT_DOT, 0xFFFFFF, 0.92f * appear, depthTested);
		}
	}

	private static void drawRibbonMesh(Vec3[] pts, Vec3[] tangents, Vec3[] normals, float hw, int rgb, float alpha) {
		if (hw <= 0.002f || alpha <= 0.004f) return;
		int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255, a = Math.round(Mth.clamp(alpha, 0f, 1f) * 255f);
		BufferBuilder bb = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
		int n = pts.length - 1;
		// Body strip as triangles
		for (int i = 0; i < n; i++) {
			Vec3 p0 = pts[i], p1 = pts[i + 1];
			Vec3 o0 = normals[i].scale(hw), o1 = normals[i + 1].scale(hw);
			float x0a = (float) (p0.x + o0.x), y0a = (float) (p0.y + o0.y), z0a = (float) (p0.z + o0.z);
			float x0b = (float) (p0.x - o0.x), y0b = (float) (p0.y - o0.y), z0b = (float) (p0.z - o0.z);
			float x1a = (float) (p1.x + o1.x), y1a = (float) (p1.y + o1.y), z1a = (float) (p1.z + o1.z);
			float x1b = (float) (p1.x - o1.x), y1b = (float) (p1.y - o1.y), z1b = (float) (p1.z - o1.z);
			bb.addVertex(x0a, y0a, z0a).setColor(r, g, b, a);
			bb.addVertex(x0b, y0b, z0b).setColor(r, g, b, a);
			bb.addVertex(x1a, y1a, z1a).setColor(r, g, b, a);
			bb.addVertex(x0b, y0b, z0b).setColor(r, g, b, a);
			bb.addVertex(x1b, y1b, z1b).setColor(r, g, b, a);
			bb.addVertex(x1a, y1a, z1a).setColor(r, g, b, a);
		}
		// Rounded semicircular end caps (10 segments each)
		addCapFan(bb, pts[0], tangents[0].scale(-1), normals[0], hw, r, g, b, a);
		addCapFan(bb, pts[n], tangents[n], normals[n], hw, r, g, b, a);
		MeshData mesh = bb.build();
		if (mesh != null) BufferUploader.drawWithShader(mesh);
	}

	private static void addCapFan(BufferBuilder bb, Vec3 c, Vec3 outT, Vec3 norm, float hw, int r, int g, int b, int a) {
		int capSegs = 10;
		float cx = (float) c.x, cy = (float) c.y, cz = (float) c.z;
		for (int i = 0; i < capSegs; i++) {
			double a0 = Math.PI * i / capSegs;
			double a1 = Math.PI * (i + 1) / capSegs;
			Vec3 d0 = norm.scale(Math.cos(a0) * hw).add(outT.scale(Math.sin(a0) * hw));
			Vec3 d1 = norm.scale(Math.cos(a1) * hw).add(outT.scale(Math.sin(a1) * hw));
			bb.addVertex(cx, cy, cz).setColor(r, g, b, a);
			bb.addVertex((float) (c.x + d0.x), (float) (c.y + d0.y), (float) (c.z + d0.z)).setColor(r, g, b, a);
			bb.addVertex((float) (c.x + d1.x), (float) (c.y + d1.y), (float) (c.z + d1.z)).setColor(r, g, b, a);
		}
	}

	// ------------------------------------------------------------------ follow points & hit bursts

	/** Subtle dotted arc guiding the eye from one hit object to the next inside the same combo. */
	public static void drawFollowPoints(Camera cam, Vec3 anchor, float baseYaw, BbMap.Note from, BbMap.Note to, double t, double approach) {
		double start = from.end();
		double end = to.t();
		if (end - start > 1.2 || end - start < 0.05) return;
		if (t < start - approach * 0.55 || t > end) return;

		BbMap.Slider sl = from.slider();
		float[] fromYp;
		if (sl != null && sl.slides() % 2 == 1 && sl.yaw().length > 0) {
			int last = sl.yaw().length - 1;
			fromYp = new float[]{sl.yaw()[last], sl.pitch()[last]};
		} else {
			fromYp = new float[]{from.yaw(), from.pitch()};
		}
		double distDeg = Math.hypot(to.yaw() - fromYp[0], to.pitch() - fromYp[1]);
		if (distDeg < 6.0) return;

		int dots = Mth.clamp((int) (distDeg / 7.5), 2, 6);
		for (int i = 1; i <= dots; i++) {
			double frac = 0.18 + 0.64 * (i / (double) (dots + 1));
			double dotTime = Mth.lerp(frac, start, end);
			double fadeIn = Mth.clamp((t - (dotTime - approach * 0.6)) / (approach * 0.25), 0, 1);
			double fadeOut = Mth.clamp((end - t) / Math.max(0.08, (end - start) * 0.35), 0, 1);
			if (t > dotTime) fadeOut *= Mth.clamp(1.0 - (t - dotTime) / 0.12, 0, 1);
			float alpha = (float) (fadeIn * fadeOut * 0.45);
			if (alpha <= 0.02f) continue;

			float y = (float) Mth.lerp(frac, fromYp[0], to.yaw());
			float p = (float) Mth.lerp(frac, fromYp[1], to.pitch());
			Vec3 pos = pathPos(anchor, baseYaw, y, p, DIST + 0.45);
			float half = (float) (SIZE * 0.085 * (0.75 + 0.25 * fadeIn));
			drawTexBillboard(cam, pos, 0f, half, SkinTextures.SOFT_DOT, 0xFFFFFF, alpha, false);
		}
	}

	public static void drawHitBurst(Skin skin, Camera cam, Vec3 pos, int color, float age) {
		Skin.HitEffect fx = skin.hitEffect();
		if (fx == Skin.HitEffect.NONE || fx == Skin.HitEffect.BLOCKS) return;

		if (fx == Skin.HitEffect.RING) {
			float dur = 0.18f;
			if (age >= dur) return;
			float k = age / dur;
			float ease = 1f - (1f - k) * (1f - k) * (1f - k);
			float half = (float) (SIZE * (0.54f + 0.38f * ease));
			float alpha = (1f - k) * 0.72f;
			int rgb = skin.shape() == Skin.NoteShape.CIRCLE ? 0xFFFFFF : skin.color(color);
			drawTexBillboard(cam, pos, 0f, half, SkinTextures.HIT_RING, rgb, alpha, false);
			return;
		}

		// SPARKS (Neon Block)
		float dur = 0.22f;
		if (age >= dur) return;
		float k = age / dur;
		float ease = 1f - (1f - k) * (1f - k);
		float alpha = (1f - k) * 0.85f;
		int rgb = skin.color(color);
		drawTexBillboard(cam, pos, 0f, (float) (SIZE * (0.52f + 0.42f * ease)), SkinTextures.CLEAN_APPROACH, rgb, alpha * 0.8f, false);

		Vec3 cp = cam.getPosition();
		Vector3f right = new Vector3f(1f, 0f, 0f).rotate(cam.rotation());
		Vector3f up = new Vector3f(0f, 1f, 0f).rotate(cam.rotation());
		float dist = (float) (SIZE * (0.36f + 0.72f * ease));
		float dotHalf = (float) (SIZE * 0.075f * (1f - 0.5f * k));
		for (int i = 0; i < 8; i++) {
			double ang = i * (Math.PI / 4.0) + 0.2;
			double ox = Math.cos(ang) * dist, oy = Math.sin(ang) * dist;
			Vec3 sp = pos.add(right.x * ox + up.x * oy, right.y * ox + up.y * oy, right.z * ox + up.z * oy);
			drawTexBillboard(cam, sp, 0f, dotHalf, SkinTextures.SOFT_DOT, rgb, alpha, false);
		}
	}

	// ------------------------------------------------------------------ shared helpers

	public static void drawText(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 pos, String text, int argb, float size, Font.DisplayMode mode) {
		Minecraft mc = Minecraft.getInstance();
		Vec3 cp = cam.getPosition();
		ps.pushPose();
		ps.translate(pos.x - cp.x, pos.y - cp.y, pos.z - cp.z);
		ps.mulPose(cam.rotation());
		ps.scale(size, -size, size);
		mc.font.drawInBatch(text, -mc.font.width(text) / 2f, -4f, argb, true, ps.last().pose(), buffers, mode, 0, LightTexture.FULL_BRIGHT);
		ps.popPose();
	}

	public static void drawSquareFrame(Matrix4f m, VertexConsumer vc, float h, float th, int rgb, float alpha) {
		int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, a = (int) (alpha * 255);
		if (a <= 2) return;
		quad(m, vc, -h, h - th, h, h, r, g, b, a);
		quad(m, vc, -h, -h, h, -h + th, r, g, b, a);
		quad(m, vc, -h, -h + th, -h + th, h - th, r, g, b, a);
		quad(m, vc, h - th, -h + th, h, h - th, r, g, b, a);
	}

	public static void drawRectFrame(Matrix4f m, VertexConsumer vc, float hw, float hh, float th, int rgb, float alpha) {
		int r = rgb >> 16 & 255, g = rgb >> 8 & 255, b = rgb & 255, a = (int) (alpha * 255);
		quad(m, vc, -hw, hh - th, hw, hh, r, g, b, a);
		quad(m, vc, -hw, -hh, hw, -hh + th, r, g, b, a);
		quad(m, vc, -hw, -hh + th, -hw + th, hh - th, r, g, b, a);
		quad(m, vc, hw - th, -hh + th, hw, hh - th, r, g, b, a);
	}

	public static void quad(Matrix4f m, VertexConsumer vc, float x0, float y0, float x1, float y1, int r, int g, int b, int a) {
		vc.addVertex(m, x0, y0, 0).setColor(r, g, b, a);
		vc.addVertex(m, x1, y0, 0).setColor(r, g, b, a);
		vc.addVertex(m, x1, y1, 0).setColor(r, g, b, a);
		vc.addVertex(m, x0, y1, 0).setColor(r, g, b, a);
	}

	public static void flushLitFromCamera(MultiBufferSource.BufferSource buffers, Camera cam) {
		Vec3 back = Vec3.directionFromRotation(cam.getXRot(), cam.getYRot()).reverse();
		Vector3f light = new Vector3f((float) back.x, (float) back.y + 0.25f, (float) back.z).normalize();
		RenderSystem.setShaderLights(light, light);
		buffers.endBatch();
		com.mojang.blaze3d.platform.Lighting.setupLevel();
	}

	static float easeOutBack(float x) {
		float c1 = 1.70158f, c3 = c1 + 1;
		return 1 + c3 * (float) Math.pow(x - 1, 3) + c1 * (float) Math.pow(x - 1, 2);
	}
}
