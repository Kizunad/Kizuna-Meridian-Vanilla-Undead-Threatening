package dev.kizuna.meridian.undead.fabric;

import static dev.kizuna.meridian.undead.server.CorpseFormRules.*;

import dev.kizuna.meridian.core.DefinitionId;
import dev.kizuna.meridian.core.Qi;
import dev.kizuna.meridian.core.QiAccounting;
import dev.kizuna.meridian.core.QiInventory;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.QiAccountChange;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.sounds.MeridianSounds;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.world.TechniqueExploitScope;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastPhase;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.CastRequest;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.Exploit;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ExploitCondition;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.ExploitState;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.server.TechniqueCastEndReason;
import dev.kizuna.meridian.technique.server.TechniqueCastEnded;
import dev.kizuna.meridian.healing.fabric.HealingFabric;
import dev.kizuna.meridian.humanoid.fabric.HumanoidRegionDebts;
import dev.kizuna.meridian.technique.server.TechniqueService;
import dev.kizuna.meridian.undead.server.NightVisitRules;
import dev.kizuna.meridian.undead.server.UndeadContent;
import dev.kizuna.meridian.vanilla.fabric.IncomingDamage;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import dev.kizuna.playeranimation.mobs.MobAnimationServer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.npc.villager.AbstractVillager;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * 尸修拜月、掐、吸、尸毒四式：什么时候放、打中以后上什么效果、效果每刻做什么。
 * 原版僵尸的 AI 不换，宿主每 10 刻看一次；效果的时长归效果，部位和掐的是谁另记在这里，效果没了跟着清。
 */
public final class CorpseForms {
    static final String MOON_BOW = "meridian_undead:moon_bow";
    static final String THROTTLE = "meridian_undead:throttle";
    static final String INHALE = "meridian_undead:inhale";
    /** 吸的接续：对方呼吸已乱，吸走的加倍。 */
    static final Exploit INHALE_EXPLOIT = Exploit.newBuilder()
            .addAny(ExploitCondition.newBuilder().setState(ExploitState.EXPLOIT_WINDED)).build();
    static final String VENOM = "meridian_undead:corpse_venom";
    private static final Identifier THROTTLE_HIT = Identifier.parse("meridian_undead:throttle");
    private static final Identifier VENOM_HIT = Identifier.parse("meridian_undead:corpse_venom");
    private static final ResourceKey<DamageType> THROTTLE_QI = ResourceKey.create(Registries.DAMAGE_TYPE,
            Identifier.parse("meridian_undead:throttle_qi"));
    private static final ResourceKey<DamageType> INHALE_QI = ResourceKey.create(Registries.DAMAGE_TYPE,
            Identifier.parse("meridian_undead:inhale_qi"));
    private static final String BREATHING = "human:breathing";
    private static final String NO_ATTRIBUTE = "meridian:none";
    private static final String SKIN = "human:skin";
    private static final String MUSCLE = "human:muscle";
    private static final String ARM_MUSCLE = "human:arm_muscle";
    private static final Set<String> TRUNK = Set.of("chest", "abdomen", "pelvis");
    private static final List<String> ARM_PARTS = List.of("_upper_arm", "_forearm", "_hand");
    private static final String MOON_HOLD = "undead_moon_bow_hold";
    private static final String THROTTLE_HOLD = "undead_throttle_hold";
    private static final int SECOND = 20;
    private static final int MOON_RETRY_TICKS = 100;
    private static final int KNOWN_TICKS = 600;
    private static final int MOON_CAST_SPACING = 200;
    /** 拜月起手、拜满和冷却合起来的刻数：2 秒 + 20 秒 + 60 秒。 */
    private static final int MOON_COOLDOWN_TICKS = 1640;
    /** 掐和尸毒出手够得着的距离，和目录里两式肢击的 distance 一致。 */
    private static final double STRIKE_REACH = 3;
    private static final double RELEASE_DISTANCE = 3;
    private static final double ALLY_RANGE = 8;
    private static final double WITNESS_RANGE = 16;
    /** 面前一扇 120 度：视线和来向夹角的余弦不小于 0.5。 */
    private static final double FRONT_COSINE = 0.5;
    private static final double MOVING = 0.003;
    private static final int VENOM_COLOR = 0x2E3B16;
    private static final float VENOM_DROP = 1.6F;
    private static final int OOZE_TICKS = 10;
    private static final int BREATH_STEPS = 10;
    private static final int BREATH_PUFFS = 4;
    private static final double BREATH_SPREAD = 0.06;
    private static final int BREATH_ENDS = 3;
    private static final int OOZE_TRAIL = 4;
    private static final int OOZE_DROPS = 3;
    private static final double OOZE_STEP = 0.14;
    private static final double OOZE_SURFACE = 0.05;
    private static final int VERDIGRIS_COLOR = 0x4E8C6E;
    private static final float VERDIGRIS_FLAKE = 0.6F;
    private static final double EPSILON = 1e-9;

    private record Cast(String technique, UUID target) { }

    private record Known(Set<String> ids, long until) { }

    /** 一次掐：谁掐的、掐的是谁、掐那一下的剂量、掐住时两臂各部位的 HP。 */
    private static final class Hold {
        private final Zombie throttler;
        private final LivingEntity target;
        private final double dose;
        private final Map<String, Double> armHp;
        private long nextSecond;

        private Hold(Zombie throttler, LivingEntity target, double dose, Map<String, Double> armHp, long now) {
            this.throttler = throttler;
            this.target = target;
            this.dose = dose;
            this.armHp = armHp;
            this.nextSecond = now + SECOND;
        }
    }

    private record Wound(LivingEntity target, String part) { }

    /** 拜月起手完的落脚点和起始时刻；收场时按拜了多久一次结清回皮肉、入丹。 */
    private record Bath(Vec3 start, long since) { }

    private static final Map<String, Cast> CASTS = new HashMap<>();
    /** 施放检查里记下、还没确认真起了式的吸：castId → 施放者。后面的检查拒掉时不会有收式事件，靠 tick 末核对清掉。 */
    private static final Map<String, UUID> UNCONFIRMED = new HashMap<>();
    private static final Map<UUID, Hold> HOLDS = new HashMap<>();
    private static final Map<UUID, UUID> HOLDING = new HashMap<>();
    private static final Map<UUID, Wound> WOUNDS = new HashMap<>();
    private static final Map<UUID, Bath> BATHS = new HashMap<>();
    private static final Map<UUID, Long> NEXT_MOON = new HashMap<>();
    private static final Map<UUID, Known> KNOWN = new HashMap<>();
    private static final Map<ResourceKey<Level>, Long> NEXT_MOON_CAST = new HashMap<>();

    private CorpseForms() { }

    static void register() {
        // 有身体的实体，所有治疗都经治疗附属的 heal；尸毒在那里折半一次。
        HealingFabric.registerHealScale(entity -> entity.hasEffect(CorpseEffects.CORPSE_VENOM) ? VENOM_HEALING : 1);
        TechniqueFabric.SERVICE_STARTED.register(service -> {
            service.addCastEndListener(CorpseForms::castEnded);
            service.addCastCheck(CorpseForms::checkCast);
        });
        VanillaDamageFabric.registerDamageObserver(CorpseForms::observeDamage);
        ServerTickEvents.END_SERVER_TICK.register(CorpseForms::tick);
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, world) -> forget(entity.getUUID()));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> clear());
    }

    private static void confirmCasts() {
        // 检查过了不等于起了式：tick 末看施放者当前的施放是不是这一次，不是就把记录删掉。
        if (UNCONFIRMED.isEmpty() || !TechniqueFabric.running()) {
            return;
        }
        var service = TechniqueFabric.service();
        for (var entry : List.copyOf(UNCONFIRMED.entrySet())) {
            UNCONFIRMED.remove(entry.getKey());
            boolean live = service.observe(entry.getValue())
                    .flatMap(TechniqueService.Observation::cast)
                    .map(forecast -> forecast.active().getRequest().getCastId().equals(entry.getKey()))
                    .orElse(false);
            if (!live) {
                CASTS.remove(entry.getKey());
            }
        }
    }

    /** 这次施放还记在表里没有；测试看被拒、目标无效的吸会不会留下记录。 */
    static boolean tracksCast(String castId) {
        return CASTS.containsKey(castId);
    }

    private static Optional<String> checkCast(UUID entityId, CastRequest request) {
        // 吸要到起手完才结算，这里记下这一次施放吸的是谁；拜月只在夜里、头顶露天时起得了式。
        String technique = request.getTechnique().getId();
        if (technique.equals(INHALE) && !request.getTargetId().isEmpty()) {
            UUID target;
            try {
                target = UUID.fromString(request.getTargetId());
            } catch (IllegalArgumentException malformed) {
                return Optional.of("吸的目标无效");
            }
            CASTS.put(request.getCastId(), new Cast(INHALE, target));
            UNCONFIRMED.put(request.getCastId(), entityId);
        }
        if (!technique.equals(MOON_BOW)) {
            return Optional.empty();
        }
        var server = UndeadFabric.server();
        if (server == null) {
            return Optional.empty();
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(entityId) instanceof LivingEntity entity) {
                if (!night(level) || !openSky(entity)) {
                    return Optional.of("拜月要夜里露天");
                }
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static void clear() {
        CASTS.clear();
        UNCONFIRMED.clear();
        HOLDS.clear();
        HOLDING.clear();
        WOUNDS.clear();
        BATHS.clear();
        NEXT_MOON.clear();
        KNOWN.clear();
        NEXT_MOON_CAST.clear();
    }

    private static void forget(UUID entity) {
        BATHS.remove(entity);
        NEXT_MOON.remove(entity);
        KNOWN.remove(entity);
        var held = HOLDING.remove(entity);
        if (held != null) {
            HOLDS.remove(held);
        }
        var hold = HOLDS.remove(entity);
        if (hold != null) {
            HOLDING.remove(hold.throttler.getUUID());
        }
        WOUNDS.remove(entity);
    }

    /** 这只僵尸正掐着人：站住不走、面朝被掐的人。每刻由僵尸自身 tick 调用。 */
    public static void holdTick(Zombie corpse) {
        var target = HOLDING.get(corpse.getUUID());
        if (target == null) {
            return;
        }
        var hold = HOLDS.get(target);
        if (hold == null) {
            return;
        }
        corpse.getNavigation().stop();
        corpse.lookAt(Anchor.EYES, hold.target.getEyePosition());
    }

    static boolean holding(Zombie corpse) {
        return HOLDING.containsKey(corpse.getUUID());
    }

    /** 被谁掐着；没被掐时为空。 */
    static Optional<UUID> throttler(LivingEntity target) {
        return Optional.ofNullable(HOLDS.get(target.getUUID())).map(hold -> hold.throttler.getUUID());
    }

    /** 宿主每 10 刻看一次：先处理身上已有的效果，再挑一式放。 */
    public static void decide(Zombie corpse, ServerLevel level) {
        if (!corpse.isAlive() || !UndeadFabric.accepts(corpse) || !TechniqueFabric.running()) {
            return;
        }
        // 身上已有的效果照常走，不看 AI 开没开；挑式放才要 AI。
        if (corpse.hasEffect(CorpseEffects.bronzeHide())) {
            bronzeSigns(corpse, level);
        }
        if (bathe(corpse, level) || corpse.isNoAi() || holding(corpse) || UndeadLeapFabric.busy(corpse)
                || !night(level) || UndeadFabric.isDirectSunlight(corpse)) {
            return;
        }
        var service = TechniqueFabric.service();
        LivingEntity target = corpse.getTarget();
        if (target == null || !target.isAlive() || target.level() != level) {
            tryMoonBow(corpse, level, service);
            return;
        }
        // 便宜的条件先看；正在出别的式时功法服务的起式自己会拒，不另去观察结算身体。
        if (corpse.distanceTo(target) > STRIKE_REACH + 1) {
            return;
        }
        // 会的式先看缓存；不会擒噬卷的（黑僵）到此为止，不去读身体——读身体要宿主结算。
        var known = known(service, corpse);
        if (!known.contains(THROTTLE) && !known.contains(INHALE) && !known.contains(VENOM)) {
            return;
        }
        var body = VanillaDamageFabric.inspectBody(corpse).orElse(null);
        if (body == null) {
            return;
        }
        double pearl = CorpseBodyEdits.pearl(body).map(CorpseBodyEdits.Store::fullness).orElse(0.0);
        if (pearl < LOW_PEARL) {
            // 尸丹见底只放吸，能回本。
            if (known.contains(INHALE) && inhaleReady(corpse, target)) {
                cast(corpse, body, INHALE, target);
            }
            return;
        }
        boolean heldByOther = HOLDS.containsKey(target.getUUID());
        if (heldByOther && known.contains(INHALE) && inhaleReady(corpse, target)
                && cast(corpse, body, INHALE, target)) {
            return;
        }
        boolean canThrottle = known.contains(THROTTLE) && throttleReady(corpse, body, target, pearl);
        if (canThrottle && allyNearby(corpse, target) && cast(corpse, body, THROTTLE, target)) {
            return;
        }
        if (known.contains(VENOM) && venomReady(corpse, target) && cast(corpse, body, VENOM, target)) {
            return;
        }
        if (known.contains(INHALE) && inhaleReady(corpse, target) && cast(corpse, body, INHALE, target)) {
            return;
        }
        if (canThrottle) {
            cast(corpse, body, THROTTLE, target);
        }
    }

    /** 会哪些式：只在开脉、升境时变，按只缓存 30 秒，免得每半秒都去问功法服务（它要结算身体）。 */
    private static Set<String> known(TechniqueService service, Zombie corpse) {
        long now = corpse.level().getGameTime();
        var cached = KNOWN.get(corpse.getUUID());
        if (cached != null && now < cached.until()) {
            return cached.ids();
        }
        var ids = service.known(corpse.getUUID()).stream().map(entry -> entry.technique().getId())
                .collect(Collectors.toUnmodifiableSet());
        KNOWN.put(corpse.getUUID(), new Known(ids, now + KNOWN_TICKS));
        return ids;
    }

    private static boolean cast(Zombie corpse, BodySnapshot body, String technique, LivingEntity target) {
        var service = TechniqueFabric.service();
        var definition = service.registry().findLatest(technique).orElse(null);
        if (definition == null) {
            return false;
        }
        var reference = TechniqueReference.newBuilder()
                .setId(definition.getId())
                .setVersion(definition.getVersion())
                .build();
        var request = CastRequest.newBuilder()
                .setBodyId(body.getId())
                .setTechnique(reference)
                .setCastId(UUID.randomUUID().toString());
        if (target != null) {
            corpse.lookAt(Anchor.EYES, target.getEyePosition());
            request.setTargetId(target.getStringUUID());
        }
        var built = request.build();
        if (service.cast(corpse.getUUID(), built).getPhase() != CastPhase.WARMUP) {
            return false;
        }
        corpse.getNavigation().stop();
        UUID targetId = target == null ? null : target.getUUID();
        CASTS.put(built.getCastId(), new Cast(technique, targetId));
        return true;
    }

    // ---- 拜月 ----

    private static void tryMoonBow(Zombie corpse, ServerLevel level, TechniqueService service) {
        // 夜里、头顶露天、16 格内没有活人和村民；尸丹不满或有皮肉伤着才拜。
        // 每只按自己的相位隔 5 秒看一回，成群的僵尸不在同一刻一起起式。
        long now = level.getGameTime();
        Long next = NEXT_MOON.get(corpse.getUUID());
        if (next == null) {
            NEXT_MOON.put(corpse.getUUID(), now + phase(corpse, MOON_RETRY_TICKS));
            return;
        }
        if (now < next || !openSky(corpse)) {
            return;
        }
        NEXT_MOON.put(corpse.getUUID(), now + MOON_RETRY_TICKS);
        if (!known(service, corpse).contains(MOON_BOW)) {
            return;
        }
        // 一片地方的僵尸轮流起拜月，同一世界每 10 秒至多一只起式：一群不在同一刻都去结算身体。
        // 轮不到的先不读身体，过一会儿再看。
        if (now < NEXT_MOON_CAST.getOrDefault(level.dimension(), 0L)) {
            NEXT_MOON.put(corpse.getUUID(), now + phase(corpse, MOON_CAST_SPACING));
            return;
        }
        if (witnessed(corpse, level)) {
            return;
        }
        var body = VanillaDamageFabric.inspectBody(corpse).orElse(null);
        if (body == null) {
            return;
        }
        boolean hungry = CorpseBodyEdits.pearl(body)
                .filter(pearl -> moonHungry(pearl.fullness())).isPresent();
        if (!hungry && mostWounded(body, WOUNDED).isEmpty()) {
            return;
        }
        if (cast(corpse, body, MOON_BOW, null)) {
            NEXT_MOON_CAST.put(level.dimension(), now + MOON_CAST_SPACING);
            // 起了式就等拜完、冷却过了再看，不在冷却里反复试。
            NEXT_MOON.put(corpse.getUUID(), now + MOON_COOLDOWN_TICKS);
        }
    }

    /** 这只僵尸自己的节拍相位，按 UUID 散开，同时生成的一群不挤在同一刻。 */
    private static long phase(Entity entity, int period) {
        return Math.floorMod(entity.getUUID().getLeastSignificantBits(), period);
    }

    /** 夜里：按主世界时钟算，和夜访同一个口径。 */
    private static boolean night(ServerLevel level) {
        return NightVisitRules.night(level.getOverworldClockTime());
    }

    private static boolean openSky(LivingEntity entity) {
        var eye = BlockPos.containing(entity.getX(), entity.getEyeY(), entity.getZ());
        return entity.level().canSeeSky(eye);
    }

    private static boolean witnessed(Zombie corpse, ServerLevel level) {
        var area = corpse.getBoundingBox().inflate(WITNESS_RANGE);
        boolean players = !level.getEntitiesOfClass(Player.class, area,
                player -> player.isAlive() && !player.isSpectator()).isEmpty();
        return players || !level.getEntitiesOfClass(AbstractVillager.class, area, LivingEntity::isAlive).isEmpty();
    }

    /** 皮或肌肉里掉得最多、而且低于给定比例的那一块。 */
    private static Optional<String> mostWounded(BodySnapshot body, double below) {
        var definitions = body.getStructure().getTissuesList().stream()
                .filter(tissue -> tissue.getKind().equals(SKIN) || tissue.getKind().equals(MUSCLE))
                .collect(Collectors.toMap(tissue -> tissue.getId(), tissue -> tissue.getMaxHp()));
        String worst = null;
        double lowest = below;
        for (var state : body.getTissueStatesList()) {
            Double max = definitions.get(state.getId());
            if (max == null || max <= 0) {
                continue;
            }
            double ratio = state.getHp() / max;
            if (ratio < lowest) {
                lowest = ratio;
                worst = state.getId();
            }
        }
        return Optional.ofNullable(worst);
    }

    /** 拜月中：动了、出手、有了目标、天亮、头顶被遮就断；每秒回皮肉、入丹。返回这只是否正在拜月。 */
    private static boolean bathe(Zombie corpse, ServerLevel level) {
        if (!corpse.hasEffect(CorpseEffects.moonBathing())) {
            var ended = BATHS.remove(corpse.getUUID());
            if (ended != null) {
                MobAnimationServer.stop(corpse, MOON_HOLD);
                nourish(corpse, level, ended);
            }
            return false;
        }
        long now = level.getGameTime();
        var bath = BATHS.get(corpse.getUUID());
        if (bath == null) {
            bath = new Bath(corpse.position(), now);
            BATHS.put(corpse.getUUID(), bath);
            MobAnimationServer.repeat(corpse, MOON_HOLD);
            level.playSound(null, corpse.blockPosition(),
                    MeridianSounds.get("form.undead.bathing"), SoundSource.HOSTILE,
                    1, 1);
        }
        boolean moved = corpse.position().distanceTo(bath.start()) > BATHING_DRIFT;
        if (moved || corpse.swinging || corpse.getTarget() != null || !night(level) || !openSky(corpse)) {
            endBath(corpse);
            return false;
        }
        return true;
    }

    static void endBath(Zombie corpse) {
        corpse.removeEffect(CorpseEffects.moonBathing());
        var ended = BATHS.remove(corpse.getUUID());
        MobAnimationServer.stop(corpse, MOON_HOLD);
        if (ended != null && corpse.level() instanceof ServerLevel level) {
            nourish(corpse, level, ended);
        }
    }

    private static void nourish(Zombie corpse, ServerLevel level, Bath bath) {
        // 拜月收场时一次结清：受损最重的皮或肌肉按每秒 1 点回，尸丹没满时按月相入元。
        // 按秒算的总量不变，只是整场一次提交，免得一群拜月的僵尸每秒都去结算身体。
        var body = VanillaDamageFabric.inspectBody(corpse).orElse(null);
        double seconds = (level.getGameTime() - bath.since()) / (double) SECOND;
        if (body == null || seconds <= 0) {
            return;
        }
        var worst = mostWounded(body, 1);
        if (worst.isPresent()) {
            CorpseBodyEdits.healTissue(corpse, body, worst.get(), BATHING_HEAL_HP * seconds);
        }
        if (CorpseBodyEdits.pearl(body).filter(pearl -> pearl.roomVolume() > EPSILON).isPresent()) {
            double amount = bathingQiPerSecond(level.getMoonBrightness(corpse.blockPosition())) * seconds;
            var none = new Qi.QiAttribute(new DefinitionId(NO_ATTRIBUTE));
            CorpseBodyEdits.creditPearl(corpse, new QiInventory(List.of(new Qi(none, amount, QiDensity.FREE))));
        }
        level.sendParticles(ParticleTypes.WHITE_ASH, corpse.getX(), corpse.getEyeY() + 0.2, corpse.getZ(),
                2, 0.1, 0.1, 0.1, 0.01);
    }

    // ---- 掐 ----

    private static boolean throttleReady(Zombie corpse, BodySnapshot body, LivingEntity target, double pearl) {
        // 在出手够得着的距离内、尸丹不少于一半、对方没被别的掐着、两臂肌肉都在三成以上；刚生成的毛僵正好半丹。
        return corpse.distanceTo(target) <= STRIKE_REACH && pearl >= HALF_PEARL && !HOLDS.containsKey(target.getUUID())
                && armsAbove(body, MIN_ARM_MUSCLE);
    }

    private static boolean armsAbove(BodySnapshot body, double ratio) {
        var maxima = body.getStructure().getTissuesList().stream()
                .filter(tissue -> tissue.getTagsList().contains(ARM_MUSCLE))
                .collect(Collectors.toMap(tissue -> tissue.getId(), tissue -> tissue.getMaxHp()));
        for (var side : List.of("left_", "right_")) {
            double hp = 0;
            double max = 0;
            for (var state : body.getTissueStatesList()) {
                Double limit = maxima.get(state.getId());
                if (limit != null && state.getId().startsWith(side)) {
                    hp += state.getHp();
                    max += limit;
                }
            }
            if (max <= 0 || hp / max < ratio) {
                return false;
            }
        }
        return true;
    }

    private static boolean allyNearby(Zombie corpse, LivingEntity target) {
        // 8 格内另有僵尸在打同一个人：它掐着，别的打。
        var area = corpse.getBoundingBox().inflate(ALLY_RANGE);
        return !((ServerLevel) corpse.level()).getEntitiesOfClass(Zombie.class, area,
                other -> other != corpse && other.isAlive() && other.getTarget() == target).isEmpty();
    }

    static void startHold(Zombie throttler, LivingEntity target, double dose) {
        if (HOLDS.containsKey(target.getUUID()) || HOLDING.containsKey(throttler.getUUID())) {
            return;
        }
        var body = VanillaDamageFabric.inspectBody(throttler).orElse(null);
        if (body == null) {
            return;
        }
        var hold = new Hold(throttler, target, dose, armHp(body), throttler.level().getGameTime());
        HOLDS.put(target.getUUID(), hold);
        HOLDING.put(throttler.getUUID(), target.getUUID());
        target.addEffect(new MobEffectInstance(CorpseEffects.THROTTLED, THROTTLE_TICKS), throttler);
        MobAnimationServer.repeat(throttler, THROTTLE_HOLD);
        gasp(target);
    }

    private static boolean armPart(String part) {
        return ARM_PARTS.stream().anyMatch(part::endsWith);
    }

    /** 掐住那一刻两臂各部位（上臂、前臂、手）的 HP。 */
    private static Map<String, Double> armHp(BodySnapshot body) {
        var hp = new HashMap<String, Double>();
        for (var state : body.getPartStatesList()) {
            if (armPart(state.getId())) {
                hp.put(state.getId(), state.getHp());
            }
        }
        return hp;
    }

    /** 两臂任一部位比掐住时掉了上限的一成，手就松了。 */
    private static boolean armsGaveWay(Hold hold, BodySnapshot body) {
        var maxima = body.getStructure().getPartsList().stream()
                .collect(Collectors.toMap(part -> part.getId(), part -> part.getMaxHp()));
        for (var state : body.getPartStatesList()) {
            Double start = hold.armHp.get(state.getId());
            if (start != null && armReleases(start, state.getHp(), maxima.getOrDefault(state.getId(), 0.0))) {
                return true;
            }
        }
        return false;
    }

    static void release(LivingEntity target) {
        var hold = HOLDS.remove(target.getUUID());
        if (hold == null) {
            return;
        }
        HOLDING.remove(hold.throttler.getUUID());
        if (target.hasEffect(CorpseEffects.THROTTLED)) {
            target.removeEffect(CorpseEffects.THROTTLED);
        }
        if (hold.throttler.isAlive()) {
            MobAnimationServer.stop(hold.throttler, THROTTLE_HOLD);
        }
    }

    private static void squeeze(Hold hold, ServerLevel level) {
        // 每秒：颈部结一次真元附伤，尸丹付一元；付不起就松手。
        if (!CorpseBodyEdits.debitPearl(hold.throttler, THROTTLE_UPKEEP_QI)) {
            release(hold.target);
            return;
        }
        afflict(level, hold.target, hold.throttler, THROTTLE_QI, "neck", throttleAffliction(hold.dose));
        gasp(hold.target);
    }

    private static void gasp(LivingEntity target) {
        target.level().playSound(null, target.blockPosition(), MeridianSounds.get("body.choke"), SoundSource.HOSTILE,
                1, 1);
    }

    // ---- 吸 ----

    static boolean inhaleReady(Zombie corpse, LivingEntity target) {
        // 面前 2 米、会喘气、没憋气；肺里有元，或者正被别的僵尸掐着（那时肺里没元也吸，只结附伤）。
        boolean held = HOLDS.containsKey(target.getUUID());
        return facing(corpse, target) && breathing(target) && (held || lungQi(target) > EPSILON);
    }

    private static boolean facing(Zombie corpse, LivingEntity target) {
        Vec3 toward = target.getEyePosition().subtract(corpse.getEyePosition());
        if (toward.length() > INHALE_REACH) {
            return false;
        }
        Vec3 look = corpse.getViewVector(1);
        return toward.normalize().dot(look) >= FRONT_COSINE;
    }

    /** 会喘气：身上有带 human:breathing 的器官且没坏；头在水里算憋气。 */
    static boolean breathing(LivingEntity target) {
        if (target.isEyeInFluid(FluidTags.WATER)) {
            return false;
        }
        return VanillaDamageFabric.inspectBody(target)
                .map(body -> !CorpseBodyEdits.intactOrgans(body, BREATHING).isEmpty()).orElse(false);
    }

    private static double lungQi(LivingEntity target) {
        return VanillaDamageFabric.inspectBody(target).map(body -> CorpseBodyEdits.intactOrgans(body, BREATHING)
                .stream().mapToDouble(lung -> lung.buffer().totalQi()).sum()).orElse(0.0);
    }

    /** 吸到嘴：抽走对方每片完好的肺里两成真元进尸丹（对方呼吸已乱时加倍），肺吃一次附伤。 */
    static boolean inhale(Zombie corpse, LivingEntity target) {
        if (!target.isAlive() || target.level() != corpse.level() || !facing(corpse, target) || !breathing(target)) {
            return false;
        }
        var level = (ServerLevel) corpse.level();
        double share = LUNG_SHARE;
        if (TechniqueExploitScope.active(target, true, INHALE_EXPLOIT).isPresent()) {
            share = Math.min(1, LUNG_SHARE * WINDED_LUNG_MULTIPLIER);
        }
        double lungShare = share;
        var drawn = new ArrayList<QiInventory>();
        boolean committed = CorpseBodyEdits.submit(target, body -> {
            var accounts = new ArrayList<QiAccountChange>();
            for (var lung : CorpseBodyEdits.intactOrgans(body, BREATHING)) {
                var buffer = lung.buffer();
                var cargo = buffer.takeProportionally(buffer.totalQi() * lungShare, Double.MAX_VALUE);
                if (cargo.totalQi() > EPSILON) {
                    accounts.add(CorpseBodyEdits.change(lung, QiAccounting.debit(buffer, cargo)));
                    drawn.add(cargo);
                }
            }
            if (drawn.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(BodyActivity.newBuilder()
                    .addAllAccounts(accounts)
                    .setReleasedQi(BodyProtobuf.toInventory(QiInventory.combine(drawn)))
                    .build());
        });
        if (committed && !drawn.isEmpty()) {
            // 对方身体只能把元放回区域，进尸丹的这份就算从区域拿的：记成欠账逐笔还，区域才不会多出一份。
            HumanoidRegionDebts.owe(corpse, CorpseBodyEdits.creditPearl(corpse, QiInventory.combine(drawn)));
        }
        afflict(level, target, corpse, INHALE_QI, "chest", BASE_STRIKE * INHALE_AFFLICTION);
        breathStream(level, target, corpse);
        level.playSound(null, corpse.blockPosition(),
                MeridianSounds.get("form.undead.swallow_breath"), SoundSource.HOSTILE, 1, 1);
        return true;
    }

    private static void breathStream(ServerLevel level, LivingEntity from, LivingEntity to) {
        // 一口白气从对方嘴边被拽向僵尸的嘴，看得见是气，不发光。
        Vec3 start = from.getEyePosition();
        Vec3 end = to.getEyePosition();
        Vec3 path = end.subtract(start);
        for (int step = 0; step <= BREATH_STEPS; step++) {
            Vec3 at = start.add(path.scale(step / (double) BREATH_STEPS));
            level.sendParticles(ParticleTypes.WHITE_SMOKE, at.x, at.y, at.z, BREATH_PUFFS,
                    BREATH_SPREAD, BREATH_SPREAD, BREATH_SPREAD, 0);
        }
        // 两头各一团，嘴边看得出是从哪儿被拽走、进了谁的嘴。
        for (Vec3 mouth : List.of(start, end)) {
            level.sendParticles(ParticleTypes.POOF, mouth.x, mouth.y, mouth.z, BREATH_ENDS, 0.05, 0.05, 0.05, 0.01);
        }
    }

    // ---- 尸毒 ----

    private static boolean venomReady(Zombie corpse, LivingEntity target) {
        // 顶替一次原版攻击：在出手够得着的距离内、对方已经伤着、身上还没有尸毒。
        return corpse.distanceTo(target) <= STRIKE_REACH && !target.hasEffect(CorpseEffects.CORPSE_VENOM)
                && VanillaDamageFabric.inspectBody(target).flatMap(CorpseForms::anyWoundedPart).isPresent();
    }

    private static Optional<String> anyWoundedPart(BodySnapshot body) {
        var maxima = body.getStructure().getPartsList().stream()
                .collect(Collectors.toMap(part -> part.getId(), part -> part.getMaxHp()));
        return body.getPartStatesList().stream()
                .filter(state -> state.getHp() < maxima.getOrDefault(state.getId(), 0.0))
                .map(state -> state.getId()).findFirst();
    }

    /** 中了尸毒的那个部位；效果没了就没有。 */
    static Optional<String> venomPart(LivingEntity target) {
        var wound = WOUNDS.get(target.getUUID());
        if (wound == null || !target.hasEffect(CorpseEffects.CORPSE_VENOM)) {
            return Optional.empty();
        }
        return Optional.of(wound.part());
    }

    // ---- 伤害与收尾 ----

    private static void observeDamage(VanillaDamageFabric.DamageEvent event) {
        var target = event.target();
        var attacker = event.attacker();
        var type = event.source().typeHolder().unwrapKey().map(ResourceKey::identifier).orElse(null);
        if (!event.bodyDead() && event.input().guarded().isEmpty() && attacker instanceof Zombie caster) {
            if (THROTTLE_HIT.equals(type)) {
                startHold(caster, target, event.input().damageAfterEffects());
            } else if (VENOM_HIT.equals(type)) {
                envenom(target, event.input().hit().map(hit -> hit.getPartId()).orElse(""));
            }
        }
        if (target instanceof Zombie corpse) {
            corpseHurt(corpse, event);
        }
    }

    private static void envenom(LivingEntity target, String part) {
        target.addEffect(new MobEffectInstance(CorpseEffects.CORPSE_VENOM, VENOM_TICKS));
        if (!part.isEmpty()) {
            WOUNDS.put(target.getUUID(), new Wound(target, part));
        }
        target.level().playSound(null, target.blockPosition(), MeridianSounds.get("form.undead.venom_set"),
                SoundSource.HOSTILE, 0.6F, 1);
    }

    private static void corpseHurt(Zombie corpse, VanillaDamageFabric.DamageEvent event) {
        // 拜月挨一下就断，打在躯干上另有三成震到尸丹；掐着人时手臂任一部位掉一成就松手。
        if (corpse.hasEffect(CorpseEffects.moonBathing())) {
            String part = event.input().hit().map(hit -> hit.getPartId()).orElse("");
            double dose = event.input().damageAfterEffects();
            if (TRUNK.contains(part) && dose > 0) {
                var body = VanillaDamageFabric.inspectBody(corpse).orElse(null);
                if (body != null) {
                    CorpseBodyEdits.damageOrgan(corpse, body, UndeadContent.PEARL, dose * TRUNK_PEARL_SHARE,
                            DamageKind.BLUNT);
                }
            }
            endBath(corpse);
        }
        var held = HOLDING.get(corpse.getUUID());
        if (held != null) {
            var hold = HOLDS.get(held);
            if (hold != null && (event.bodyDead() || VanillaDamageFabric.inspectBody(corpse)
                    .map(body -> armsGaveWay(hold, body)).orElse(true))) {
                release(hold.target);
            }
        }
    }

    private static void castEnded(TechniqueCastEnded ended) {
        var cast = CASTS.remove(ended.castId());
        if (cast == null || ended.reason() != TechniqueCastEndReason.COMPLETED || !cast.technique().equals(INHALE)
                || cast.target() == null) {
            return;
        }
        var server = UndeadFabric.server();
        if (server == null) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.getEntity(ended.entityUuid()) instanceof Zombie corpse
                    && level.getEntity(cast.target()) instanceof LivingEntity target) {
                inhale(corpse, target);
                return;
            }
        }
    }

    private static void afflict(ServerLevel level, LivingEntity target, Entity caster, ResourceKey<DamageType> type,
                                String part, double dose) {
        // 真元附伤：有身体的打在指定部位，没身体的走原版受伤。
        var types = level.registryAccess().lookupOrThrow(Registries.DAMAGE_TYPE);
        var source = new IncomingDamage.QiSource(types.getOrThrow(type), caster, caster);
        if (VanillaDamageFabric.inspectBody(target).isPresent()) {
            VanillaDamageFabric.damageDirect(new VanillaDamageFabric.DirectDamage(target, source, part, dose));
        } else {
            target.hurtServer(level, source, (float) dose);
        }
    }

    private static void tick(MinecraftServer server) {
        confirmCasts();
        // 掐和尸毒的对象可能是玩家，这里按记录逐个看；拜月和铜皮跟着僵尸自己的 10 刻节拍。
        for (var hold : List.copyOf(HOLDS.values())) {
            var level = (ServerLevel) hold.target.level();
            boolean broken = !hold.target.isAlive() || hold.target.isRemoved() || !hold.throttler.isAlive()
                    || hold.throttler.isRemoved() || !hold.target.hasEffect(CorpseEffects.THROTTLED)
                    || hold.throttler.distanceTo(hold.target) > RELEASE_DISTANCE;
            if (broken) {
                release(hold.target);
            } else if (level.getGameTime() >= hold.nextSecond) {
                hold.nextSecond += SECOND;
                squeeze(hold, level);
            }
        }
        for (var entry : List.copyOf(WOUNDS.entrySet())) {
            var wound = entry.getValue();
            var target = wound.target();
            if (!target.isAlive() || target.isRemoved() || !target.hasEffect(CorpseEffects.CORPSE_VENOM)) {
                WOUNDS.remove(entry.getKey());
            } else if (target.tickCount % OOZE_TICKS == 0) {
                ooze((ServerLevel) target.level(), wound);
            }
        }
    }

    private static void ooze(ServerLevel level, Wound wound) {
        // 抓中的那一处渗出黑绿的尸毒，在身前挂成往下滴的一串；落在体表外面，不埋进身子里。
        var target = wound.target();
        var drop = new DustParticleOptions(VENOM_COLOR, VENOM_DROP);
        var front = target.getLookAngle().multiply(1, 0, 1).normalize().scale(target.getBbWidth() / 2 + OOZE_SURFACE);
        double top = target.getY() + target.getBbHeight() * woundHeight(wound.part());
        for (int step = 0; step < OOZE_TRAIL; step++) {
            level.sendParticles(drop, target.getX() + front.x, top - step * OOZE_STEP, target.getZ() + front.z,
                    OOZE_DROPS, 0.08, 0.03, 0.08, 0);
        }
    }

    /** 按部位估一个伤口在身高上的位置，只用来摆尸毒的滴。 */
    private static double woundHeight(String part) {
        if (part == null) {
            return 0.6;
        }
        if (part.contains("head")) {
            return 0.9;
        }
        if (part.equals("neck")) {
            return 0.82;
        }
        if (part.equals("abdomen") || part.equals("pelvis")) {
            return 0.5;
        }
        if (part.contains("thigh") || part.contains("leg") || part.contains("shin") || part.contains("foot")) {
            return 0.3;
        }
        return 0.65;
    }

    private static void bronzeSigns(Zombie corpse, ServerLevel level) {
        // 铜皮在身上：皮上掉铜绿色的屑；挪步时有铜质的闷响。
        var flakes = new DustParticleOptions(VERDIGRIS_COLOR, VERDIGRIS_FLAKE);
        level.sendParticles(flakes, corpse.getX(), corpse.getY() + corpse.getBbHeight() * 0.7, corpse.getZ(),
                2, 0.25, 0.4, 0.25, 0);
        if (corpse.getDeltaMovement().horizontalDistanceSqr() > MOVING) {
            level.playSound(null, corpse.blockPosition(),
                    MeridianSounds.get("form.undead.bronze_step"), SoundSource.HOSTILE, 0.8F, 1);
        }
    }
}
