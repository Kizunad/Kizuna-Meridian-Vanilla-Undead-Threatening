package dev.kizuna.meridian.undead.fabric.mixin;

import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** 借原版「这一刻会不会被太阳点着」的判断（亮、见天、没在水里或雨里），骨修日晒散元和原版着火用同一条。 */
@Mixin(Mob.class)
public interface MobSunAccess {
    @Invoker("isSunBurnTick")
    boolean meridian$isSunBurnTick();
}
