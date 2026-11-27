package dev.blockbeat.mixin;

import dev.blockbeat.Game;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Clicks are read straight from the GLFW callback (per frame, timestamped), not from the 20 Hz tick. */
@Mixin(MouseHandler.class)
public class MouseHandlerMixin {
	@Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
	private void blockbeat$onPress(long window, int button, int action, int mods, CallbackInfo ci) {
		if (Game.handleMouse(window, button, action)) ci.cancel();
	}
}
