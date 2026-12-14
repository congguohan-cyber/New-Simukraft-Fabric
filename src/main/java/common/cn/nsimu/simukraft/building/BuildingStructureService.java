package common.cn.nsimu.simukraft.building;

import common.cn.nsimu.simukraft.city.poi.CityPoiType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;


public final class BuildingStructureService {
    private static final Map<String, String> LEGACY_BLOCK_REMAPS = Map.of(
            "minecraft:grass", "minecraft:short_grass",
            "minecraft:chain", "minecraft:iron_chain"
    );
    private static final Identifier BANK_BOX = Identifier.parse("simukraft:bank_control_box");
    private static final Identifier EXCHANGE_BOX = Identifier.parse("simukraft:exchange_control_box");
    private static final Identifier GLOBAL_MARKET_BOX = Identifier.parse("simukraft:global_market_control_box");
    private static final Identifier LEGACY_WHITE_CARPET = Identifier.parse("simukraft:white_carpet");
    private static volatile Map<BuildingCatalog.BuildingDefinition, PreviewStructure> structureCache = new ConcurrentHashMap<>();
    private static final AtomicLong REVISION = new AtomicLong();

    private BuildingStructureService() {
    }

    public static Optional<BuildingStructure> loadStructure(String category, String buildingFileName) {
        return BuildingCatalog.findBuilding(category, buildingFileName).flatMap(BuildingStructureService::loadStructure);
    }

    public static Optional<BuildingStructure> loadStructure(BuildingCatalog.BuildingDefinition definition) {
        return loadPreviewStructure(definition).map(PreviewStructure::structure);
    }

    public static Optional<PreviewStructure> loadPreviewStructure(BuildingCatalog.BuildingDefinition definition) {
        if (definition == null) return Optional.empty();
        var currentCache = structureCache;
        PreviewStructure cached = currentCache.get(definition);
        if (cached != null) return Optional.of(cached);
        Optional<PreviewStructure> loaded = readStructure(definition);
        loaded.ifPresent(structure -> currentCache.put(definition, structure));
        return loaded;
    }

    /**
     * clearCache：建筑包重新扫描后丢掉已解析的结构，避免预览继续用旧 NBT。
     */
    public static void clearCache() {
        structureCache = new ConcurrentHashMap<>();
        REVISION.incrementAndGet();
    }

    public static long revision() { return REVISION.get(); }

    private static Optional<PreviewStructure> readStructure(BuildingCatalog.BuildingDefinition definition) {
        Optional<BuildingStructureFileLoader.LoadedStructure> loaded = BuildingStructureFileLoader.load(definition);
        if (loaded.isEmpty()) {
            return Optional.empty();
        }
        ParsedBlocks parsed;
        try {
            parsed = decodeBlocks(loaded.get().rootTag(), dataVersion(loaded.get().rootTag()));
        } catch (IllegalArgumentException invalid) {
            BuildingPackageCatalog.LOGGER.warn("Simukraft: Cannot resolve blueprint {} from {}: {}",
                    definition.structureFileName(), definition.packageName(), invalid.getMessage());
            return Optional.empty();
        }
        List<BuildingBlockData> blocks = parsed.blocks();
        if (blocks.isEmpty()) {
            return Optional.empty();
        }
        var structure = new BuildingStructure(
                definition.category(),
                definition.displayName(),
                stripExtension(definition.metaFileName()),
                definition.amount(),
                definition.structureFileName(),
                definition.author(),
                definition.size(),
                BuildingMetadataReader.parseSize(definition.size()),
                List.copyOf(blocks),
                parseEntities(loaded.get().rootTag()),
                scanPoiDefinitions(blocks, definition.buildingType()),
                BlockPos.ZERO,
                blocks.size(),
                loaded.get().sha256(),
                entityCount(loaded.get().rootTag()),
                dataVersion(loaded.get().rootTag())
        );
        return Optional.of(new PreviewStructure(structure, parsed.showsLegacyCarpet()));
    }

    public static List<BuildingBlockData> resolvePlacedBlocks(BuildingStructure structure, BlockPos origin, int rotationDegrees) {
        List<BuildingBlockData> placed = new ArrayList<>();
        for (BuildingBlockData block : structure.blocks()) {
            BlockPos rotated = BuildingTransform.rotatePosition(block.relativePos(), rotationDegrees);
            BlockState rotatedState = BuildingTransform.rotateState(block.state(), rotationDegrees);
            placed.add(new BuildingBlockData(origin.offset(rotated), rotatedState, block.originalStructurePos(), block.copyBlockEntityData()));
        }
        return List.copyOf(placed);
    }

    public static List<BuildingEntityData> resolvePlacedEntities(BuildingStructure structure, BlockPos origin, int rotationDegrees) {
        List<BuildingEntityData> placed = new ArrayList<>();
        for (BuildingEntityData entity : structure.entities()) {
            Vec3 rotatedPos = BuildingTransform.rotatePosition(entity.pos(), rotationDegrees);
            BlockPos rotatedBlockPos = BuildingTransform.rotatePosition(entity.blockPos(), rotationDegrees);
            placed.add(new BuildingEntityData(
                    rotatedPos.add(origin.getX(), origin.getY(), origin.getZ()),
                    origin.offset(rotatedBlockPos),
                    entity.copyEntityData()
            ));
        }
        return List.copyOf(placed);
    }

    static List<BuildingBlockData> parseBlocks(CompoundTag rootTag) {
        return decodeBlocks(rootTag, dataVersion(rootTag)).blocks();
    }

    private static ParsedBlocks decodeBlocks(CompoundTag rootTag, int version) {
        List<BuildingBlockData> blocks = new ArrayList<>();
        boolean showsLegacyCarpet = false;
        if (rootTag.get("Schematic") instanceof CompoundTag schematic) {
            return decodeBlocks(schematic, version);
        }
        if (rootTag.get("blocks") instanceof ListTag blockTags && rootTag.get("palette") instanceof ListTag palette) {
            PaletteBlock[] paletteStates = new PaletteBlock[palette.size()];
            for (int i = 0; i < blockTags.size(); i++) {
                CompoundTag blockTag = blockTags.getCompoundOrEmpty(i);
                ListTag posList = blockTag.getListOrEmpty("pos");
                if (posList.size() < 3) {
                    throw new IllegalArgumentException("Invalid position for block " + i);
                }
                int x = posList.getIntOr(0, 0);
                int y = posList.getIntOr(1, 0);
                int z = posList.getIntOr(2, 0);
                int stateIndex = blockTag.getIntOr("state", -1);
                if (stateIndex < 0 || stateIndex >= palette.size()) {
                    throw new IllegalArgumentException("Invalid palette index for block " + i + ": " + stateIndex);
                }
                PaletteBlock paletteBlock = paletteStates[stateIndex];
                if (paletteBlock == null) {
                    paletteBlock = parseState(palette.getCompoundOrEmpty(stateIndex));
                    paletteStates[stateIndex] = paletteBlock;
                }
                BlockPos relative = new BlockPos(x, y, z);
                CompoundTag blockEntityData = blockTag.getCompound("nbt").orElse(null);
                if (paletteBlock.showsLegacyCarpet() && blockEntityData != null) {
                    throw new IllegalArgumentException("Legacy white carpet has unsupported block data at " + relative);
                }
                showsLegacyCarpet |= paletteBlock.showsLegacyCarpet();
                var state = normalizeEmptyBookSlots(paletteBlock.state(), blockEntityData, version);
                blocks.add(new BuildingBlockData(relative, state, relative, blockEntityData));
            }
        }
        return new ParsedBlocks(blocks, showsLegacyCarpet);
    }

    // Some 1.20.1 and 1.21.1 structures retained occupied block states after the books were removed.
    // Only correct a confirmed empty inventory. Inconsistent nonempty slots still fail preflight.
    private static BlockState normalizeEmptyBookSlots(BlockState state, CompoundTag data, int version) {
        if (data == null) return state;
        if (version == 3465 && state.is(Blocks.LECTERN) && "minecraft:lectern".equals(data.getStringOr("id", ""))
                && !data.contains("Book") && !data.contains("book") && !state.getValue(BlockStateProperties.POWERED)) {
            return state.setValue(BlockStateProperties.HAS_BOOK, false);
        }
        if (version == 3955 && state.is(Blocks.CHISELED_BOOKSHELF) && "minecraft:chiseled_bookshelf".equals(data.getStringOr("id", ""))
                && data.get("Items") instanceof ListTag items && items.isEmpty()
                && data.getIntOr("last_interacted_slot", -2) == -1) {
            for (var occupied : ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES) state = state.setValue(occupied, false);
        }
        return state;
    }

    static List<BuildingEntityData> parseEntities(CompoundTag rootTag) {
        if (rootTag.get("Schematic") instanceof CompoundTag schematic) {
            return parseEntities(schematic);
        }
        if (!(rootTag.get("entities") instanceof ListTag entityTags)) {
            return List.of();
        }

        List<BuildingEntityData> entities = new ArrayList<>();
        for (int i = 0; i < entityTags.size(); i++) {
            CompoundTag entityTag = entityTags.getCompoundOrEmpty(i);
            if (!(entityTag.get("pos") instanceof ListTag posTag)
                    || !(entityTag.get("nbt") instanceof CompoundTag entityData)) {
                continue;
            }
            if (posTag.size() < 3) {
                continue;
            }
            String entityId = entityData.getStringOr("id", "");
            if (!"minecraft:item_frame".equals(entityId)
                    && !"minecraft:glow_item_frame".equals(entityId)
                    && !"minecraft:painting".equals(entityId)) {
                continue;
            }
            Vec3 pos = new Vec3(posTag.getDoubleOr(0, 0.0D), posTag.getDoubleOr(1, 0.0D), posTag.getDoubleOr(2, 0.0D));
            BlockPos blockPos = readEntityBlockPos(entityTag, pos);
            entities.add(new BuildingEntityData(pos, blockPos, entityData));
        }
        return List.copyOf(entities);
    }

    private static int entityCount(CompoundTag rootTag) {
        if (rootTag.get("Schematic") instanceof CompoundTag schematic) {
            return entityCount(schematic);
        }
        return rootTag.getListOrEmpty("entities").size();
    }

    private static int dataVersion(CompoundTag rootTag) {
        return rootTag.getInt("DataVersion").orElseGet(() ->
                rootTag.getCompound("Schematic").map(BuildingStructureService::dataVersion).orElse(0));
    }

    private static BlockPos readEntityBlockPos(CompoundTag entityTag, Vec3 pos) {
        if (entityTag.get("blockPos") instanceof ListTag blockPosTag && blockPosTag.size() >= 3) {
            return new BlockPos(blockPosTag.getIntOr(0, 0), blockPosTag.getIntOr(1, 0), blockPosTag.getIntOr(2, 0));
        }
        return BlockPos.containing(pos);
    }

    private static PaletteBlock parseState(CompoundTag stateTag) {
        String name = stateTag.getStringOr("Name", "");
        if (name.isBlank()) {
            throw new IllegalArgumentException("Block palette entry is missing its name");
        }
        name = LEGACY_BLOCK_REMAPS.getOrDefault(name, name);
        Identifier id = Identifier.tryParse(name);
        if (id == null) {
            throw new IllegalArgumentException("Invalid block identifier " + name);
        }
        Block block = BuiltInRegistries.BLOCK.get(id).map(Holder.Reference::value).orElse(null);
        if (block == null) {
            var properties = stateTag.get("Properties");
            if (LEGACY_WHITE_CARPET.equals(id)
                    && (properties == null || properties instanceof CompoundTag compound && compound.isEmpty())) {
                return new PaletteBlock(Blocks.WHITE_CARPET.defaultBlockState(), true);
            }
            throw new IllegalArgumentException("Unregistered block " + name);
        }
        BlockState state = block.defaultBlockState();
        if (stateTag.contains("Properties") && !(stateTag.get("Properties") instanceof CompoundTag)) {
            throw new IllegalArgumentException("Malformed properties for " + name);
        }
        if (stateTag.get("Properties") instanceof CompoundTag properties) {
            for (String key : properties.keySet()) {
                Property<?> property = state.getBlock().getStateDefinition().getProperty(key);
                if (property == null) {
                    throw new IllegalArgumentException("Unknown property " + name + "." + key);
                }
                state = applyProperty(state, property, properties.getStringOr(key, ""));
            }
        }
        return new PaletteBlock(state, false);
    }

    private static <T extends Comparable<T>> BlockState applyProperty(BlockState state, Property<T> property, String value) {
        return property.getValue(value).map(parsed -> state.setValue(property, parsed)).orElseThrow(() ->
                new IllegalArgumentException("Invalid " + state.getBlock() + "." + property.getName() + "=" + value));
    }

    /**
     * 扫描 NBT：红床→住宅，白床→医疗；银行/交易所以 JSON type 为准。
     */
    private static List<BuildingPoiDefinition> scanPoiDefinitions(List<BuildingBlockData> blocks,
                                                                  BuildingCatalog.BuildingType buildingType) {
        BuildingCatalog.BuildingType type = buildingType != null ? buildingType : BuildingCatalog.BuildingType.STANDARD;
        int residentialCount = 0;
        int medicalCount = 0;
        boolean bankBox = false;
        boolean exchangeBox = false;
        boolean globalMarketBox = false;
        for (BuildingBlockData block : blocks) {
            BlockState state = block.state();
            if (state == null) {
                continue;
            }
            Identifier blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (BANK_BOX.equals(blockId)) {
                bankBox = true;
                continue;
            }
            if (EXCHANGE_BOX.equals(blockId)) {
                exchangeBox = true;
                continue;
            }
            if (GLOBAL_MARKET_BOX.equals(blockId)) {
                globalMarketBox = true;
                continue;
            }
            // 只统计床头，避免一张床的头/脚两个方块重复计数
            if (!state.hasProperty(BlockStateProperties.BED_PART) ||
                    state.getValue(BlockStateProperties.BED_PART) != BedPart.HEAD) {
                continue;
            }
            if (state.is(Blocks.RED_BED)) {
                residentialCount++;
            } else if (state.is(Blocks.WHITE_BED) && type != BuildingCatalog.BuildingType.BANK
                    && type != BuildingCatalog.BuildingType.EXCHANGE) {
                medicalCount++;
            }
        }
        List<BuildingPoiDefinition> result = new ArrayList<>();
        if (residentialCount > 0) {
            result.add(new BuildingPoiDefinition("residential", CityPoiType.RESIDENTIAL, residentialCount));
        }
        if (medicalCount > 0) {
            result.add(new BuildingPoiDefinition("medical", CityPoiType.MEDICAL, medicalCount));
        }
        if (type == BuildingCatalog.BuildingType.BANK || (type == BuildingCatalog.BuildingType.STANDARD && bankBox)) {
            result.add(new BuildingPoiDefinition("bank", CityPoiType.BANK, 1));
        }
        if (type == BuildingCatalog.BuildingType.EXCHANGE || (type == BuildingCatalog.BuildingType.STANDARD && exchangeBox)) {
            result.add(new BuildingPoiDefinition("exchange", CityPoiType.EXCHANGE, 1));
        }
        if (type == BuildingCatalog.BuildingType.GLOBAL_MARKET || (type == BuildingCatalog.BuildingType.STANDARD && globalMarketBox)) {
            result.add(new BuildingPoiDefinition("global_market", CityPoiType.GLOBAL_MARKET, 1));
        }
        return List.copyOf(result);
    }

    private static String stripExtension(String fileName) {
        int index = fileName.lastIndexOf('.');
        return index > 0 ? fileName.substring(0, index) : fileName;
    }

    public record PreviewStructure(BuildingStructure structure, boolean showsLegacyCarpet) {}

    private record ParsedBlocks(List<BuildingBlockData> blocks, boolean showsLegacyCarpet) {}
    private record PaletteBlock(BlockState state, boolean showsLegacyCarpet) {}
}
