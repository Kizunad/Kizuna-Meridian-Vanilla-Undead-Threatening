package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidHealthHost;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.QiAccountChange;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.HealthTarget;
import dev.kizuna.meridian.protocol.pb.BodyMessages.OrganDefinition;
import dev.kizuna.meridian.protocol.pb.BodyMessages.OrganState;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostRequest;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageBody;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.protocol.pb.HealthMessages.HealBody;
import dev.kizuna.meridian.protocol.pb.HealthMessages.Healing;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.BodyCommand;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.RequestEnvelope;
import dev.kizuna.meridian.core.QiAccounting;
import dev.kizuna.meridian.core.QiInventory;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueHost;
import dev.kizuna.meridian.undead.server.UndeadContent;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 尸修各式对身体的直接改动：真元进出尸丹、肺，拜月回组织，拜月中挨打震到尸丹。都按读到的修订号提交一次。 */
final class CorpseBodyEdits {
    private static final String SOURCE = "meridian_undead:forms";
    private static final int PROTOCOL = 1;
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_undead");

    private CorpseBodyEdits() { }

    /** 一个器官的当前存量和容量。 */
    record Store(OrganDefinition definition, OrganState state) {
        QiInventory buffer() {
            return BodyProtobuf.fromInventory(state.getBuffer());
        }

        double roomVolume() {
            return Math.max(0, definition.getVolumeCapacity() - buffer().volume());
        }

        double fullness() {
            double capacity = definition.getVolumeCapacity();
            if (capacity <= 0) {
                return 0;
            }
            return buffer().volume() / capacity;
        }
    }

    static Optional<Store> pearl(BodySnapshot body) {
        return intact(body, UndeadContent.PEARL);
    }

    /** 没坏的那个器官。 */
    static Optional<Store> intact(BodySnapshot body, String organId) {
        return organ(body, organId).filter(store -> store.state().getHp() > 0);
    }

    static Optional<Store> organ(BodySnapshot body, String organId) {
        var definition = body.getStructure().getOrgansList().stream()
                .filter(organ -> organ.getId().equals(organId)).findFirst();
        var state = body.getOrganStatesList().stream()
                .filter(organ -> organ.getId().equals(organId)).findFirst();
        if (definition.isEmpty() || state.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new Store(definition.get(), state.get()));
    }

    /** 带某个标签、没坏的器官，例如会喘气的肺。 */
    static List<Store> intactOrgans(BodySnapshot body, String tag) {
        return body.getStructure().getOrgansList().stream()
                .filter(organ -> organ.getTagsList().contains(tag))
                .flatMap(organ -> organ(body, organ.getId()).stream())
                .filter(store -> store.state().getHp() > 0)
                .toList();
    }

    static QiAccountChange change(Store store, QiInventory replacement) {
        return QiAccountChange.newBuilder()
                .setOrganId(store.definition().getId())
                .setExpected(store.state().getBuffer())
                .setReplacement(BodyProtobuf.toInventory(replacement))
                .build();
    }

    /** 往尸丹里记一笔外来真元，装不下的不要；返回实际入丹的量。 */
    static double creditPearl(LivingEntity corpse, QiInventory gain) {
        return creditOrgan(corpse, UndeadContent.PEARL, gain).totalQi();
    }

    /** 往一个存元的器官（尸丹、魂火）里记一笔外来真元，装不下的不要；返回实际记进去的那部分明细。 */
    static QiInventory creditOrgan(LivingEntity entity, String organId, QiInventory gain) {
        if (gain.totalQi() < QiAccounting.MIN_TRANSFER_QI) {
            return QiInventory.empty();
        }
        QiInventory[] credited = {QiInventory.empty()};
        boolean committed = submit(entity, body -> intact(body, organId).flatMap(store -> {
            var fits = gain.take(Double.MAX_VALUE, store.roomVolume());
            if (fits.totalQi() < QiAccounting.MIN_TRANSFER_QI) {
                return Optional.empty();
            }
            credited[0] = fits;
            return Optional.of(BodyActivity.newBuilder()
                    .addAccounts(change(store, QiAccounting.credit(store.buffer(), fits)))
                    .setIngestedQi(BodyProtobuf.toInventory(fits))
                    .build());
        }));
        return committed ? credited[0] : QiInventory.empty();
    }

    /** 从尸丹里付一笔维持费，不够就不付。 */
    static boolean debitPearl(LivingEntity corpse, double amount) {
        return submit(corpse, body -> intact(body, UndeadContent.PEARL).flatMap(store -> {
            var cargo = store.buffer().take(amount, Double.MAX_VALUE);
            if (cargo.totalQi() + QiAccounting.MIN_TRANSFER_QI < amount) {
                return Optional.empty();
            }
            return Optional.of(BodyActivity.newBuilder()
                    .addAccounts(change(store, QiAccounting.debit(store.buffer(), cargo)))
                    .setReleasedQi(BodyProtobuf.toInventory(cargo))
                    .build());
        }));
    }

    /** 从一个存元的器官里散出至多这么多元，交由宿主还给区域；返回实际散出的量，器官空了就散得少。 */
    static double releaseFromOrgan(LivingEntity entity, String organId, double amount) {
        double[] released = new double[1];
        submit(entity, body -> intact(body, organId).flatMap(store -> {
            var cargo = store.buffer().take(amount, Double.MAX_VALUE);
            if (cargo.totalQi() < QiAccounting.MIN_TRANSFER_QI) {
                return Optional.empty();
            }
            released[0] = cargo.totalQi();
            return Optional.of(BodyActivity.newBuilder()
                    .addAccounts(change(store, QiAccounting.debit(store.buffer(), cargo)))
                    .setReleasedQi(BodyProtobuf.toInventory(cargo))
                    .build());
        }));
        return released[0];
    }

    /**
     * 经功法宿主的公开活动入口提交：先由宿主结算到当前时刻，按这份快照算出活动、按它的修订号提交。
     * 算不出活动、修订号已变或宿主拒绝时这一下作罢。
     */
    static boolean submit(LivingEntity entity, Function<BodySnapshot, Optional<BodyActivity>> plan) {
        var host = TechniqueFabric.service().statusHost(entity.getUUID());
        if (host.isEmpty()) {
            LOGGER.info("尸修改身体找不到功法宿主：{}", entity.getStringUUID());
            return false;
        }
        String requestId = "meridian_undead_" + UUID.randomUUID();
        try {
            var settled = host.get().inspect().body();
            var activity = plan.apply(BodyProtobuf.toMessage(settled));
            if (activity.isEmpty()) {
                return false;
            }
            host.get().submit(new TechniqueHost.Submission(requestId, settled.revision(), activity.get()));
            return true;
        } catch (RuntimeException rejected) {
            LOGGER.info("尸修改身体被宿主拒绝：{} {}", entity.getStringUUID(), rejected.toString());
            return false;
        }
    }

    /** 给尸身的一块组织回一点 HP。 */
    static boolean healTissue(LivingEntity corpse, BodySnapshot body, String tissueId, double hp) {
        var target = HealthTarget.newBuilder().setTissueId(tissueId).build();
        var healing = HealBody.newBuilder()
                .setSourceId(SOURCE)
                .addDoses(Healing.newBuilder().setTarget(target).setHp(hp))
                .build();
        return command(corpse, body, command -> command.setHealBody(healing));
    }

    /** 直接打在尸身的一个器官上，例如拜月时震到吐出来的尸丹。 */
    static boolean damageOrgan(LivingEntity corpse, BodySnapshot body, String organId, double hp, DamageKind kind) {
        var damage = DamageBody.newBuilder()
                .setSourceId(SOURCE)
                .setDamageType(SOURCE)
                .setKind(kind)
                .setHit(HealthTarget.newBuilder().setOrganId(organId))
                .setDamageHp(hp)
                .build();
        return command(corpse, body, command -> command.setDamageBody(damage));
    }

    private static boolean command(LivingEntity corpse, BodySnapshot body, Consumer<BodyCommand.Builder> fill) {
        // 尸身由类人健康宿主托管，命令按读到的修订号提交，宿主拒绝就算没成。
        var command = BodyCommand.newBuilder()
                .setBodyId(body.getId())
                .setExpectedRevision(body.getRevision());
        fill.accept(command);
        String id = UUID.randomUUID().toString();
        var envelope = RequestEnvelope.newBuilder()
                .setProtocolVersion(PROTOCOL)
                .setRequestId(id)
                .setBodyCommand(command)
                .build();
        var request = HealthHostRequest.newBuilder()
                .setProtocolVersion(PROTOCOL)
                .setRequestId(id)
                .setSubjectId(corpse.getStringUUID())
                .setEffect(envelope)
                .build();
        var reply = HealthHostProtobuf.decodeResponse(new HumanoidHealthHost().exchange(
                HealthHostProtobuf.encodeRequest(request)));
        return reply.hasBody();
    }
}
