package common.cn.nsimu.simukraft.fabric;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Server-thread cash operations. Stage the changed slots before debiting either account. */
final class BankCash {
    private record Coin(Item item, int cents) {}
    private static final List<Coin> COINS = new ArrayList<>();

    private BankCash() {}

    static List<Item> register() {
        register("gold_coin", 100);
        register("silver_coin", 10);
        register("copper_coin", 1);
        return COINS.stream().map(Coin::item).toList();
    }

    private static void register(String name, int cents) {
        var id = Identifier.fromNamespaceAndPath("simukraft", name);
        var item = new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))
                .stacksTo(Item.ABSOLUTE_MAX_STACK_SIZE));
        COINS.add(new Coin(Registry.register(BuiltInRegistries.ITEM, id, item), cents));
    }

    static long count(Inventory inventory) {
        long total = 0;
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            for (var coin : COINS) {
                if (stack.is(coin.item())) total += (long) stack.getCount() * coin.cents();
            }
        }
        return total;
    }

    record Change(long cents, List<Slot> slots) {
        void apply(Inventory inventory) {
            for (var slot : slots) inventory.setItem(slot.index(), slot.result());
            inventory.setChanged();
        }
    }

    private record Slot(int index, ItemStack result) {}

    // As in 2.3.1, a deposit takes whole coins, starting with the largest usable denomination.
    static Change deposit(Inventory inventory, long cents) {
        var slots = new ArrayList<Slot>();
        long remaining = cents;
        for (var coin : COINS) {
            for (int i = 0; i < inventory.getContainerSize() && remaining >= coin.cents(); i++) {
                var stack = inventory.getItem(i);
                if (!stack.is(coin.item())) continue;
                int take = (int) Math.min(remaining / coin.cents(), stack.getCount());
                remaining -= (long) take * coin.cents();
                slots.add(new Slot(i, stack.copyWithCount(stack.getCount() - take)));
            }
        }
        return new Change(cents - remaining, slots);
    }

    // Never let creative inventory insertion silently discard overflow, or drop money on the ground.
    static Change withdraw(Inventory inventory, long cents) {
        var slots = new ArrayList<Slot>();
        var reserved = new boolean[Inventory.INVENTORY_SIZE];
        long remaining = cents;
        for (var coin : COINS) {
            long quantity = remaining / coin.cents();
            remaining %= coin.cents();
            var plain = new ItemStack(coin.item());
            int limit = inventory.getMaxStackSize(plain);
            for (int pass = 0; pass < 2 && quantity > 0; pass++) {
                for (int i = 0; i < reserved.length && quantity > 0; i++) {
                    if (reserved[i]) continue;
                    var stack = inventory.getItem(i);
                    if (pass == 0 ? !ItemStack.isSameItemSameComponents(plain, stack) : !stack.isEmpty()) continue;
                    int add = (int) Math.min(quantity, limit - stack.getCount());
                    if (add <= 0) continue;
                    reserved[i] = true;
                    slots.add(new Slot(i, plain.copyWithCount(stack.getCount() + add)));
                    quantity -= add;
                }
            }
            if (quantity != 0) return null;
        }
        return new Change(cents, slots);
    }
}
