package dev.blockbeat.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.blockbeat.Config;
import dev.blockbeat.Game;
import net.minecraft.client.Camera;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hides the first-person hand / held item while a BlockBeat chart is active. */
@Mixin(GameRenderer.class)
public class GameRendererMixin {
	@Inject(method = "renderItemInHand", at = @At("HEAD"), cancellable = true)
	private void blockbeat$hideHand(Camera camera, float partialTick, Matrix4f projectionMatrix, CallbackInfo ci) {
		if (Game.active() && Config.hideHand) ci.cancel();
	}
}
