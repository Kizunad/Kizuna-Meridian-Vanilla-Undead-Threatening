package dev.kizuna.meridian.undead.fabric;

import com.google.protobuf.InvalidProtocolBufferException;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.EnvironmentHostRequest;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.EnvironmentHostResponse;
import dev.kizuna.meridian.human.protocol.pb.EnvironmentHostMessages.RegionQuery;
import dev.kizuna.meridian.humanoid.fabric.HumanoidEntityAccess;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.server.EnvironmentHostEntrypoint;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestAssertException;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.phys.Vec3;

public final class CorpseBirthReleaseGameTest {
    private static final int REGION_DISTANCE = 8192;
    private static final int WINDOW_TICKS = 600;
    private static final int HANDOFF_TICKS = 40;
    private static final double RECEIPT_TOLERANCE = 0.0000001;

    @GameTest(maxTicks = WINDOW_TICKS + HANDOFF_TICKS)
    public void freshPearlsAreOwedSoDyingAtOnceCreditsNoRegion(GameTestHelper test) {
        // 出生欠区域（Humanoid 12-10）：黑僵毛僵生下来尸丹里那半丹元记成欠所在区域的账，守恒口径是
        // 「区域 + 身体 − 欠账」不变。一笔没还就被打死、丢弃，交回「余额 − 欠账」= 0，哪片区域都不该多出元来。
        // 到账要等区域下个窗口，所以整整等一个窗口再核，不在第一刻就算过。
        var world = test.getLevel();
        var origin = test.absolutePos(BlockPos.ZERO);
        var death = origin.offset(REGION_DISTANCE, 0, 0);
        var discard = origin.offset(0, 0, REGION_DISTANCE);
        double deathBefore = balance(test, death);
        double discardBefore = balance(test, discard);
        var black = CorpseBirthGameTest.commanded(test, EntityTypes.HUSK, HumanoidTier.WANDERING_QI);
        var hairy = CorpseBirthGameTest.commanded(test, EntityTypes.HUSK, HumanoidTier.TRUE_QI);
        assertOwes(test, black, CorpseBirthGameTest.BLACK_QI, "黑僵");
        assertOwes(test, hairy, CorpseBirthGameTest.HAIRY_QI, "毛僵");
        black.setPos(Vec3.atCenterOf(death));
        hairy.setPos(Vec3.atCenterOf(discard));
        black.kill(world);
        // 原版死亡动画在移除刻结束，测试位置没有玩家维持实体刻。
        black.remove(RemovalReason.KILLED);
        hairy.discard();
        test.runAfterDelay(WINDOW_TICKS, () -> {
            double deathCredit = balance(test, death) - deathBefore;
            double discardCredit = balance(test, discard) - discardBefore;
            test.assertTrue(Math.abs(deathCredit) < RECEIPT_TOLERANCE, "欠着账死的黑僵往死亡区域交了 " + deathCredit);
            test.assertTrue(Math.abs(discardCredit) < RECEIPT_TOLERANCE, "欠着账丢弃的毛僵往丢弃区域交了 " + discardCredit);
            test.succeed();
        });
    }

    @GameTest(maxTicks = WINDOW_TICKS + HANDOFF_TICKS)
    public void killedAndDiscardedStockPearlsCreditTheirOwnRegions(GameTestHelper test) {
        // 欠账规则之前出生的存量尸身（实体 NBT 没有 region_debt）不补扣：尸丹里的元死、丢弃时整数交回，
        // 交给它当时所在的那片区域，不是出生的那片。也是上一条「等一个窗口」够不够长的对照。
        var world = test.getLevel();
        var origin = test.absolutePos(BlockPos.ZERO);
        var death = origin.offset(-REGION_DISTANCE, 0, 0);
        var discard = origin.offset(0, 0, -REGION_DISTANCE);
        double deathBefore = balance(test, death);
        double discardBefore = balance(test, discard);
        var black = stock(test, CorpseBirthGameTest.commanded(test, EntityTypes.HUSK, HumanoidTier.WANDERING_QI), death);
        var hairy = stock(test, CorpseBirthGameTest.commanded(test, EntityTypes.HUSK, HumanoidTier.TRUE_QI), discard);
        black.kill(world);
        black.remove(RemovalReason.KILLED);
        hairy.discard();
        test.succeedWhen(() -> {
            double deathCredit = balance(test, death) - deathBefore;
            double discardCredit = balance(test, discard) - discardBefore;
            test.assertTrue(Math.abs(deathCredit - CorpseBirthGameTest.BLACK_QI) < RECEIPT_TOLERANCE,
                    "死亡区域实际到账 " + deathCredit);
            test.assertTrue(Math.abs(discardCredit - CorpseBirthGameTest.HAIRY_QI) < RECEIPT_TOLERANCE,
                    "丢弃区域实际到账 " + discardCredit);
        });
    }

    private static void assertOwes(GameTestHelper test, Zombie corpse, double qi, String label) {
        double owed = owed(corpse);
        test.assertTrue(Math.abs(owed - qi) < RECEIPT_TOLERANCE, label + "出生欠账不等于尸丹里的元：欠 " + owed);
    }

    private static double owed(Zombie corpse) {
        var body = ((HumanoidEntityAccess) corpse).meridian$humanoidBody();
        if (body == null) {
            throw new GameTestAssertException(Component.literal("尸身还没建身，读不到欠账"), corpse.tickCount);
        }
        var tag = body.regionDebtTag();
        return tag == null ? 0 : tag.getDouble("owed").orElseThrow();
    }

    private static Zombie stock(GameTestHelper test, Zombie born, BlockPos at) {
        // 照读档的路子造一具存量尸身：存下实体数据、去掉欠账字段，原实体当区块卸载移走，按旧数据读回来放到 at。
        var saved = CorpseTestBodies.save(born);
        var stored = saved.getCompound(CorpseTestBodies.SAVE_KEY).orElseThrow();
        test.assertTrue(stored.contains("region_debt"), "新生尸身的实体数据里没有欠账，造不出存量尸身");
        stored.remove("region_debt");
        born.remove(RemovalReason.UNLOADED_TO_CHUNK);
        var restored = EntityTypes.HUSK.create(test.getLevel(), EntitySpawnReason.LOAD);
        CorpseTestBodies.load(restored, saved);
        // 先在测试场地读回（那里的区块是加载的），再和上一条一样挪到远处的区域。
        test.assertTrue(test.getLevel().addFreshEntity(restored), "读不回存量尸身");
        CorpseTestBodies.body(restored);
        test.assertTrue(owed(restored) == 0, "没有欠账字段的尸身读回来还欠着：" + owed(restored));
        restored.setPos(Vec3.atCenterOf(at));
        return restored;
    }

    private static double balance(GameTestHelper test, BlockPos pos) {
        var world = test.getLevel();
        var position = RegionQuery.newBuilder()
                .setDimensionId(world.dimension().identifier().toString())
                .setBlockX(pos.getX())
                .setBlockZ(pos.getZ())
                .build();
        var request = EnvironmentHostRequest.newBuilder()
                .setRequestId(UUID.randomUUID().toString())
                .setProtocolVersion(1)
                .setQuery(position)
                .build();
        var endpoint = FabricLoader.getInstance().getEntrypoints("meridian_environment_host",
                EnvironmentHostEntrypoint.class).getFirst();
        try {
            var response = EnvironmentHostResponse.parseFrom(endpoint.exchange(request.toByteArray()));
            test.assertTrue(response.hasRegion(), "验收位置没有区域");
            return BodyProtobuf.fromInventory(response.getRegion().getInventory()).totalQi();
        } catch (InvalidProtocolBufferException failure) {
            throw new AssertionError("区域余额响应损坏", failure);
        }
    }
}
