package dev.kizuna.meridian.undead.server;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CorpseFormRulesTest {
    private static final double EPSILON = 1e-9;
    private static final float FULL_MOON = 1;
    private static final float NEW_MOON = 0;
    private static final float HALF_MOON = 0.5F;
    private static final double ARM_MAX = 300;

    @Test
    public void moonFactorRunsFromNewToFullMoon() {
        assertEquals(1, CorpseFormRules.moonFactor(FULL_MOON), EPSILON);
        assertEquals(0.2, CorpseFormRules.moonFactor(NEW_MOON), EPSILON);
        assertEquals(0.6, CorpseFormRules.moonFactor(HALF_MOON), EPSILON);
        assertEquals("拜月三倍摄入", 0.3, CorpseFormRules.bathingQiPerSecond(FULL_MOON), EPSILON);
    }

    @Test
    public void onlyAPearlBelowSevenTenthsGoesToTheMoon() {
        assertTrue("半丹去拜月", CorpseFormRules.moonHungry(0.5));
        assertFalse("七成不去", CorpseFormRules.moonHungry(0.7));
        assertFalse("满丹不去", CorpseFormRules.moonHungry(1));
    }

    @Test
    public void throttleAfflictionIsATenthOfTheGrab() {
        assertEquals(0.21, CorpseFormRules.throttleAffliction(2.1), EPSILON);
    }

    @Test
    public void armLosingATenthOfItsMaximumReleases() {
        assertFalse("掉不到一成不松手", CorpseFormRules.armReleases(ARM_MAX, ARM_MAX - 29, ARM_MAX));
        assertTrue("掉一成松手", CorpseFormRules.armReleases(ARM_MAX, ARM_MAX - 30, ARM_MAX));
        assertTrue("从残血算起照样按上限的一成", CorpseFormRules.armReleases(100, 70, ARM_MAX));
        assertFalse("没有上限的组织不判", CorpseFormRules.armReleases(1, 0, 0));
    }
}
