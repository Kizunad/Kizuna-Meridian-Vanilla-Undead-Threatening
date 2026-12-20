package dev.kizuna.meridian.humanoid.fabric;

import dev.kizuna.meridian.humanoid.server.HumanoidAssessment;
import net.minecraft.world.entity.Mob;

/** 仅测试装配：看大脑是不是正占着控制撤退（判定是包内可见的）。 */
public final class RetreatAccess {
    private RetreatAccess() {
        // 只放静态入口。
    }

    /** 姿态是撤退，而且移动和朝向还在大脑手里，没有交还原版。 */
    public static boolean retreating(Mob mob) {
        return HumanoidBrain.directing(mob)
                && HumanoidBrain.stance(mob.getUUID()).filter(HumanoidAssessment.Stance.RETREAT::equals).isPresent();
    }
}
