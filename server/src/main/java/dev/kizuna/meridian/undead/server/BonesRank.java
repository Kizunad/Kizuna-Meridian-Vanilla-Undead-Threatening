package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.protocol.pb.BodyMessages.Realm;

/** 骨身三档：枯骨对凡、白骨对游炁、玉骨对真炁。魂火容量比同档尸丹小两成，开脉照尸身同档。 */
public enum BonesRank implements UndeadRank {
    WITHERED("枯骨", CorpseRank.WHITE, 8, 0),
    WHITE("白骨", CorpseRank.BLACK, 16, 8),
    JADE("玉骨", CorpseRank.HAIRY, 32, 16);

    private final String label;
    private final CorpseRank opening;
    private final double capacity;
    private final double startingQi;

    BonesRank(String label, CorpseRank opening, double capacity, double startingQi) {
        this.label = label;
        this.opening = opening;
        this.capacity = capacity;
        this.startingQi = startingQi;
    }

    public String label() {
        return label;
    }

    @Override
    public Realm realm() {
        return opening.realm();
    }

    @Override
    public String organ() {
        return UndeadContent.SOUL_FLAME;
    }

    @Override
    public double capacity() {
        return capacity;
    }

    @Override
    public double startingQi() {
        return startingQi;
    }

    @Override
    public boolean opens(String channelId) {
        // 骨脉与尸身经脉同一份图纸、同一组标签，同档冲开的也相同。
        return opening.opens(channelId);
    }
}
