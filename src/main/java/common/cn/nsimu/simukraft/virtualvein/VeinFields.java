package common.cn.nsimu.simukraft.virtualvein;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;

/** World-owned snapshots keep both drills and surveys on the same remaining reserve. */
public final class VeinFields {
    private final Map<VirtualVeinFieldKey, VirtualVeinFieldProfile> profiles = new LinkedHashMap<>();

    public VirtualVeinFieldProfile get(VirtualVeinFieldKey key) { return profiles.get(key); }
    public void put(VirtualVeinFieldProfile profile) { profiles.put(profile.key(), profile); }

    public static VirtualVeinFieldProfile consume(VirtualVeinFieldProfile field, List<VirtualVeinSlot> active, int[] amounts) {
        var slots = new ArrayList<>(field.slots());
        for (int i = 0; i < active.size(); i++) {
            var slot = active.get(i);
            int left = slot.remainingReserve() - amounts[i];
            slots.set(slots.indexOf(slot), new VirtualVeinSlot(slot.veinId(), slot.displayName(), slot.productId(),
                    slot.minY(), slot.maxY(), slot.amount(), slot.periodTicks(), slot.initialReserve(), left,
                    left > 0 ? VirtualVeinSlotState.ACTIVE : VirtualVeinSlotState.DEPLETED));
        }
        return new VirtualVeinFieldProfile(field.dimensionId(), field.key(), field.centerBiomeId(), field.createdGameTime(), slots);
    }

    public ListTag save() {
        var all = new ListTag();
        for (var field : profiles.values()) {
            var key = field.key();
            var tag = new CompoundTag();
            tag.putInt("CellX", key.cellX());
            tag.putInt("CellZ", key.cellZ());
            tag.putInt("X", key.centerX());
            tag.putInt("Z", key.centerZ());
            tag.putString("Biome", key.biomeId());
            tag.putLong("Created", field.createdGameTime());
            var slots = new ListTag();
            for (var slot : field.slots()) {
                var row = new CompoundTag();
                row.putString("Id", slot.veinId());
                row.putString("Name", slot.displayName());
                row.putString("Product", slot.productId().toString());
                row.putInt("Min", slot.minY());
                row.putInt("Max", slot.maxY());
                row.putInt("Amount", slot.amount());
                row.putInt("Period", slot.periodTicks());
                row.putInt("Initial", slot.initialReserve());
                row.putInt("Remaining", slot.remainingReserve());
                slots.add(row);
            }
            tag.put("Slots", slots);
            all.add(tag);
        }
        return all;
    }

    public void load(ListTag entries) {
        for (var entry : entries) {
            if (!(entry instanceof CompoundTag tag)) continue;
            String biome = tag.getStringOr("Biome", "");
            if (biome.isBlank()) continue;
            var key = new VirtualVeinFieldKey(tag.getIntOr("CellX", 0), tag.getIntOr("CellZ", 0),
                    tag.getIntOr("X", 0), tag.getIntOr("Z", 0), biome);
            var slots = new ArrayList<VirtualVeinSlot>();
            for (var child : tag.getListOrEmpty("Slots")) {
                if (!(child instanceof CompoundTag row) || slots.size() == 2) continue;
                int left = row.getIntOr("Remaining", 0);
                var id = Identifier.tryParse(row.getStringOr("Product", ""));
                if (id == null) continue;
                try {
                    slots.add(new VirtualVeinSlot(row.getStringOr("Id", ""), row.getStringOr("Name", ""), id,
                            row.getIntOr("Min", 0), row.getIntOr("Max", 0), row.getIntOr("Amount", 0),
                            row.getIntOr("Period", 0), row.getIntOr("Initial", 0), left,
                            left > 0 ? VirtualVeinSlotState.ACTIVE : VirtualVeinSlotState.DEPLETED));
                } catch (IllegalArgumentException invalid) {
                    // Keep the field recorded so damaged data cannot regenerate a fresh reserve.
                }
            }
            put(new VirtualVeinFieldProfile("minecraft:overworld", key, biome, tag.getLongOr("Created", 0), slots));
        }
    }
}
