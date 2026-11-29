package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.protocol.pb.BodyMessages.Qi;
import dev.kizuna.meridian.protocol.pb.BodyMessages.QiInventory;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.screenshot.TestScreenshotOptions;
import net.minecraft.client.CameraType;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 一只毛僵在子夜的空地上依次用出六式：拜月、铜皮、纵、掐、吸、尸毒。
 * 侧面固定机位，每式在看得出来的那一刻各拍一两张；施放走正式功法服务，判定和效果都是真的。
 */
public final class UndeadFormsClientTest implements FabricClientGameTest {
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int RADIUS = 14;
    private static final int ROOF = 10;
    private static final int SETTLE = 20;
    private static final int MOON_RAISE = 30;
    private static final int MOON_HOLD = 30;
    private static final int HIDE_WINDUP = 8;
    private static final int HIDE_FLAKES = 20;
    private static final int LEAP_RISE = 14;
    private static final int LEAP_FLIGHT = 4;
    private static final int THROTTLE_GRAB = 20;
    private static final int THROTTLE_SQUEEZE = 20;
    private static final int INHALE_BREATH = 14;
    private static final int INHALE_DRAW = 7;
    private static final int VENOM_SWIPE = 17;
    private static final int VENOM_OOZE = 30;
    private static final double CLOSE = 1.2;
    private static final double LEAP_GAP = 5;
    private static final double CAMERA_SIDE = -6;
    private static final double CAMERA_DEPTH = 2.5;
    private static final double CAMERA_HEIGHT = 1.8;
    private static final float CAMERA_YAW = -90;
    private static final float CAMERA_PITCH = 8;
    private static final double BRIGHT = 1.0;
    private static final double PEARL_TOP_UP = 1000;
    private static final String PREFIX = "meridian_undead:";

    private record Stage(UUID corpse, UUID victim, int camera, BlockPos origin) { }

    @Override
    public void runTest(ClientGameTestContext context) {
        context.getInput().resizeWindow(WIDTH, HEIGHT);
        try (TestSingleplayerContext world = context.worldBuilder().create()) {
            var stage = prepare(context, world);
            context.waitFor(client -> client.level.getEntity(stage.camera()) != null);
            context.runOnClient(client -> {
                client.options.setCameraType(CameraType.FIRST_PERSON);
                client.setCameraEntity(client.level.getEntity(stage.camera()));
            });
            context.waitTicks(SETTLE);

            // 拜月：人在远处，它仰头吐丹；起手完站定吸月。
            cast(world, stage, "moon_bow", false);
            context.waitTicks(MOON_RAISE);
            shot(context, "undead-forms-1-moon-bow-raise");
            context.waitTicks(MOON_HOLD);
            shot(context, "undead-forms-2-moon-bow-hold");
            world.getServer().runOnServer(server -> {
                var corpse = (Zombie) server.overworld().getEntity(stage.corpse());
                CorpseForms.endBath(corpse);
            });

            // 铜皮：起手一绷，之后身上掉铜绿的屑。
            cast(world, stage, "bronze_hide", false);
            context.waitTicks(HIDE_WINDUP);
            shot(context, "undead-forms-3-bronze-hide-brace");
            context.waitTicks(HIDE_FLAKES);
            shot(context, "undead-forms-4-bronze-hide-flakes");

            // 纵：人站在五格外，它直着腿扑过去。不跑 AI 的僵尸没有物理，扑的这一段让它自己动，拍完再定住。
            place(world, stage, LEAP_GAP);
            awake(world, stage, true);
            cast(world, stage, "leap", true);
            context.waitTicks(LEAP_RISE);
            shot(context, "undead-forms-5-leap-rise");
            context.waitTicks(LEAP_FLIGHT);
            shot(context, "undead-forms-6-leap-flight");
            awake(world, stage, false);
            context.waitTicks(SETTLE * 2);

            // 掐：人在跟前，两手掐住脖子不放。
            place(world, stage, CLOSE);
            cast(world, stage, "throttle", true);
            context.waitTicks(THROTTLE_GRAB);
            shot(context, "undead-forms-7-throttle-grab");
            context.waitTicks(THROTTLE_SQUEEZE);
            shot(context, "undead-forms-8-throttle-squeeze");
            context.waitTicks(SETTLE * 2);

            // 吸：仰头张嘴，一口白气从人嘴边被拽过来。
            place(world, stage, CLOSE);
            cast(world, stage, "inhale", true);
            context.waitTicks(INHALE_BREATH);
            shot(context, "undead-forms-9-inhale-breath");
            context.waitTicks(INHALE_DRAW);
            shot(context, "undead-forms-10-inhale-draw");
            context.waitTicks(SETTLE);

            // 尸毒：抓一爪，伤口渗出黑绿的水。
            place(world, stage, CLOSE);
            cast(world, stage, "corpse_venom", true);
            context.waitTicks(VENOM_SWIPE);
            shot(context, "undead-forms-11-venom-swipe");
            context.waitTicks(VENOM_OOZE);
            shot(context, "undead-forms-12-venom-ooze");
        }
    }

    private static Stage prepare(ClientGameTestContext context, TestSingleplayerContext world) {
        int surface = world.getServer().computeOnServer(server -> server.overworld().getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, 0, 0));
        var origin = new BlockPos(0, surface, 0);
        command(world, "time set midnight");
        command(world, "weather clear");
        command(world, "gamerule advance_time false");
        command(world, "gamerule spawn_monsters false");
        command(world, "gamemode spectator @a");
        // 子夜里看得清动作：观察者带夜视，亮度拉满；场景仍是夜里，拜月的条件不变。
        command(world, "effect give @a minecraft:night_vision infinite 0 true");
        var from = origin.offset(-RADIUS, 0, -RADIUS);
        var to = origin.offset(RADIUS, ROOF, RADIUS);
        command(world, "fill " + at(from) + " " + at(to) + " air");
        command(world, "fill " + at(from.below()) + " " + at(to.atY(origin.getY() - 1)) + " stone");
        var stage = world.getServer().computeOnServer(server -> spawn(server, origin));
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            client.options.gamma().set(BRIGHT);
            if (!client.gui.hud.isHidden()) {
                client.gui.hud.toggle();
            }
        });
        return stage;
    }

    private static Stage spawn(MinecraftServer server, BlockPos origin) {
        ServerLevel level = server.overworld();
        var area = new AABB(origin).inflate(RADIUS);
        level.getEntities((Entity) null, area, entity -> !(entity instanceof Player)).forEach(Entity::discard);
        var feedback = new Feedback();
        var source = server.createCommandSourceStack().withLevel(level)
                .withPosition(Vec3.atBottomCenterOf(origin)).withSource(feedback);
        server.getCommands().performPrefixedCommand(source,
                "meridian humanoid spawn zombie " + HumanoidTier.TRUE_QI.id());
        var corpseId = UUID.fromString(feedback.message.substring(feedback.message.lastIndexOf('：') + 1));
        var corpse = (Zombie) level.getEntity(corpseId);
        corpse.setPos(Vec3.atBottomCenterOf(origin));
        corpse.setNoAi(true /* noAi */);
        corpse.setOnGround(true /* onGround */);
        corpse.setCustomNameVisible(false /* visible */);
        // 人先放在 20 格外：拜月时 16 格内不能有活人。
        var victim = EntityTypes.VILLAGER.create(level, EntitySpawnReason.COMMAND);
        victim.setPos(Vec3.atBottomCenterOf(origin).add(0, 0, RADIUS - 1));
        level.addFreshEntity(victim);
        victim.setNoAi(true /* noAi */);
        // 机位在侧面朝东看：僵尸、贴身的人、纵的落点都在画面里。活物的视线跟头的朝向走，头和身子一起转。
        var camera = new ArmorStand(EntityTypes.ARMOR_STAND, level);
        camera.snapTo(origin.getX() + CAMERA_SIDE, origin.getY() + CAMERA_HEIGHT, origin.getZ() + CAMERA_DEPTH,
                CAMERA_YAW, CAMERA_PITCH);
        camera.setYHeadRot(CAMERA_YAW);
        camera.setYBodyRot(CAMERA_YAW);
        camera.setInvisible(true /* invisible */);
        camera.setNoGravity(true /* noGravity */);
        level.addFreshEntity(camera);
        return new Stage(corpseId, victim.getUUID(), camera.getId(), origin);
    }

    /** 把人摆到它正前方给定距离，僵尸转身对着他。 */
    private static void place(TestSingleplayerContext world, Stage stage, double distance) {
        world.getServer().runOnServer(server -> {
            var level = server.overworld();
            var corpse = (Zombie) level.getEntity(stage.corpse());
            var victim = (LivingEntity) level.getEntity(stage.victim());
            corpse.setPos(Vec3.atBottomCenterOf(stage.origin()));
            // 不跑 AI 的僵尸没有物理，纵完不会自己落地；肢击要站在地上。
            corpse.setDeltaMovement(Vec3.ZERO);
            corpse.setOnGround(true /* onGround */);
            victim.setPos(Vec3.atBottomCenterOf(stage.origin()).add(0, 0, distance));
            corpse.lookAt(Anchor.EYES, victim.getEyePosition());
            corpse.setTarget(victim);
            // 六式连着放，尸丹付不起后面几式；每式前补满，和放式本身无关。
            var refill = QiInventory.newBuilder().addEntries(Qi.newBuilder()
                    .setAttribute("meridian:none").setDensity(QiDensity.FREE).setAmount(PEARL_TOP_UP)).build();
            CorpseBodyEdits.creditPearl(corpse, BodyProtobuf.fromInventory(refill));
        });
    }

    private static void awake(TestSingleplayerContext world, Stage stage, boolean awake) {
        world.getServer().runOnServer(server -> {
            var corpse = (Zombie) server.overworld().getEntity(stage.corpse());
            corpse.setNoAi(!awake);
        });
    }

    private static void cast(TestSingleplayerContext world, Stage stage, String form, boolean targeted) {
        String refused = world.getServer().computeOnServer(server -> {
            var level = server.overworld();
            var corpse = (Zombie) level.getEntity(stage.corpse());
            var victim = (LivingEntity) level.getEntity(stage.victim());
            var definition = TechniqueFabric.service().registry().findLatest(PREFIX + form).orElseThrow();
            var reference = TechniqueReference.newBuilder()
                    .setId(definition.getId())
                    .setVersion(definition.getVersion())
                    .build();
            var request = CastRequest.newBuilder()
                    .setBodyId(VanillaDamageFabric.inspectBody(corpse).orElseThrow().getId())
                    .setTechnique(reference)
                    .setCastId(UUID.randomUUID().toString());
            if (targeted) {
                corpse.lookAt(Anchor.EYES, victim.getEyePosition());
                request.setTargetId(victim.getStringUUID());
            }
            var outcome = TechniqueFabric.service().cast(corpse.getUUID(), request.build());
            return outcome.getPhase() == CastPhase.WARMUP ? "" : outcome.toString();
        });
        if (!refused.isEmpty()) {
            throw new AssertionError("实拍起不了式 " + form + "：" + refused);
        }
    }

    private static void shot(ClientGameTestContext context, String name) {
        context.takeScreenshot(TestScreenshotOptions.of(name).disableCounterPrefix());
    }

    private static void command(TestSingleplayerContext world, String command) {
        world.getServer().runCommand(command);
    }

    private static String at(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    private static final class Feedback implements CommandSource {
        private String message = "";

        @Override
        public void sendSystemMessage(Component text) {
            message = text.getString();
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }
}
