package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ProductionSite;
import common.cn.nsimu.simukraft.farmland.FarmCrop;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.state.BlockState;

final class FieldWork {
    private FieldWork() {}

    static boolean configure(ServerLevel level, CityData city, ProductionSite site, String coordinates) {
        String[] values = coordinates.trim().split("[,，\\s]+");
        if (values.length != 4) return false;
        var box = site.box();
        try {
            int x1 = Integer.parseInt(values[0]), z1 = Integer.parseInt(values[1]);
            int x2 = Integer.parseInt(values[2]), z2 = Integer.parseInt(values[3]);
            var min = new BlockPos(Math.min(x1, x2), box.getY(), Math.min(z1, z2));
            var max = new BlockPos(Math.max(x1, x2), box.getY(), Math.max(z1, z2));
            if (min.getX() < box.getX() - 32 || min.getZ() < box.getZ() - 32
                    || max.getX() > box.getX() + 32 || max.getZ() > box.getZ() + 32
                    || max.getX() - min.getX() >= 33 || max.getZ() - min.getZ() >= 33
                    || !level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)) return false;
            var ledger = CityLedger.get(level);
            for (var owner : ledger.citiesIn(city.dimensionId())) {
                for (var other : owner.productionSites()) if (other != site && other.overlaps(min, max)) return false;
            }
            return ownsArea(ledger, city, min, max) && site.setArea(min, max);
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

    static boolean ownsArea(CityLedger ledger, CityData city, BlockPos min, BlockPos max) {
        for (int x = min.getX() >> 4; x <= max.getX() >> 4; x++) {
            for (int z = min.getZ() >> 4; z <= max.getZ() >> 4; z++) {
                if (!ledger.canConstructInOwnedChunk(city, x, z)) return false;
            }
        }
        return true;
    }

    static String tick(ServerLevel level, CityData city, ProductionSite site, CitizenEntity worker) {
        var crop = FarmCrop.fromId(site.recipe());
        if (crop == null || site.min() == null) return "invalid";
        if (!ownsArea(CityLedger.get(level), city, site.min(), site.max())) return "outside";
        var stock = new ArrayList<Container>();
        for (var side : Direction.values()) {
            var storage = ProductionWork.storage(level, city, site.box().relative(side));
            if (storage != null) stock.add(storage);
        }
        if (stock.isEmpty()) return "storage";
        int width = site.max().getX() - site.min().getX() + 1;
        int cells = width * (site.max().getZ() - site.min().getZ() + 1);
        int index = site.progress() % cells;
        String waiting = "growth";
        for (int i = 0; i < Math.min(32, cells); i++) {
            int z = index / width, x = index % width;
            var pos = site.min().offset(z % 2 == 0 ? x : width - 1 - x, 0, z);
            site.progress((index + 1) % cells);
            if (!pos.equals(site.box()) && level.hasChunkAt(pos)) {
                String result = workCell(level, worker, stock, crop, pos, z % 4 == 3);
                if ("route".equals(result)) site.progress(index);
                if (result != null && !result.equals("missing") && !result.equals("full")) return result;
                if (result != null) waiting = result;
            }
            index = site.progress();
        }
        return waiting;
    }

    private static String workCell(ServerLevel level, CitizenEntity worker, List<Container> stock,
                                   FarmCrop crop, BlockPos pos, boolean trough) {
        var plant = level.getBlockState(pos);
        var ground = pos.below();
        var soil = level.getBlockState(ground);
        if (trough) {
            if (!plant.isAir() || !(tillable(soil) || soil.is(Blocks.FARMLAND))) return null;
            // Never flood an open edge or a cave underneath the plot.
            for (var side : Direction.values()) {
                if (side == Direction.UP) continue;
                var neighbor = ground.relative(side);
                if (!level.hasChunkAt(neighbor)) return null;
                var state = level.getBlockState(neighbor);
                if (!state.is(Blocks.WATER) && !state.is(Blocks.FARMLAND)
                        && !state.isFaceSturdy(level, neighbor, side.getOpposite())) return null;
            }
            if (!ProductionWork.near(worker, pos)) return "route";
            return level.setBlockAndUpdate(ground, Blocks.WATER.defaultBlockState()) ? "irrigate" : null;
        }
        boolean plantHere = crop.shouldPlantAt(pos.getX(), pos.getZ());
        var transfer = new ProductionStock();
        if (crop.isProduce(plant) || (crop.isOwnPlant(plant) && crop.isMatureFull(plant))) {
            if (crop.isStem() && Direction.Plane.HORIZONTAL.stream().noneMatch(side ->
                    level.hasChunkAt(pos.relative(side)) && crop.isOwnPlant(level.getBlockState(pos.relative(side))))) return null;
            if (!ProductionWork.near(worker, pos)) return "route";
            var drops = new ArrayList<>(Block.getDrops(plant, level, pos, null, worker, ItemStack.EMPTY));
            boolean replant = false;
            if (!crop.isStem() && soil.is(Blocks.FARMLAND)) {
                for (var stack : drops) {
                    if (stack.is(crop.seed())) {
                        stack.shrink(1);
                        replant = true;
                        break;
                    }
                }
                if (!replant) replant = transfer.take(stock, crop.seed(), 1);
            }
            for (var stack : drops) if (!transfer.put(stock, stack)) return "full";
            if (!level.setBlockAndUpdate(pos, replant ? crop.plantState() : Blocks.AIR.defaultBlockState())) return null;
            transfer.commit();
            return "harvest";
        }
        if (!plantHere) return null;
        if (plant.isAir() && (tillable(soil) || soil.is(Blocks.FARMLAND))) {
            if (!transfer.take(stock, crop.seed(), 1)) return "missing";
            if (!ProductionWork.near(worker, pos)) return "route";
            if (!soil.is(Blocks.FARMLAND) && !level.setBlockAndUpdate(ground,
                    Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7))) return null;
            if (!crop.plantState().canSurvive(level, pos) || !level.setBlockAndUpdate(pos, crop.plantState())) return null;
            transfer.commit();
            return "plant";
        }
        if (crop.isOwnPlant(plant) && plant.getBlock() instanceof BonemealableBlock growable
                && growable.isValidBonemealTarget(level, pos, plant) && transfer.take(stock, Items.BONE_MEAL, 1)) {
            if (!ProductionWork.near(worker, pos)) return "route";
            growable.performBonemeal(level, level.getRandom(), pos, plant);
            transfer.commit();
            return "fertilize";
        }
        return null;
    }

    private static boolean tillable(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
                || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.PODZOL);
    }
}
