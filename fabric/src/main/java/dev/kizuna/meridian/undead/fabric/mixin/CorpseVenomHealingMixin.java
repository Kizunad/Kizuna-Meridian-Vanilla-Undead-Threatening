package dev.kizuna.meridian.undead.fabric.mixin;

import dev.kizuna.meridian.undead.fabric.CorpseEffects;
import dev.kizuna.meridian.undead.server.CorpseFormRules;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** 中了尸毒的生物，进门的治疗先折半；治疗附属在同一入口按身体分配的就是折过的量。 */
@Mixin(value = LivingEntity.class, priority = 900)
abstract class CorpseVenomHealingMixin {
    @ModifyVariable(method = "heal", at = @At("HEAD"), argsOnly = true)
    private float meridian$halveVenomHealing(float amount) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (amount > 0 && !self.level().isClientSide() && self.hasEffect(CorpseEffects.CORPSE_VENOM)) {
            return (float) (amount * CorpseFormRules.VENOM_HEALING);
        }
        return amount;
    }
}
