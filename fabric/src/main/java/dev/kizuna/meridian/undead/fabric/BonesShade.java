package dev.kizuna.meridian.undead.fabric;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.kizuna.meridian.core.QiAccounting;
import dev.kizuna.meridian.core.QiInventory;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.undead.fabric.mixin.MobSunAccess;
import dev.kizuna.meridian.undead.server.BonesRank;
import dev.kizuna.meridian.undead.server.BonesShadeRules;
import dev.kizuna.meridian.undead.server.UndeadContent;
import dev.kizuna.meridian.vanilla.fabric.VanillaDamageFabric;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.SharedConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.EntityTypeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.monster.skeleton.AbstractSkeleton;
import net.minecraft.world.level.entity.EntityTypeTest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 骨修的魂火和区域之间的往来，每具骷髅每 5 秒结一次：
 * <ol>
 *   <li>出生：白骨、玉骨档里带的那份元从所在区域取走记进魂火（身体出生时魂火是空的），取够为止；</li>
 *   <li>日晒：和原版着火同一个判断，没戴头盔时魂火的元散回区域；还有一笔取走在路上也照晒，不等它；</li>
 *   <li>聚阴：按站的那一格的亮度从区域取走，记进魂火；有一笔在路上就等它结完。</li>
 * </ol>
 * 取走走 Human 的 RegionDraw keep = true：区域真扣、不放回，Human 确认写盘以后才记进魂火；
 * 记不进去的、死时还在路上的，原数交回区域。死后魂火里剩的元由 Humanoid 宿主随身体一起还给区域。
 * Human 留着取走的去重记录直到这边 forget_draw；记进魂火的那份要随实体存档落盘以后才能让它忘，
 * 所以记账后先挂在 FORGET 上，等服务器在那之后完整存盘两次（每个维度都真写了盘）再发遗忘。
 * 存盘关着（/save-off）时一直不发；这时 FORGET 不空就不起新的取走，每具骷髅最多留一条没遗忘的记录。
 * 存盘开着时，没遗忘的记录最多是两三轮存盘间隔里结的那几笔（原版间隔 6000 刻、5 秒一笔，不到两百条）。
 * 守恒口径：区域 + 默认账户 + 放回队列 + 魂火之和不变。
 */
final class BonesShade {
    static final int CYCLE_TICKS = 100;
    private static final int SCAN_TICKS = 20;
    private static final double SECONDS = CYCLE_TICKS / 20.0;
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_undead");

    private static final Codec<BonesEnvironment.Take> TAKE_CODEC = RecordCodecBuilder.create(builder -> builder.group(
            Codec.STRING.fieldOf("id").forGetter(BonesEnvironment.Take::id),
            Codec.STRING.fieldOf("dimension").forGetter(BonesEnvironment.Take::dimension),
            Codec.INT.fieldOf("x").forGetter(BonesEnvironment.Take::blockX),
            Codec.INT.fieldOf("z").forGetter(BonesEnvironment.Take::blockZ),
            Codec.DOUBLE.fieldOf("amount").forGetter(BonesEnvironment.Take::amount)
    ).apply(builder, BonesEnvironment.Take::new));
    /** 已发出、还没记进魂火的那笔取走；随实体存档，读回后原样重发。 */
    static final AttachmentType<BonesEnvironment.Take> PENDING = AttachmentRegistry.create(
            Identifier.parse("meridian_undead:bones_take"), builder -> builder.persistent(TAKE_CODEC));
    /** 出生的那份元还差多少没取到；第一次结算时按魂火认档填上。 */
    static final AttachmentType<Double> ENDOWMENT_LEFT = AttachmentRegistry.create(
            Identifier.parse("meridian_undead:bones_endowment_left"), builder -> builder.persistent(Codec.DOUBLE));
    /** 已记进魂火、等着让 Human 忘掉的取走 ID；随实体存档。 */
    static final AttachmentType<List<String>> FORGET = AttachmentRegistry.create(
            Identifier.parse("meridian_undead:bones_forget"), builder -> builder.persistent(Codec.STRING.listOf()));
    /** FORGET 里每条在本次开服里第一次见到时的存盘计数；不存档，读回来的条目重新从当前计数起算。 */
    private static final AttachmentType<Map<String, Long>> FORGET_SEEN = AttachmentRegistry.create(
            Identifier.parse("meridian_undead:bones_forget_seen"));
    /** 记账后完整存盘这么多次才发遗忘：第一次可能还在异步写，第二次开始时前一次排队的写入已在它前面。 */
    static final long FORGET_AFTER_SAVES = 2;
    /** 本次开服以来每个维度都真写了盘的完整存盘次数。 */
    private static long saves;

    /** 只给 GameTest 用：这些骷髅由测试自己调 {@link #step}，扫描跳过，免得同一刻结算两次。 */
    private static final Set<UUID> DRIVEN_BY_TEST = new HashSet<>();

    private BonesShade() { }

    static void driveByTest(AbstractSkeleton skeleton) {
        // 扫描和测试在同一刻都结算一次时，刚结完的那笔后面会紧跟着起一笔新的；测试要的是一刻一次。
        DRIVEN_BY_TEST.add(skeleton.getUUID());
    }

    static void register() {
        ServerTickEvents.END_LEVEL_TICK.register(BonesShade::tick);
        ServerEntityEvents.ENTITY_UNLOAD.register(BonesShade::unloaded);
        ServerLifecycleEvents.AFTER_SAVE.register((server, flush, force) -> saved(server, force));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            saves = 0;
            DRIVEN_BY_TEST.clear();
        });
    }

    private static void saved(MinecraftServer server, boolean force) {
        // 原版对开着 noSave 的维度跳过写盘（强制存盘除外）；有一个维度没写就不算这次。
        if (SharedConstants.DEBUG_DONT_SAVE_WORLD) {
            return;
        }
        for (ServerLevel level : server.getAllLevels()) {
            if (level.noSave && !force) {
                return;
            }
        }
        saves++;
    }

    private static void tick(ServerLevel level) {
        // 每秒扫一遍，按 UUID 错开，同一具骷髅每 5 秒轮到一次。
        if (level.getGameTime() % SCAN_TICKS != 0) {
            return;
        }
        long slot = level.getGameTime() / SCAN_TICKS;
        int slots = CYCLE_TICKS / SCAN_TICKS;
        for (var skeleton : level.getEntities(EntityTypeTest.forClass(AbstractSkeleton.class),
                mob -> mob.isAlive() && BonesFabric.accepts(mob))) {
            if (DRIVEN_BY_TEST.contains(skeleton.getUUID())) {
                continue;
            }
            if (Math.floorMod(skeleton.getUUID().hashCode() + slot, slots) != 0) {
                continue;
            }
            try {
                step(skeleton, level);
            } catch (RuntimeException failure) {
                LOGGER.warn("骨修聚阴结算失败 {}", skeleton.getStringUUID(), failure);
            }
        }
    }

    /** 结算一具骷髅的这 5 秒；GameTest 也直接调它，不必等错开的轮次。 */
    static void step(AbstractSkeleton skeleton, ServerLevel level) {
        var body = VanillaDamageFabric.inspectBody(skeleton).orElse(null);
        if (body == null) {
            return;
        }
        var flame = CorpseBodyEdits.intact(body, UndeadContent.SOUL_FLAME).orElse(null);
        if (flame == null) {
            return;
        }
        forgetSettled(skeleton, level);
        double room = flame.roomVolume() * QiDensity.FREE;
        double left = endowmentLeft(skeleton, flame.definition().getVolumeCapacity() * QiDensity.FREE);
        boolean endowed = left < QiAccounting.MIN_TRANSFER_QI;
        var config = BonesFabric.config();
        boolean sunlit = endowed && sunlit(skeleton);
        if (sunlit) {
            // 日晒自成一路：在路上的那笔取走挡不住它，散回的元走交回，和取走互不相干。
            CorpseBodyEdits.releaseFromOrgan(skeleton, UndeadContent.SOUL_FLAME, config.sunReleasePerSecond() * SECONDS);
        }
        var pending = skeleton.getAttached(PENDING);
        if (pending != null) {
            settle(skeleton, pending, level);
            return;
        }
        if (level.noSave && skeleton.hasAttached(FORGET)) {
            // 存盘关着，记过账的那笔遗忘不了；先不取新的，记录不往上涨。
            return;
        }
        if (!endowed) {
            start(skeleton, level, Math.min(left, room));
            return;
        }
        if (sunlit) {
            return;
        }
        int light = level.getMaxLocalRawBrightness(skeleton.blockPosition());
        start(skeleton, level, Math.min(room, BonesShadeRules.factor(light) * config.shadeQiPerSecond() * SECONDS));
    }

    /** 这一刻会不会被太阳点着：在日晒标签里（焦骸不在）、原版判定会着、头上没戴东西。 */
    static boolean sunlit(AbstractSkeleton skeleton) {
        return skeleton.getType().builtInRegistryHolder().is(EntityTypeTags.BURN_IN_DAYLIGHT)
                && ((MobSunAccess) skeleton).meridian$isSunBurnTick()
                && skeleton.getItemBySlot(EquipmentSlot.HEAD).isEmpty();
    }

    private static double endowmentLeft(AbstractSkeleton skeleton, double capacity) {
        // 第一次结算时按魂火容量认档；认不出档的不带元。
        Double left = skeleton.getAttached(ENDOWMENT_LEFT);
        if (left == null) {
            left = BonesRank.ofCapacity(capacity).map(BonesRank::endowment).orElse(0.0);
            skeleton.setAttached(ENDOWMENT_LEFT, left);
        }
        return left;
    }

    private static void start(AbstractSkeleton skeleton, ServerLevel level, double amount) {
        // 太少的不取；记下这笔再发，崩服或卸载后读回来原样重发。
        if (amount < QiAccounting.MIN_TRANSFER_QI) {
            return;
        }
        var take = BonesEnvironment.Take.fresh(level.dimension().identifier().toString(),
                skeleton.getBlockX(), skeleton.getBlockZ(), amount);
        skeleton.setAttached(PENDING, take);
        settle(skeleton, take, level);
    }

    private static void settle(AbstractSkeleton skeleton, BonesEnvironment.Take take, ServerLevel level) {
        // Human 确认写盘才记进魂火；没确认就等下一轮原样重发。记不进去的原数交回区域。
        var result = BonesEnvironment.take(take);
        if (!result.getPersisted()) {
            return;
        }
        skeleton.removeAttached(PENDING);
        var forget = new ArrayList<>(skeleton.getAttachedOrElse(FORGET, List.of()));
        forget.add(take.id());
        skeleton.setAttached(FORGET, forget);
        var seen = new HashMap<>(skeleton.getAttachedOrElse(FORGET_SEEN, Map.of()));
        seen.put(take.id(), saves);
        skeleton.setAttached(FORGET_SEEN, seen);
        QiInventory got = BodyProtobuf.fromInventory(result.getDrawnQi());
        if (got.entries().isEmpty()) {
            return;
        }
        QiInventory credited = CorpseBodyEdits.creditOrgan(skeleton, UndeadContent.SOUL_FLAME, got);
        Double left = skeleton.getAttached(ENDOWMENT_LEFT);
        if (left != null && left > 0) {
            skeleton.setAttached(ENDOWMENT_LEFT, Math.max(0, left - credited.totalQi()));
        }
        QiInventory leftover = credited.entries().isEmpty() ? got : QiAccounting.debit(got, credited);
        if (leftover.totalQi() >= QiAccounting.MIN_TRANSFER_QI) {
            BonesEnvironment.release(take.id() + "/back", take.dimension(), take.blockX(), take.blockZ(), leftover);
        }
    }

    private static void forgetSettled(AbstractSkeleton skeleton, ServerLevel level) {
        // 记账后完整存盘过两次的取走才让 Human 忘；Human 确认遗忘写盘后再从实体上删。
        // 读档、换维度带过来的条目这次开服还没见过，从现在的计数起算，宁可晚忘。
        var forget = skeleton.getAttached(FORGET);
        if (forget == null || forget.isEmpty()) {
            return;
        }
        var seen = new HashMap<>(skeleton.getAttachedOrElse(FORGET_SEEN, Map.of()));
        var left = new ArrayList<String>();
        for (String id : forget) {
            long first = seen.computeIfAbsent(id, unseen -> saves);
            if (saves - first >= FORGET_AFTER_SAVES && BonesEnvironment.forget(id)) {
                seen.remove(id);
            } else {
                left.add(id);
            }
        }
        skeleton.setAttached(FORGET, left.isEmpty() ? null : left);
        skeleton.setAttached(FORGET_SEEN, seen.isEmpty() ? null : seen);
    }

    private static void unloaded(Entity entity, ServerLevel level) {
        // 死了或被移走时，还在路上的那笔取走原数交回区域；只是区块卸载就留着，读回来接着结。
        if (!(entity instanceof AbstractSkeleton skeleton) || entity.getRemovalReason() == null
                || !entity.getRemovalReason().shouldDestroy()) {
            return;
        }
        DRIVEN_BY_TEST.remove(skeleton.getUUID());
        try {
            // 死了的骷髅不会再重发：已记账的那些直接让 Human 忘（没确认的留在 Human，最多是几条去重记录）。
            skeleton.getAttachedOrElse(FORGET, List.<String>of()).forEach(BonesEnvironment::forget);
            var take = skeleton.getAttached(PENDING);
            if (take == null) {
                return;
            }
            var result = BonesEnvironment.take(take);
            BonesEnvironment.release(take.id() + "/back", take.dimension(), take.blockX(), take.blockZ(),
                    BodyProtobuf.fromInventory(result.getDrawnQi()));
        } catch (RuntimeException failure) {
            LOGGER.warn("骷髅移除时交回取走的元失败 {}", skeleton.getStringUUID(), failure);
        }
    }
}
