package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingStructureService;
import common.cn.nsimu.simukraft.building.ConstructionMaterials;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ConstructionJob;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;

/** Read-only snapshot. Allocate interchangeable items in the same order as the builder. */
final class ConstructionStock {
    private ConstructionStock() {}

    record Row(String item, int required, int nearby, int missing, boolean current) {}
    record Report(List<Row> rows, boolean unloaded) {}

    private static final class Demand {
        final String item;
        final boolean current;
        int required;
        int allocated;

        Demand(String item, boolean current) {
            this.item = item;
            this.current = current;
        }
    }

    static Report inspect(ServerLevel level, CityData city, ConstructionJob job) {
        var site = job.site();
        var structure = BuildingStructureService.loadStructure(site.category(), site.buildingFile()).orElse(null);
        if (structure == null || !structure.structureFileName().equals(site.structureFile())
                || !structure.sha256().equals(site.structureHash()) || structure.blockCount() != site.totalBlocks()) {
            return null;
        }
        var box = site.buildBoxPos();
        var stock = new LinkedHashMap<String, Integer>();
        var available = new ArrayList<net.minecraft.world.item.ItemStack>();
        for (var container : ConstructionMaterials.supplies(level, box,
                pos -> DistrictPanel.sameStockArea(level, city, box, pos))) {
            for (int slot = 0; slot < container.getContainerSize(); slot++) {
                var stack = container.getItem(slot);
                if (stack.isEmpty()) continue;
                stock.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Integer::sum);
                available.add(stack.copy());
            }
        }
        var demands = new LinkedHashMap<Set<String>, Demand>();
        var blocks = BuildingStructureService.resolvePlacedBlocks(structure, site.origin(), site.rotationDegrees())
                .stream().sorted(ConstructionWork.BUILD_ORDER).toList();
        boolean unloaded = false;
        for (int i = job.entries(); i < blocks.size(); i++) {
            var block = blocks.get(i);
            var accepted = ConstructionMaterials.acceptedItems(block.state());
            if (accepted.isEmpty()) continue;
            if (!level.hasChunkAt(block.relativePos())) unloaded = true;
            else if (level.getBlockState(block.relativePos()) == block.state()) continue;
            var demand = demands.get(accepted);
            if (demand == null) {
                var preferred = BuiltInRegistries.ITEM.getKey(block.state().getBlock().asItem()).toString();
                demand = new Demand(accepted.contains(preferred) ? preferred : java.util.Collections.min(accepted),
                        i == job.entries());
                demands.put(accepted, demand);
            }
            demand.required++;
            for (var stack : available) {
                if (!stack.isEmpty() && accepted.contains(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString())) {
                    demand.allocated++;
                    stack.shrink(1);
                    break;
                }
            }
        }
        var rows = new ArrayList<Row>();
        demands.forEach((accepted, demand) -> {
            int nearby = accepted.stream().mapToInt(id -> stock.getOrDefault(id, 0)).sum();
            rows.add(new Row(demand.item, demand.required, nearby, demand.required - demand.allocated, demand.current));
        });
        return new Report(List.copyOf(rows), unloaded);
    }
}
