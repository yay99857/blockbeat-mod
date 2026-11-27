package dev.blockbeat.mixin;

import dev.blockbeat.Game;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
public class KeyboardHandlerMixin {
	@Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
	private void blockbeat$keyPress(long window, int key, int scancode, int action, int mods, CallbackInfo ci) {
		if (Game.handleKey(window, key, action)) ci.cancel();
	}
}
