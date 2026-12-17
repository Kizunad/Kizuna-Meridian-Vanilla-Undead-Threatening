package dev.kizuna.meridian.humanoid.fabric;

import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.server.TechniqueHost;
import java.util.UUID;
import net.minecraft.world.entity.LivingEntity;

/** 仅测试装配：把一条效果意图交给类人正式效果宿主（宿主入口是包内可见的）。 */
public final class UndeadTwistAccess {
    private UndeadTwistAccess() {
        // 只放静态入口。
    }

    /** 经这个类人实体的正式会话提交效果，和施放调度器提交的是同一条路。 */
    public static void submit(LivingEntity actor, EffectIntent effect) {
        // 请求 ID 每次随机，同一效果不会被当成重试吞掉。
        HumanoidTechniqueHost.prepare(actor).effects()
                .submit(new TechniqueHost.EffectSubmission(UUID.randomUUID().toString(), effect));
    }
}
