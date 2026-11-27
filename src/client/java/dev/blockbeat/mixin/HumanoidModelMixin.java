package dev.blockbeat.mixin;

import dev.blockbeat.ClientDuels;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Duelists hold their hologram screen with both arms forward (the sleeves copy these in PlayerModel). */
@Mixin(HumanoidModel.class)
public abstract class HumanoidModelMixin<T extends LivingEntity> {
	@Shadow @Final public ModelPart rightArm;
	@Shadow @Final public ModelPart leftArm;
	@Shadow @Final public ModelPart head;

	@Inject(method = "setupAnim(Lnet/minecraft/world/entity/LivingEntity;FFFFF)V", at = @At("TAIL"))
	private void blockbeat$holdScreen(T entity, float limbSwing, float limbSwingAmount, float age, float headYaw, float headPitch, CallbackInfo ci) {
		if (!(entity instanceof Player p) || !ClientDuels.isDueling(p.getUUID())) return;
		float swing = rightArm.xRot; // keep a bit of the attack swing so hits read as "punches"
		float base = -1.15f + head.xRot * 0.35f;
		rightArm.xRot = base + (swing - base) * 0.0f + (p.attackAnim > 0 ? -p.attackAnim * 0.6f : 0);
		rightArm.yRot = -0.45f;
		rightArm.zRot = 0;
		leftArm.xRot = base;
		leftArm.yRot = 0.45f;
		leftArm.zRot = 0;
	}
}
