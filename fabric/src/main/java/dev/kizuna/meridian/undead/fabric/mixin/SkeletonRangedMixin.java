package dev.kizuna.meridian.undead.fabric.mixin;

import dev.kizuna.meridian.humanoid.fabric.HumanoidBrain;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 骷髅的原版放箭与功法互斥：大脑正在放式、格挡或被定住时，原版那一箭不发。和掠夺者的弩同一个做法。 */
@Mixin(AbstractSkeleton.class)
public abstract class SkeletonRangedMixin {
    @Inject(method = "performRangedAttack", at = @At("HEAD"), cancellable = true)
    private void meridian$blockVanillaShot(LivingEntity target, float power, CallbackInfo callback) {
        if (HumanoidBrain.blocksRanged((AbstractSkeleton) (Object) this)) {
            callback.cancel();
        }
    }
}
