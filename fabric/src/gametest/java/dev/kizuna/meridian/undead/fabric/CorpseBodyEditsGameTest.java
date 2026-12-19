package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidHealthHost;
import dev.kizuna.meridian.protocol.HealthHostProtobuf;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.HealthHostMessages.HealthHostRequest;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageBody;
import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.BodyCommand;
import dev.kizuna.meridian.protocol.pb.MeridianMessages.RequestEnvelope;
import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import org.slf4j.LoggerFactory;

/** 改尸身走宿主对象入口：和原来走字节比，改的字段、版本步进、扣掉的 HP 相同；顺带量一次提交多少毫秒。 */
public final class CorpseBodyEditsGameTest {
    private static final int SETTLE_TICKS = 20;
    private static final int WRITES = 40;
    private static final double DOSE = 0.01;
    private static final double TOLERANCE = 1e-9;

    @GameTest(maxTicks = 200)
    public void objectEditsMatchTheByteEntry(GameTestHelper context) {
        LivingEntity direct = CorpseTestBodies.spawn(context, EntityTypes.ZOMBIE);
        LivingEntity bytes = CorpseTestBodies.spawn(context, EntityTypes.ZOMBIE);
        ((net.minecraft.world.entity.Mob) direct).setNoAi(true);
        ((net.minecraft.world.entity.Mob) bytes).setNoAi(true);
        context.runAfterDelay(SETTLE_TICKS, () -> {
            // 体质各自随机，器官种类相同；挑一个两边都完好、打不坏的。
            String organ = CorpseTestBodies.body(direct).getOrganStatesList().stream()
                    .filter(state -> state.getHp() > 1 && CorpseBodyEdits.intact(CorpseTestBodies.body(bytes),
                            state.getId()).filter(store -> store.state().getHp() > 1).isPresent())
                    .findFirst().orElseThrow().getId();
            BodySnapshot directBefore = CorpseTestBodies.body(direct);
            context.assertTrue(CorpseBodyEdits.damageOrgan(direct, directBefore, organ, DOSE, DamageKind.BLUNT),
                    "对象入口提交被拒");
            BodySnapshot directAfter = CorpseTestBodies.body(direct);
            BodySnapshot bytesBefore = CorpseTestBodies.body(bytes);
            context.assertTrue(byteDamage(bytes, bytesBefore, organ), "字节入口提交被拒");
            BodySnapshot bytesAfter = CorpseTestBodies.body(bytes);
            Set<String> fields = changed(directBefore, directAfter);
            context.assertTrue(!fields.isEmpty() && fields.equals(changed(bytesBefore, bytesAfter)),
                    "改的字段不同：" + fields + " / " + changed(bytesBefore, bytesAfter));
            context.assertTrue(directAfter.getRevision() - directBefore.getRevision()
                    == bytesAfter.getRevision() - bytesBefore.getRevision(), "版本步进不同");
            double lostDirect = hp(directBefore, organ) - hp(directAfter, organ);
            double lostBytes = hp(bytesBefore, organ) - hp(bytesAfter, organ);
            context.assertTrue(lostDirect > 0 && Math.abs(lostDirect - lostBytes) < TOLERANCE,
                    "扣的 HP 不同：" + lostDirect + " / " + lostBytes);
            // 读到旧修订号的提交：两条路都作罢。
            context.assertTrue(!CorpseBodyEdits.damageOrgan(direct, directBefore, organ, DOSE, DamageKind.BLUNT)
                    && !byteDamage(bytes, bytesBefore, organ), "过期的修订号应当都被拒");

            double[] objectMs = new double[WRITES];
            double[] byteMs = new double[WRITES];
            for (int index = 0; index < WRITES; index++) {
                BodySnapshot body = CorpseTestBodies.body(direct);
                long start = System.nanoTime();
                CorpseBodyEdits.damageOrgan(direct, body, organ, DOSE, DamageKind.BLUNT);
                objectMs[index] = (System.nanoTime() - start) / 1e6;
                body = CorpseTestBodies.body(bytes);
                start = System.nanoTime();
                byteDamage(bytes, body, organ);
                byteMs[index] = (System.nanoTime() - start) / 1e6;
            }
            LoggerFactory.getLogger("meridian_undead_test").info(
                    "UDWRITE-BENCH object[ms] median={} p90={} bytes[ms] median={} p90={}",
                    percentile(objectMs, 50), percentile(objectMs, 90), percentile(byteMs, 50), percentile(byteMs, 90));
            direct.discard();
            bytes.discard();
            context.succeed();
        });
    }

    /** 改之前 CorpseBodyEdits.command 的写法，原样留作对照。 */
    private static boolean byteDamage(LivingEntity corpse, BodySnapshot body, String organId) {
        var damage = DamageBody.newBuilder().setSourceId("meridian_undead:forms")
                .setDamageType("meridian_undead:forms").setKind(DamageKind.BLUNT)
                .setHit(CorpseTestBodies.organ(organId)).setDamageHp(DOSE).build();
        String id = UUID.randomUUID().toString();
        var envelope = RequestEnvelope.newBuilder().setProtocolVersion(1).setRequestId(id)
                .setBodyCommand(BodyCommand.newBuilder().setBodyId(body.getId())
                        .setExpectedRevision(body.getRevision()).setDamageBody(damage)).build();
        var request = HealthHostRequest.newBuilder().setProtocolVersion(1).setRequestId(id)
                .setSubjectId(corpse.getStringUUID()).setEffect(envelope).build();
        return HealthHostProtobuf.decodeResponse(new HumanoidHealthHost().exchange(
                HealthHostProtobuf.encodeRequest(request))).hasBody();
    }

    private static double hp(BodySnapshot body, String organId) {
        return CorpseBodyEdits.organ(body, organId).orElseThrow().state().getHp();
    }

    private static Set<String> changed(BodySnapshot before, BodySnapshot after) {
        var names = new TreeSet<String>();
        for (var field : BodySnapshot.getDescriptor().getFields()) {
            if (!before.getField(field).equals(after.getField(field))) {
                names.add(field.getName());
            }
        }
        return names;
    }

    private static String percentile(double[] values, int percent) {
        double[] sorted = values.clone();
        Arrays.sort(sorted);
        return String.format("%.3f", sorted[Math.min(sorted.length - 1, sorted.length * percent / 100)]);
    }
}
