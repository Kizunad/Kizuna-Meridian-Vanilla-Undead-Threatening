package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.technique.fabric.world.TechniqueQuietEffect;
import dev.kizuna.meridian.technique.fabric.world.TechniqueStatusBenefits;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * 尸修各式留在生物身上的药水效果。被掐、尸毒上在对方身上，由本仓注册；拜月、铜皮是式给自己上的状态，
 * 由功法库按 status_benefit 注册，这里只按 ID 取。四条都列在 incurable 标签里，牛奶清不掉；
 * 不死图腾照原版清掉全部效果，连这四条一起（见 {@code CorpseTotemMixin}）。
 */
public final class CorpseEffects {
    public static final String MOON_BATHING_ID = "meridian_undead:moon_bathing";
    public static final String BRONZE_HIDE_ID = "meridian_undead:bronze_hide";
    private static final int THROTTLED_COLOR = 0x6B4E5E;
    private static final int VENOM_COLOR = 0x3B4A1E;
    /** 被掐的人移速只剩两成。 */
    private static final double THROTTLED_SPEED = -0.8;
    /** 被掐的人跳不起来。 */
    private static final double NO_JUMP = -1;
    public static final Holder<MobEffect> THROTTLED = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT,
            Identifier.parse("meridian_undead:throttled"),
            new TechniqueQuietEffect(MobEffectCategory.HARMFUL, THROTTLED_COLOR)
                    .addAttributeModifier(Attributes.MOVEMENT_SPEED,
                            Identifier.parse("meridian_undead:throttled_speed"), THROTTLED_SPEED,
                            Operation.ADD_MULTIPLIED_TOTAL)
                    .addAttributeModifier(Attributes.JUMP_STRENGTH,
                            Identifier.parse("meridian_undead:throttled_jump"), NO_JUMP,
                            Operation.ADD_MULTIPLIED_TOTAL));
    public static final Holder<MobEffect> CORPSE_VENOM = Registry.registerForHolder(BuiltInRegistries.MOB_EFFECT,
            Identifier.parse("meridian_undead:corpse_venom"),
            new TechniqueQuietEffect(MobEffectCategory.HARMFUL, VENOM_COLOR));

    private CorpseEffects() { }

    /** 模组初始化时触发注册；注册表冻结后不能再加效果。 */
    static void initialize() { }

    static Holder<MobEffect> moonBathing() {
        return TechniqueStatusBenefits.get(MOON_BATHING_ID).effect();
    }

    static Holder<MobEffect> bronzeHide() {
        return TechniqueStatusBenefits.get(BRONZE_HIDE_ID).effect();
    }

    /** 保命物品清全部效果时，把挡牛奶的这四条也清掉。 */
    public static void clearForDeathProtection(LivingEntity entity) {
        for (var effect : List.of(THROTTLED, CORPSE_VENOM, moonBathing(), bronzeHide())) {
            entity.removeEffect(effect);
        }
    }
}
