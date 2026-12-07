package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.human.server.HumanContent;
import dev.kizuna.meridian.human.server.HumanDamage;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeciesHooks;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.humanoid.server.SpeciesBodyRules;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodyTemplate;
import dev.kizuna.meridian.undead.server.BonesBody;
import dev.kizuna.meridian.undead.server.BonesRank;
import dev.kizuna.meridian.undead.server.UndeadContent;
import dev.kizuna.meridian.vanilla.fabric.IncomingDamage;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;

/**
 * 骨修：五种骷髅挂骨身，交给类人大脑（brain = true），但不算生人（living = false）。
 * 原版的拉弓照留，大脑不指挥时就是原版在射；功法式加在上面，不另写出招和格挡。
 */
public final class BonesFabric {
    static final Map<EntityType<?>, String> SPECIES = Map.of(EntityTypes.SKELETON, "skeleton",
            EntityTypes.STRAY, "stray", EntityTypes.BOGGED, "bogged", EntityTypes.PARCHED, "parched",
            EntityTypes.WITHER_SKELETON, "wither_skeleton");
    private static final String ENTRY = """
            [species."minecraft:%1$s"]
            template = "%2$s"
            default_tier = "mortal"
            brain = true
            living = false
            [species."minecraft:%1$s".profile]
            true_qi_base_probability = 0.0
            opening_count_multiplier = 1.0
            fill_multiplier = 1.0
            wall_fill_multiplier = 1.0
            arm_opening_weight = 1.0
            foot_opening_weight = 1.0
            """;
    private static BonesConfig config;
    private static BodyTemplate template;

    private BonesFabric() { }

    static void register() {
        // 尸身的内容包已经带上骨身模板，这里只登记物种，不重复交包。
        Path path = FabricLoader.getInstance().getConfigDir().resolve("meridian-undead-bones.toml");
        reloadConfig(path);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            if (success) {
                reloadConfig(path);
            }
        });
        var rules = new SpeciesBodyRules(
                request -> BonesBody.born(template, request.bodyId(), request.now(), rank(request.tier()),
                        config.physiology()),
                (wounded, human) -> BonesBody.lethal(wounded),
                (spawn, random) -> config.chances().choose(spawn, random),
                saved -> config.physiology().restore(saved, template));
        String table = SPECIES.values().stream().sorted()
                .map(id -> ENTRY.formatted(id, UndeadContent.BONES_TEMPLATE_ID))
                .collect(Collectors.joining("\n"));
        HumanoidSpeciesHooks.registerAll(table, rules, BonesFabric::accepts, List.of());
        HumanDamage.registerTemplateDefaults(UndeadContent.BONES_TEMPLATE_ID, HumanContent.TEMPLATE_ID);
        VanillaDamageFabric.registerTemplateDefaults(UndeadContent.BONES_TEMPLATE_ID, HumanContent.TEMPLATE_ID);
        IncomingDamage.register(BonesFabric::boneMultiplier);
        BonesShade.register();
    }

    public static boolean accepts(LivingEntity entity) {
        return config.enabled().contains(entity.getType());
    }

    static void reloadConfig(Path path) {
        var next = BonesConfig.load(path);
        var nextTemplate = UndeadContent.template(UndeadContent.bundle(next.physiology()),
                UndeadContent.BONES_TEMPLATE_ID);
        config = next;
        template = nextTemplate;
    }

    static BonesConfig config() {
        return config;
    }

    static BonesRank rank(HumanoidTier tier) {
        return switch (tier) {
            case MORTAL -> BonesRank.WITHERED;
            case WANDERING_QI -> BonesRank.WHITE;
            case TRUE_QI -> BonesRank.JADE;
        };
    }

    private static double boneMultiplier(IncomingDamage hit) {
        // 护甲结算后按种类缩放：骨头怕砸，不怕砍，箭从肋骨缝里穿过去。
        if (!SPECIES.containsKey(hit.target().getType()) || !accepts(hit.target())) {
            return 1;
        }
        return config.multiplier(hit.kind());
    }
}
