package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingTransform;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ProductionSite;
import common.cn.nsimu.simukraft.fabric.IndustryCatalog.Forest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.Container;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** Only search state is transient. Cutting, replanting and delivery commit together on the server thread. */
final class LumberWork {
    private static final Map<ProductionSite, Search> SEARCHES = new WeakHashMap<>();
    private static final class Search {
        int index;
        BlockPos target;
        int travel;
        long resume;
    }
    private record Tree(Set<BlockPos> logs, Set<BlockPos> roots, Set<BlockPos> leaves) {}
    private LumberWork() {}

    static boolean inArea(Forest forest, BlockPos local) {
        int x = local.getX(), z = local.getZ(), w = forest.size().getX(), d = forest.size().getZ();
        return local.getY() >= forest.minY() && local.getY() <= forest.maxY()
                && x >= -forest.radius() && x < w + forest.radius() && z >= -forest.radius() && z < d + forest.radius()
                && (x < 0 || x >= w || z < 0 || z >= d);
    }

    private static boolean allowed(ServerLevel level, CityData city, ProductionSite site, Forest forest, BlockPos pos) {
        return inArea(forest, BuildingTransform.inverseRotatePosition(pos.subtract(site.origin()), site.rotation()))
                && !level.isOutsideBuildHeight(pos) && ProductionWork.accessible(level, city, pos);
    }

    private static boolean naturalLog(BlockState state) {
        if (!state.is(BlockTags.LOGS) || state.hasBlockEntity()) return false;
        var path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
        return path.endsWith("_log") && !path.startsWith("stripped_");
    }

    private static Tree tree(ServerLevel level, CityData city, ProductionSite site, Forest forest, BlockPos root) {
        if (!allowed(level, city, site, forest, root) || !naturalLog(level.getBlockState(root))
                || !level.getBlockState(root.below()).is(BlockTags.DIRT)) return null;
        var logs = new LinkedHashSet<BlockPos>();
        var trunk = level.getBlockState(root).getBlock();
        if (level.getBlockState(root).getValueOrElse(BlockStateProperties.AXIS, Direction.Axis.Y) != Direction.Axis.Y)
            return null;
        var roots = new LinkedHashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        queue.add(root);
        logs.add(root);
        while (!queue.isEmpty()) {
            var log = queue.remove();
            if (level.getBlockState(log.below()).is(BlockTags.DIRT)) roots.add(log);
            for (var near : BlockPos.betweenClosed(log.offset(-1,-1,-1), log.offset(1,1,1))) {
                if (logs.contains(near)) continue;
                if (!level.hasChunkAt(near)) return null;
                var state = level.getBlockState(near);
                if (!state.is(BlockTags.LOGS)) continue;
                // Reject partial trees, stripped timbers, builds crossing an ownership boundary and oversized clusters.
                if (!state.is(trunk) || !naturalLog(state)
                        || state.getValueOrElse(BlockStateProperties.AXIS, Direction.Axis.Y) != Direction.Axis.Y
                        || !allowed(level, city, site, forest, near) || logs.size() >= forest.maxBlocks()) return null;
                logs.add(near.immutable());
                queue.add(near.immutable());
            }
        }
        if (logs.size() < 2) return null;
        // Only a connected canopy counts. Leaves across an air gap must not turn a post into a tree.
        var leaves = new LinkedHashSet<BlockPos>();
        queue.addAll(logs);
        for (int radius = 1; radius <= 3 && !queue.isEmpty(); radius++) {
            int layer = queue.size();
            for (int i = 0; i < layer; i++) {
                var center = queue.remove();
                for (var direction : Direction.values()) {
                    if (leaves.size() + logs.size() >= forest.maxBlocks()) break;
                    var p = center.relative(direction);
                    if (leaves.contains(p) || logs.contains(p) || !level.hasChunkAt(p)) continue;
                    var state = level.getBlockState(p);
                    if (state.is(BlockTags.LEAVES) && !state.getValueOrElse(BlockStateProperties.PERSISTENT, true)
                            && !state.hasBlockEntity() && state.getFluidState().isEmpty() && allowed(level, city, site, forest, p)) {
                        leaves.add(p);
                        queue.add(p);
                    }
                }
            }
        }
        if (leaves.size() < forest.minLeaves()) return null;
        return new Tree(logs, roots, leaves);
    }

    private static String scan(ServerLevel level, CityData city, ProductionSite site, Forest forest, Search search) {
        int width = forest.size().getX() + 2 * forest.radius();
        int count = width * (forest.size().getZ() + 2 * forest.radius());
        for (int i = 0; i < forest.columns(); i++) {
            if (search.index == count) {
                search.index = 0;
                search.resume = level.getGameTime() + 100;
                return "no_trees";
            }
            int index = search.index++;
            var point = new BlockPos(index % width - forest.radius(), forest.minY(), index / width - forest.radius());
            if (!inArea(forest, point)) continue;
            var column = IndustryCatalog.placed(site, point);
            if (!ProductionWork.accessible(level, city, column)) continue;
            for (int y = 0; y <= forest.maxY() - forest.minY(); y++) {
                var root = column.above(y);
                if (!naturalLog(level.getBlockState(root)) || !level.getBlockState(root.below()).is(BlockTags.DIRT)) continue;
                // Bound connected-component searches even inside a dense forest.
                if (tree(level, city, site, forest, root) != null) {
                    search.target = root;
                    search.travel = 0;
                }
                return "scanning";
            }
        }
        return "scanning";
    }

    static boolean sapling(ItemStack stack) {
        return stack.is(ItemTags.SAPLINGS) && stack.getItem() instanceof BlockItem;
    }

    static String work(ServerLevel level, CityData city, ProductionSite site, CitizenEntity worker,
                       IndustryCatalog.Plan plan, IndustryCatalog.Recipe recipe, List<Container> input, List<Container> output) {
        var search = SEARCHES.computeIfAbsent(site, ignored -> new Search());
        int cut = recipe.steps().getFirst().end();
        if (site.progress() >= cut) {
            var store = IndustryCatalog.placed(site, plan.outputs().getFirst());
            if (!ProductionWork.near(worker, store)) return "route";
            if (site.progress() + 10 < recipe.duration()) {
                site.progress(site.progress() + 10);
                return "work";
            }
            site.progress(0);
            return "done";
        }
        if (search.target == null) {
            site.progress(0);
            if (level.getGameTime() < search.resume) return "no_trees";
            return scan(level, city, site, plan.forest(), search);
        }
        var target = search.target;
        if (!allowed(level, city, site, plan.forest(), target) || !naturalLog(level.getBlockState(target))
                || search.travel > 1200) {
            search.target = null;
            site.progress(0);
            return "scanning";
        }
        if (!ProductionWork.near(worker, target, 2.2)) {
            search.travel += 10;
            return "route";
        }
        if (site.progress() + 10 < cut) {
            site.progress(site.progress() + 10);
            return "work";
        }
        var tree = tree(level, city, site, plan.forest(), target);
        var protectedCells = tree == null ? null : BuildingCare.reserved(city, null);
        if (protectedCells == null || tree.logs().stream().anyMatch(protectedCells::contains)) {
            search.target = null;
            site.progress(0);
            if (tree != null && protectedCells == null) return "unknown_building";
            return "scanning";
        }
        var stock = new ProductionStock();
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        var saplings = WarehouseService.inventory(input).stream().map(WarehouseService.Entry::stack)
                .filter(LumberWork::sapling).toList();
        for (var root : tree.roots()) {
            for (var sapling : saplings) {
                var state = ((BlockItem) sapling.getItem()).getBlock().defaultBlockState();
                if (state.hasBlockEntity() || !state.canSurvive(level, root) || !stock.take(input, sapling, 1)) continue;
                changes.put(root, state);
                break;
            }
            if (!changes.containsKey(root)) return "need_sapling";
        }
        var cells = new ArrayList<>(tree.logs());
        for (var leaf : tree.leaves()) if (!protectedCells.contains(leaf)) cells.add(leaf);
        cells.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed());
        for (var pos : cells) {
            var state = level.getBlockState(pos);
            for (var drop : Block.getDrops(state, level, pos, null, worker, ItemStack.EMPTY)) {
                if (!stock.put(output, drop)) return "full";
            }
            changes.putIfAbsent(pos, Blocks.AIR.defaultBlockState());
        }
        if (!ProductionWork.apply(level, changes)) return "scanning";
        stock.commit();
        search.target = null;
        site.progress(cut);
        return "harvest";
    }
}
