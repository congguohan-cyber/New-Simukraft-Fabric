package common.cn.nsimu.simukraft.fabric;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Stage one server-side transfer. When input and output share a chest, both see the same provisional slots. */
final class ProductionStock {
    private record Slot(Container container, int index) {
        ItemStack current() { return container.getItem(index); }
    }
    private final Map<Slot, ItemStack> changes = new LinkedHashMap<>();

    boolean take(List<Container> containers, Item item, int amount) {
        return take(containers, new ItemStack(item), amount);
    }

    static int slots(Container container) {
        return container instanceof Inventory ? Inventory.INVENTORY_SIZE : container.getContainerSize();
    }

    boolean take(List<Container> containers, ItemStack plain, int amount) {
        for (var container : containers) {
            for (int i = 0; i < slots(container); i++) {
                var slot = new Slot(container, i);
                var stack = changes.getOrDefault(slot, slot.current());
                if (!ItemStack.isSameItemSameComponents(plain, stack)) continue;
                int count = Math.min(amount, stack.getCount());
                changes.put(slot, stack.copyWithCount(stack.getCount() - count));
                amount -= count;
                if (amount == 0) return true;
            }
        }
        return false;
    }

    int depositSlot(Inventory inventory, int index, List<Container> targets) {
        var source = new Slot(inventory, index);
        var stack = source.current();
        if (stack.isEmpty() || targets.contains(inventory) || !put(targets, stack)) return 0;
        changes.put(source, ItemStack.EMPTY);
        return stack.getCount();
    }

    boolean put(List<Container> containers, ItemStack stack) {
        if (stack.isEmpty()) return true;
        int left = stack.getCount();
        for (int pass = 0; pass < 2; pass++) {
            for (var container : containers) {
                for (int i = 0; i < slots(container); i++) {
                    var slot = new Slot(container, i);
                    var existing = changes.getOrDefault(slot, slot.current());
                    if (pass == 0 ? !ItemStack.isSameItemSameComponents(existing, stack) : !existing.isEmpty()) continue;
                    if (!container.canPlaceItem(i, stack)) continue;
                    int count = Math.min(left, Math.min(container.getMaxStackSize(stack), stack.getMaxStackSize()) - existing.getCount());
                    if (count <= 0) continue;
                    changes.put(slot, stack.copyWithCount(existing.getCount() + count));
                    left -= count;
                    if (left == 0) return true;
                }
            }
        }
        return false;
    }

    void commit() {
        changes.forEach((slot, stack) -> slot.container().setItem(slot.index(), stack));
        changes.keySet().stream().map(Slot::container).distinct().forEach(Container::setChanged);
    }
}
