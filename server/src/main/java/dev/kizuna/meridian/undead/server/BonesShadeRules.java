package dev.kizuna.meridian.undead.server;

/**
 * 骨修聚阴：魂火在暗处从所在区域摄入，只看它站的那一格有多亮（天光按时辰折算后和方块光取大的），不看月相。
 * 亮度 0 最快；1 到 7 线性降到 0 时的两成；8 以上为零。晒着太阳时不摄入，反而往区域散。
 */
public final class BonesShadeRules {
    /** 亮度到这一级就不再摄入。 */
    public static final int DARK_LIMIT = 8;
    /** 亮度 7 时的速率是亮度 0 时的这么多。 */
    private static final double DIMMEST_SHARE = 0.2;
    private static final int LAST_DARK = DARK_LIMIT - 1;

    private BonesShadeRules() { }

    /** 亮度对应的摄入系数：0 时为 1，7 时为 0.2，8 以上为 0。 */
    public static double factor(int light) {
        if (light >= DARK_LIMIT) {
            return 0;
        }
        int clamped = Math.max(0, light);
        return 1 - (1 - DIMMEST_SHARE) * clamped / LAST_DARK;
    }
}
