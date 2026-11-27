package dev.blockbeat.mixin;

import dev.blockbeat.Config;
import dev.blockbeat.Game;
import dev.blockbeat.Skin;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Suppresses distracting vanilla HUD elements and swaps out the vanilla crosshair during active gameplay. */
@Mixin(Gui.class)
public class GuiMixin {
	@Inject(method = "renderHotbarAndDecorations", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideHotbar(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.active() && Config.hideVanillaHud) ci.cancel();
	}

	@Inject(method = "renderExperienceLevel", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideXpLevel(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.active() && Config.hideVanillaHud) ci.cancel();
	}

	@Inject(method = "renderEffects", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideEffects(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.active() && Config.hideVanillaHud) ci.cancel();
	}

	@Inject(method = "renderScoreboardSidebar(Lnet/minecraft/client/gui/GuiGraphics;Lnet/minecraft/client/DeltaTracker;)V", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideScoreboard(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.active() && Config.hideVanillaHud) ci.cancel();
	}

	@Inject(method = "renderChat", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideChat(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.active() && Config.hideVanillaHud && Minecraft.getInstance().screen == null) ci.cancel();
	}

	@Inject(method = "renderCrosshair", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideVanillaCrosshair(GuiGraphics g, DeltaTracker delta, CallbackInfo ci) {
		if (Game.current != null && (Game.current.finished || !"vanilla".equals(Config.effectiveCrosshairStyle(Skin.active())))) ci.cancel();
	}
}
