package common.cn.nsimu.simukraft.building;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;

import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;


public final class BuildingStructureFileLoader {
    private BuildingStructureFileLoader() {
    }

    /**
     * load: 从建筑 zip 包读取结构 NBT，不解压到磁盘。
     */
    public static Optional<LoadedStructure> load(BuildingCatalog.BuildingDefinition definition) {
        if (definition == null) {
            return Optional.empty();
        }
        String fileName = definition.structureFileName();
        StructureFormat format = StructureFormat.fromFileName(fileName);
        try {
            byte[] bytes;
            try (InputStream input = definition.openStructure().orElseThrow()) {
                bytes = input.readAllBytes();
            }
            CompoundTag rootTag = readCompressedOrPlain(bytes);
            ParsedStructureInfo parsedInfo = parseStructureInfo(rootTag, format);
            return Optional.of(new LoadedStructure(definition.packageName() + ":" + fileName, parsedInfo.format(),
                    rootTag, parsedInfo.blockCount(), parsedInfo.size(), sha256(bytes)));
        } catch (Exception exception) {
            BuildingPackageCatalog.LOGGER.error("Simukraft: Failed to load structure file {} from {} with format {}", fileName, definition.packageName(), format, exception);
            return Optional.empty();
        }
    }

    private static CompoundTag readCompressedOrPlain(byte[] bytes) throws IOException {
        try {
            return NbtIo.readCompressed(new ByteArrayInputStream(bytes), NbtAccounter.unlimitedHeap());
        } catch (IOException compressedException) {
            // 建筑包可能存 gzip NBT 或裸 NBT，压缩读取失败后再按普通 NBT 读取。
            try (DataInputStream dataInputStream = new DataInputStream(new ByteArrayInputStream(bytes))) {
                return NbtIo.read(dataInputStream, NbtAccounter.unlimitedHeap());
            }
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private static ParsedStructureInfo parseStructureInfo(CompoundTag rootTag, StructureFormat fallbackFormat) {
        if ((rootTag.get("Schematic") instanceof CompoundTag)) {
            CompoundTag schematicTag = rootTag.getCompoundOrEmpty("Schematic");
            return parseStructureInfo(schematicTag, StructureFormat.SCHEMATIC);
        }

        if (isLitematic(rootTag)) {
            CompoundTag metadataTag = rootTag.getCompoundOrEmpty("Metadata");
            BlockPos size = extractLitematicSize(metadataTag);
            int blockCount = Math.max(0, metadataTag.getIntOr("TotalBlocks", 0));
            return new ParsedStructureInfo(StructureFormat.LITEMATIC, blockCount, size);
        }

        if (isSchematica(rootTag)) {
            BlockPos size = extractClassicSchematicSize(rootTag);
            int blockCount = rootTag.getByteArray("Blocks").orElseThrow().length;
            return new ParsedStructureInfo(StructureFormat.SCHEMATIC, blockCount, size);
        }

        if (isSpongeSchem(rootTag)) {
            BlockPos size = extractClassicSchematicSize(rootTag);
            int blockCount = estimateVolume(size);
            return new ParsedStructureInfo(StructureFormat.SCHEM, blockCount, size);
        }

        if (isVanillaStructure(rootTag)) {
            ListTag blocks = rootTag.getListOrEmpty("blocks");
            BlockPos size = extractStructureBlockBounds(blocks);
            return new ParsedStructureInfo(StructureFormat.NBT, blocks.size(), size);
        }

        return new ParsedStructureInfo(fallbackFormat, 0, BlockPos.ZERO);
    }

    private static boolean isLitematic(CompoundTag rootTag) {
        return (rootTag.get("Metadata") instanceof CompoundTag) && (rootTag.get("Regions") instanceof CompoundTag);
    }

    private static boolean isSchematica(CompoundTag rootTag) {
        return (rootTag.get("Blocks") instanceof ByteArrayTag)
                && hasClassicDimensions(rootTag)
                && (rootTag.get("Materials") instanceof StringTag);
    }

    private static boolean isSpongeSchem(CompoundTag rootTag) {
        return (rootTag.get("Palette") instanceof CompoundTag)
                && (rootTag.get("BlockData") instanceof ByteArrayTag)
                && hasClassicDimensions(rootTag);
    }

    private static boolean isVanillaStructure(CompoundTag rootTag) {
        return (rootTag.get("blocks") instanceof ListTag) && (rootTag.get("palette") instanceof ListTag);
    }

    private static boolean hasClassicDimensions(CompoundTag rootTag) {
        return ((rootTag.get("Width") instanceof ShortTag) || (rootTag.get("Width") instanceof IntTag))
                && ((rootTag.get("Height") instanceof ShortTag) || (rootTag.get("Height") instanceof IntTag))
                && ((rootTag.get("Length") instanceof ShortTag) || (rootTag.get("Length") instanceof IntTag));
    }

    private static BlockPos extractLitematicSize(CompoundTag metadataTag) {
        if ((metadataTag.get("EnclosingSize") instanceof CompoundTag)) {
            CompoundTag sizeTag = metadataTag.getCompoundOrEmpty("EnclosingSize");
            return new BlockPos(sizeTag.getIntOr("x", 0), sizeTag.getIntOr("y", 0), sizeTag.getIntOr("z", 0));
        }
        return BlockPos.ZERO;
    }

    private static BlockPos extractClassicSchematicSize(CompoundTag rootTag) {
        int width = (rootTag.get("Width") instanceof ShortTag) ? rootTag.getShortOr("Width", (short) 0) : rootTag.getIntOr("Width", 0);
        int height = (rootTag.get("Height") instanceof ShortTag) ? rootTag.getShortOr("Height", (short) 0) : rootTag.getIntOr("Height", 0);
        int length = (rootTag.get("Length") instanceof ShortTag) ? rootTag.getShortOr("Length", (short) 0) : rootTag.getIntOr("Length", 0);
        return new BlockPos(width, height, length);
    }

    private static BlockPos extractStructureBlockBounds(ListTag blocks) {
        int maxX = 0;
        int maxY = 0;
        int maxZ = 0;
        for (int i = 0; i < blocks.size(); i++) {
            CompoundTag blockTag = blocks.getCompoundOrEmpty(i);
            if (!(blockTag.get("pos") instanceof ListTag)) {
                continue;
            }
            ListTag posList = blockTag.getListOrEmpty("pos");
            if (posList.size() < 3) {
                continue;
            }
            maxX = Math.max(maxX, posList.getIntOr(0, 0));
            maxY = Math.max(maxY, posList.getIntOr(1, 0));
            maxZ = Math.max(maxZ, posList.getIntOr(2, 0));
        }
        return new BlockPos(maxX + 1, maxY + 1, maxZ + 1);
    }

    private static int estimateVolume(BlockPos size) {
        return Math.max(0, size.getX()) * Math.max(0, size.getY()) * Math.max(0, size.getZ());
    }

    public enum StructureFormat {
        NBT,
        SCHEM,
        SCHEMATIC,
        LITEMATIC,
        UNKNOWN;

        public static StructureFormat fromFileName(String fileName) {
            String lowerName = fileName.toLowerCase(Locale.ROOT);
            if (lowerName.endsWith(".litematic")) {
                return LITEMATIC;
            }
            if (lowerName.endsWith(".schematic")) {
                return SCHEMATIC;
            }
            if (lowerName.endsWith(".schem")) {
                return SCHEM;
            }
            if (lowerName.endsWith(".nbt")) {
                return NBT;
            }
            return UNKNOWN;
        }
    }

    private record ParsedStructureInfo(StructureFormat format, int blockCount, BlockPos size) {
    }

    public record LoadedStructure(String source, StructureFormat format, CompoundTag rootTag, int blockCount,
                                  BlockPos size, String sha256) {
    }
}
