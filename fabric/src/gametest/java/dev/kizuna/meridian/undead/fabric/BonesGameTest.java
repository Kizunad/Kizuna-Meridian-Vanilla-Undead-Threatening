package dev.kizuna.meridian.undead.fabric;

import static dev.kizuna.meridian.undead.fabric.CorpseTestBodies.*;

import dev.kizuna.meridian.humanoid.fabric.HumanoidBrain;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.PartState;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.undead.server.UndeadContent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.projectile.arrow.AbstractArrow;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** 骨修第一刀：五种骷髅挂骨身、来源定道行、魂火致死、骨吃伤按种类、大脑接管后原版照样拉弓。 */
public final class BonesGameTest {
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("meridian-undead-bones.toml");
    private static final List<EntityType<? extends AbstractSkeleton>> SKELETONS = List.of(EntityTypes.SKELETON,
            EntityTypes.STRAY, EntityTypes.BOGGED, EntityTypes.PARCHED, EntityTypes.WITHER_SKELETON);
    private static final int DESTROY = 100;
    private static final float DOSE = 2;
    private static final double TOLERANCE = 1e-6;
    private static final int SHOOT_TIMEOUT = 400;
    private static final int SHOOT_DISTANCE = 5;

    @GameTest
    public void allFiveSkeletonsWearBonesWithASoulFlame(GameTestHelper test) {
        for (var type : SKELETONS) {
            var skeleton = skeleton(test, type, EntitySpawnReason.COMMAND);
            var body = body(skeleton);
            test.assertTrue(body.getTemplate().getId().equals(UndeadContent.BONES_TEMPLATE_ID),
                    type + " 没挂骨身：" + body.getTemplate().getId());
            test.assertTrue(body.getOrganStatesList().stream()
                    .anyMatch(organ -> organ.getId().equals(UndeadContent.SOUL_FLAME)), type + " 没有魂火");
            test.assertTrue(HumanoidTier.of(body) == HumanoidTier.MORTAL, type + " 命令生成不是枯骨");
            skeleton.setNoAi(false);
            test.assertTrue(HumanoidBrain.managed(skeleton), type + " 没交给类人大脑");
        }
        test.succeed();
    }

    @GameTest
    public void onlyNaturalSpawnsRollWhiteOrJadeBones(GameTestHelper test) throws Exception {
        Path alternate = Files.createTempFile("bones-origins-", ".toml");
        try {
            for (var tier : HumanoidTier.values()) {
                force(alternate, tier);
                var natural = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.NATURAL);
                test.assertTrue(HumanoidTier.of(body(natural)) == tier, "自然生成未采用配置 " + tier);
            }
            force(alternate, HumanoidTier.TRUE_QI);
            for (var reason : EntitySpawnReason.values()) {
                if (reason == EntitySpawnReason.NATURAL) {
                    continue;
                }
                var mob = skeleton(test, EntityTypes.STRAY, reason);
                test.assertTrue(HumanoidTier.of(body(mob)) == HumanoidTier.MORTAL, "来源越权 " + reason);
            }
        } finally {
            BonesFabric.reloadConfig(CONFIG);
            Files.deleteIfExists(alternate);
        }
        test.succeed();
    }

    @GameTest
    public void soulFlameOrSkullOutKillsButChestAndHeartDoNot(GameTestHelper test) {
        var flame = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.COMMAND);
        test.assertTrue(damage(flame, organ(UndeadContent.SOUL_FLAME), DESTROY, DamageKind.CUSTOM)
                .getVitality().getDead(), "魂火灭了骷髅没死");
        var skull = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.COMMAND);
        test.assertTrue(damage(skull, part("head"), DESTROY, DamageKind.CUSTOM).getVitality().getDead(),
                "头骨碎了骷髅没死");
        var chest = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.COMMAND);
        for (String id : List.of("chest", "neck")) {
            test.assertTrue(!damage(chest, part(id), DESTROY, DamageKind.CUSTOM).getVitality().getDead(),
                    id + " 碎了骷髅就死了");
        }
        test.assertTrue(!damage(chest, organ("heart"), DESTROY, DamageKind.CUSTOM).getVitality().getDead(),
                "骷髅没有心肉，心归零却死了");
        test.succeed();
    }

    @GameTest
    public void boneTakesBluntMoreAndCuttingAndPiercingLess(GameTestHelper test) throws Exception {
        // 同一下打在躯干上，先按倍数全为 1 量一遍，再按默认配置量，两次掉的 HP 之比就是倍数。
        Path flat = Files.createTempFile("bones-flat-", ".toml");
        try {
            Files.writeString(flat, "blunt_multiplier = 1.0\ncutting_multiplier = 1.0\npiercing_multiplier = 1.0\n");
            for (var entry : List.of(new Kind("blunt_torso", 1.5), new Kind("cutting_torso", 0.8),
                    new Kind("piercing_torso", 0.5))) {
                BonesFabric.reloadConfig(flat);
                double plain = loss(test, entry.type());
                BonesFabric.reloadConfig(CONFIG);
                double bone = loss(test, entry.type());
                test.assertTrue(plain > 0, entry.type() + " 没打掉 HP");
                test.assertTrue(Math.abs(bone / plain - entry.multiplier()) < TOLERANCE,
                        entry.type() + " 倍数应为 " + entry.multiplier() + "，实为 " + bone / plain);
            }
        } finally {
            BonesFabric.reloadConfig(CONFIG);
            Files.deleteIfExists(flat);
        }
        test.succeed();
    }

    @GameTest(maxTicks = SHOOT_TIMEOUT)
    public void witheredSkeletonUnderTheBrainStillShootsItsBow(GameTestHelper test) {
        // 枯骨不会任何式：大脑把打击交还原版，原版 RangedBowAttackGoal 照样拉弓放箭。
        // 命令生成不掷档，必是枯骨；用自然生成的话档位要掷骰，学卷发下来以后会偶发会式。
        var skeleton = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.COMMAND);
        test.assertTrue(HumanoidTier.of(body(skeleton)) == HumanoidTier.MORTAL, "射箭用例的骷髅不是枯骨");
        skeleton.setNoAi(false);
        var target = EntityTypes.VILLAGER.create(test.getLevel(), EntitySpawnReason.COMMAND);
        target.setPos(Vec3.atCenterOf(test.absolutePos(new BlockPos(SPAWN + SHOOT_DISTANCE, SPAWN, SPAWN))));
        target.setNoAi(true);
        test.getLevel().addFreshEntity(target);
        skeleton.setTarget(target);
        test.assertTrue(HumanoidBrain.managed(skeleton), "骷髅没交给类人大脑");
        test.succeedWhen(() -> {
            skeleton.setTarget(target);
            var area = new AABB(test.absolutePos(BlockPos.ZERO)).inflate(SHOOT_DISTANCE * 2);
            boolean shot = !test.getLevel().getEntitiesOfClass(AbstractArrow.class, area,
                    arrow -> arrow.getOwner() == skeleton).isEmpty();
            if (!shot) {
                test.fail("骷髅还没放箭：" + shooting(skeleton, target));
            }
        });
    }

    private static String shooting(AbstractSkeleton skeleton, LivingEntity target) {
        // 失败信息里列出骷髅的活况、手里的东西、目标、正在跑的 Goal 和大脑最近的决策。
        String goals;
        String decisions;
        try {
            var field = Mob.class.getDeclaredField("goalSelector");
            field.setAccessible(true);
            goals = ((GoalSelector) field.get(skeleton)).getAvailableGoals().stream()
                    .filter(WrappedGoal::isRunning).map(goal -> goal.getGoal().getClass().getSimpleName())
                    .toList().toString();
            var method = HumanoidBrain.class.getDeclaredMethod("decisions", java.util.UUID.class);
            method.setAccessible(true);
            decisions = String.valueOf(method.invoke(null, skeleton.getUUID()));
        } catch (ReflectiveOperationException failure) {
            goals = decisions = failure.toString();
        }
        return "alive=" + skeleton.isAlive() + " hp=" + skeleton.getHealth() + " fire=" + skeleton.isOnFire()
                + " hand=" + skeleton.getMainHandItem() + " target=" + skeleton.getTarget()
                + " pos=" + skeleton.position() + " targetPos=" + target.position()
                + " sees=" + skeleton.hasLineOfSight(target) + " goals=" + goals + " decisions=" + decisions;
    }

    private record Kind(String type, double multiplier) { }

    private static double loss(GameTestHelper test, String type) {
        var skeleton = skeleton(test, EntityTypes.SKELETON, EntitySpawnReason.COMMAND);
        var before = total(body(skeleton));
        var registry = test.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        var key = ResourceKey.create(Registries.DAMAGE_TYPE,
                Identifier.fromNamespaceAndPath("meridian_undead_test", type));
        skeleton.hurtServer(test.getLevel(), new DamageSource(registry.getOrThrow(key)), DOSE);
        double lost = before - total(body(skeleton));
        skeleton.discard();
        return lost;
    }

    private static double total(BodySnapshot body) {
        return body.getPartStatesList().stream().mapToDouble(PartState::getHp).sum();
    }

    static void force(Path file, HumanoidTier tier) throws Exception {
        int white = tier == HumanoidTier.WANDERING_QI ? 1 : 0;
        int jade = tier == HumanoidTier.TRUE_QI ? 1 : 0;
        Files.writeString(file, "white_chance_min = %1$d\nwhite_chance_max = %1$d\n".formatted(white)
                + "jade_chance_min = %1$d\njade_chance_max = %1$d\n".formatted(jade));
        BonesFabric.reloadConfig(file);
    }

    static AbstractSkeleton skeleton(GameTestHelper test, EntityType<? extends AbstractSkeleton> type,
                                     EntitySpawnReason reason) {
        var level = test.getLevel();
        var position = test.absolutePos(new BlockPos(SPAWN, SPAWN, SPAWN));
        var mob = type.create(level, reason);
        mob.setPos(Vec3.atCenterOf(position));
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(position), reason, null);
        mob.setNoAi(true);
        // 同 test.spawn：夹具常驻，免得远处的测试玩家让原版把它清掉。
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        return mob;
    }
}
