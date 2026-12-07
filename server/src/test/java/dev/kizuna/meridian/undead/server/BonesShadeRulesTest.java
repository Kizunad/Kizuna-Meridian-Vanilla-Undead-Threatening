package dev.kizuna.meridian.undead.server;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class BonesShadeRulesTest {
    @Test
    public void darknessIsFastestSevenIsTwoTenthsAndEightIsNothing() {
        // 规划 §8：亮度 0 最快，7 是它的两成，8 为零；中间线性。
        assertEquals(1, BonesShadeRules.factor(0), 1e-12);
        assertEquals(0.2, BonesShadeRules.factor(7), 1e-12);
        assertEquals(0, BonesShadeRules.factor(8), 0);
        assertEquals(0, BonesShadeRules.factor(15), 0);
        assertEquals(1 - 0.8 * 3 / 7, BonesShadeRules.factor(3), 1e-12);
        assertEquals(1, BonesShadeRules.factor(-1), 1e-12);
        for (int light = 1; light < BonesShadeRules.DARK_LIMIT; light++) {
            assertEquals(true, BonesShadeRules.factor(light) < BonesShadeRules.factor(light - 1));
        }
    }

    @Test
    public void endowmentsMatchThePlannedRanks() {
        // 枯骨不带元，白骨、玉骨出生后各从区域取 8、16 元。
        assertEquals(0, BonesRank.WITHERED.endowment(), 0);
        assertEquals(8, BonesRank.WHITE.endowment(), 0);
        assertEquals(16, BonesRank.JADE.endowment(), 0);
    }
}
