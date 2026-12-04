package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.human.server.HumanBirth;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodyTemplate;
import dev.kizuna.meridian.protocol.pb.BodyMessages.PartDefinition;
import dev.kizuna.meridian.protocol.pb.BodyMessages.PartState;
import dev.kizuna.meridian.protocol.pb.BodyMessages.TimeCursor;

/** 骨身的出生与致死：魂火或头骨归零即死，否则全身部位 HP 低于两成才死。 */
public final class BonesBody {
    static final double AGE_YEARS = 25;
    private static final String HEAD = "head";
    private static final double DEATH_HP_RATIO = 0.2;

    private BonesBody() { }

    public static BodySnapshot born(BodyTemplate template, String bodyId, TimeCursor now, BonesRank rank,
                                    CorpsePhysiology physiology) {
        // 出生年龄定在年少训练的门槛上，枯骨不吃年少加成。
        var body = CorpseBody.born(template, bodyId, now, rank, physiology).toBuilder();
        body.getVitalityBuilder().setAgeSeconds(AGE_YEARS * HumanBirth.SECONDS_PER_YEAR);
        return body.build();
    }

    public static boolean lethal(BodySnapshot wounded) {
        // 宿主已扣除本击伤量。颈、胸归零不算：骷髅没有要命的软处，只有头骨里的魂火。
        boolean flameOut = wounded.getOrganStatesList().stream()
                .anyMatch(organ -> organ.getId().equals(UndeadContent.SOUL_FLAME) && organ.getHp() <= 0);
        if (flameOut) {
            return true;
        }
        var parts = wounded.getPartStatesList();
        if (parts.stream().anyMatch(part -> part.getId().equals(HEAD) && part.getHp() <= 0)) {
            return true;
        }
        double hp = parts.stream().mapToDouble(PartState::getHp).sum();
        double maximum = wounded.getStructure().getPartsList().stream().mapToDouble(PartDefinition::getMaxHp).sum();
        return hp < maximum * DEATH_HP_RATIO;
    }
}
