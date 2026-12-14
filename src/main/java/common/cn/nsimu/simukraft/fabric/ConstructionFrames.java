package common.cn.nsimu.simukraft.fabric;

import java.util.function.Function;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.entity.decoration.GlowItemFrame;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

final class ConstructionFrames {
    private ConstructionFrames() {}

    static Function<BlockPos, HangingEntity> factory(ServerLevel level, CompoundTag original, Rotation rotation,
                                                     int dataVersion) {
        var data = upgrade(original, dataVersion);
        var id = original.getStringOr("id", "");
        if (!id.equals(data.getStringOr("id", ""))) return null;
        int facing = data.getIntOr("Facing", Direction.DOWN.get3DDataValue());
        if (facing < 0 || facing >= Direction.values().length) return null;
        var direction = rotation.rotate(Direction.from3DDataValue(facing));
        boolean glowing = "minecraft:glow_item_frame".equals(id);
        return anchor -> load(level, data, anchor, direction, glowing);
    }

    private static CompoundTag upgrade(CompoundTag data, int dataVersion) {
        if (dataVersion <= 0 || dataVersion >= SharedConstants.getCurrentVersion().dataVersion().version()) {
            return data;
        }
        // The vanilla entity fixer also upgrades the framed item's nested components.
        var entities = new ListTag();
        entities.add(data.copy());
        var chunk = new CompoundTag();
        chunk.put("Entities", entities);
        return DataFixTypes.ENTITY_CHUNK.updateToCurrentVersion(DataFixers.getDataFixer(), chunk, dataVersion)
                .getListOrEmpty("Entities").getCompoundOrEmpty(0);
    }

    private static ItemFrame load(ServerLevel level, CompoundTag data, BlockPos anchor, Direction direction,
                                  boolean glowing) {
        var frame = glowing ? new GlowItemFrame(level, anchor, direction) : new ItemFrame(level, anchor, direction);
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        frame.saveWithoutId(output);
        var placement = output.buildResult();
        var placed = data.copy();
        placed.put("Pos", placement.get("Pos"));
        placed.put("block_pos", placement.get("block_pos"));
        placed.putByte("Facing", (byte) direction.get3DDataValue());
        placed.remove("UUID");
        frame.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), placed));
        return placed.contains("Item") && frame.getItem().isEmpty() ? null : frame;
    }
}
