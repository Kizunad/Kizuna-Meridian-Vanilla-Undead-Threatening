package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.protocol.pb.BodyMessages.Realm;

/**
 * 骨身三档：枯骨对凡、白骨对游炁、玉骨对真炁。魂火容量比同档尸丹小两成，开脉照尸身同档。
 * 出生时魂火是空的；档里带的那份元（endowment）由宿主出生后从所在区域取走记进魂火，不凭空生出来。
 */
public enum BonesRank implements UndeadRank {
    WITHERED("枯骨", CorpseRank.WHITE, 8, 0),
    WHITE("白骨", CorpseRank.BLACK, 16, 8),
    JADE("玉骨", CorpseRank.HAIRY, 32, 16);

    private final String label;
    private final CorpseRank opening;
    private final double capacity;
    private final double endowment;

    BonesRank(String label, CorpseRank opening, double capacity, double endowment) {
        this.label = label;
        this.opening = opening;
        this.capacity = capacity;
        this.endowment = endowment;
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
        // 身体出生时魂火是空的，出生的那份元另从区域取。
        return 0;
    }

    /** 出生后从所在区域取走、记进魂火的元。 */
    public double endowment() {
        return endowment;
    }

    /** 按魂火容量认档；容量对不上任何一档时没有出生的那份元。 */
    public static java.util.Optional<BonesRank> ofCapacity(double capacity) {
        for (var rank : values()) {
            if (Math.abs(rank.capacity - capacity) < 1e-6) {
                return java.util.Optional.of(rank);
            }
        }
        return java.util.Optional.empty();
    }

    @Override
    public boolean opens(String channelId) {
        // 骨脉与尸身经脉同一份图纸、同一组标签，同档冲开的也相同。
        return opening.opens(channelId);
    }
}
