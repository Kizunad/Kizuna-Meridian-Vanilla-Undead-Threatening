package dev.kizuna.meridian.undead.fabric;

import static dev.kizuna.meridian.undead.fabric.CorpseTestBodies.body;

import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.core.QiAccounting;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.QiAccountChange;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.Qi;
import dev.kizuna.meridian.protocol.pb.BodyMessages.QiInventory;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.healing.fabric.HealingFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastOutcome;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.undead.server.CorpseFormRules;
import dev.kizuna.meridian.undead.server.UndeadContent;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.meridian.vanilla.fabric.mixin.TotemAccess;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/**
 * 尸修拜月、掐、吸、尸毒：每式起效、条件不满足不起效、克制关系，以及毛僵夜里自己会挑擒噬卷来用、白天不用。
 * 时间相关的用例放进固定钟点的测试环境，和别的批次分开跑，不改别人看到的天色。
 */
public final class CorpseFormsGameTest {
    private static final String MIDNIGHT = "meridian_undead_test:midnight";
    private static final String NOON = "meridian_undead_test:noon";
    private static final int TIMEOUT = 300;
    /** 区域每 600 刻入一次账，等两个窗口还有余。 */
    private static final int REGION_TIMEOUT = 2_400;
    private static final int INHALE_FAR = -160_000;
    private static final int SETTLE = 2;
    private static final int SECOND = 20;
    private static final double FACING = 1.2;
    /** 原版近战够得着的距离：两只的碰撞箱之间不到一格。 */
    private static final double MELEE = 0.9;
    private static final double WOUND = 6;
    private static final double LUNG_QI = 0.5;
    private static final float HEAL = 4;
    private static final double TORSO_HIT = 4;
    private static final float ARM_HIT = 30;
    private static final double EPSILON = 1e-6;
    private static final java.util.Set<String> REJECTED_CASTS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static boolean REJECT_CHECK_ADDED;
    private static final double SPEED_TOLERANCE = 0.01;
    private static final int LINGER = 400;

    // ---- 拜月 ----

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void moonBowMendsFleshAndFillsThePearlWhenItEnds(GameTestHelper test) {
        // 夜里露天起式：两秒后身上有拜月；挪开一步就断，按拜了多久结清回皮肉、入丹。
        var corpse = hairy(test);
        CorpseTestBodies.damage(corpse, CorpseTestBodies.part("left_thigh"), WOUND, DamageKind.BLUNT);
        var before = body(corpse);
        test.startSequence()
                .thenExecuteAfter(SETTLE, () -> test.assertTrue(cast(corpse, CorpseForms.MOON_BOW, null),
                        "夜里露天起不了拜月"))
                .thenWaitUntil(() -> test.assertTrue(corpse.hasEffect(CorpseEffects.moonBathing()), "起手完没上拜月"))
                .thenExecuteAfter(SECOND * 2, () -> corpse.setPos(corpse.position().add(1, 0, 0)))
                .thenWaitUntil(() -> test.assertTrue(!corpse.hasEffect(CorpseEffects.moonBathing()), "挪开了没断拜月"))
                .thenExecute(() -> {
                    var after = body(corpse);
                    test.assertTrue(woundSum(after) < woundSum(before) - EPSILON, "拜月没回皮肉");
                    test.assertTrue(pearlQi(after) > pearlQi(before) + EPSILON, "拜月没往尸丹入元");
                })
                .thenSucceed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void moonBowBreaksOnATorsoHitThatJoltsThePearl(GameTestHelper test) {
        // 拜月时挨一下就断，打在躯干上的那一下另有三成震到吐出来的尸丹。
        var corpse = hairy(test);
        double[] pearl = new double[1];
        test.startSequence()
                .thenExecuteAfter(SETTLE, () -> test.assertTrue(cast(corpse, CorpseForms.MOON_BOW, null),
                        "夜里露天起不了拜月"))
                .thenWaitUntil(() -> test.assertTrue(corpse.hasEffect(CorpseEffects.moonBathing()), "起手完没上拜月"))
                .thenExecute(() -> {
                    pearl[0] = pearlHp(body(corpse));
                    chestHit(test, corpse, TORSO_HIT);
                    test.assertTrue(!corpse.hasEffect(CorpseEffects.moonBathing()), "挨了一下没断拜月");
                    test.assertTrue(pearlHp(body(corpse)) < pearl[0] - EPSILON, "拜月时打躯干没震到尸丹");
                })
                .thenSucceed();
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void moonBowRefusedByDay(GameTestHelper test) {
        // 白天不能拜月：戴着头盔不着火，也一样起不了式。
        var corpse = hairy(test);
        corpse.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        test.assertTrue(!cast(corpse, CorpseForms.MOON_BOW, null), "白天起了拜月");
        test.succeed();
    }

    // ---- 掐 ----

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void throttleHoldsTheNeckUntilAnArmGivesWay(GameTestHelper test) {
        // 掐住：对方移速两成、跳不起，每秒颈部吃附伤；它的手臂肌肉掉一成就松手。同一个人只能被一只掐住。
        var corpse = hairy(test);
        var villager = victim(test, corpse);
        double speed = villager.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double[] neck = new double[1];
        landed(test, corpse)
                .thenExecute(() -> {
                    var started = castOutcome(corpse, CorpseForms.THROTTLE, villager);
                    test.assertTrue(started.getPhase() == CastPhase.WARMUP, "掐起不了式 " + started);
                })
                .thenWaitUntil(() -> test.assertTrue(villager.hasEffect(CorpseEffects.THROTTLED), "掐中了没上被掐"))
                .thenExecute(() -> {
                    test.assertTrue(CorpseForms.holding(corpse), "掐中了没站住掐着");
                    var slow = villager.getAttribute(Attributes.MOVEMENT_SPEED)
                            .getModifier(Identifier.parse("meridian_undead:throttled_speed"));
                    test.assertTrue(slow != null && Math.abs(slow.amount() + 0.8) < EPSILON
                            && villager.getAttributeValue(Attributes.MOVEMENT_SPEED) < speed * 0.2 + SPEED_TOLERANCE,
                            "被掐的移速没压到两成");
                    test.assertTrue(villager.getAttributeValue(Attributes.JUMP_STRENGTH) < EPSILON, "被掐的还能跳");
                    var other = hairy(test);
                    CorpseForms.startHold(other, villager, 1);
                    test.assertTrue(!CorpseForms.holding(other), "一个人被两只同时掐住");
                    neck[0] = partHp(body(villager), "neck");
                })
                .thenExecuteAfter(SECOND + SETTLE, () -> {
                    test.assertTrue(partHp(body(villager), "neck") < neck[0] - EPSILON, "掐着一秒颈部没吃附伤");
                    hit(test, corpse, "blunt_arms", ARM_HIT);
                    test.assertTrue(!villager.hasEffect(CorpseEffects.THROTTLED) && !CorpseForms.holding(corpse),
                            "手臂掉了一成还不松手");
                })
                .thenSucceed();
    }

    // ---- 吸 ----

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void inhaleDrawsAFifthOfLungQiIntoThePearl(GameTestHelper test) {
        var corpse = hairy(test);
        var villager = breather(test, corpse);
        var before = body(villager);
        double[] paid = new double[1];
        test.assertTrue(CorpseForms.inhaleReady(corpse, villager), "面前会喘气、肺里有元的人吸不了");
        landed(test, corpse).thenExecute(() -> {
            var started = castOutcome(corpse, CorpseForms.INHALE, villager);
            test.assertTrue(started.getPhase() == CastPhase.WARMUP, "吸起不了式 " + started);
            paid[0] = pearlQi(body(corpse));
        }).thenWaitUntil(() -> test.assertTrue(lungQi(body(villager)) < lungQi(before) - EPSILON, "肺里没被抽走"))
                .thenExecute(() -> {
            double ownBefore = paid[0];
            double drawn = lungQi(before) - lungQi(body(villager));
            test.assertTrue(Math.abs(drawn - lungQi(before) * CorpseFormRules.LUNG_SHARE) < EPSILON,
                    "肺里没被抽走两成 " + drawn);
            test.assertTrue(pearlQi(body(corpse)) > ownBefore + EPSILON, "抽来的元没进尸丹");
        }).thenSucceed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = REGION_TIMEOUT)
    public void inhaledQiIsNotMintedInTheRegion(GameTestHelper test) {
        // 吸走的元进了尸丹，对方身体那边又放回了区域：尸丹这份要算作从区域拿的。两边都退场、账全结清以后，
        // 区域只该多出测试灌进肺里的那些，不能再多一份被吸走的。
        var level = test.getLevel();
        var at = BonesShadeGameTest.far(test, INHALE_FAR, INHALE_FAR);
        BonesShadeGameTest.whenLoaded(test, at, () -> {
            double before = BonesShadeGameTest.regionQi(level, at);
            var corpse = hairy(test);
            corpse.setPos(net.minecraft.world.phys.Vec3.atBottomCenterOf(at));
            var villager = breather(test, corpse);
            // 灌进去的是外来的元，不是从区域拿的；出生自带的那些各自欠着区域，不算。
            double injected = LUNG_QI * CorpseBodyEdits.intactOrgans(body(villager), "human:breathing").size();
            double filled = lungQi(body(villager));
            test.assertTrue(CorpseForms.inhale(corpse, villager), "吸没吸成");
            double drawn = filled - lungQi(body(villager));
            test.assertTrue(drawn > EPSILON, "肺里没被抽走");
            double tolerance = drawn / 100;
            corpse.discard();
            villager.discard();
            test.succeedWhen(() -> {
                double after = BonesShadeGameTest.regionQi(level, at);
                test.assertTrue(Math.abs(after - before - injected) < tolerance,
                        "两边退场后区域多出的不等于灌进去的：多 " + (after - before) + "，灌了 " + injected);
            });
        });
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void inhaleSkipsHeldBreathAndTheDead(GameTestHelper test) {
        // 头在水里算憋气，吸不到；僵尸的肺不喘气，也吸不到。
        var corpse = hairy(test);
        var villager = breather(test, corpse);
        var head = BlockPos.containing(villager.getX(), villager.getEyeY(), villager.getZ());
        test.getLevel().setBlockAndUpdate(head, Blocks.WATER.defaultBlockState());
        test.getLevel().setBlockAndUpdate(head.below(), Blocks.WATER.defaultBlockState());
        test.startSequence().thenExecuteAfter(SETTLE, () -> {
            test.assertTrue(villager.isEyeInFluid(FluidTags.WATER), "水没淹到头");
            test.assertTrue(!CorpseForms.breathing(villager) && !CorpseForms.inhale(corpse, villager),
                    "憋着气还被吸了");
            var other = hairy(test);
            test.assertTrue(!CorpseForms.breathing(other), "僵尸也算会喘气");
        }).thenSucceed();
    }

    // ---- 牛奶和图腾 ----

    @GameTest(maxTicks = TIMEOUT)
    public void totemClearsCorpseEffectsThatMilkCannot(GameTestHelper test) {
        // 尸修四种效果挡牛奶；不死图腾照原版清掉全部效果，连它们一起。图腾走伤害附属确认保命后调用的原版入口。
        var villager = test.spawn(EntityTypes.VILLAGER, 1, 2, 1);
        villager.setNoAi(true);
        var corpseEffects = List.of(CorpseEffects.THROTTLED, CorpseEffects.CORPSE_VENOM,
                CorpseEffects.moonBathing(), CorpseEffects.bronzeHide());
        corpseEffects.forEach(effect -> villager.addEffect(new MobEffectInstance(effect, LINGER)));
        villager.addEffect(new MobEffectInstance(MobEffects.SPEED, LINGER));
        new ItemStack(Items.MILK_BUCKET).finishUsingItem(test.getLevel(), villager);
        test.assertTrue(!villager.hasEffect(MobEffects.SPEED), "牛奶没清掉普通效果");
        test.assertTrue(corpseEffects.stream().allMatch(villager::hasEffect), "牛奶清掉了尸修的效果");
        villager.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.TOTEM_OF_UNDYING));
        boolean saved = ((TotemAccess) villager).meridian$tryUseTotem(villager.damageSources().generic());
        test.assertTrue(saved && villager.getOffhandItem().isEmpty(), "图腾没有生效");
        test.assertTrue(corpseEffects.stream().noneMatch(villager::hasEffect), "图腾没清掉尸修的效果");
        test.succeed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void reloadedCorpseKeepsInhaleStartedInTheUnloadTick(GameTestHelper test) {
        // 区块卸载又载回同一具尸身、同一刻起了吸：卸载收尾交给功法框架在 tick 末做，不能在卸载回调里同步取消、
        // 也不能把新实体的宿主路由作废，这一式要照常吸到肺里的元。
        var corpse = hairy(test);
        var villager = breather(test, corpse);
        var before = body(villager);
        landed(test, corpse).thenExecute(() -> {
            var saved = CorpseTestBodies.save(corpse);
            corpse.remove(net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK);
            var loaded = EntityTypes.ZOMBIE.create(test.getLevel(), EntitySpawnReason.LOAD);
            CorpseTestBodies.load(loaded, saved);
            test.assertTrue(test.getLevel().addFreshEntity(loaded), "未能重载原尸身");
            loaded.setNoAi(true);
            loaded.setOnGround(true);
            var started = castOutcome(loaded, CorpseForms.INHALE, villager);
            test.assertTrue(started.getPhase() == CastPhase.WARMUP, "重载后吸起不了式 " + started);
        }).thenWaitUntil(() -> test.assertTrue(lungQi(body(villager)) < lungQi(before) - EPSILON,
                "卸载那一刻重载后起的吸被取消了，肺里没被抽走"))
                .thenSucceed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void rejectedInhaleLeavesNoRecord(GameTestHelper test) {
        // 吸在后面的检查里被拒，不会有收式事件，记下的这一次也要清掉，不能一直留在表里。
        var corpse = hairy(test);
        var villager = breather(test, corpse);
        String castId = UUID.randomUUID().toString();
        REJECTED_CASTS.add(castId);
        if (!REJECT_CHECK_ADDED) {
            REJECT_CHECK_ADDED = true;
            TechniqueFabric.service().addCastCheck((entity, request) -> REJECTED_CASTS.contains(request.getCastId())
                    ? Optional.of("测试拒绝") : Optional.empty());
        }
        landed(test, corpse).thenExecute(() -> {
            var outcome = TechniqueFabric.service().cast(corpse.getUUID(),
                    request(corpse, CorpseForms.INHALE, villager.getStringUUID(), castId));
            test.assertTrue(outcome.getPhase() != CastPhase.WARMUP, "测试检查没拦住这次吸 " + outcome);
        }).thenExecuteAfter(SETTLE, () -> {
            REJECTED_CASTS.remove(castId);
            test.assertTrue(!CorpseForms.tracksCast(castId), "被拒的吸仍记在表里");
        }).thenSucceed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void inhaleWithMalformedTargetIsRejectedNotThrown(GameTestHelper test) {
        // 请求里的目标 ID 不是 UUID 时，吸的检查要拒掉这一次，不能把解析异常抛进施放流程。
        var corpse = hairy(test);
        landed(test, corpse).thenExecute(() -> {
            String castId = UUID.randomUUID().toString();
            CastOutcome outcome = null;
            RuntimeException thrown = null;
            try {
                outcome = TechniqueFabric.service().cast(corpse.getUUID(),
                        request(corpse, CorpseForms.INHALE, "not-a-uuid", castId));
            } catch (RuntimeException failure) {
                thrown = failure;
            }
            test.assertTrue(thrown == null, "目标 ID 不是 UUID 时施放检查抛了异常：" + thrown);
            test.assertTrue(outcome.getPhase() != CastPhase.WARMUP, "目标 ID 坏了还起了吸 " + outcome);
            test.assertTrue(!CorpseForms.tracksCast(castId), "目标坏掉的吸记进了表");
        }).thenSucceed();
    }

    // ---- 尸毒 ----

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void venomHalvesHealingThatSkipsLivingEntityHeal(GameTestHelper test) {
        // 饱食和和平模式回血直接调治疗附属的 heal，不经 LivingEntity.heal；尸毒也要让这条路只回一半，且不折两次。
        var corpse = hairy(test);
        var villager = victim(test, corpse);
        var control = test.spawn(EntityTypes.VILLAGER, 0, CorpseTestBodies.SPAWN, 0);
        double[] parts = new double[2];
        landed(test, corpse).thenExecute(() -> {
            var started = castOutcome(corpse, CorpseForms.VENOM, villager);
            test.assertTrue(started.getPhase() == CastPhase.WARMUP, "尸毒起不了式 " + started);
        }).thenWaitUntil(() -> test.assertTrue(villager.hasEffect(CorpseEffects.CORPSE_VENOM), "抓中了没上尸毒"))
                .thenExecute(() -> {
            CorpseTestBodies.damage(villager, CorpseTestBodies.part("chest"), WOUND, DamageKind.BLUNT);
            CorpseTestBodies.damage(control, CorpseTestBodies.part("chest"), WOUND, DamageKind.BLUNT);
        }).thenExecuteAfter(SECOND, () -> {
            parts[0] = partSum(body(villager));
            parts[1] = partSum(body(control));
            HealingFabric.heal(villager, HealingFabric.inspect(villager).orElseThrow(), HEAL);
            HealingFabric.heal(control, HealingFabric.inspect(control).orElseThrow(), HEAL);
        }).thenExecuteAfter(SETTLE, () -> {
            double poisonedGain = partSum(body(villager)) - parts[0];
            double cleanGain = partSum(body(control)) - parts[1];
            test.assertTrue(cleanGain > EPSILON && Math.abs(poisonedGain - cleanGain / 2) < cleanGain * 0.1,
                    "尸毒没管到直调治疗附属的回血 " + poisonedGain + " / " + cleanGain);
        }).thenSucceed();
    }

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void venomMarksTheWoundAndHalvesHealing(GameTestHelper test) {
        // 抓中的部位记下，尸毒 20 秒；同样伤、同样的治疗，中毒的只回一半。
        var corpse = hairy(test);
        var villager = victim(test, corpse);
        var control = test.spawn(EntityTypes.VILLAGER, 0, CorpseTestBodies.SPAWN, 0);
        double[] parts = new double[2];
        landed(test, corpse).thenExecute(() -> {
            var started = castOutcome(corpse, CorpseForms.VENOM, villager);
            test.assertTrue(started.getPhase() == CastPhase.WARMUP, "尸毒起不了式 " + started);
        }).thenWaitUntil(() -> test.assertTrue(villager.hasEffect(CorpseEffects.CORPSE_VENOM), "抓中了没上尸毒"))
                .thenExecute(() -> {
            test.assertTrue(CorpseForms.venomPart(villager).isPresent(), "没记下中毒的部位");
            CorpseTestBodies.damage(villager, CorpseTestBodies.part("chest"), WOUND, DamageKind.BLUNT);
            CorpseTestBodies.damage(control, CorpseTestBodies.part("chest"), WOUND, DamageKind.BLUNT);
        }).thenExecuteAfter(SECOND, () -> {
            parts[0] = partSum(body(villager));
            parts[1] = partSum(body(control));
            villager.heal(HEAL);
            control.heal(HEAL);
        }).thenExecuteAfter(SETTLE, () -> {
            double poisonedGain = partSum(body(villager)) - parts[0];
            double cleanGain = partSum(body(control)) - parts[1];
            test.assertTrue(cleanGain > EPSILON && Math.abs(poisonedGain - cleanGain / 2) < cleanGain * 0.1,
                    "尸毒没让治疗减半 " + poisonedGain + " / " + cleanGain);
        }).thenSucceed();
    }

    // ---- AI ----

    @GameTest(environment = MIDNIGHT, maxTicks = TIMEOUT)
    public void hairyCorpseUsesAMiddleFormAtNight(GameTestHelper test) {
        // 夜里，毛僵对着一个已经伤着的人，不用指令，几秒内自己抓出尸毒。
        var corpse = hairy(test);
        corpse.setNoAi(false);
        Villager[] villager = new Villager[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(corpse.onGround(), "尸身没落地"))
                .thenExecute(() -> {
                    // 落地以后才把人摆在它跟前，两边一样高，原版近战够得着。
                    villager[0] = victim(test, corpse, MELEE);
                    CorpseTestBodies.damage(villager[0], CorpseTestBodies.part("chest"), 2, DamageKind.BLUNT);
                    corpse.setTarget(villager[0]);
                })
                .thenWaitUntil(() -> test.assertTrue(villager[0].hasEffect(CorpseEffects.CORPSE_VENOM)
                        || villager[0].hasEffect(CorpseEffects.THROTTLED),
                        "夜里毛僵没用擒噬卷 " + diagnose(test, corpse, villager[0])))
                .thenSucceed();
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void hairyCorpseKeepsMiddleFormsForTheNight(GameTestHelper test) {
        // 白天（戴头盔不晒着）只放铜皮和纵：同样的局面，几秒内不出擒噬卷。
        var corpse = hairy(test);
        corpse.setNoAi(false);
        corpse.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
        Villager[] villager = new Villager[1];
        test.startSequence().thenWaitUntil(() -> test.assertTrue(corpse.onGround(), "尸身没落地"))
                .thenExecute(() -> {
                    villager[0] = victim(test, corpse, MELEE);
                    CorpseTestBodies.damage(villager[0], CorpseTestBodies.part("chest"), 2, DamageKind.BLUNT);
                    corpse.setTarget(villager[0]);
                })
                .thenExecuteAfter(SECOND * 5, () -> test.assertTrue(!villager[0].hasEffect(CorpseEffects.CORPSE_VENOM)
                        && !villager[0].hasEffect(CorpseEffects.THROTTLED), "白天用了擒噬卷"))
                .thenSucceed();
    }

    // ---- 夹具 ----

    private static String diagnose(GameTestHelper test, Zombie corpse, LivingEntity target) {
        var service = TechniqueFabric.service();
        var known = service.known(corpse.getUUID()).stream().map(entry -> entry.technique().getId()).toList();
        var casting = service.observe(corpse.getUUID()).flatMap(observed -> observed.cast()).isPresent();
        return "clock=" + test.getLevel().getOverworldClockTime() + " target=" + (corpse.getTarget() == target)
                + " distance=" + corpse.distanceTo(target) + " ground=" + corpse.onGround()
                + " noAi=" + corpse.isNoAi() + " casting=" + casting + " busy=" + UndeadLeapFabric.busy(corpse)
                + " sun=" + UndeadFabric.isDirectSunlight(corpse) + " pearl=" + pearlQi(body(corpse))
                + " known=" + known;
    }

    /** 出拳要站在地上：等刚生成的尸身落地再起式。 */
    private static GameTestSequence landed(GameTestHelper test, Zombie corpse) {
        return test.startSequence().thenWaitUntil(() -> test.assertTrue(corpse.onGround(), "尸身没落地"));
    }

    static Zombie hairy(GameTestHelper test) {
        // 毛僵：五条外脉和头上的督脉都通，六式都会；先关 AI，只走指令起式。
        var corpse = CorpseBirthGameTest.commanded(test, EntityTypes.ZOMBIE, HumanoidTier.TRUE_QI);
        corpse.setNoAi(true);
        // 关了 AI 的生物不跑物理，落不了地；出拳要站着，就当它已经站稳。
        corpse.setOnGround(true);
        return corpse;
    }

    private static Villager victim(GameTestHelper test, Zombie corpse) {
        return victim(test, corpse, FACING);
    }

    private static Villager victim(GameTestHelper test, Zombie corpse, double distance) {
        // 村民站在它正前方，僵尸正对着他。
        var villager = EntityTypes.VILLAGER.create(test.getLevel(), EntitySpawnReason.COMMAND);
        villager.setPos(corpse.position().add(0, 0, distance));
        test.getLevel().addFreshEntity(villager);
        villager.setNoAi(true);
        corpse.lookAt(Anchor.EYES, villager.getEyePosition());
        return villager;
    }

    static Villager breather(GameTestHelper test, Zombie corpse) {
        // 经宿主的公开活动入口给村民每片肺记一点外来真元，和服丹入元同一条路。
        var villager = victim(test, corpse);
        boolean filled = CorpseBodyEdits.submit(villager, body -> {
            var accounts = new ArrayList<QiAccountChange>();
            var credits = new ArrayList<dev.kizuna.meridian.core.QiInventory>();
            for (var lung : CorpseBodyEdits.intactOrgans(body, "human:breathing")) {
                var credit = BodyProtobuf.fromInventory(QiInventory.newBuilder().addEntries(Qi.newBuilder()
                        .setAttribute("meridian:none").setDensity(QiDensity.FREE).setAmount(LUNG_QI)).build());
                accounts.add(CorpseBodyEdits.change(lung, QiAccounting.credit(lung.buffer(), credit)));
                credits.add(credit);
            }
            return Optional.of(BodyActivity.newBuilder()
                    .addAllAccounts(accounts)
                    .setIngestedQi(BodyProtobuf.toInventory(dev.kizuna.meridian.core.QiInventory.combine(credits)))
                    .build());
        });
        test.assertTrue(filled && lungQi(body(villager)) > EPSILON, "村民的肺装不进元");
        return villager;
    }

    private static boolean cast(Zombie corpse, String technique, LivingEntity target) {
        return castOutcome(corpse, technique, target).getPhase() == CastPhase.WARMUP;
    }

    private static CastRequest request(Zombie corpse, String technique, String targetId, String castId) {
        var definition = TechniqueFabric.service().registry().findLatest(technique).orElseThrow();
        return CastRequest.newBuilder()
                .setBodyId(body(corpse).getId())
                .setTechnique(TechniqueReference.newBuilder()
                        .setId(definition.getId())
                        .setVersion(definition.getVersion()))
                .setCastId(castId)
                .setTargetId(targetId)
                .build();
    }

    private static CastOutcome castOutcome(Zombie corpse, String technique, LivingEntity target) {
        var service = TechniqueFabric.service();
        var definition = service.registry().findLatest(technique).orElseThrow();
        var reference = TechniqueReference.newBuilder()
                .setId(definition.getId())
                .setVersion(definition.getVersion())
                .build();
        var request = CastRequest.newBuilder()
                .setBodyId(body(corpse).getId())
                .setTechnique(reference)
                .setCastId(UUID.randomUUID().toString());
        if (target != null) {
            corpse.lookAt(Anchor.EYES, target.getEyePosition());
            request.setTargetId(target.getStringUUID());
        }
        return service.cast(corpse.getUUID(), request.build());
    }

    private static void hit(GameTestHelper test, LivingEntity target, String path, float amount) {
        // 测试伤害类型带部位瞄准，走原版受伤入口，由伤害附属结算到身体并通知观察方。
        var registry = test.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        var key = ResourceKey.create(Registries.DAMAGE_TYPE,
                Identifier.fromNamespaceAndPath("meridian_undead_test", path));
        var attacker = test.spawn(EntityTypes.VILLAGER, 0, CorpseTestBodies.SPAWN, 0);
        target.invulnerableTime = 0;
        target.hurtServer(test.getLevel(), new DamageSource(registry.getOrThrow(key), attacker), amount);
        attacker.discard();
    }

    private static void chestHit(GameTestHelper test, LivingEntity target, double dose) {
        // 指定打在胸口：走伤害附属的直接伤害，照常通知观察方。
        var registry = test.getLevel().registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        var key = ResourceKey.create(Registries.DAMAGE_TYPE,
                Identifier.fromNamespaceAndPath("meridian_undead_test", "blunt_torso"));
        var attacker = test.spawn(EntityTypes.VILLAGER, 0, CorpseTestBodies.SPAWN, 0);
        var source = new DamageSource(registry.getOrThrow(key), attacker);
        VanillaDamageFabric.damageDirect(new VanillaDamageFabric.DirectDamage(target, source, "chest", dose));
        attacker.discard();
    }

    private static double woundSum(BodySnapshot body) {
        var maxima = body.getStructure().getTissuesList().stream().collect(Collectors.toMap(
                tissue -> tissue.getId(), tissue -> tissue.getMaxHp()));
        return body.getTissueStatesList().stream().mapToDouble(state ->
                maxima.getOrDefault(state.getId(), 0.0) - state.getHp()).sum();
    }

    private static double partSum(BodySnapshot body) {
        return body.getPartStatesList().stream().mapToDouble(state -> state.getHp()).sum();
    }

    private static double partHp(BodySnapshot body, String part) {
        return body.getPartStatesList().stream().filter(state -> state.getId().equals(part)).findFirst()
                .orElseThrow().getHp();
    }

    private static double pearlQi(BodySnapshot body) {
        return CorpseTechniqueGameTest.pearlAmount(body);
    }

    private static double pearlHp(BodySnapshot body) {
        return body.getOrganStatesList().stream().filter(organ -> organ.getId().equals(UndeadContent.PEARL))
                .findFirst().orElseThrow().getHp();
    }

    static double lungQi(BodySnapshot body) {
        var lungs = body.getStructure().getOrgansList().stream()
                .filter(organ -> organ.getTagsList().contains("human:breathing"))
                .map(organ -> organ.getId()).toList();
        return body.getOrganStatesList().stream().filter(organ -> lungs.contains(organ.getId()))
                .mapToDouble(organ -> BodyProtobuf.fromInventory(organ.getBuffer()).totalQi()).sum();
    }
}
