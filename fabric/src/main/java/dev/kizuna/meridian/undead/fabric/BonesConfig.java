package dev.kizuna.meridian.undead.fabric;

import dev.kizuna.meridian.protocol.pb.HealthMessages.DamageKind;
import dev.kizuna.meridian.undead.server.CorpsePhysiology;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.world.entity.EntityType;
import org.tomlj.Toml;
import org.tomlj.TomlTable;

/** 骨身配置：哪几种骷髅用骨身、自然生成掷道行、骨吃伤倍数、魂丝耐力和寿命、聚阴和日晒的速率。 */
record BonesConfig(Set<EntityType<?>> enabled, CorpseConfig.Chances chances, Map<DamageKind, Double> kindMultipliers,
                   CorpsePhysiology physiology, double shadeQiPerSecond, double sunReleasePerSecond) {
    private static final String FILE = "meridian-undead-bones.toml";
    private static final Map<String, DamageKind> KIND_KEYS = Map.of(
            "blunt_multiplier", DamageKind.BLUNT,
            "cutting_multiplier", DamageKind.CUTTING,
            "piercing_multiplier", DamageKind.PIERCING);
    private static final Set<String> CHANCE_KEYS = Set.of("white_chance_min", "white_chance_max",
            "jade_chance_min", "jade_chance_max");
    private static final String SHADE = "shade_qi_per_second";
    private static final String SUN = "sun_release_per_second";
    private static final Set<String> FLAME_KEYS = Set.of(SHADE, SUN);
    private static final Set<String> BODY_KEYS = Set.of("muscle_endurance_multiplier", "muscle_recovery_multiplier",
            "lifespan_multiplier");

    /** 骷髅原版就不自然回血，骨身不接 Healing 的自然回血，所以不设回血倍率；这里只是填满共用的体质记录。 */
    private static final double NO_NATURAL_HEALING = 1;

    double multiplier(DamageKind kind) {
        return kindMultipliers.getOrDefault(kind, 1.0);
    }

    static BonesConfig load(Path path) {
        // 缺文件时把完整的随包配置交给服主；没写的键取随包值。
        try (var input = BonesConfig.class.getResourceAsStream("/" + FILE)) {
            String defaults = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            if (Files.notExists(path)) {
                Files.createDirectories(path.toAbsolutePath().getParent());
                Files.writeString(path, defaults);
            }
            var packaged = parse(defaults, FILE);
            var table = parse(Files.readString(path), path.toString());
            var enabled = new HashSet<EntityType<?>>();
            BonesFabric.SPECIES.forEach((type, key) -> {
                var source = table.contains(key) ? table : packaged;
                if (!(source.get(key) instanceof Boolean value)) {
                    throw new IllegalArgumentException(path + " 的 " + key + " 应为布尔值");
                }
                if (value) {
                    enabled.add(type);
                }
            });
            var chances = new CorpseConfig.Chances(chance(table, packaged, "white_chance_min"),
                    chance(table, packaged, "white_chance_max"), chance(table, packaged, "jade_chance_min"),
                    chance(table, packaged, "jade_chance_max"));
            var kinds = new EnumMap<DamageKind, Double>(DamageKind.class);
            KIND_KEYS.forEach((key, kind) -> {
                double value = number(table, packaged, key);
                if (value < 0) {
                    throw new IllegalArgumentException(key + " 不能为负");
                }
                kinds.put(kind, value);
            });
            var physiology = new CorpsePhysiology(number(table, packaged, "muscle_endurance_multiplier"),
                    number(table, packaged, "muscle_recovery_multiplier"),
                    NO_NATURAL_HEALING,
                    number(table, packaged, "lifespan_multiplier"));
            double shade = number(table, packaged, SHADE);
            double sun = number(table, packaged, SUN);
            if (shade < 0 || sun < 0) {
                throw new IllegalArgumentException(SHADE + " 和 " + SUN + " 不能为负");
            }
            return new BonesConfig(Set.copyOf(enabled), chances, Map.copyOf(kinds), physiology, shade, sun);
        } catch (IOException failure) {
            throw new UncheckedIOException("读写骨身配置失败：" + path, failure);
        }
    }

    private static double chance(TomlTable table, TomlTable packaged, String key) {
        double probability = number(table, packaged, key);
        if (probability < 0 || probability > 1) {
            throw new IllegalArgumentException(key + " 应为 0 至 1 的几率");
        }
        return probability;
    }

    private static double number(TomlTable table, TomlTable packaged, String key) {
        var source = table.contains(key) ? table : packaged;
        if (source.get(key) instanceof Number number) {
            double value = number.doubleValue();
            if (Double.isFinite(value)) {
                return value;
            }
        }
        throw new IllegalArgumentException(key + " 应为有限数");
    }

    private static TomlTable parse(String text, String origin) {
        // 保留 TOML 的语法诊断，拼错的键直接指出键名。
        var table = Toml.parse(text);
        if (table.hasErrors()) {
            throw new IllegalArgumentException(origin + "：" + table.errors());
        }
        for (String key : table.keySet()) {
            if (!BonesFabric.SPECIES.containsValue(key) && !CHANCE_KEYS.contains(key)
                    && !KIND_KEYS.containsKey(key) && !BODY_KEYS.contains(key) && !FLAME_KEYS.contains(key)) {
                throw new IllegalArgumentException(origin + " 包含未知骨身开关：" + key);
            }
        }
        return table;
    }
}
