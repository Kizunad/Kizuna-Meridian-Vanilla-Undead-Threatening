package dev.kizuna.meridian.undead.server;

/** 尸修拜月、掐、吸、尸毒的占位数值和几条纯规则（规划 31 §10.3），只算数，不碰世界。 */
public final class CorpseFormRules {
    /** 被掐最多 3 秒。 */
    public static final int THROTTLE_TICKS = 60;
    /** 尸毒留 20 秒。 */
    public static final int VENOM_TICKS = 400;
    /** 掐住后每秒附伤占掐那一下剂量的比例。 */
    public static final double THROTTLE_QI_SHARE = 0.1;
    /** 掐住后每秒从尸丹付的元。 */
    public static final double THROTTLE_UPKEEP_QI = 1;
    /** 手臂肌肉比掐住时掉了这么多（占上限）就松手。 */
    public static final double ARM_RELEASE_LOSS = 0.1;
    /** 两臂肌肉都在这个比例以上才掐得住。 */
    public static final double MIN_ARM_MUSCLE = 0.3;
    /** 吸只够得着面前这么远（米）。 */
    public static final double INHALE_REACH = 2;
    /** 吸抽走肺里存量的比例。 */
    public static final double LUNG_SHARE = 0.2;
    /** 吸：对方呼吸已乱（喘不匀）时，每片肺抽走的份额乘这么多。 */
    public static final double WINDED_LUNG_MULTIPLIER = 2;
    /** 吸给肺的附伤，占尸身一拳的比例。 */
    public static final double INHALE_AFFLICTION = 0.2;
    /** 尸身一拳的原版伤害，和书的 arm_rules 底伤一致。 */
    public static final double BASE_STRIKE = 3;
    /** 拜月中挪出这么远就断。 */
    public static final double BATHING_DRIFT = 0.5;
    /** 拜月每秒回受损最重那块皮或肌肉的 HP。 */
    public static final double BATHING_HEAL_HP = 1;
    /** 满月露天每秒入丹的元（占位，规划 §3.3 的常态摄入还没做）。 */
    public static final double MOON_QI_PER_SECOND = 0.1;
    /** 拜月期间摄入是常态的几倍。 */
    public static final double BATHING_INTAKE = 3;
    /** 拜月时打在躯干上的伤，有这么多另震到尸丹。 */
    public static final double TRUNK_PEARL_SHARE = 0.3;
    /** 中了尸毒，治疗只剩这么多。 */
    public static final double VENOM_HEALING = 0.5;
    /** 皮肉低于这个比例算伤着，拜月和尸毒都看它。 */
    public static final double WOUNDED = 0.7;
    /** 尸丹低于这个比例才去拜月补元。 */
    public static final double MOON_HUNGRY = 0.7;
    /** 尸丹低于三成只放吸。 */
    public static final double LOW_PEARL = 0.3;
    /** 尸丹过半才肯掐。 */
    public static final double HALF_PEARL = 0.5;
    private static final double NEW_MOON = 0.2;

    private CorpseFormRules() { }

    /** 尸丹缺到这个份上才算饿，值得去拜月。 */
    public static boolean moonHungry(double pearlFullness) {
        return pearlFullness < MOON_HUNGRY;
    }

    /** 月相系数：满月 1，新月 0.2，中间按月亮亮度线性。 */
    public static double moonFactor(float brightness) {
        double clamped = Math.clamp(brightness, 0, 1);
        return NEW_MOON + (1 - NEW_MOON) * clamped;
    }

    /** 拜月中每秒入丹的元。 */
    public static double bathingQiPerSecond(float brightness) {
        return MOON_QI_PER_SECOND * moonFactor(brightness) * BATHING_INTAKE;
    }

    /** 掐住以后每秒在颈部结的附伤剂量。 */
    public static double throttleAffliction(double hitDose) {
        return hitDose * THROTTLE_QI_SHARE;
    }

    /** 手臂某块肌肉比掐住时掉了一成（占上限），就松手。 */
    public static boolean armReleases(double startHp, double nowHp, double maxHp) {
        return maxHp > 0 && startHp - nowHp >= maxHp * ARM_RELEASE_LOSS;
    }
}
