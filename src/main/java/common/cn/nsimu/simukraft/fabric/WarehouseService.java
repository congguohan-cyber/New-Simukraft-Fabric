package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.FinanceTransactionData;
import common.cn.nsimu.simukraft.city.LogisticsNode;
import common.cn.nsimu.simukraft.city.LogisticsNode.Route;
import common.cn.nsimu.simukraft.farmland.FarmCrop;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

final class WarehouseService {
    record Entry(ItemStack stack, int count) {}
    private record Job(CityData city, LogisticsNode node, Route route) {}
    private WarehouseService() {}

    static boolean bind(ServerLevel level, CityData city, LogisticsNode node, String input) {
        var points = new LinkedHashSet<BlockPos>();
        if (input.isBlank()) {
            for (var side : Direction.values()) points.add(node.box().relative(side));
        } else {
            var values = input.trim().split("[,，\\s]+");
            if (values.length != 6) return false;
            var a = parsePoint(values, 0);
            var b = parsePoint(values, 3);
            if (a == null || b == null || !ProductionWork.accessible(level, city, a)
                    || !ProductionWork.accessible(level, city, b) || level.isOutsideBuildHeight(a) || level.isOutsideBuildHeight(b)) return false;
            long x = Math.abs((long) a.getX() - b.getX()) + 1;
            long y = Math.abs((long) a.getY() - b.getY()) + 1;
            long z = Math.abs((long) a.getZ() - b.getZ()) + 1;
            if (x > 65536 || y > 65536 / x || z > 65536 / (x * y)) return false;
            for (var p : BlockPos.betweenClosed(a, b)) {
                if (!level.hasChunkAt(p)) return false;
                if (level.getBlockEntity(p) != null) points.add(p.immutable());
            }
        }
        points.removeIf(p -> ProductionWork.storage(level, city, p) == null);
        return node.bind(points);
    }

    private static BlockPos parsePoint(String[] parts, int i) {
        try {
            return new BlockPos(Integer.parseInt(parts[i]), Integer.parseInt(parts[i+1]), Integer.parseInt(parts[i+2]));
        } catch (NumberFormatException invalid) {
            return null;
        }
    }

    static boolean connect(ServerLevel level, CityData city, LogisticsNode node, boolean outbound, String line) {
        String[] parts = line.trim().split("[,，\\s]+");
        if (parts.length != 6 || !node.warehouse()) return false;
        var target = parsePoint(parts, 0);
        if (target == null || !ProductionWork.accessible(level, city, target)) return false;
        String filter = parts[3];
        if (!filter.equals("*") && !filter.equals("@")) {
            var id = Identifier.tryParse(filter);
            if (id == null || BuiltInRegistries.ITEM.get(id).isEmpty()) return false;
            filter = id.toString();
        }
        try {
            var route = new Route(target, outbound, filter, Integer.parseInt(parts[4]), Integer.parseInt(parts[5]), true);
            var source = node.containers();
            var targets = ports(level, city, route);
            return !source.isEmpty() && !targets.isEmpty() && targets.stream().noneMatch(source::contains)
                    && (!filter.equals("@") || city.production(target) != null) && node.add(route);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    static List<Container> storage(ServerLevel level, CityData city, List<BlockPos> points) {
        List<Container> result = new ArrayList<>();
        for (var pos : points) {
            var container = ProductionWork.storage(level, city, pos);
            if (container != null && !result.contains(container)) result.add(container);
        }
        return result;
    }

    static List<Entry> inventory(List<Container> sources) {
        var entries = new ArrayList<Entry>();
        for (var source : sources) for (int i = 0; i < ProductionStock.slots(source); i++) {
            var stack = source.getItem(i);
            if (stack.isEmpty()) continue;
            int index = 0;
            while (index < entries.size() && !ItemStack.isSameItemSameComponents(entries.get(index).stack(), stack)) index++;
            if (index == entries.size()) entries.add(new Entry(stack.copyWithCount(1), stack.getCount()));
            else {
                var old = entries.get(index);
                entries.set(index, new Entry(old.stack(), old.count() + stack.getCount()));
            }
        }
        return List.copyOf(entries);
    }

    static int move(List<Container> from, List<Container> to, ItemStack example, int maximum, CityData city, double fee) {
        if (maximum <= 0 || example.isEmpty() || from.stream().anyMatch(to::contains)) return 0;
        int amount = Math.min(example.getMaxStackSize(), maximum);
        int available = count(from, stack -> ItemStack.isSameItemSameComponents(stack, example));
        int space = 0;
        for (var target : to) for (int slot = 0; slot < ProductionStock.slots(target); slot++) {
            var existing = target.getItem(slot);
            if (!existing.isEmpty() && !ItemStack.isSameItemSameComponents(existing, example)) continue;
            if (!target.canPlaceItem(slot, example)) continue;
            space += Math.max(0, Math.min(target.getMaxStackSize(example), example.getMaxStackSize()) - existing.getCount());
        }
        amount = Math.min(amount, Math.min(available, space));
        if (amount <= 0) return 0;
        var change = new ProductionStock();
        if (!change.take(from, example, amount) || !change.put(to, example.copyWithCount(amount))) return 0;
        if (fee > 0) {
            if (!city.withdrawFunds(fee)) return 0;
            city.addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), null, "", fee, city.funds(),
                    FinanceTransactionData.Type.EXPENSE, "logistics_transfer"), 200);
        }
        change.commit();
        return amount;
    }

    static void tick(ServerLevel level) {
        if (level.getGameTime() % 100 != 0) return;
        var ledger = CityLedger.get(level);
        var jobs = new ArrayList<Job>();
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            for (var node : city.logisticsNodes()) {
                if (!node.warehouse() || node.worker() == null) continue;
                for (var route : node.routes()) if (route.enabled()) jobs.add(new Job(city, node, route));
            }
        }
        int size = jobs.size();
        if (size == 0) return;
        int start = Math.floorMod(level.getGameTime() / 100 * 32, size);
        for (int i = 0; i < Math.min(32, size); i++) {
            var job = jobs.get((start + i) % size);
            transfer(level, job.city(), job.node(), job.route());
        }
    }

    private static List<BlockPos> ports(ServerLevel level, CityData city, Route route) {
        var target = route.target();
        if (!ProductionWork.accessible(level, city, target)) return List.of();
        var state = level.getBlockState(target);
        var node = city.logistics(target);
        if (node != null && !node.warehouse() && ServiceBoxBlock.isClient(state)) return node.containers();
        var site = city.production(target);
        var office = city.office(target);
        if (office != null && OfficeService.present(level, city, office)) {
            if (office.kind() == common.cn.nsimu.simukraft.city.ServiceOffice.Kind.MARKET
                    || office.kind() == common.cn.nsimu.simukraft.city.ServiceOffice.Kind.SHOP) return office.containers();
            if (office.kind() == common.cn.nsimu.simukraft.city.ServiceOffice.Kind.DRILL) return Drilling.ports(office, route.outbound());
        }
        if (site == null) return List.of();
        if (site.farm() && ServiceBoxBlock.isFarm(state)) {
            var result = new ArrayList<BlockPos>();
            for (var side : Direction.values()) {
                var point = target.relative(side);
                if (ProductionWork.storage(level, city, point) != null) result.add(point);
            }
            return result;
        }
        var plan = IndustryCatalog.find(site.structure());
        if (plan == null || !ServiceBoxBlock.isIndustry(state)) return List.of();
        var points = route.outbound() ? plan.inputs() : plan.outputs();
        return points.stream().map(p -> IndustryCatalog.placed(site, p)).toList();
    }

    private static Predicate<ItemStack> matcher(CityData city, Route route) {
        if (route.filter().equals("*")) return stack -> true;
        if (!route.filter().equals("@")) return stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(route.filter());
        var site = city.production(route.target());
        if (site == null) return stack -> false;
        if (site.farm()) {
            var crop = FarmCrop.fromId(site.recipe());
            if (crop == null) return stack -> false;
            if (route.outbound()) return stack -> stack.is(crop.seed());
            return stack -> stack.is(switch (crop) {
                case WHEAT -> net.minecraft.world.item.Items.WHEAT;
                case BEETROOTS -> net.minecraft.world.item.Items.BEETROOT;
                case MELON -> net.minecraft.world.item.Items.MELON_SLICE;
                case PUMPKIN -> net.minecraft.world.item.Items.PUMPKIN;
                default -> crop.seed();
            });
        }
        var plan = IndustryCatalog.find(site.structure());
        var recipe = plan == null ? null : plan.recipe(site.recipe());
        if (recipe == null) return stack -> false;
        if (recipe.operation() == IndustryCatalog.Operation.LOGGING) {
            return route.outbound() ? LumberWork::sapling : stack -> stack.is(net.minecraft.tags.ItemTags.LOGS)
                    || stack.is(net.minecraft.world.item.Items.STICK);
        }
        if (recipe.operation() == IndustryCatalog.Operation.CLAY && route.outbound()) {
            var water = ClayWork.water();
            return stack -> stack.is(net.minecraft.world.item.Items.DIRT) || ItemStack.isSameItemSameComponents(water, stack);
        }
        return route.outbound() ? stack -> recipe.materials().stream().anyMatch(m -> stack.is(m.item()))
                : stack -> recipe.products().stream().anyMatch(p -> stack.is(p.item()));
    }

    private static int count(List<Container> stores, Predicate<ItemStack> matches) {
        int total = 0;
        for (var store : stores) for (int slot = 0; slot < ProductionStock.slots(store); slot++) {
            var item = store.getItem(slot);
            if (!item.isEmpty() && matches.test(item)) total += item.getCount();
        }
        return total;
    }

    static double fee(BlockPos from, BlockPos to) {
        double extra = Math.max(0, Math.sqrt(from.distSqr(to)) - 256);
        return (2 + Math.ceil(extra / 64)) / 100.0;
    }

    static int transfer(ServerLevel level, CityData city, LogisticsNode node, Route route) {
        if (!route.enabled() || !node.routes().contains(route) || city.logistics(node.box()) != node
                || !city.onDuty(node.worker()) || !ProductionWork.accessible(level, city, node.box())
                || !ServiceBoxBlock.isServer(level.getBlockState(node.box()))) return 0;
        var home = node.containers();
        var away = ports(level, city, route);
        if (away.isEmpty() || home.isEmpty() || away.stream().anyMatch(home::contains)) return 0;
        var origin = route.outbound() ? home : away;
        var destination = route.outbound() ? away : home;
        var from = storage(level, city, origin);
        var to = storage(level, city, destination);
        if (from.size() != origin.size() || to.size() != destination.size()) return 0;
        var filter = matcher(city, route);
        int surplus = count(from, filter) - route.reserve();
        int remaining = route.limit() == 0 ? Integer.MAX_VALUE : route.limit() - count(to, filter);
        if (surplus <= 0 || remaining <= 0) return 0;
        for (var store : from) for (int slot = 0; slot < store.getContainerSize(); slot++) {
            var stack = store.getItem(slot);
            if (stack.isEmpty() || !filter.test(stack)) continue;
            for (int i = 0; i < to.size(); i++) {
                int moved = move(from, List.of(to.get(i)), stack, Math.min(surplus, remaining), city, fee(node.box(), destination.get(i)));
                if (moved > 0) {
                    CityLedger.get(level).setDirty();
                    CityStory.DELIVERY.grantToMembers(level, city);
                    return moved;
                }
            }
        }
        return 0;
    }
}
