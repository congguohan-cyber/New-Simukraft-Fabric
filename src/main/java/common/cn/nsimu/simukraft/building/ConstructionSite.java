package common.cn.nsimu.simukraft.building;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;

public record ConstructionSite(UUID id, UUID builderId, BlockPos buildBoxPos, String category, String buildingFile,
                               String structureFile, String displayName, BlockPos origin, int rotationDegrees,
                               boolean replaceWithAir, long priceCents, int totalBlocks, String structureHash) {
    public static final Codec<ConstructionSite> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("Id").forGetter(ConstructionSite::id),
            UUIDUtil.CODEC.fieldOf("Builder").forGetter(ConstructionSite::builderId),
            BlockPos.CODEC.fieldOf("BuildBox").forGetter(ConstructionSite::buildBoxPos),
            Codec.STRING.fieldOf("Category").forGetter(ConstructionSite::category),
            Codec.STRING.fieldOf("Building").forGetter(ConstructionSite::buildingFile),
            Codec.STRING.fieldOf("Structure").forGetter(ConstructionSite::structureFile),
            Codec.STRING.fieldOf("DisplayName").forGetter(ConstructionSite::displayName),
            BlockPos.CODEC.fieldOf("Origin").forGetter(ConstructionSite::origin),
            Codec.intRange(0, 270).fieldOf("Rotation").forGetter(ConstructionSite::rotationDegrees),
            Codec.BOOL.fieldOf("ReplaceAir").forGetter(ConstructionSite::replaceWithAir),
            Codec.LONG.fieldOf("PriceCents").forGetter(ConstructionSite::priceCents),
            Codec.intRange(1, Integer.MAX_VALUE).fieldOf("TotalBlocks").forGetter(ConstructionSite::totalBlocks),
            Codec.STRING.optionalFieldOf("StructureHash", "").forGetter(ConstructionSite::structureHash)
    ).apply(instance, ConstructionSite::new));

    public boolean samePlan(ConstructionSite other) {
        return builderId.equals(other.builderId) && buildBoxPos.equals(other.buildBoxPos)
                && category.equals(other.category) && buildingFile.equals(other.buildingFile)
                && structureFile.equals(other.structureFile) && origin.equals(other.origin)
                && rotationDegrees == other.rotationDegrees && replaceWithAir == other.replaceWithAir
                && priceCents == other.priceCents && totalBlocks == other.totalBlocks && structureHash.equals(other.structureHash);
    }

    public long chargeForEntry(int completed) {
        return cumulativeCharge(completed + 1) - cumulativeCharge(completed);
    }

    private long cumulativeCharge(int entries) {
        return priceCents / totalBlocks * entries + (priceCents % totalBlocks * entries) / totalBlocks;
    }

    public static long priceCents(String amount) {
        var numeric = new StringBuilder();
        for (int index = 0; index < amount.length(); index++) {
            char character = amount.charAt(index);
            if (character >= '0' && character <= '9') {
                numeric.append(character);
            } else if (character == '.' || character == ',') {
                numeric.append('.');
            }
        }
        try {
            return new BigDecimal(numeric.toString()).setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            return 0;
        }
    }
}
