package dev.blockbeat;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import dev.blockbeat.map.BbMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Draws notes (block + approach square + combo number) and popups. Shared by the local game and duel spectating. */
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

	private NoteRenderer() {}

	public static Vec3 notePos(Vec3 anchor, float baseYaw, float yaw, float pitch) {
		return anchor.add(Vec3.directionFromRotation(pitch, baseYaw + yaw).scale(DIST));
	}

	/**
	 * @param tt         (noteTime - now) / approach: 1 when the note appears, 0 when it must be hit
	 * @param missFade   1 normally; for a missed note fades 1 → 0
	 * @param scale      overall size multiplier (spectator view of other players can be smaller)
	 */
	public static void drawNote(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 pos, float yawWorld, float pitch,
								int color, int number, double tt, boolean missed, float missFade, double shake, float scale) {
		Minecraft mc = Minecraft.getInstance();
		Vec3 cp = cam.getPosition();
		double now = System.nanoTime() / 1e9;
		float appear = (float) Mth.clamp((1 - tt) / 0.2, 0, 1);
		float pop = easeOutBack(appear) * (missed ? missFade : 1);
		float s = (float) SIZE * pop * scale;
		Vec3 p = pos.add(shake > 0 ? Math.sin(now * 70) * shake * 0.5 : 0, missed ? -(1 - missFade) * 0.6 : 0, 0);
		double rx = p.x - cp.x, ry = p.y - cp.y, rz = p.z - cp.z;
		if (s > 0.01f) {
			ps.pushPose();
			ps.translate(rx, ry, rz);
			ps.mulPose(Axis.YP.rotationDegrees(-yawWorld));
			ps.mulPose(Axis.XP.rotationDegrees(pitch));
			ps.mulPose(Axis.ZP.rotationDegrees((float) Math.sin(now * 2 + number) * 4));
			ps.scale(s, s, s);
			ps.translate(-0.5f, -0.5f, -0.5f);
			mc.getBlockRenderer().renderSingleBlock(missed ? MISS_BLOCK : BLOCKS[color], ps, buffers, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY);
			ps.popPose();
		}
		if (missed) return;
		Vec3 toCam = cp.subtract(p).normalize().scale(SIZE * 0.8 * scale);
		ps.pushPose();
		ps.translate(rx + toCam.x, ry + toCam.y, rz + toCam.z);
		ps.mulPose(cam.rotation());
		float frameAlpha = (float) Mth.clamp((1 - tt) / 0.15, 0, 1) * 0.95f;
		float half = (float) (SIZE * scale * 0.55 * (1 + Math.max(0, tt) * 2.4));
		drawSquareFrame(ps.last().pose(), buffers.getBuffer(RenderType.debugQuads()), half, 0.07f * scale, COLORS[color], frameAlpha);
		if (appear > 0.3f) {
			float ts = 0.075f * pop * scale;
			ps.scale(ts, -ts, ts);
			String num = String.valueOf(number);
			mc.font.drawInBatch(num, -mc.font.width(num) / 2f, -3.5f, 0xFFFFFFFF, true, ps.last().pose(), buffers, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
		}
		ps.popPose();
	}

	// ------------------------------------------------------------------ sliders

	/** Translucent rail blocks, one per combo colour. */
	public static final BlockState[] RAIL = {
		Blocks.PINK_STAINED_GLASS.defaultBlockState(), Blocks.LIGHT_BLUE_STAINED_GLASS.defaultBlockState(),
		Blocks.YELLOW_STAINED_GLASS.defaultBlockState(), Blocks.ORANGE_STAINED_GLASS.defaultBlockState()};
	static final BlockState TICK = Blocks.WHITE_CONCRETE.defaultBlockState();
	static final double RAIL_STEP = 0.5; // blocks between rail cubes

	public static Vec3 pathPos(Vec3 anchor, float baseYaw, float yaw, float pitch, double dist) {
		return anchor.add(Vec3.directionFromRotation(pitch, baseYaw + yaw).scale(dist));
	}

	/** One small block facing the viewer's direction, rotated {@code roll} degrees around its own axis. */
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

	/**
	 * Draws a slider's body, ticks, end caps and (once it started) the ball. The head itself is drawn with
	 * {@link #drawNote} while it hasn't been hit.
	 *
	 * @param t        song time; @param head the note's time; @param approach seconds the note is visible before the head
	 * @param tickHit  ticks already collected on the current pass (null = none)
	 * @param tracking whether the ball is being followed (big follow square)
	 * @param headDone the head was hit or missed (a start cap replaces it)
	 * @return the ball position (or the head position before it starts)
	 */
	public static Vec3 drawSlider(PoseStack ps, MultiBufferSource buffers, Camera cam, Vec3 anchor, float baseYaw, BbMap.Slider s, double[] cum,
								  double head, double t, double approach, int color, boolean[] tickHit, boolean tracking, boolean headDone, float scale) {
		Vec3 cp = cam.getPosition();
		double now = System.nanoTime() / 1e9;
		double total = cum[cum.length - 1];
		// visible part of the body: snakes in while approaching, snakes out behind the ball on the last pass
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
		double stepDeg = Math.toDegrees(RAIL_STEP / DIST);
		int cubes = Math.max(2, (int) Math.ceil(total / stepDeg) + 1);
		float railSize = (float) (SIZE * 0.45 * scale * appear);
		for (int i = 0; i < cubes; i++) {
			double fi = i / (double) (cubes - 1);
			if (fi < a - 1e-6 || fi > b + 1e-6) continue;
			float[] yp = s.at(fi, cum);
			cube(ps, buffers, cp, pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.6), baseYaw + yp[0], yp[1], RAIL[color], railSize, 0);
		}
		// ticks still to collect on this pass
		float[] ticks = s.ticks();
		for (int k = 0; k < ticks.length; k++) {
			if (tickHit != null && k < tickHit.length && tickHit[k]) continue;
			if (ticks[k] < a - 1e-6 || ticks[k] > b + 1e-6) continue;
			float[] yp = s.at(ticks[k], cum);
			cube(ps, buffers, cp, pathPos(anchor, baseYaw, yp[0], yp[1], DIST + 0.3), baseYaw + yp[0], yp[1], TICK, (float) (SIZE * 0.3 * scale * appear), 45);
		}
		// end caps; "«"/"»" marks the end the ball will bounce back from
		boolean moreReverses = pass < s.slides() - 1;
		float capSize = (float) (SIZE * 0.75 * scale * appear);
		if (b > 0.999) {
			float[] e = s.at(1, cum);
			Vec3 ep = pathPos(anchor, baseYaw, e[0], e[1], DIST + 0.2);
			cube(ps, buffers, cp, ep, baseYaw + e[0], e[1], BLOCKS[color], capSize, (float) (now * 40 % 360));
			if (moreReverses && pass % 2 == 0) drawText(ps, buffers, cam, ep.add(cp.subtract(ep).normalize().scale(SIZE * 0.6)), "«", 0xFFFFFFFF, 0.08f * scale, Font.DisplayMode.NORMAL);
		}
		if (headDone && a < 0.001) {
			float[] h0 = s.at(0, cum);
			Vec3 hp = pathPos(anchor, baseYaw, h0[0], h0[1], DIST + 0.2);
			cube(ps, buffers, cp, hp, baseYaw + h0[0], h0[1], BLOCKS[color], capSize, 0);
			if (moreReverses && pass % 2 == 1) drawText(ps, buffers, cam, hp.add(cp.subtract(hp).normalize().scale(SIZE * 0.6)), "»", 0xFFFFFFFF, 0.08f * scale, Font.DisplayMode.NORMAL);
		}
		// ball + follow square
		float[] bp = s.at(f, cum);
		Vec3 ball = pathPos(anchor, baseYaw, bp[0], bp[1], DIST);
		if (t >= head && t < head + s.duration()) {
			cube(ps, buffers, cp, ball, baseYaw + bp[0], bp[1], BLOCKS[color], (float) (SIZE * 0.8 * scale), (float) (now * 220 % 360));
			Vec3 toCam = cp.subtract(ball).normalize().scale(SIZE * 0.8 * scale);
			ps.pushPose();
			ps.translate(ball.x - cp.x + toCam.x, ball.y - cp.y + toCam.y, ball.z - cp.z + toCam.z);
			ps.mulPose(cam.rotation());
			float half = (float) (SIZE * scale * 0.55 * (tracking ? 2.2 : 1.1));
			drawSquareFrame(ps.last().pose(), buffers.getBuffer(RenderType.debugQuads()), half, 0.07f * scale, tracking ? 0xFFFFFF : COLORS[color], tracking ? 0.9f : 0.35f);
			ps.popPose();
		}
		return ball;
	}

	/** Billboard text at a world position (popups, name plates). */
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

	/** Flush with the block faces lit from the viewer, so the face you aim at shows its true colour. */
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
