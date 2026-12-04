package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.protocol.pb.BodyMessages.Realm;

/** 尸身、骨身共用的出生道行：境界、储元器官的容量与起始真元、出生时冲开哪些经脉。 */
public interface UndeadRank {
    Realm realm();

    /** 储元器官（尸丹、魂火）的 ID。 */
    String organ();

    /** 储元器官能装的游离态元数。 */
    double capacity();

    /** 出生时器官里已有的游离态元数。 */
    double startingQi();

    boolean opens(String channelId);
}
