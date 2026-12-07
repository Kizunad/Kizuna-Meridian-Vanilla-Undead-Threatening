package dev.kizuna.meridian.undead.fabric.mixin;

import dev.kizuna.meridian.healing.fabric.HealingFabric;
import dev.kizuna.meridian.undead.fabric.CorpseEffects;
import dev.kizuna.meridian.undead.server.CorpseFormRules;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 中了尸毒、没有身体的生物，原版治疗先折半；有身体的由治疗附属登记的倍率折半，这里不再折。 */
@Mixin(value = LivingEntity.class, priority = 900)
abstract class CorpseVenomHealingMixin {
    @ModifyVariable(method = "heal", at = @At("HEAD"), argsOnly = true)
    private float meridian$halveVenomHealing(float amount) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (amount > 0 && !self.level().isClientSide() && self.hasEffect(CorpseEffects.CORPSE_VENOM)
                && !HealingFabric.blocksVanillaHealth(self)) {
            return (float) (amount * CorpseFormRules.VENOM_HEALING);
        }
        return amount;
    }
}
