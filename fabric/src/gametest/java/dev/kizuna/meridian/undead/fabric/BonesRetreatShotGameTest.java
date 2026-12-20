package dev.kizuna.meridian.undead.fabric;

import com.mojang.authlib.GameProfile;
import dev.kizuna.meridian.humanoid.fabric.RetreatAccess;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.testing.RecordingConnection;
import dev.kizuna.meridian.technique.fabric.testing.TestPlayers;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** 边退边射：玩家持兵器、一式就绪，远程怪判打不过要撤退，撤退途中仍要出手；每条单独成批，免得被别的用例的生物和玩家搅进来。 */
public final class BonesRetreatShotGameTest {
    private static final String FIELD = "meridian_undead_test:retreat";
    private static final BlockPos CENTRE = new BlockPos(20, 0, 20);
    /** 边退边射要看的总时长（tick），orch 12-20 定。 */
    private static final int WATCH_TICKS = 240;
    private static final int TIMEOUT = WATCH_TICKS + 20;
    private static final double START_DISTANCE = 3;
    /** 破门卷的打击式：玩家会它、它又不在冷却，战力就压过生物，生物才会撤退。 */
    private static final String READY_STRIKE = "meridian_door_breaker:knock";
    private static final List<String> CHANNELS = List.of("meridian:body_view", "meridian:gathering_response",
            "meridian:opening_response", "meridian_human:control", "meridian_progression:event",
            "kizuna_players_animation:play", "kizuna_players_animation:stop");

    @GameTest(maxTicks = TIMEOUT, structure = FIELD, environment = "meridian_undead_test:retreat_shot_skeleton")
    public void retreatingSkeletonStillShoots(GameTestHelper test) {
        watch(test, EntityTypes.SKELETON);
    }

    @GameTest(maxTicks = TIMEOUT, structure = FIELD, environment = "meridian_undead_test:retreat_shot_stray")
    public void retreatingStrayStillShoots(GameTestHelper test) {
        watch(test, EntityTypes.STRAY);
    }

    private static void watch(GameTestHelper test, EntityType<? extends Mob> type) {
        // 玩家持铁剑、一式就绪，站着不动；生物每 tick 只要还在撤退、控制还在大脑手里，这时新出现的箭或药瓶才算数，
        // 免得把还没撤退、或退无可退交还原版时射的当成边退边射。
        var level = test.getLevel();
        var player = new ServerPlayer(level.getServer(), level, new GameProfile(UUID.randomUUID(), "retreat_shot"),
                ClientInformation.createDefault());
        var connection = new RecordingConnection(CHANNELS.stream().map(Identifier::parse).toList());
        TestPlayers.logIn(player, connection);
        player.setGameMode(GameType.SURVIVAL);
        Vec3 centre = Vec3.atBottomCenterOf(test.absolutePos(CENTRE));
        player.snapTo(centre.x, centre.y, centre.z, 0, 0);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        TechniqueFabric.service().learn(player.getUUID(), READY_STRIKE);
        Mob mob = type.create(level, EntitySpawnReason.COMMAND);
        mob.snapTo(centre.x, centre.y, centre.z + START_DISTANCE, 180, 0);
        mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.COMMAND, null);
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        mob.setTarget(player);
        Set<Integer> seen = new HashSet<>();
        int[] count = new int[2];
        test.onEachTick(() -> {
            player.snapTo(centre.x, centre.y, centre.z, 0, 0);
            player.setHealth(player.getMaxHealth());
            boolean retreating = RetreatAccess.retreating(mob);
            count[0] += retreating ? 1 : 0;
            for (Projectile shot : level.getEntitiesOfClass(Projectile.class, mob.getBoundingBox().inflate(START_DISTANCE),
                    shot -> shot.getOwner() == mob)) {
                count[1] += seen.add(shot.getId()) && retreating ? 1 : 0;
            }
        });
        test.runAfterDelay(WATCH_TICKS, () -> {
            connection.disconnectFromClient();
            mob.discard();
            test.assertTrue(count[0] > WATCH_TICKS / 2, type + " 没有撤退，这条用例没测到东西：撤退 " + count[0] + " tick");
            test.assertTrue(count[1] > 0, type + " 撤退了 " + count[0] + " tick，一次也没有射出或掷出");
            test.succeed();
        });
    }
}
