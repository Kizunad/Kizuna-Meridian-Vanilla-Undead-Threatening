package dev.kizuna.meridian.undead.server;

import dev.kizuna.meridian.human.server.HumanContent;
import dev.kizuna.meridian.protocol.AddonProtobuf;
import dev.kizuna.meridian.protocol.QiDensity;
import dev.kizuna.meridian.protocol.pb.AddonMessages.*;
import dev.kizuna.meridian.protocol.pb.BodyMessages.*;
import dev.kizuna.meridian.server.AddonRegistry;

/** 尸身、骨身内容包的公开入口，两副身体都直接复用人体的版本化图纸。 */
public final class UndeadContent {
    public static final String NAMESPACE = "meridian_undead";
    public static final String TEMPLATE_ID = "meridian_undead:corpse";
    public static final int CONTENT_VERSION = 1;
    private static final String PEARL_KIND = "meridian_undead:corpse_pearl";
    public static final String PEARL = "corpse_pearl";
    public static final String BONES_TEMPLATE_ID = "meridian_undead:bones";
    private static final String SOUL_FLAME_KIND = "meridian_undead:soul_flame";
    public static final String SOUL_FLAME = "soul_flame";
    /** 魂丝（骨身的肌肉）相对人体肌肉的力量。 */
    public static final double SOUL_SILK_STRENGTH_RATIO = 0.6;
    private static final double SOUL_FLAME_HP = 6;
    private static final double SOUL_FLAME_THROUGHPUT = 1;
    private static final String SOUL_FLAME_CHANNEL = "du";
    private static final double MENTAL_ENDURANCE_RATIO = 0.2;
    private static final double PEARL_HP = 10;
    private static final double PEARL_THROUGHPUT = 1;
    private static final double PEARL_PATH_METERS = 0.1;

    private UndeadContent() {
        // 模板保存构型，实例资源由身体宿主管理。
    }

    public static AddonBundle bundle() {
        return bundle(CorpsePhysiology.DEFAULT);
    }

    public static AddonBundle bundle(CorpsePhysiology physiology) {
        // 精确选择声明依赖的人体修订，同包里的其他模板不参与派生。
        var human = HumanContent.bundle();
        var humanReference = reference(HumanContent.TEMPLATE_ID, HumanContent.CONTENT_VERSION);
        var adult = human.getTemplatesList().stream()
                .filter(template -> template.getReference().equals(humanReference))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("人体内容包缺少指定版本的成人模板"));
        var result = AddonBundle.newBuilder()
                .setSchemaVersion(human.getSchemaVersion())
                .setManifest(manifest(human.getManifest()))
                .addSymbols(organKind(PEARL_KIND))
                .addSymbols(organKind(SOUL_FLAME_KIND))
                .addTemplates(corpse(adult, physiology))
                .addTemplates(bones(adult, physiology))
                .build();
        AddonProtobuf.validateBundle(result);
        return result;
    }

    private static AddonManifest manifest(AddonManifest human) {
        // 模板继续引用人体的组织种类，依赖范围固定到提供图纸的内容修订。
        var versions = ContentVersionRange.newBuilder()
                .setMinimum(HumanContent.CONTENT_VERSION)
                .setMaximum(HumanContent.CONTENT_VERSION)
                .build();
        var dependency = AddonDependency.newBuilder()
                .setNamespace(HumanContent.NAMESPACE)
                .setVersions(versions)
                .build();
        return AddonManifest.newBuilder()
                .setNamespace(NAMESPACE)
                .setContentVersion(CONTENT_VERSION)
                .setApiVersions(human.getApiVersions())
                .addAllSupportedHosts(human.getSupportedHostsList())
                .addRequiredCapabilities(AddonRegistry.BODY_TEMPLATES)
                .addDependencies(dependency)
                .build();
    }

    public static BodyTemplate template(AddonBundle bundle, String id) {
        // 按模板 ID 取，不依赖内容包里的排列顺序。
        return bundle.getTemplatesList().stream()
                .filter(template -> template.getReference().getId().equals(id))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("亡者内容包缺少模板：" + id));
    }

    private static ContentSymbol organKind(String id) {
        return ContentSymbol.newBuilder()
                .setId(id)
                .setKind(ContentSymbolKind.ORGAN_KIND)
                .build();
    }

    private static BodyTemplate corpse(BodyTemplate adult, CorpsePhysiology physiology) {
        // 继承人体的本脏通路，尸丹另接任脉。
        var structure = undeadStructure(adult, physiology);
        structure.addOrgans(pearl());
        structure.addConnections(connection(PEARL, "ren"));
        structure.addConnections(connection("ren", PEARL));
        return adult.toBuilder()
                .setReference(reference(TEMPLATE_ID, CONTENT_VERSION))
                .setStructure(structure)
                .build();
    }

    private static BodyTemplate bones(BodyTemplate adult, CorpsePhysiology physiology) {
        // 部位、组织、器官照人体全留，通用管线照常读；肌肉即魂丝，力量打折；魂火在头骨里接督脉。
        var structure = undeadStructure(adult, physiology);
        for (var tissue : structure.getTissuesBuilderList()) {
            if (tissue.getKind().equals("human:muscle")) {
                var capacity = tissue.getCapacityBuilder();
                capacity.setStrengthNewtons(capacity.getStrengthNewtons() * SOUL_SILK_STRENGTH_RATIO);
            }
        }
        structure.addOrgans(soulFlame());
        structure.addConnections(connection(SOUL_FLAME, SOUL_FLAME_CHANNEL));
        structure.addConnections(connection(SOUL_FLAME_CHANNEL, SOUL_FLAME));
        return adult.toBuilder()
                .setReference(reference(BONES_TEMPLATE_ID, CONTENT_VERSION))
                .setStructure(structure)
                .build();
    }

    private static BodyStructure.Builder undeadStructure(BodyTemplate adult, CorpsePhysiology physiology) {
        // 两副亡者身体共用：肺不摄入、心神耐力打折、肌肉耐力按配置，经脉按肢体打标签。
        var structure = adult.getStructure().toBuilder();
        adjustTissueEndurance(structure, physiology);
        adjustOrgans(structure);
        for (var channel : structure.getMeridiansBuilderList()) {
            String tag = CorpseRank.CHANNEL_TAGS.get(channel.getId());
            if (tag != null) {
                channel.addTags(tag);
            }
        }
        return structure;
    }

    private static OrganDefinition soulFlame() {
        // 容量按白骨的魂火，出生时再按档位改写。
        return OrganDefinition.newBuilder()
                .setId(SOUL_FLAME)
                .setKind(SOUL_FLAME_KIND)
                .setDisplayName("魂火")
                .setPartId("head")
                .setMaxHp(SOUL_FLAME_HP)
                .setVolumeCapacity(BonesRank.WHITE.capacity() / QiDensity.FREE)
                .setThroughputPerSecond(SOUL_FLAME_THROUGHPUT)
                .addPorts(port(SOUL_FLAME + ".in", PortDirection.INPUT))
                .addPorts(port(SOUL_FLAME + ".out", PortDirection.OUTPUT))
                .build();
    }

    private static void adjustOrgans(BodyStructure.Builder structure) {
        for (var organ : structure.getOrgansBuilderList()) {
            if (organ.getKind().equals("human:lung")) {
                // 肺保留本脏标签和经脉收发能力，不能从环境摄入。
                var tags = organ.getTagsList().stream().filter(tag -> !tag.equals("human:breathing")).toList();
                organ.clearIntake()
                        .clearTags()
                        .addAllTags(tags);
            } else if (organ.getKind().equals("human:brain")) {
                var budget = organ.getEnduranceBuilder();
                budget.setEnduranceJoules(budget.getEnduranceJoules() * MENTAL_ENDURANCE_RATIO);
            }
        }
    }

    private static TemplateReference reference(String id, int version) {
        // 组成员和人体基准都按精确模板修订寻址。
        return TemplateReference.newBuilder().setId(id).setVersion(version).build();
    }

    private static void adjustTissueEndurance(BodyStructure.Builder structure, CorpsePhysiology physiology) {
        // 注意力与肌肉各自使用组织做功预算，爆发功率和力量继续来自人体。
        for (var tissue : structure.getTissuesBuilderList()) {
            if (tissue.getKind().equals("human:muscle")) {
                physiology.scaleMuscle(tissue);
            } else if (tissue.getId().equals("attention_network")) {
                var capacity = tissue.getCapacityBuilder();
                double endurance = capacity.getEnduranceJoules() * MENTAL_ENDURANCE_RATIO;
                capacity.setEnduranceJoules(endurance);
            }
        }
    }

    private static OrganDefinition pearl() {
        // 容量按游离态拜月所得的元数换算成框架的液态参照体积。
        return OrganDefinition.newBuilder()
                .setId(PEARL)
                .setKind(PEARL_KIND)
                .setDisplayName("尸丹")
                .setPartId("abdomen")
                .setMaxHp(PEARL_HP)
                .setVolumeCapacity(CorpseRank.WHITE.capacity / QiDensity.FREE)
                .setThroughputPerSecond(PEARL_THROUGHPUT)
                .addPorts(port(PEARL + ".in", PortDirection.INPUT))
                .addPorts(port(PEARL + ".out", PortDirection.OUTPUT))
                .build();
    }

    private static Port port(String id, PortDirection direction) {
        // 方向和端口名与原有人体经脉遵循同一约定。
        return Port.newBuilder().setId(id).setDirection(direction).build();
    }

    private static Connection connection(String source, String target) {
        // 参照人体本脏支路的端口与距离，搬运由主动请求触发。
        return Connection.newBuilder()
                .setId(source + ".to." + target)
                .setFrom(source + ".out")
                .setTo(target + ".in")
                .setResistance(0)
                .setDistance(PEARL_PATH_METERS)
                .build();
    }
}
