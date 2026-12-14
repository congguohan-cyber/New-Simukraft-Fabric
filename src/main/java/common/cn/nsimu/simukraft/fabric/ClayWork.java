package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ProductionSite;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** A paid batch is stored in the ten physical bed cells until the worker returns to the chest. */
final class ClayWork {
    private ClayWork() {}

    static ItemStack water() {
        return PotionContents.createItemStack(Items.POTION, Potions.WATER);
    }

    static String work(ServerLevel level, CityData city, ProductionSite site, CitizenEntity worker,
                       IndustryCatalog.Recipe recipe, List<Container> input, List<Container> output) {
        var cells = recipe.vats().stream().map(p -> IndustryCatalog.placed(site, p)).toList();
        int progress = site.progress();
        var expected = progress <= 20 ? Blocks.AIR : progress < 60 ? Blocks.DIRT : progress < 160 ? Blocks.MUD : Blocks.CLAY;
        for (var cell : cells) if (!ProductionWork.accessible(level, city, cell) || level.isOutsideBuildHeight(cell)) return "outside";
        if (!cells.stream().allMatch(p -> expected == Blocks.AIR ? level.isEmptyBlock(p) : level.getBlockState(p).is(expected))) {
            // A manually harvested bed can start again. Never turn replacement blocks into free output.
            if (cells.stream().allMatch(level::isEmptyBlock)) site.progress(0);
            return "bed_blocked";
        }
        var change = new ProductionStock();
        if (progress <= 20) {
            if (!change.take(input, Items.DIRT, cells.size()) || !new ProductionStock().take(input, water(), 1)) return "missing";
        }
        var product = recipe.products().getFirst().maximum();
        if (!change.put(output, product)) return "full";
        var step = recipe.step(progress);
        // Walking into the first bed cell would prevent the worker from placing its own batch.
        var target = progress >= 20 && progress < 200 ? IndustryCatalog.placed(site, recipe.vats().getFirst().west())
                : IndustryCatalog.placed(site, step.points().getFirst());
        if (!ProductionWork.accessible(level, city, target)) return "outside";
        if (progress >= 20 && progress < 200 && cells.stream().anyMatch(p -> worker.getBoundingBox().intersects(new AABB(p)))) {
            worker.getNavigation().moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.0);
            return "route";
        }
        if (!ProductionWork.near(worker, target)) return "route";
        int next = progress + 10;
        boolean done = next >= recipe.duration();
        Block replace = done ? Blocks.AIR : switch (next) {
            case 30 -> Blocks.DIRT;
            case 60 -> Blocks.MUD;
            case 160 -> Blocks.CLAY;
            default -> null;
        };
        if (replace != null) {
            var batch = new LinkedHashMap<BlockPos, BlockState>();
            for (var cell : cells) {
                if (!done && !level.getEntitiesOfClass(LivingEntity.class, new AABB(cell)).isEmpty()) return "bed_blocked";
                batch.put(cell, replace.defaultBlockState());
            }
            // Only the first change consumes materials. The water bottle stays in the chest.
            var payment = new ProductionStock();
            if (replace == Blocks.DIRT && !payment.take(input, Items.DIRT, cells.size())) return "missing";
            if (!ProductionWork.apply(level, batch)) return "bed_blocked";
            if (replace == Blocks.DIRT) payment.commit();
            if (done) change.commit();
        }
        site.progress(done ? 0 : next);
        return done ? "done" : "work";
    }
}
