package common.cn.nsimu.simukraft.fabric;

import com.mojang.serialization.Dynamic;
import java.util.Set;
import net.minecraft.SharedConstants;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.TagValueOutput;

final class ConstructionContainerData {
    private static final Set<String> CONTAINER_FIELDS = Set.of("Items", "CustomName");
    private static final Set<String> ITEM_FIELDS = Set.of("Slot", "id", "count", "components");

    private ConstructionContainerData() {}

    static CompoundTag prepare(ServerLevel level, String id, CompoundTag data, int size, int dataVersion) {
        var inventory = read(level, id, data, size, dataVersion);
        return inventory == null ? null : save(level, inventory);
    }

    static CompoundTag prepareBookshelf(ServerLevel level, CompoundTag data, int dataVersion, BlockState state) {
        if (data.contains("CustomName")) return null;
        int lastSlot = data.contains("last_interacted_slot") ? data.getIntOr("last_interacted_slot", -2) : -1;
        var properties = ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES;
        if (lastSlot < -1 || lastSlot >= properties.size()) return null;
        var contents = data.copy();
        contents.remove("last_interacted_slot");
        var inventory = read(level, "minecraft:chiseled_bookshelf", contents, properties.size(), dataVersion);
        if (inventory == null) return null;
        for (int slot = 0; slot < properties.size(); slot++) {
            var stack = inventory.slots().get(slot);
            if (state.getValue(properties.get(slot)) != !stack.isEmpty()
                    || !stack.isEmpty() && (!stack.is(ItemTags.BOOKSHELF_BOOKS) || stack.getCount() != 1)) return null;
        }
        var normalized = save(level, inventory);
        normalized.putInt("last_interacted_slot", lastSlot);
        return normalized;
    }

    static CompoundTag prepareIdleFurnace(ServerLevel level, String id, CompoundTag data, int dataVersion,
                                         BlockState state, int size) {
        if (state.getValue(BlockStateProperties.LIT)) return null;
        var contents = data.copy();
        if (removeTimer(contents, "BurnTime", "lit_time_remaining") != 0
                || removeTimer(contents, "CookTime", "cooking_time_spent") != 0) return null;
        int cookingTotal = removeTimer(contents, "CookTimeTotal", "cooking_total_time");
        int litTotal = removeTimer(contents, "lit_total_time");
        if (cookingTotal < 0 || litTotal < 0) return null;
        if (contents.contains("RecipesUsed")
                && !(contents.remove("RecipesUsed") instanceof CompoundTag recipes && recipes.isEmpty())) return null;
        var normalized = prepare(level, id, contents, size, dataVersion);
        if (normalized == null) return null;
        normalized.putShort("cooking_total_time", (short) cookingTotal);
        normalized.putShort("lit_total_time", (short) litTotal);
        return normalized;
    }

    private static int removeTimer(CompoundTag data, String legacy, String current) {
        if (data.contains(legacy) && data.contains(current)) return -1;
        return removeTimer(data, data.contains(legacy) ? legacy : current);
    }

    private static int removeTimer(CompoundTag data, String key) {
        if (!data.contains(key)) return 0;
        int ticks = data.getIntOr(key, -1);
        data.remove(key);
        return ticks >= 0 && ticks <= Short.MAX_VALUE ? ticks : -1;
    }

    private static Inventory read(ServerLevel level, String id, CompoundTag data, int size, int dataVersion) {
        if (!CONTAINER_FIELDS.containsAll(data.keySet())
                || data.contains("Items") && data.getList("Items").isEmpty()) return null;
        var upgraded = upgrade(id, data, dataVersion);
        if (upgraded == null || !id.equals(upgraded.getStringOr("id", ""))) return null;
        var items = upgraded.getListOrEmpty("Items");
        if (items.size() != data.getListOrEmpty("Items").size() || items.size() > size) return null;

        var slots = NonNullList.withSize(size, ItemStack.EMPTY);
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (var item : items) {
            if (!(item instanceof CompoundTag tag) || !ITEM_FIELDS.containsAll(tag.keySet())) return null;
            var entry = ItemStackWithSlot.CODEC.parse(ops, tag).result().orElse(null);
            if (entry == null || !entry.isValidInContainer(size) || entry.stack().isEmpty()
                    || !slots.get(entry.slot()).isEmpty()) return null;
            slots.set(entry.slot(), entry.stack());
        }

        Component name = null;
        if (data.contains("CustomName")) {
            var tag = upgraded.get("CustomName");
            if (tag == null) return null;
            name = ComponentSerialization.CODEC.parse(ops, tag).result().orElse(null);
            if (name == null) return null;
        }
        return new Inventory(slots, name);
    }

    private static CompoundTag save(ServerLevel level, Inventory inventory) {
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        ContainerHelper.saveAllItems(output, inventory.slots());
        output.storeNullable("CustomName", ComponentSerialization.CODEC, inventory.name());
        return output.buildResult();
    }

    static CompoundTag upgrade(String id, CompoundTag data, int dataVersion) {
        var source = data.copy();
        source.putString("id", id);
        int current = SharedConstants.getCurrentVersion().dataVersion().version();
        if (dataVersion > current) return null;
        if (dataVersion <= 0 || dataVersion == current) return source;
        var upgraded = DataFixers.getDataFixer().update(References.BLOCK_ENTITY, new Dynamic<>(NbtOps.INSTANCE, source),
                dataVersion, current).getValue();
        return upgraded instanceof CompoundTag compound ? compound : null;
    }

    private record Inventory(NonNullList<ItemStack> slots, Component name) {}
}
