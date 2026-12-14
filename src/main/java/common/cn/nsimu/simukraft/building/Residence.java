package common.cn.nsimu.simukraft.building;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;

public record Residence(UUID constructionId, String name, List<BlockPos> controlBoxes, List<Household> households) {
    public static final Codec<Residence> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            UUIDUtil.CODEC.fieldOf("Construction").forGetter(Residence::constructionId),
            Codec.STRING.fieldOf("Name").forGetter(Residence::name),
            BlockPos.CODEC.listOf().fieldOf("ControlBoxes").forGetter(Residence::controlBoxes),
            Household.CODEC.listOf().fieldOf("Households").forGetter(Residence::households)
    ).apply(instance, Residence::new));

    public Residence {
        controlBoxes = List.copyOf(controlBoxes);
        households = List.copyOf(households);
    }

    public List<BlockPos> beds() {
        return households.stream().flatMap(household -> household.beds().stream()).toList();
    }

    public record Household(String label, List<BlockPos> beds) {
        private static final Codec<Household> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("Label").forGetter(Household::label),
                BlockPos.CODEC.listOf().fieldOf("Beds").forGetter(Household::beds)
        ).apply(instance, Household::new));

        public Household {
            beds = List.copyOf(beds);
        }
    }
}
