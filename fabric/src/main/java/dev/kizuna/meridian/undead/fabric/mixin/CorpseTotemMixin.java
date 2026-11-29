package dev.kizuna.meridian.undead.fabric.mixin;

import dev.kizuna.meridian.undead.fabric.CorpseEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DeathProtection;
import net.minecraft.world.item.consume_effects.ClearAllStatusEffectsConsumeEffect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * 保命物品（原版的不死图腾）生效、它的效果里有「清除全部效果」时，尸修挡牛奶的效果也一起清掉。
 * 牛奶也走「清除全部效果」，但不经过保命这一步，所以照旧清不掉。
 */
@Mixin(DeathProtection.class)
abstract class CorpseTotemMixin {
    @Inject(method = "applyEffects", at = @At("TAIL"))
    private void meridian$clearCorpseEffects(ItemStack stack, LivingEntity entity, CallbackInfo callback) {
        var protection = (DeathProtection) (Object) this;
        boolean clearsAll = protection.deathEffects().stream()
                .anyMatch(ClearAllStatusEffectsConsumeEffect.class::isInstance);
        if (clearsAll && !entity.level().isClientSide()) {
            CorpseEffects.clearForDeathProtection(entity);
        }
    }
}
