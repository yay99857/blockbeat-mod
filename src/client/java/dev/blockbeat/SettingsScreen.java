package dev.blockbeat;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.Util;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * In-game settings screen (/blockbeat settings, or via BrowseScreen).
 * Designed to fit cleanly at 854x480 (GUI scale 2 -> 427x240) as well as 1080p+,
 * with a live preview of background dim, active skin, slider style, and crosshair.
 */
public final class SettingsScreen extends Screen {
	private enum Tab { VISUAL, GAMEPLAY, AUDIO }

	private final Screen parent;
	private Tab tab = Tab.VISUAL;
	private String statusNote = "";
	private long statusUntil;

	public SettingsScreen(Screen parent) {
		super(Component.literal("BlockBeat — Settings"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		clearWidgets();
		int w = Math.min(396, width - 16);
		int x0 = (width - w) / 2;
		boolean showPreview = width >= 370;
		int colW = showPreview ? 230 : Math.min(260, w);

		// Top tabs
		Tab[] tabs = Tab.values();
		String[] tabLabels = {"Visual", "Gameplay", "Audio"};
		int tw = (colW - 8) / 3;
		for (int i = 0; i < tabs.length; i++) {
			Tab tb = tabs[i];
			Button b = Button.builder(Component.literal(tabLabels[i]), btn -> {
				tab = tb;
				rebuildWidgets();
			}).bounds(x0 + i * (tw + 4), 22, tw, 18).build();
			b.active = tab != tb;
			addRenderableWidget(b);
		}

		int y = 48;
		int row = 21;
		int halfW = (colW - 4) / 2;

		switch (tab) {
			case VISUAL -> {
				Skin active = Skin.active();
				addRenderableWidget(Button.builder(Component.literal("Skin: " + active.displayName()), btn -> {
					List<Skin> all = Skin.list();
					int idx = 0;
					for (int i = 0; i < all.size(); i++) if (all.get(i).id().equals(active.id())) idx = i;
					Skin next = all.get((idx + 1) % all.size());
					Skin.select(next.id());
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y, colW, 18).build());

				addRenderableWidget(slider(x0, y + row, colW, 18, Config.bgDim,
					v -> "Background Dim: " + Math.round(v * 100) + "%",
					v -> Config.bgDim = v.floatValue(), null));

				addRenderableWidget(slider(x0, y + row * 2, colW, 18, Config.duelDim,
					v -> "Duel Dim: " + Math.round(v * 100) + "%",
					v -> Config.duelDim = v.floatValue(), null));

				addRenderableWidget(Button.builder(Component.literal("Crosshair: " + cap(Config.crosshairStyle)), btn -> {
					int idx = Config.CROSSHAIR_STYLES.indexOf(Config.crosshairStyle);
					Config.crosshairStyle = Config.CROSSHAIR_STYLES.get((idx + 1) % Config.CROSSHAIR_STYLES.size());
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y + row * 3, halfW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Color: " + colorName(Config.crosshairColor)), btn -> {
					int idx = 0;
					for (int i = 0; i < Config.CROSSHAIR_COLORS.length; i++) if (Config.CROSSHAIR_COLORS[i] == Config.crosshairColor) idx = i;
					Config.crosshairColor = Config.CROSSHAIR_COLORS[(idx + 1) % Config.CROSSHAIR_COLORS.length];
					Config.save();
					rebuildWidgets();
				}).bounds(x0 + halfW + 4, y + row * 3, colW - halfW - 4, 18).build());

				addRenderableWidget(slider(x0, y + row * 4, colW, 18, (Config.crosshairSize - 0.5) / 1.5,
					v -> String.format(Locale.ROOT, "Crosshair Size: %.2fx", 0.5 + v * 1.5),
					v -> Config.crosshairSize = (float) (0.5 + v * 1.5), null));

				addRenderableWidget(Button.builder(Component.literal("Hide Hand: " + onOff(Config.hideHand)), btn -> {
					Config.hideHand = !Config.hideHand;
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y + row * 5, halfW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Hide HUD: " + onOff(Config.hideVanillaHud)), btn -> {
					Config.hideVanillaHud = !Config.hideVanillaHud;
					Config.save();
					rebuildWidgets();
				}).bounds(x0 + halfW + 4, y + row * 5, colW - halfW - 4, 18).build());
			}
			case GAMEPLAY -> {
				double sizeNorm = (Config.noteSize - NoteRenderer.MIN_SIZE) / (NoteRenderer.MAX_SIZE - NoteRenderer.MIN_SIZE);
				addRenderableWidget(slider(x0, y, colW, 18, sizeNorm,
					v -> String.format(Locale.ROOT, "Solo Note Size: %.2f blocks", NoteRenderer.MIN_SIZE + v * (NoteRenderer.MAX_SIZE - NoteRenderer.MIN_SIZE)),
					v -> {
						Config.noteSize = NoteRenderer.MIN_SIZE + v * (NoteRenderer.MAX_SIZE - NoteRenderer.MIN_SIZE);
						Config.syncToGame();
					}, null));

				addRenderableWidget(Button.builder(Component.literal("Follow Points: " + onOff(Config.followPoints)), btn -> {
					Config.followPoints = !Config.followPoints;
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y + row, colW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Hide 300s: " + onOff(Config.hide300)), btn -> {
					Config.hide300 = !Config.hide300;
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y + row * 2, colW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Hit Error Bar: " + onOff(Config.hitErrorBar)), btn -> {
					Config.hitErrorBar = !Config.hitErrorBar;
					Config.save();
					rebuildWidgets();
				}).bounds(x0, y + row * 3, halfW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Key Overlay: " + onOff(Config.keyOverlay)), btn -> {
					Config.keyOverlay = !Config.keyOverlay;
					Config.save();
					rebuildWidgets();
				}).bounds(x0 + halfW + 4, y + row * 3, colW - halfW - 4, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Reload Skins"), btn -> {
					Skin.reload();
					statusNote = "Loaded " + Skin.list().size() + " skins";
					statusUntil = System.nanoTime() + 3_000_000_000L;
					rebuildWidgets();
				}).bounds(x0, y + row * 4, halfW, 18).build());

				addRenderableWidget(Button.builder(Component.literal("Skins Folder"), btn -> {
					Util.getPlatform().openPath(Skin.skinsDir());
					statusNote = "Opened blockbeat/skins/";
					statusUntil = System.nanoTime() + 3_000_000_000L;
				}).bounds(x0 + halfW + 4, y + row * 4, colW - halfW - 4, 18).build());
			}
			case AUDIO -> {
				addRenderableWidget(slider(x0, y, colW, 18, (Config.offsetMs + 300.0) / 600.0,
					v -> {
						int ms = (int) Math.round(-300.0 + v * 600.0);
						return String.format("Audio Offset: %+d ms", ms);
					},
					v -> {
						Config.offsetMs = (int) Math.round(-300.0 + v * 600.0);
						Config.syncToGame();
					}, null));

				addRenderableWidget(Button.builder(Component.literal("Hitsound Kit: " + cap(Config.hitsoundKit)), btn -> {
					int idx = Config.HITSOUND_KITS.indexOf(Config.hitsoundKit);
					Config.hitsoundKit = Config.HITSOUND_KITS.get((idx + 1) % Config.HITSOUND_KITS.size());
					Config.save();
					Hitsounds.preview();
					rebuildWidgets();
				}).bounds(x0, y + row, colW, 18).build());

				addRenderableWidget(slider(x0, y + row * 2, colW, 18, Config.hitsoundVolume,
					v -> "Hitsound Volume: " + Math.round(v * 100) + "%",
					v -> Config.hitsoundVolume = v.floatValue(),
					Hitsounds::preview));
			}
		}

		// Bottom action bar
		int by = height - 26;
		addRenderableWidget(Button.builder(Component.literal("Reset Defaults"), btn -> {
			Config.resetDefaults();
			Skin.select(Config.skin);
			Config.save();
			rebuildWidgets();
		}).bounds(x0, by, 104, 18).build());

		addRenderableWidget(Button.builder(Component.literal("Done"), btn -> onClose()).bounds(x0 + w - 72, by, 72, 18).build());
	}

	@Override
	public void onClose() {
		Config.save();
		if (minecraft != null) minecraft.setScreen(parent);
	}

	@Override
	public void render(GuiGraphics g, int mx, int my, float delta) {
		super.render(g, mx, my, delta);
		int w = Math.min(396, width - 16);
		int x0 = (width - w) / 2;

		g.drawCenteredString(font, title, width / 2, 8, 0xFFFACC15);

		if (width >= 370) {
			int px = x0 + 238;
			int pw = x0 + w - px;
			int py = 48;
			int ph = 123;
			renderPreview(g, px, py, pw, ph);
		}

		if (tab == Tab.AUDIO) {
			g.drawString(font, "Custom skins: blockbeat/skins/<name>/", x0, 122, 0xFF94A3B8, false);
		}
		if (!statusNote.isEmpty() && System.nanoTime() < statusUntil) {
			g.drawCenteredString(font, statusNote, width / 2, height - 40, 0xFF7FD8FF);
		}
	}

	private void renderPreview(GuiGraphics g, int px, int py, int pw, int ph) {
		Skin skin = Skin.active();
		g.fill(px, py, px + pw, py + ph, 0xFF0B0E14);

		// Simulated Minecraft sky & horizon inside the preview
		int horizon = py + (int) (ph * 0.62f);
		g.fillGradient(px + 1, py + 1, px + pw - 1, horizon, 0xFF5D9CE6, 0xFFAAD6FA);
		g.fill(px + 1, horizon, px + pw - 1, horizon + 6, 0xFF568B3C);
		g.fill(px + 1, horizon + 6, px + pw - 1, py + ph - 16, 0xFF3E612D);

		// Real-time Background Dim preview
		int dimAlpha = Math.round(Mth.clamp(Config.bgDim, 0f, 0.96f) * 255f);
		if (dimAlpha > 0) g.fill(px + 1, py + 1, px + pw - 1, py + ph - 16, (dimAlpha << 24) | 0x06080C);

		// Mini slider track preview (left -> center-right)
		int c1x = px + Math.round(pw * 0.30f), c1y = py + Math.round(ph * 0.44f);
		int c2x = px + Math.round(pw * 0.72f), c2y = py + Math.round(ph * 0.44f);
		if (skin.sliderStyle() == Skin.SliderStyle.RIBBON) {
			int border = 0xFF000000 | (skin.sliderBorderRgb() < 0 ? skin.color(0) : skin.sliderBorderRgb());
			int track = (Math.round(skin.sliderTrackAlpha() * 255) << 24) | skin.sliderTrackRgb();
			g.fill(c1x, c1y - 9, c2x, c2y + 9, border);
			g.fill(c1x + 1, c1y - 7, c2x - 1, c2y + 7, track);
			if (skin.sliderCoreLine()) g.fill(c1x + 2, c1y - 1, c2x - 2, c2y + 1, 0xFF000000 | skin.color(0));
		} else {
			for (int x = c1x + 8; x <= c2x; x += 11) {
				g.fill(x - 4, c1y - 4, x + 4, c1y + 4, 0xAA3FC8FF);
			}
		}

		// Animated approaching note on left
		double cyc = (System.nanoTime() / 1e9) % 1.4;
		float tt = (float) Math.max(0.0, 1.0 - cyc / 1.05);
		int noteSz = 26;
		int nx = c1x - noteSz / 2, ny = c1y - noteSz / 2;
		int col = skin.color(0);

		if (skin.isFlatBillboard()) {
			blitTinted(g, skin.bodyTex(), nx, ny, noteSz, col, 0.92f);
			blitTinted(g, skin.overlayTex(), nx, ny, noteSz, 0xFFFFFF, 1f);
		} else if (skin.shape() == Skin.NoteShape.NEON_CUBE) {
			g.fill(nx, ny, nx + noteSz, ny + noteSz, 0xFF000000 | col);
			g.fill(nx + 2, ny + 2, nx + noteSz - 2, ny + noteSz - 2, 0xFF14161D);
		} else {
			g.fill(nx, ny, nx + noteSz, ny + noteSz, 0xFF000000 | col);
			if (skin.shape() == Skin.NoteShape.BLOCK_BORDERED) {
				g.renderOutline(nx, ny, noteSz, noteSz, 0xFFFFFFFF);
			}
		}

		// Approach frame / ring
		int appSz = Math.round(noteSz * (1f + tt * 0.9f));
		int ax = c1x - appSz / 2, ay = c1y - appSz / 2;
		int appCol = skin.approachWhite() ? 0xFFFFFF : col;
		if (skin.shape() == Skin.NoteShape.BLOCK_CLASSIC) {
			g.renderOutline(ax, ay, appSz, appSz, 0xFF000000 | col);
		} else {
			blitTinted(g, skin.approachTex(), ax, ay, appSz, appCol, 0.9f);
		}
		g.drawCenteredString(font, "1", c1x, c1y - 4, 0xFFFFFFFF);

		// Crosshair at preview center
		String cs = Config.effectiveCrosshairStyle(skin);
		if (!"vanilla".equals(cs)) {
			ResourceLocation cTex = skin.customCursorTex();
			if (cTex == null || !"skin".equals(Config.crosshairStyle)) {
				cTex = switch (cs) {
					case "dot" -> SkinTextures.CURSOR_DOT;
					case "ring" -> SkinTextures.CURSOR_RING;
					default -> SkinTextures.CURSOR_CROSS;
				};
			}
			int csz = Math.max(8, Math.round(14f * Config.crosshairSize));
			int cx = px + pw / 2 - csz / 2, cy = py + (ph - 16) / 2 - csz / 2;
			blitTinted(g, cTex, cx, cy, csz, Config.crosshairColor, 0.96f);
		} else {
			int cx = px + pw / 2, cy = py + (ph - 16) / 2;
			g.fill(cx - 4, cy, cx + 5, cy + 1, 0xFFFFFFFF);
			g.fill(cx, cy - 4, cx + 1, cy + 5, 0xFFFFFFFF);
		}

		// Footer label + crisp outline
		g.fill(px + 1, py + ph - 16, px + pw - 1, py + ph - 1, 0xFF121620);
		String footer = font.plainSubstrByWidth(skin.displayName() + " · " + Math.round(Config.bgDim * 100) + "% dim", pw - 8);
		g.drawCenteredString(font, footer, px + pw / 2, py + ph - 12, 0xFFE2E8F0);
		g.renderOutline(px, py, pw, ph, 0x55FFFFFF);
	}

	private static void blitTinted(GuiGraphics g, ResourceLocation tex, int x, int y, int sz, int rgb, float alpha) {
		if (tex == null) return;
		float r = ((rgb >> 16) & 255) / 255f, gr = ((rgb >> 8) & 255) / 255f, b = (rgb & 255) / 255f;
		RenderSystem.enableBlend();
		RenderSystem.defaultBlendFunc();
		RenderSystem.setShaderColor(r, gr, b, alpha);
		g.blit(tex, x, y, 0f, 0f, sz, sz, sz, sz);
		RenderSystem.setShaderColor(1f, 1f, 1f, 1f);
		RenderSystem.disableBlend();
	}

	private static AbstractSliderButton slider(int x, int y, int w, int h, double initialNorm,
											   Function<Double, String> labelFn, Consumer<Double> onChange, Runnable onRelease) {
		double clamped = Mth.clamp(initialNorm, 0.0, 1.0);
		return new AbstractSliderButton(x, y, w, h, Component.literal(labelFn.apply(clamped)), clamped) {
			@Override
			protected void updateMessage() {
				setMessage(Component.literal(labelFn.apply(value)));
			}

			@Override
			protected void applyValue() {
				onChange.accept(value);
			}

			@Override
			public void onRelease(double mx, double my) {
				super.onRelease(mx, my);
				Config.save();
				if (onRelease != null) onRelease.run();
			}
		};
	}

	private static String onOff(boolean b) {
		return b ? "ON" : "OFF";
	}

	private static String cap(String s) {
		if (s == null || s.isEmpty()) return "";
		return Character.toUpperCase(s.charAt(0)) + s.substring(1);
	}

	private static String colorName(int rgb) {
		return switch (rgb) {
			case 0x7FD8FF -> "Sky";
			case 0xFF5C8A -> "Pink";
			case 0x6EE787 -> "Mint";
			case 0xFACC15 -> "Gold";
			default -> "White";
		};
	}
}
