package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.humanoid.fabric.UndeadTwistAccess;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueAfflictions;
import dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope;
import dev.kizuna.meridian.technique.fabric.world.TechniquePlacementScope;
import dev.kizuna.meridian.technique.fabric.world.TechniqueSettleFeel;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.EffectIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.LimbStrikeIntent;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TargetStatus;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueEffect;
import dev.kizuna.meridian.undead.server.CorpseFormRules;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.illager.Vindicator;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 第③批（TWIST-WIRING）：尸术两式写了却没生效的式效果，逐式各一条。
 * 出手的是命令生成的真炁尸（类人正式效果宿主），目录里那一下原样交给它的肢击执行器。
 * 数据由 handoff/twist-wiring/apply_batch3.py 写进目录；主线目录上跑，这两条全红。
 */
public final class CorpseTwistGameTest {
    private static final String PREFIX = "meridian_undead:";
    private static final String BOOK = PREFIX + "corpse_arts";
    private static final int TIMEOUT = 120;
    private static final int X = 3;
    private static final int Y = 2;
    private static final int Z = 2;
    private static final int FLOOR = 7;
    private static final float FACING_SOUTH = 0;
    private static final float FACING_NORTH = 180;
    /** 锁喉够 3 格：靶子站在 2 格外，拉得过来。 */
    private static final double THROTTLE_APART = 2;
    private static final double CLAW_APART = 1.5;
    private static final float TOUGH = 1000;
    private static final int SLIDE_TICKS = 30;
    private static final double MOVED = 0.2;
    /** 两只尸身隔开这么远，各吸各的。 */
    private static final double LANE = 4;
    private static final String WINDED = "meridian_technique:winded";
    private static final double SHARE_EPSILON = 0.01;
    /** 呼吸已乱时吸走的倍数（写死在测试里，主线代码上也编得过，红跑用）。 */
    private static final double WINDED_MULTIPLIER = 2;
    private static final double NEAR = 1;
    private static final Map<UUID, String> LANDINGS = new ConcurrentHashMap<>();
    private static boolean listening;

    @GameTest(maxTicks = TIMEOUT)
    public void throttleDragsTheTargetIn(GameTestHelper test) {
        // 拉近：掐住脖子往身前拖。
        floor(test);
        Zombie corpse = corpse(test);
        Mob target = target(test, corpse, THROTTLE_APART);
        target.setNoAi(false /* noAi */);
        target.setNoGravity(false /* noGravity */);
        Vec3 start = target.position();
        float before = target.getHealth();
        List<String> heard = new CopyOnWriteArrayList<>();
        try (var ignored = TechniqueSettleFeel.listen((name, at) -> {
            if (at.distanceTo(target.position()) < NEAR) {
                heard.add(name);
            }
        })) {
            strike(corpse, target, "throttle", "throttle");
        }
        test.assertTrue(target.getHealth() < before, "锁喉没掐中，测不出拉近");
        test.assertTrue(heard.contains("pull"), "拉近：没响拉拽声 " + heard);
        test.startSequence().thenIdle(SLIDE_TICKS).thenExecute(() -> {
            double was = flat(start, corpse.position());
            double now = flat(target.position(), corpse.position());
            test.assertTrue(now < was - MOVED, "拉近：人没被拖过来 " + was + " → " + now);
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT)
    public void corpseVenomLandsOnTheArms(GameTestHelper test) {
        // 落点：平视一爪，抓在手臂上。
        listen();
        floor(test);
        Zombie corpse = corpse(test);
        Mob target = target(test, corpse, CLAW_APART);
        corpse.lookAt(EntityAnchorArgument.Anchor.EYES,
                TechniquePlacementScope.gazePoint(corpse, target, TechniquePlacementScope.Lean.LEVEL));
        corpse.setYRot(FACING_SOUTH);
        corpse.setYHeadRot(FACING_SOUTH);
        float before = target.getHealth();
        strike(corpse, target, "corpse_venom", "corpse_venom");
        test.assertTrue(target.getHealth() < before, "尸毒爪没抓中，测不出落点");
        String landed = LANDINGS.get(target.getUUID());
        test.assertTrue("arms".equals(landed), "落点：平视这一爪落在 " + landed + "，目录写的是 arms");
        test.succeed();
    }


    @GameTest(environment = "meridian_undead_test:midnight", maxTicks = TIMEOUT)
    public void inhaleDrawsTwiceFromAWindedTarget(GameTestHelper test) {
        // 接续：对方呼吸已乱，一口吸走肺里四成；对照那边喘得匀，照旧两成，接续不成立。
        var corpse = CorpseFormsGameTest.hairy(test);
        var winded = CorpseFormsGameTest.breather(test, corpse);
        var other = CorpseFormsGameTest.hairy(test);
        other.setPos(corpse.position().add(LANE, 0, 0));
        var calm = CorpseFormsGameTest.breather(test, other);
        TechniqueAfflictions.apply(winded, TargetStatus.newBuilder().setStatusId(WINDED).build(), 1);
        double[] before = {CorpseFormsGameTest.lungQi(CorpseTestBodies.body(winded)),
                CorpseFormsGameTest.lungQi(CorpseTestBodies.body(calm))};
        var held = ConcurrentHashMap.<UUID>newKeySet();
        try (var ignored = TechniqueExploitScope.listen((entity, exploit) -> held.add(entity.getUUID()))) {
            test.assertTrue(CorpseForms.inhale(corpse, winded) && CorpseForms.inhale(other, calm), "吸没吸成");
        }
        test.assertTrue(held.contains(winded.getUUID()), "接续：对方呼吸已乱，吸的接续没成立");
        test.assertTrue(!held.contains(calm.getUUID()), "接续：喘得匀的也成立了");
        test.succeedWhen(() -> {
            double hard = 1 - CorpseFormsGameTest.lungQi(CorpseTestBodies.body(winded)) / before[0];
            double plain = 1 - CorpseFormsGameTest.lungQi(CorpseTestBodies.body(calm)) / before[1];
            test.assertTrue(Math.abs(plain - CorpseFormRules.LUNG_SHARE) < SHARE_EPSILON, "对照没吸走两成 " + plain);
            test.assertTrue(Math.abs(hard - CorpseFormRules.LUNG_SHARE * WINDED_MULTIPLIER)
                    < SHARE_EPSILON, "呼吸已乱没吸走加倍 " + hard + "（对照 " + plain + "）");
        });
    }
    private static void strike(Zombie corpse, LivingEntity target, String form, String group) {
        // 从启动后的功法服务取这一式，按防重组挑出那一下，带上书级拳掌规则，点名这一个目标交给尸的效果宿主。
        var registry = TechniqueFabric.service().registry();
        var definition = registry.findLatest(PREFIX + form).orElseThrow();
        var strike = definition.getEffectsList().stream()
                .filter(TechniqueEffect::hasLimbStrike).map(TechniqueEffect::getLimbStrike)
                .filter(candidate -> candidate.getDedupGroup().equals(group))
                .findFirst().orElseThrow(() -> new IllegalStateException(form + " 没有 " + group + " 这一下"));
        var rules = registry.books().stream().filter(book -> book.getId().equals(BOOK))
                .findFirst().orElseThrow().getArmRules();
        String id = UUID.randomUUID().toString();
        UndeadTwistAccess.submit(corpse, EffectIntent.newBuilder()
                .setCastId(id)
                .setEffectId(id)
                .setTargetId(target.getStringUUID())
                .setLimbStrike(LimbStrikeIntent.newBuilder().setStrike(strike).setArmRules(rules))
                .build());
    }

    private static Zombie corpse(GameTestHelper test) {
        // 命令生成的真炁尸，关掉自主行动，摆到场地上朝南平视。
        Zombie corpse = CorpseBirthGameTest.commanded(test, EntityTypes.HUSK, HumanoidTier.TRUE_QI);
        corpse.setNoAi(true /* noAi */);
        Vec3 at = test.absoluteVec(Vec3.atBottomCenterOf(new BlockPos(X, Y, Z)));
        corpse.snapTo(at.x, at.y, at.z, FACING_SOUTH, 0);
        corpse.setYHeadRot(FACING_SOUTH);
        return corpse;
    }

    private static Mob target(GameTestHelper test, Zombie corpse, double apart) {
        // 卫道士当靶子，站在尸身前，把尸当敌人（类人不打同伴，敌人才打得着）；血给足，不动。
        Vindicator target = test.spawnWithNoFreeWill(EntityTypes.VINDICATOR, new BlockPos(X, Y, Z));
        target.setNoAi(true /* noAi */);
        target.setNoGravity(true /* noGravity */);
        target.getAttribute(Attributes.MAX_HEALTH).setBaseValue(TOUGH);
        target.setHealth(TOUGH);
        target.setTarget(corpse);
        Vec3 at = test.absoluteVec(Vec3.atBottomCenterOf(new BlockPos(X, Y, Z))).add(0, 0, apart);
        target.snapTo(at.x, at.y, at.z, FACING_NORTH, 0);
        target.setYHeadRot(FACING_NORTH);
        return target;
    }

    private static void listen() {
        // 受伤入口里落点还绑着，这时问得到组；只记，不拦伤害；只登记一次。
        if (listening) {
            return;
        }
        listening = true;
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            TechniquePlacementScope.aimedGroup(entity, source)
                    .ifPresent(group -> LANDINGS.put(entity.getUUID(), group));
            return true;
        });
    }

    private static void floor(GameTestHelper test) {
        // 结构底层铺石头；重复铺不影响。
        for (int x = 0; x < FLOOR; x++) {
            for (int z = 0; z < FLOOR; z++) {
                test.setBlock(new BlockPos(x, Y - 1, z), Blocks.STONE);
            }
        }
    }

    private static double flat(Vec3 a, Vec3 b) {
        // 水平距离。
        return Math.hypot(a.x - b.x, a.z - b.z);
    }
}
