package common.cn.nsimu.simukraft.fabric;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import java.util.ArrayList;
import java.util.List;

final class DrillingProducts {
    private static final int TICKS_PER_MINUTE = 1200;
    static final int FILLER_MIN_PER_MINUTE = 40;
    static final int FILLER_MAX_PER_MINUTE = 100;
    static final float RARE_DROP_CHANCE = 0.05F;
    private DrillingProducts() {}

    static List<ItemStack> extraOutputs(RandomSource random, int drillDepth, int periodTicks) {
        if (random == null) {
            return List.of();
        }
        ArrayList<ItemStack> extras = new ArrayList<>();
        extras.addAll(fillerStacks(random, drillDepth, periodTicks));
        extras.addAll(rareStacks(random));
        return extras;
    }

    /**
     * fillerAmount: 把 40~100/分钟 按本轮周期折算成单次件数。
     */
    static int fillerAmount(RandomSource random, int periodTicks) {
        if (random == null) {
            return 0;
        }
        int perMinute = FILLER_MIN_PER_MINUTE + random.nextInt(FILLER_MAX_PER_MINUTE - FILLER_MIN_PER_MINUTE + 1);
        return Math.max(1, (int) Math.round(perMinute * (Math.max(1, periodTicks) / (double) TICKS_PER_MINUTE)));
    }

    /**
     * fillerItemIds: Y 轴 0 以下出深板岩圆石，0 及以上出泥土。其余填充物各层都有。
     */
    static List<Identifier> fillerItemIds(int drillDepth) {
        ArrayList<Identifier> ids = new ArrayList<>();
        ids.add(vanillaItem("cobblestone"));
        ids.add(vanillaItem("gravel"));
        ids.add(vanillaItem("granite"));
        ids.add(vanillaItem("andesite"));
        ids.add(vanillaItem("diorite"));
        ids.add(vanillaItem("tuff"));
        if (drillDepth < 0) {
            ids.add(vanillaItem("cobbled_deepslate"));
        } else {
            ids.add(vanillaItem("dirt"));
        }
        return List.copyOf(ids);
    }

    private static List<ItemStack> fillerStacks(RandomSource random, int drillDepth, int periodTicks) {
        int total = fillerAmount(random, periodTicks);
        List<Identifier> pool = fillerItemIds(drillDepth);
        if (total <= 0 || pool.isEmpty()) {
            return List.of();
        }
        int typeCount = 1 + random.nextInt(Math.min(4, pool.size()));
        ArrayList<Identifier> chosen = new ArrayList<>(pool);
        for (int index = chosen.size() - 1; index > 0; index--) {
            int swap = random.nextInt(index + 1);
            Identifier current = chosen.get(index);
            chosen.set(index, chosen.get(swap));
            chosen.set(swap, current);
        }
        chosen = new ArrayList<>(chosen.subList(0, typeCount));
        int[] parts = new int[typeCount];
        for (int piece = 0; piece < total; piece++) {
            parts[random.nextInt(typeCount)]++;
        }
        ArrayList<ItemStack> stacks = new ArrayList<>();
        for (int index = 0; index < typeCount; index++) {
            stacks.addAll(stacksOf(itemOf(chosen.get(index)), parts[index]));
        }
        return stacks;
    }

    private static List<ItemStack> rareStacks(RandomSource random) {
        ArrayList<ItemStack> stacks = new ArrayList<>();
        addRare(random, stacks, Items.LAPIS_LAZULI);
        addRare(random, stacks, Items.DIAMOND);
        addRare(random, stacks, Items.RAW_GOLD);
        return stacks;
    }

    private static void addRare(RandomSource random, List<ItemStack> stacks, Item item) {
        if (random.nextFloat() >= RARE_DROP_CHANCE) {
            return;
        }
        stacks.addAll(stacksOf(item, 1 + random.nextInt(3)));
    }

    private static List<ItemStack> stacksOf(Item item, int count) {
        if (item == null || item == Items.AIR || count <= 0) {
            return List.of();
        }
        ArrayList<ItemStack> stacks = new ArrayList<>();
        int remaining = count;
        int maxStack = Math.max(1, item.getDefaultMaxStackSize());
        while (remaining > 0) {
            int piece = Math.min(maxStack, remaining);
            stacks.add(new ItemStack(item, piece));
            remaining -= piece;
        }
        return stacks;
    }

    private static Item itemOf(Identifier id) {
        return BuiltInRegistries.ITEM.get(id).map(holder -> holder.value()).orElse(Items.AIR);
    }

    private static Identifier vanillaItem(String path) {
        return Identifier.withDefaultNamespace(path);
    }

    
}
