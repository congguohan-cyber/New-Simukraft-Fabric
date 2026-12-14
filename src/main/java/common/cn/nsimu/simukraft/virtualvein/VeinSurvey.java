package common.cn.nsimu.simukraft.virtualvein;

import com.mojang.datafixers.util.Pair;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterLists;
import net.minecraft.world.level.levelgen.RandomState;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class VeinSurvey {
    private static final int RESERVE_MIN = 4_000;
    private static final int RESERVE_MAX = 200_000;
    private VeinSurvey() {}

    public static VirtualVeinFieldProfile survey(ServerLevel level, BlockPos position) {
        if (level.dimension() != Level.OVERWORLD) return null;
        var definitions = VirtualVeinDefinitionLoader.INSTANCE.definitions();
        if (definitions.isEmpty()) return null;
        var ledger = common.cn.nsimu.simukraft.city.CityLedger.get(level);
        var key = resolveFieldKey(level, position);
        var field = ledger.field(key);
        if (field != null) return field;
        var climate = sampleClimate(level, position, key);
        if (climate == null) return null;
        var profile = generateProfile(level, key, climate, definitions);
        ledger.storeField(profile);
        return profile;
    }

    private static VirtualVeinFieldProfile generateProfile(ServerLevel level,
                                                           VirtualVeinFieldKey key,
                                                           FieldClimate fieldClimate,
                                                           List<VirtualVeinDefinition> definitions) {
        List<VirtualVeinDefinition> candidates = fieldClimate.parameterPoint() == null
                ? List.of()
                : selectCandidates(definitions, fieldClimate.parameterPoint());
        int targetCount = targetCount(level.getSeed(), key);
        int selectedCount = Math.min(targetCount, candidates.size());
        List<VirtualVeinSlot> slots = new ArrayList<>(selectedCount);
        for (int index = 0; index < selectedCount; index++) {
            VirtualVeinDefinition definition = candidates.get(index);
            int amount = VirtualVeinFieldResolver.inclusiveInt(
                    VirtualVeinFieldResolver.seededValue(level.getSeed(), key, definition.id() + ":amount"),
                    definition.minAmount(),
                    definition.maxAmount()
            );
            int reserve = VirtualVeinFieldResolver.inclusiveInt(
                    VirtualVeinFieldResolver.seededValue(level.getSeed(), key, definition.id() + ":reserve"),
                    RESERVE_MIN,
                    RESERVE_MAX
            );
            slots.add(new VirtualVeinSlot(
                    definition.id(),
                    definition.displayName(),
                    definition.productId(),
                    definition.minY(),
                    definition.maxY(),
                    amount,
                    definition.periodTicks(),
                    reserve,
                    reserve,
                    VirtualVeinSlotState.ACTIVE
            ));
        }
        return new VirtualVeinFieldProfile(
                level.dimension().identifier().toString(),
                key,
                key.biomeId(),
                level.getGameTime(),
                slots
        );
    }

    /**
     * targetCount: 按三成空、四成一条、三成两条的概率决定矿区矿脉数量。
     */
    static int targetCount(long worldSeed, VirtualVeinFieldKey key) {
        double value = VirtualVeinFieldResolver.unit(VirtualVeinFieldResolver.seededValue(worldSeed, key, "count"));
        if (value < 0.30D) {
            return 0;
        }
        return value < 0.70D ? 1 : 2;
    }

    /**
     * selectCandidates: 使用六项气候参数点、优先级和稳定 ID 筛选至多两种候选矿脉。
     */
    static List<VirtualVeinDefinition> selectCandidates(List<VirtualVeinDefinition> definitions, Climate.ParameterPoint parameterPoint) {
        return definitions.stream()
                .filter(definition -> definition.matches(parameterPoint))
                .sorted(Comparator.comparingInt(VirtualVeinDefinition::priority).reversed().thenComparing(VirtualVeinDefinition::id))
                .limit(2)
                .toList();
    }

    /**
     * sampleClimate: 用当前世界多重噪声表匹配群系自己的气候点，创建矿区快照。
     */
    private static FieldClimate sampleClimate(ServerLevel level, BlockPos position, VirtualVeinFieldKey key) {
        int sampleY = level.getSeaLevel();
        RandomState randomState = level.getChunkSource().randomState();
        Climate.Sampler sampler = randomState.sampler();
        int quartX = QuartPos.fromBlock(position.getX());
        int quartY = QuartPos.fromBlock(sampleY);
        int quartZ = QuartPos.fromBlock(position.getZ());
        Climate.TargetPoint target = sampler.sample(quartX, quartY, quartZ);
        List<Pair<Climate.ParameterPoint, String>> parameters = climateParameterEntries(level);
        Climate.ParameterPoint parameterPoint = findNearestUsableParameterPoint(target, key.biomeId(), parameters);
        if (parameterPoint == null) {
            // 海平面采到洞穴群系时，只在同一张世界参数表里找最近的可用点，不再换成原版预设。
            parameterPoint = findNearestUsableParameterPoint(target, null, parameters);
        }
        if (parameterPoint == null) {
            return null;
        }
        return new FieldClimate(parameterPoint);
    }

    /**
     * resolveFieldKey: 按当前位置噪声群系将空间矿区切分为独立档案。
     */
    private static VirtualVeinFieldKey resolveFieldKey(ServerLevel level, BlockPos position) {
        var biomeSource = level.getChunkSource().getGenerator().getBiomeSource();
        Climate.Sampler sampler = level.getChunkSource().randomState().sampler();
        int quartX = QuartPos.fromBlock(position.getX());
        int quartY = QuartPos.fromBlock(level.getSeaLevel());
        int quartZ = QuartPos.fromBlock(position.getZ());
        String biomeId = biomeId(level.registryAccess(), biomeSource.getNoiseBiome(quartX, quartY, quartZ, sampler));
        return VirtualVeinFieldResolver.resolve(level.getSeed(), position.getX(), position.getZ(), biomeId);
    }

    /**
     * climateParameterEntries: 按世界注册表的主世界气候参数映射群系。
     */
    private static List<Pair<Climate.ParameterPoint, String>> climateParameterEntries(ServerLevel level) {
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> parameters = worldClimateParameters(level);
        List<Pair<Climate.ParameterPoint, String>> named = new ArrayList<>(parameters.size());
        for (Pair<Climate.ParameterPoint, Holder<Biome>> parameter : parameters) {
            named.add(Pair.of(parameter.getFirst(), biomeId(level.registryAccess(), parameter.getSecond())));
        }
        return named;
    }

    /**
     * worldClimateParameters: 使用主世界注册表预设。
     */
    private static List<Pair<Climate.ParameterPoint, Holder<Biome>>> worldClimateParameters(ServerLevel level) {
        return level.registryAccess()
                .lookupOrThrow(Registries.MULTI_NOISE_BIOME_SOURCE_PARAMETER_LIST)
                .getValueOrThrow(MultiNoiseBiomeSourceParameterLists.OVERWORLD)
                .parameters()
                .values();
    }

    /**
     * findNearestUsableParameterPoint: 在指定群系或全部可用参数点中按原版距离公式取最近点。
     */
    static Climate.ParameterPoint findNearestUsableParameterPoint(Climate.TargetPoint target,
                                                                  String requiredBiomeId,
                                                                  List<Pair<Climate.ParameterPoint, String>> parameters) {
        Climate.ParameterPoint nearest = null;
        long nearestFitness = Long.MAX_VALUE;
        for (Pair<Climate.ParameterPoint, String> parameter : parameters) {
            String biomeId = parameter.getSecond();
            if (requiredBiomeId != null && !requiredBiomeId.equals(biomeId)) {
                continue;
            }
            if (!isUsableVeinParameter(parameter.getFirst(), biomeId)) {
                continue;
            }
            long fitness = parameterPointFitness(parameter.getFirst(), target);
            if (fitness < nearestFitness) {
                nearestFitness = fitness;
                nearest = parameter.getFirst();
            }
        }
        return nearest;
    }

    /**
     * isUsableVeinParameter: 原版洞穴/深暗不可用；原版地表仍要求 Depth 0/1；模组群系接受其自身 Depth 区间。
     */
    static boolean isUsableVeinParameter(Climate.ParameterPoint parameterPoint, String biomeId) {
        if (isVanillaUndergroundBiomeId(biomeId)) {
            return false;
        }
        if (isSurfaceParameterPoint(parameterPoint)) {
            return true;
        }
        return biomeId != null && !biomeId.startsWith("minecraft:");
    }

    /**
     * isVanillaUndergroundBiomeId: 原版洞穴与深暗之域不单独建矿区。
     */
    static boolean isVanillaUndergroundBiomeId(String biomeId) {
        return "minecraft:lush_caves".equals(biomeId)
                || "minecraft:dripstone_caves".equals(biomeId)
                || "minecraft:deep_dark".equals(biomeId);
    }

    /**
     * isSurfaceParameterPoint: 识别原版地表 Depth 单点（0 或 1）。
     */
    static boolean isSurfaceParameterPoint(Climate.ParameterPoint parameterPoint) {
        long depth = parameterPoint.depth().min();
        return depth == parameterPoint.depth().max()
                && (depth == Climate.quantizeCoord(0.0F) || depth == Climate.quantizeCoord(1.0F));
    }

    private static String biomeId(RegistryAccess registryAccess, Holder<Biome> biome) {
        return biome.unwrapKey()
                .map(ResourceKey::identifier)
                .map(Object::toString)
                .orElseGet(() -> Optional.ofNullable(registryAccess.lookupOrThrow(Registries.BIOME).getKey(biome.value()))
                        .map(Object::toString)
                        .orElse("minecraft:unknown"));
    }

    /**
     * parameterPointFitness: 使用原版 Climate.ParameterPoint 的距离公式比较候选参数点。
     */
    private static long parameterPointFitness(Climate.ParameterPoint parameterPoint, Climate.TargetPoint target) {
        return square(parameterPoint.temperature().distance(target.temperature()))
                + square(parameterPoint.humidity().distance(target.humidity()))
                + square(parameterPoint.continentalness().distance(target.continentalness()))
                + square(parameterPoint.erosion().distance(target.erosion()))
                + square(parameterPoint.depth().distance(target.depth()))
                + square(parameterPoint.weirdness().distance(target.weirdness()))
                + square(parameterPoint.offset());
    }

    private static long square(long value) {
        return value * value;
    }

    private record FieldClimate(Climate.ParameterPoint parameterPoint) {}
}
