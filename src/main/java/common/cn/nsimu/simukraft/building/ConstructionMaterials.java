package common.cn.nsimu.simukraft.building;

import java.util.ArrayList;
import java.util.List;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;

public final class ConstructionMaterials {
    private static final Map<String, Set<String>> ACCEPTED = materialGroups();
    private static final Set<String> PROTECTED = Set.copyOf(MaterialConfigDefaults.ALL_MODE_BLOCK_BLACKLIST);

    private ConstructionMaterials() {}

    public static boolean isProtected(BlockState state) {
        return PROTECTED.contains(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
    }

    public static Set<String> acceptedItems(BlockState state) {
        return ACCEPTED.getOrDefault(BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString(), Set.of());
    }

    public static Supply findSupply(ServerLevel level, BlockPos box, Set<String> accepted,
                                    java.util.function.Predicate<BlockPos> allowed) {
        for (Container container : supplies(level, box, allowed)) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                ItemStack stack = container.getItem(slot);
                if (!stack.isEmpty() && accepted.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) {
                    return new Supply(container, slot);
                }
            }
        }
        return null;
    }

    public static List<Container> supplies(ServerLevel level, BlockPos box,
                                           java.util.function.Predicate<BlockPos> allowed) {
        var supplies = new ArrayList<Container>();
        for (Direction side : Direction.values()) {
            BlockPos pos = box.relative(side);
            if (!allowed.test(pos) || locked(level, pos)) continue;
            Container container = nearbyContainer(level, pos, allowed);
            if (container != null) supplies.add(container);
        }
        return supplies;
    }

    private static boolean locked(ServerLevel level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof net.minecraft.world.level.block.entity.BaseContainerBlockEntity box
                && box.isLocked();
    }

    private static Container nearbyContainer(ServerLevel level, BlockPos pos, java.util.function.Predicate<BlockPos> allowed) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ChestBlock chest) {
            if (state.getValue(ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE) {
                var partner = pos.relative(ChestBlock.getConnectedDirection(state));
                if (!allowed.test(partner) || locked(level,partner)) return null;
            }
            return ChestBlock.getContainer(chest, state, level, pos, true);
        }
        return level.getBlockEntity(pos) instanceof Container container ? container : null;
    }

    private static Map<String, Set<String>> materialGroups() {
        Map<String, Set<String>> result = new HashMap<>();
        for (String id : MaterialConfigDefaults.BASIC_MATERIALS) {
            result.put(id, Set.of(id));
        }
        for (String group : MaterialConfigDefaults.MATERIAL_CATEGORY_GROUPS) {
            String[] parts = group.split("\\|", -1);
            Set<String> members = Set.of(parts[2].split(","));
            Set<String> headers = parts[1].isEmpty() ? Set.of() : Set.of(parts[1].split(","));
            for (String member : members) {
                if (headers.isEmpty()) {
                    result.put(member, members);
                } else {
                    Set<String> accepted = new HashSet<>(headers);
                    accepted.add(member);
                    result.put(member, Set.copyOf(accepted));
                }
            }
            for (String header : headers) {
                result.put(header, headers);
            }
        }
        return Map.copyOf(result);
    }

    public record Supply(Container container, int slot) {
        public ItemStack take() {
            ItemStack taken = container.removeItem(slot, 1);
            container.setChanged();
            return taken;
        }

        public void restore(ItemStack taken) {
            ItemStack remaining = container.getItem(slot);
            if (remaining.isEmpty()) {
                container.setItem(slot, taken);
            } else {
                remaining.grow(taken.getCount());
            }
            container.setChanged();
        }
    }
}
