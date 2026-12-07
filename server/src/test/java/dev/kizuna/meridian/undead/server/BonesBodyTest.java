package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.human.server.HumanBirth;
import dev.kizuna.meridian.human.server.HumanContent;
import dev.kizuna.meridian.protocol.BodyProtobuf;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodyTemplate;
import dev.kizuna.meridian.protocol.pb.BodyMessages.MeridianOpeningStage;
import dev.kizuna.meridian.protocol.pb.BodyMessages.OrganState;
import dev.kizuna.meridian.protocol.pb.BodyMessages.TimeCursor;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.Test;

import static org.junit.Assert.*;

public final class BonesBodyTest {
    private static final TimeCursor NOW = TimeCursor.newBuilder()
            .setDomain("meridian_undead:test")
            .setEpoch("bones")
            .setElapsedMillis(1)
            .build();

    private static BodyTemplate bones() {
        return UndeadContent.template(UndeadContent.bundle(), UndeadContent.BONES_TEMPLATE_ID);
    }

    private static BodySnapshot born(BonesRank rank) {
        return BonesBody.born(bones(), "test_bones", NOW, rank, CorpsePhysiology.DEFAULT);
    }

    @Test
    public void bonesKeepEveryHumanPartTissueAndOrganAndAddASoulFlameInTheHead() {
        // 通用管线按人体组织读骨身，所以一样不删；多出来的只有头里的魂火。
        var human = HumanContent.bundle().getTemplates(0).getStructure();
        var structure = bones().getStructure();
        assertEquals(human.getPartsCount(), structure.getPartsCount());
        assertEquals(human.getTissuesCount(), structure.getTissuesCount());
        assertEquals(human.getOrgansCount() + 1, structure.getOrgansCount());
        var flame = structure.getOrgansList().stream()
                .filter(organ -> organ.getId().equals(UndeadContent.SOUL_FLAME)).findFirst().orElseThrow();
        assertEquals("head", flame.getPartId());
        assertTrue(structure.getOrgansList().stream().noneMatch(organ -> organ.getId().equals(UndeadContent.PEARL)));
    }

    @Test
    public void soulSilkPullsAtSixTenthsOfHumanMuscle() {
        var human = HumanContent.bundle().getTemplates(0).getStructure().getTissuesList().stream()
                .collect(Collectors.toMap(tissue -> tissue.getId(), Function.identity()));
        int muscles = 0;
        for (var tissue : bones().getStructure().getTissuesList()) {
            if (!tissue.getKind().equals("human:muscle")) {
                continue;
            }
            muscles++;
            double expected = human.get(tissue.getId()).getCapacity().getStrengthNewtons()
                    * UndeadContent.SOUL_SILK_STRENGTH_RATIO;
            assertEquals(tissue.getId(), expected, tissue.getCapacity().getStrengthNewtons(), 1e-9);
        }
        assertTrue(muscles > 0);
    }

    @Test
    public void ranksSetRealmFlameCapacityEmptyFlameAndAge() {
        for (var rank : BonesRank.values()) {
            var body = born(rank);
            var validated = BodyProtobuf.fromMessage(body);
            assertEquals(rank.realm(), body.getRealm());
            var flame = body.getStructure().getOrgansList().stream()
                    .filter(organ -> organ.getId().equals(UndeadContent.SOUL_FLAME)).findFirst().orElseThrow();
            assertEquals(rank.capacity() / QiDensity.FREE, flame.getVolumeCapacity(), 1e-9);
            // 魂火出生是空的，档里的那份元由宿主出生后从区域取。
            assertEquals(rank.name(), 0, validated.totalQi(), 1e-9);
            assertEquals(rank, BonesRank.ofCapacity(rank.capacity()).orElseThrow());
            assertEquals(BonesBody.AGE_YEARS * HumanBirth.SECONDS_PER_YEAR, body.getVitality().getAgeSeconds(), 0);
        }
    }

    @Test
    public void witheredBonesOpenNothingWhileJadeOpensTheHead() {
        long withered = born(BonesRank.WITHERED).getMeridianStatesList().stream()
                .filter(state -> state.getOpening().getStage() == MeridianOpeningStage.OPENED).count();
        assertEquals(0, withered);
        var jade = born(BonesRank.JADE).getMeridianStatesList().stream()
                .collect(Collectors.toMap(state -> state.getId(), state -> state.getOpening().getStage()));
        assertEquals(MeridianOpeningStage.OPENED, jade.get("du"));
        var white = born(BonesRank.WHITE).getMeridianStatesList().stream()
                .collect(Collectors.toMap(state -> state.getId(), state -> state.getOpening().getStage()));
        assertEquals(MeridianOpeningStage.OPENED, white.get("ren"));
        assertEquals(MeridianOpeningStage.UNOPENED, white.get("du"));
    }

    @Test
    public void flameOrSkullOutKillsButAShatteredChestDoesNot() {
        var healthy = born(BonesRank.WHITE);
        assertFalse(BonesBody.lethal(healthy));
        assertTrue(BonesBody.lethal(organ(healthy, UndeadContent.SOUL_FLAME, 0)));
        assertTrue(BonesBody.lethal(part(healthy, "head", 0)));
        assertFalse("胸骨碎了骷髅不死", BonesBody.lethal(part(part(healthy, "chest", 0), "neck", 0)));
        assertFalse("没有心肉，心归零不算", BonesBody.lethal(organ(healthy, "heart", 0)));
    }

    @Test
    public void totalBoneBelowTwoTenthsKills() {
        var body = born(BonesRank.WHITE).toBuilder();
        Map<String, Double> maxima = body.getStructure().getPartsList().stream()
                .collect(Collectors.toMap(part -> part.getId(), part -> part.getMaxHp()));
        for (var part : body.getPartStatesBuilderList()) {
            double keep = part.getId().equals("head") ? 0.5 : 0.1;
            part.setHp(maxima.get(part.getId()) * keep);
        }
        double total = maxima.values().stream().mapToDouble(Double::doubleValue).sum();
        double left = body.getPartStatesList().stream().mapToDouble(state -> state.getHp()).sum();
        assertTrue(left < total * 0.2);
        assertTrue(BonesBody.lethal(body.build()));
    }

    private static BodySnapshot organ(BodySnapshot body, String id, double hp) {
        var builder = body.toBuilder();
        builder.getOrganStatesBuilderList().stream().filter(state -> state.getId().equals(id))
                .findFirst().orElseThrow().setHp(hp);
        return builder.build();
    }

    private static BodySnapshot part(BodySnapshot body, String id, double hp) {
        var builder = body.toBuilder();
        builder.getPartStatesBuilderList().stream().filter(state -> state.getId().equals(id))
                .findFirst().orElseThrow().setHp(hp);
        return builder.build();
    }
}
