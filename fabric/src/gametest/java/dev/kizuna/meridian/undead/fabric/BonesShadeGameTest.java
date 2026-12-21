package dev.kizuna.meridian.undead.fabric;

import static dev.kizuna.meridian.undead.fabric.CorpseTestBodies.body;

import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.undead.server.BonesRank;
import dev.kizuna.meridian.undead.server.UndeadContent;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * 骨修第 2 刀：出生取元、聚阴、日晒、死后还元，都和区域对账。
 * 每条用例把骷髅放到远处一块只属于它的区域（强制加载那个区块），别的用例、别的生物碰不到那块区域的账，
 * 所以「区域 + 魂火」之和可以逐元核对（Human 默认账户和放回队列只在窗口之间暂存，等入账后再核）。结算直接调 BonesShade.step，不等错开的轮次；这些骷髅登记成测试驱动，扫描不再结它们。
 */
public final class BonesShadeGameTest {
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("meridian-undead-bones.toml");
    private static final String NOON = "meridian_undead_test:noon";
    private static final int STEP_TICKS = 20;
    private static final int TIMEOUT = 2_400;
    private static final double TOLERANCE = 1e-6;
    private static final int BIRTH_FAR = 120_000;
    private static final int DARK_FAR = -120_000;
    private static final int SUN_FAR = 160_000;
    private static final int SETTLE_STEPS = 12;
    private static final double IN_FLIGHT_QI = 0.1;
    private static final int REPLAY_FAR = 200_000;

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void whiteBonesTakeTheirEndowmentFromTheRegionAndGiveItBackOnDeath(GameTestHelper test) throws Exception {
        // 出生：区域少多少，魂火就多多少，正好是白骨那 8 元；死后：魂火里的元全数回到区域，区域回到出生前。
        var level = test.getLevel();
        var at = far(test, BIRTH_FAR, BIRTH_FAR);
        whenLoaded(test, at, () -> {
            Path flat = Files.createTempFile("bones-birth-", ".toml");
            BonesGameTest.force(flat, HumanoidTier.WANDERING_QI);
            AbstractSkeleton skeleton;
            try {
                skeleton = drivenAt(level, EntityTypes.SKELETON, EntitySpawnReason.NATURAL, at);
            } finally {
                BonesFabric.reloadConfig(CONFIG);
                Files.deleteIfExists(flat);
            }
            helmet(skeleton);
            test.assertTrue(HumanoidTier.of(body(skeleton)) == HumanoidTier.WANDERING_QI, "强制白骨没有生效");
            test.assertTrue(flameQi(skeleton) == 0, "魂火出生就有元：" + flameQi(skeleton));
            double before = regionQi(level, at);
            double endowment = BonesRank.WHITE.endowment();
            var phase = new AtomicReference<>("birth");
            test.succeedWhen(() -> {
                if (phase.get().equals("birth")) {
                    if (level.getGameTime() % STEP_TICKS == 0) {
                        BonesShade.step(skeleton, level);
                    }
                    boolean done = skeleton.getAttached(BonesShade.PENDING) == null
                            && Math.abs(flameQi(skeleton) - endowment) < TOLERANCE;
                    test.assertTrue(done, "出生的元还没取完：魂火 " + flameQi(skeleton));
                    double after = regionQi(level, at);
                    test.assertTrue(Math.abs(after + flameQi(skeleton) - before) < TOLERANCE,
                            "出生取元后区域 + 魂火不等于出生前的区域：" + before + " → " + after + " + " + flameQi(skeleton));
                    skeleton.kill(level);
                    phase.set("death");
                }
                test.assertTrue(skeleton.isRemoved(), "骷髅还没移除");
                double after = regionQi(level, at);
                test.assertTrue(Math.abs(after - before) < TOLERANCE, "死后区域没回到出生前：" + before + " → " + after);
            });
        });
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void darknessGathersFromTheRegionAndATorchStopsIt(GameTestHelper test) {
        // 封在石头里（亮度 0）：魂火从区域取元，区域 + 魂火之和不变；插上萤石以后不再取。
        var level = test.getLevel();
        var at = far(test, DARK_FAR, DARK_FAR);
        whenLoaded(test, at, () -> {
            box(level, at);
            var skeleton = drivenAt(level, EntityTypes.SKELETON, EntitySpawnReason.COMMAND, at);
            helmet(skeleton);
            double before = regionQi(level, at);
            var lit = new AtomicReference<Double>();
            test.succeedWhen(() -> {
                if (level.getGameTime() % STEP_TICKS == 0) {
                    BonesShade.step(skeleton, level);
                }
                if (lit.get() == null) {
                    test.assertTrue(level.getMaxLocalRawBrightness(skeleton.blockPosition()) == 0,
                            "石匣里不是全暗：" + level.getMaxLocalRawBrightness(skeleton.blockPosition()));
                    test.assertTrue(flameQi(skeleton) > 0 && skeleton.getAttached(BonesShade.PENDING) == null,
                            "暗处的魂火还没取到元");
                    double after = regionQi(level, at);
                    test.assertTrue(Math.abs(after + flameQi(skeleton) - before) < TOLERANCE,
                            "聚阴后区域 + 魂火不等于原来的区域：" + before + " → " + after + " + " + flameQi(skeleton));
                    level.setBlockAndUpdate(at.above(), Blocks.GLOWSTONE.defaultBlockState());
                    lit.set(flameQi(skeleton));
                    test.fail("刚点上萤石，接着看亮处还取不取");
                }
                test.assertTrue(level.getMaxLocalRawBrightness(skeleton.blockPosition()) >= 8, "萤石还没把石匣照亮");
                for (int step = 0; step < SETTLE_STEPS; step++) {
                    BonesShade.step(skeleton, level);
                }
                test.assertTrue(Math.abs(flameQi(skeleton) - lit.get()) < TOLERANCE,
                        "亮处还在取元：" + lit.get() + " → " + flameQi(skeleton));
                skeleton.discard();
            });
        });
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void sunlightSpillsTheFlameBackIntoTheRegionEvenWithATakeInFlight(GameTestHelper test) throws Exception {
        // 正午露天、不戴头盔：先取够出生的元；再挂一笔还没写盘确认的取走，晒的那一轮照样散元，不等这笔。
        // 然后戴上头盔不再晒，那笔取走照常结完；区域 + 魂火之和回到出生前（散回的在区域下个窗口入账）。
        var level = test.getLevel();
        var at = far(test, SUN_FAR, SUN_FAR);
        whenLoaded(test, at, () -> {
            Path flat = Files.createTempFile("bones-sun-", ".toml");
            BonesGameTest.force(flat, HumanoidTier.WANDERING_QI);
            AbstractSkeleton skeleton;
            try {
                skeleton = drivenAt(level, EntityTypes.SKELETON, EntitySpawnReason.NATURAL, at);
            } finally {
                BonesFabric.reloadConfig(CONFIG);
                Files.deleteIfExists(flat);
            }
            skeleton.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, TIMEOUT));
            double before = regionQi(level, at);
            // 戴着头盔取元，取的途中不散；晒的那一轮才摘。
            helmet(skeleton);
            var full = new AtomicReference<Double>();
            var spilled = new AtomicReference<Double>();
            test.succeedWhen(() -> {
                if (level.getGameTime() % STEP_TICKS == 0) {
                    BonesShade.step(skeleton, level);
                }
                if (full.get() == null) {
                    test.assertTrue(skeleton.getAttached(BonesShade.PENDING) == null
                            && Math.abs(flameQi(skeleton) - BonesRank.WHITE.endowment()) < TOLERANCE, "出生的元还没取完");
                    full.set(flameQi(skeleton));
                    skeleton.setAttached(BonesShade.PENDING, BonesEnvironment.Take.fresh(
                            level.dimension().identifier().toString(), at.getX(), at.getZ(), IN_FLIGHT_QI));
                    skeleton.setItemSlot(EquipmentSlot.HEAD, ItemStack.EMPTY);
                    // 原版日晒每次只有约 4% 判中；把这具骷髅的随机数拨到必中的种子，这一轮一定散元。
                    skeleton.getRandom().setSeed(burningSeed());
                    BonesShade.step(skeleton, level);
                    spilled.set(skeleton.getAttached(BonesShade.PENDING) == null ? 0 : full.get() - flameQi(skeleton));
                    helmet(skeleton);
                }
                // 没散成的这一遍什么都没测到，必须红，不能当作过。
                test.assertTrue(spilled.get() > TOLERANCE, "有取走在路上时日晒没有散元，或者那笔取走当场就确认了");
                test.assertTrue(skeleton.getAttached(BonesShade.PENDING) == null, "在路上的取走还没结完");
                double after = regionQi(level, at);
                test.assertTrue(Math.abs(after + flameQi(skeleton) - before) < TOLERANCE,
                        "散回的元还没进区域，或者对不上：" + before + " → " + after + " + " + flameQi(skeleton));
                skeleton.discard();
            });
        });
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void aRollbackToBeforeTheCreditReplaysTheTakeButTheRegionIsDebitedOnce(GameTestHelper test) {
        // 记账前存一份实体数据（带着在路上的那笔），记账后、存盘前当作崩服：卸掉骷髅、按那份旧数据读回来。
        // 读回的骷髅原 ID 重发，Human 还记得这笔，只回首次结果：区域不再扣，魂火补回同样的数，之和照旧。
        var level = test.getLevel();
        var at = far(test, REPLAY_FAR, -REPLAY_FAR);
        whenLoaded(test, at, () -> {
            box(level, at);
            var first = drivenAt(level, EntityTypes.SKELETON, EntitySpawnReason.COMMAND, at);
            helmet(first);
            double before = regionQi(level, at);
            var current = new AtomicReference<AbstractSkeleton>(first);
            var saved = new AtomicReference<CompoundTag>();
            var flight = new AtomicReference<BonesEnvironment.Take>();
            var flame = new AtomicReference<double[]>();
            test.succeedWhen(() -> {
                var skeleton = current.get();
                if (level.getGameTime() % STEP_TICKS == 0) {
                    BonesShade.step(skeleton, level);
                }
                if (saved.get() == null) {
                    var take = skeleton.getAttached(BonesShade.PENDING);
                    test.assertTrue(take != null, "还没有在路上的取走可存");
                    saved.set(CorpseTestBodies.save(skeleton));
                    flight.set(take);
                    flame.set(new double[] {flameQi(skeleton)});
                    test.fail("存下了记账前的骷髅，等这笔记进魂火");
                }
                if (skeleton == first) {
                    test.assertTrue(skeleton.getAttached(BonesShade.PENDING) == null, "那笔取走还没记进魂火");
                    test.assertTrue(skeleton.getAttachedOrElse(BonesShade.FORGET, List.of())
                            .contains(flight.get().id()), "记账后没把这笔挂到遗忘表上");
                    double credited = flameQi(skeleton);
                    test.assertTrue(credited > flame.get()[0], "那笔取走没记进魂火");
                    flame.set(new double[] {flame.get()[0], credited});
                    skeleton.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
                    var loaded = EntityTypes.SKELETON.create(level, EntitySpawnReason.LOAD);
                    CorpseTestBodies.load(loaded, saved.get());
                    test.assertTrue(level.addFreshEntity(loaded), "读不回记账前的骷髅");
                    var replay = loaded.getAttached(BonesShade.PENDING);
                    test.assertTrue(replay != null && replay.id().equals(flight.get().id()), "读回的骷髅没带着那笔取走");
                    test.assertTrue(Math.abs(flameQi(loaded) - flame.get()[0]) < TOLERANCE,
                            "读回的魂火不是记账前那份：" + flame.get()[0] + " → " + flameQi(loaded));
                    current.set(loaded);
                    test.fail("读回了旧骷髅，等它重发");
                }
                test.assertTrue(skeleton.getAttached(BonesShade.PENDING) == null, "重发的那笔还没结完");
                double[] seen = flame.get();
                test.assertTrue(flameQi(skeleton) > seen[1] - TOLERANCE, "重发后魂火没补回：" + seen[1] + " → " + flameQi(skeleton));
                double region = regionQi(level, at);
                test.assertTrue(Math.abs(region + flameQi(skeleton) - before) < TOLERANCE,
                        "重发后区域 + 魂火对不上：" + before + " → " + region + " + " + flameQi(skeleton));
                skeleton.discard();
            });
        });
    }

    @GameTest(environment = NOON, maxTicks = TIMEOUT)
    public void parchedDoNotBurnSoTheyDoNotSpill(GameTestHelper test) {
        // 焦骸不在原版日晒标签里：正午露天也不算晒着。
        var level = test.getLevel();
        var at = far(test, SUN_FAR, -SUN_FAR);
        whenLoaded(test, at, () -> {
            var parched = spawnAt(level, EntityTypes.PARCHED, EntitySpawnReason.COMMAND, at);
            var skeleton = spawnAt(level, EntityTypes.SKELETON, EntitySpawnReason.COMMAND, at.east(2));
            test.succeedWhen(() -> {
                test.assertTrue(BonesShade.sunlit(skeleton), "对照的骷髅正午露天没被判成晒着");
                test.assertFalse(BonesShade.sunlit(parched), "焦骸被判成晒着");
                parched.discard();
                skeleton.discard();
            });
        });
    }

    static void whenLoaded(GameTestHelper test, BlockPos at, Start start) {
        // 强制加载只是挂了票，区块里的实体要过几刻才可访问；在那之前放下的骷髅不会触发载入，挂不上骨身。
        // 照 CorpseBirthGameTest 的写法，先等那块地能跑实体，再开始用例本身。
        var level = test.getLevel();
        var chunk = ChunkPos.containing(at);
        test.startSequence()
                .thenWaitUntil(() -> test.assertTrue(level.isPositionEntityTicking(at)
                        && level.areEntitiesLoaded(chunk.pack()), "远处的区块还没加载"))
                .thenExecute(() -> {
                    try {
                        start.run();
                    } catch (RuntimeException e) {
                        throw e;
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
    }

    @FunctionalInterface
    interface Start {
        void run() throws Exception;
    }

    static BlockPos far(GameTestHelper test, int x, int z) {
        // 强制加载远处那个区块，在测试的高度铺一块石台，骷髅站在上面。
        ServerLevel level = test.getLevel();
        int y = test.absolutePos(BlockPos.ZERO).getY() + 1;
        var at = new BlockPos(x, y, z);
        level.setChunkForced(x >> 4, z >> 4, true);
        for (int dx = -2; dx <= 4; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                level.setBlockAndUpdate(at.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
            }
        }
        return at;
    }

    private static void box(ServerLevel level, BlockPos at) {
        // 骷髅两格高，四周和头顶都用石头封死，里面不透天光也没有方块光。
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dy = 0; dy <= 2; dy++) {
                    boolean inside = dx == 0 && dz == 0 && dy < 2;
                    if (!inside) {
                        level.setBlockAndUpdate(at.offset(dx, dy, dz), Blocks.STONE.defaultBlockState());
                    }
                }
            }
        }
    }

    private static AbstractSkeleton drivenAt(ServerLevel level, EntityType<? extends AbstractSkeleton> type,
                                             EntitySpawnReason reason, BlockPos at) {
        // 用例自己按 STEP_TICKS 调 BonesShade.step，扫描就不能再结这具：同一刻结两次，刚结完的那笔后面会紧跟着
        // 起一笔新的。回滚用例里那笔新的跟着被丢弃的原骷髅一起没了，区域却扣了，「区域 + 魂火」差一笔聚阴（0.5）。
        return spawnAt(level, type, reason, at, true /* drivenByTest */);
    }

    private static AbstractSkeleton spawnAt(ServerLevel level, EntityType<? extends AbstractSkeleton> type,
                                            EntitySpawnReason reason, BlockPos at) {
        return spawnAt(level, type, reason, at, false /* drivenByTest */);
    }

    private static AbstractSkeleton spawnAt(ServerLevel level, EntityType<? extends AbstractSkeleton> type,
                                            EntitySpawnReason reason, BlockPos at, boolean drivenByTest) {
        var mob = type.create(level, reason);
        mob.setPos(Vec3.atBottomCenterOf(at));
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(at), reason, null);
        mob.setNoAi(true);
        mob.setPersistenceRequired();
        if (drivenByTest) {
            BonesShade.driveByTest(mob);
        }
        level.addFreshEntity(mob);
        return mob;
    }

    private static long burningSeed() {
        // 原版判定是 nextFloat() * 30 < (亮度 - 0.4) * 2，正午约 0.04；取第一个浮点数小于 0.01 的种子。
        long seed = 0;
        while (RandomSource.create(seed).nextFloat() >= 0.01F) {
            seed++;
        }
        return seed;
    }

    private static void helmet(AbstractSkeleton skeleton) {
        // 戴上头盔就不算晒着，出生取元和聚阴的账不会被日晒搅进来。
        skeleton.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.LEATHER_HELMET));
    }

    private static double flameQi(AbstractSkeleton skeleton) {
        return body(skeleton).getOrganStatesList().stream()
                .filter(organ -> organ.getId().equals(UndeadContent.SOUL_FLAME))
                .mapToDouble(organ -> BodyProtobuf.fromInventory(organ.getBuffer()).totalQi())
                .sum();
    }

    static double regionQi(ServerLevel level, BlockPos at) {
        return BonesEnvironment.regionQi(level.dimension().identifier().toString(), at.getX(), at.getZ())
                .orElseThrow(() -> new IllegalStateException("主世界那块地没有区域"));
    }
}
