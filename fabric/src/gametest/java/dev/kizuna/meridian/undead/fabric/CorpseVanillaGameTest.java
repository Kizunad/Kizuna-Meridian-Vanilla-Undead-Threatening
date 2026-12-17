package dev.kizuna.meridian.undead.fabric;

import static dev.kizuna.meridian.undead.fabric.CorpseTestBodies.*;

import dev.kizuna.meridian.humanoid.fabric.HumanoidEntityAccess;
import dev.kizuna.meridian.protocol.pb.BodyMessages.PartState;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostRequest;
import dev.kizuna.meridian.server.BodyHealthHost;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;

public final class CorpseVanillaGameTest {
    private static final int WOUND = 8;
    private static final int FALL_HEIGHT = 8;
    private static final String NOON = "meridian_undead_test:noon";
    private static final int SUN_TICKS = 100;
    /**
     * 日晒点火是原版每刻掷一次（满光照下约 4%），固定等 100 刻再查，三只骷髅约 5% 会红；该着火的等到着了为止，
     * 上限放到 600 刻（全部没着的机会小于百万分之一）。不该着火的仍在第 100 刻按固定刻数查。
     */
    private static final int SUN_LIMIT = 600;
    private static final double EPSILON = 0.0001;

    @GameTest
    public void invertedPotionsWitherAndFallAffectTheBody(GameTestHelper test) {
        var zombie = spawn(test, EntityTypes.HUSK);
        double healthy = hp(zombie);
        var level = test.getLevel();
        MobEffects.INSTANT_HEALTH.value().applyInstantaneousEffect(level, null, null, zombie, 0, 1);
        double afterHarm = hp(zombie);
        test.assertTrue(afterHarm < healthy, "瞬间治疗没有伤到尸身");
        MobEffects.INSTANT_DAMAGE.value().applyInstantaneousEffect(level, null, null, zombie, 0, 1);
        double afterHeal = hp(zombie);
        test.assertTrue(afterHeal > afterHarm, "瞬间伤害没有治伤");
        zombie.invulnerableTime = 0;
        MobEffects.WITHER.value().applyEffectTick(level, zombie, 0);
        double afterWither = hp(zombie);
        test.assertTrue(afterWither < afterHeal, "凋零的持续伤害没有落到部位");
        zombie.invulnerableTime = 0;
        zombie.causeFallDamage(FALL_HEIGHT, 1, zombie.damageSources().fall());
        double afterFall = hp(zombie);
        test.assertTrue(afterFall < afterWither, "摔落没有伤到部位");
        double projected = zombie.getMaxHealth() * afterFall / healthy;
        test.assertTrue(Math.abs(zombie.getHealth() - projected) < EPSILON && zombie.isAlive(),
                "原版血条投影不符");
        test.succeed();
    }

    // 日晒要看着 5 秒，放进固定正午的测试环境：默认批次里有别的用例把钟拨到夜里。
    @GameTest(environment = NOON, maxTicks = SUN_LIMIT)
    public void sunFireHurtsZombieButSpareHusk(GameTestHelper test) {
        var zombie = spawn(test, EntityTypes.ZOMBIE);
        var husk = spawn(test, EntityTypes.HUSK);
        zombie.setNoAi(true /* noAi */);
        husk.setNoAi(true /* noAi */);
        double healthy = hp(zombie);
        test.runAfterDelay(SUN_TICKS, () -> {
            // 尸壳按固定刻数查；僵尸等到着了火、伤到尸身为止，其间尸壳一直不能着。
            test.assertTrue(!husk.isOnFire() && hp(husk) == healthy, "尸壳受到日晒火伤");
            test.succeedWhen(() -> {
                test.assertTrue(!husk.isOnFire() && hp(husk) == healthy, "尸壳受到日晒火伤");
                test.assertTrue(zombie.isOnFire() && hp(zombie) < healthy, "日晒未点燃僵尸并伤及尸身");
            });
        });
    }

    // 骷髅五族登记成物种后只归 Humanoid 宿主认领。本仓 GameTest 装着全部正式的身体宿主（Human、Humanoid）
    // 和 Damage、Healing：每族先数一遍认领的宿主，再挨一刀、晒到着火，伤害同步不能因为双认领被拒。
    @GameTest(environment = NOON, maxTicks = SUN_LIMIT)
    public void skeletonsStruckAndSunlitHaveExactlyOneHealthHost(GameTestHelper test) {
        var kinds = List.<EntityType<? extends AbstractSkeleton>>of(EntityTypes.SKELETON, EntityTypes.STRAY,
                EntityTypes.BOGGED, EntityTypes.WITHER_SKELETON, EntityTypes.PARCHED);
        var hosts = FabricLoader.getInstance().getEntrypoints("meridian_health_host", BodyHealthHost.class);
        List<AbstractSkeleton> mobs = kinds.stream().<AbstractSkeleton>map(type -> {
            AbstractSkeleton mob = test.spawn(type, SPAWN, SPAWN, SPAWN);
            mob.setNoAi(true /* noAi */);
            mob.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
            body(mob);
            long claims = hosts.stream().filter(host -> claims(host, mob)).count();
            test.assertTrue(claims == 1, type + " 被 " + claims + " 个身体宿主认领");
            double before = hp(mob);
            mob.hurtServer(test.getLevel(), mob.damageSources().generic(), WOUND);
            test.assertTrue(hp(mob) < before, type + " 挨打没有伤到身体");
            return mob;
        }).toList();
        test.runAfterDelay(SUN_TICKS, () -> {
            // 不该着火的两族在第 100 刻按固定刻数查；该着火的三族等到着了为止，其间那两族一直不能着。
            sunlit(test, mobs, hosts, false /* burning */);
            test.succeedWhen(() -> {
                sunlit(test, mobs, hosts, false /* burning */);
                sunlit(test, mobs, hosts, true /* burning */);
            });
        });
    }

    private static void sunlit(GameTestHelper test, List<AbstractSkeleton> mobs, List<BodyHealthHost> hosts,
                               boolean burning) {
        // 只查会着火（burning）或不会着火的那几族：着火与否对得上，认领的宿主仍只有一个。
        for (var mob : mobs) {
            boolean burns = mob.getType() == EntityTypes.SKELETON || mob.getType() == EntityTypes.STRAY
                    || mob.getType() == EntityTypes.BOGGED;
            if (burns != burning) {
                continue;
            }
            test.assertTrue(mob.isOnFire() == burns, mob.getType() + " 日晒着火不符：" + mob.isOnFire());
            test.assertTrue(hosts.stream().filter(host -> claims(host, mob)).count() == 1,
                    mob.getType() + " 晒过以后认领的宿主不是一个");
        }
    }

    private static boolean claims(BodyHealthHost host, LivingEntity mob) {
        var request = HealthHostRequest.newBuilder().setProtocolVersion(1).setRequestId(UUID.randomUUID().toString())
                .setSubjectId(mob.getStringUUID()).setInspect(true).build();
        var response = HealthHostProtobuf.decodeResponse(host.exchange(HealthHostProtobuf.encodeRequest(request)));
        return !response.hasUnbound();
    }

    @GameTest
    public void drownedAndHuskConversionReleaseOldBody(GameTestHelper test) {
        checkConversion(test, EntityTypes.ZOMBIE, EntityTypes.DROWNED, "DrownedConversionTime");
        checkConversion(test, EntityTypes.HUSK, EntityTypes.ZOMBIE, "DrownedConversionTime");
        test.succeed();
    }

    @GameTest
    public void curingAndInfectionCreateFreshOwners(GameTestHelper test) {
        checkConversion(test, EntityTypes.ZOMBIE_VILLAGER, EntityTypes.VILLAGER, "ConversionTime");
        var villager = test.spawn(EntityTypes.VILLAGER, SPAWN, SPAWN, SPAWN);
        var before = body(villager);
        var killer = spawn(test, EntityTypes.ZOMBIE);
        test.assertTrue(killer.convertVillagerToZombieVillager(test.getLevel(), villager), "原版村民转化失败");
        var fresh = converted(test, villager, EntityTypes.ZOMBIE_VILLAGER);
        var after = body(fresh);
        test.assertTrue(!after.getId().equals(before.getId()), "僵尸村民带走生人身体");
        CorpseSpeciesGameTest.assertFresh(test, after);
        test.succeed();
    }

    private static void checkConversion(GameTestHelper test, EntityType<? extends Zombie> from,
                                        EntityType<? extends Mob> to, String timer) {
        // 从原版倒计时的最后一刻读入，实际转换、移除与区域释放均走实体 tick。
        var original = spawn(test, from);
        var before = damage(original, part("abdomen"), WOUND, DamageKind.CUSTOM);
        var saved = save(original);
        saved.putInt(timer, 0);
        load(original, saved);
        body(original);
        original.tick();
        var next = converted(test, original, to);
        var after = body(next);
        test.assertTrue(!after.getId().equals(before.getId()), "转化复用了旧身体身份");
        if (to == EntityTypes.VILLAGER) {
            test.assertTrue(after.getTemplate().getId().equals("human:adult"), "治愈没有生成生人身体");
        } else {
            CorpseSpeciesGameTest.assertFresh(test, after);
        }
        next.discard();
    }

    private static <T extends Mob> T converted(GameTestHelper test, Mob old, EntityType<T> to) {
        test.assertTrue(old.isRemoved() && ((HumanoidEntityAccess) old).meridian$humanoidReleaseQueued(),
                "旧个体未经过移除释放");
        return test.getLevel().getEntities(to, old.getBoundingBox().inflate(1), LivingEntity::isAlive)
                .getFirst();
    }

    private static double hp(LivingEntity mob) {
        return body(mob).getPartStatesList().stream().mapToDouble(PartState::getHp).sum();
    }
}
