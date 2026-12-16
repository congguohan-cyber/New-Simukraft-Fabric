package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ProductionSite;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

final class ProductionWork {
    private boolean working;
    boolean isWorking() { return working; }

    void tick(ServerLevel level, CitizenEntity worker) {
        if (level.getGameTime() % 10 != 0) return;
        var ledger = CityLedger.get(level);
        var city = ledger.cityForCitizen(level.dimension().identifier().toString(), worker.getUUID());
        var site = city == null ? null : city.productionFor(worker.getUUID());
        boolean awake = city != null && city.onDuty(worker.getUUID()) && !worker.isSleeping() && !CitizenRest.isRestTime(level);
        if (awake && site == null && city.jobForWorker(worker.getUUID()) == null) {
            var desk = CitizenOccupation.desk(city, worker.getUUID());
            if (desk != null && accessible(level, city, desk.box())) {
                working = true;
                near(worker, desk.box(), 2.0);
                return;
            }
        }
        boolean active = site != null && site.running() && awake;
        if (working && !active && city != null && city.jobForWorker(worker.getUUID()) == null) worker.getNavigation().stop();
        working = active;
        if (!active) {
            if (site != null && site.running()) site.status("night");
            return;
        }
        if (!level.hasChunkAt(site.box())) { site.status("outside"); return; }
        var state = level.getBlockState(site.box());
        if (!(site.farm() ? ServiceBoxBlock.isFarm(state) : ServiceBoxBlock.isIndustry(state))) {
            city.removeProduction(site.box());
            ledger.setDirty();
            return;
        }
        if (!accessible(level, city, site.box())) { site.status("outside"); return; }
        int before = site.progress();
        boolean stocked = site.stocked();
        var result = site.farm() ? FieldWork.tick(level, city, site, worker) : industry(level, city, site, worker);
        if (before != site.progress() || stocked != site.stocked()) ledger.setDirty();
        site.status(result);
        switch (result) {
            case "work", "done", "irrigate", "fertilize", "plant", "harvest" -> worker.swing(InteractionHand.MAIN_HAND);
        }
    }

    static boolean accessible(ServerLevel level, CityData city, BlockPos pos) {
        return level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos)
                && CityLedger.get(level).canConstructInOwnedChunk(city, pos.getX() >> 4, pos.getZ() >> 4);
    }

    static boolean near(CitizenEntity worker, BlockPos target) {
        return near(worker, target, 3.5);
    }

    static boolean near(CitizenEntity worker, BlockPos target, double range) {
        var navigation = worker.getNavigation();
        if (worker.distanceToSqr(Vec3.atCenterOf(target)) <= range * range) {
            navigation.stop();
            worker.getLookControl().setLookAt(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5);
            return true;
        }
        if (navigation.isDone()) navigation.moveTo(target.getX() + 0.5, target.getY(), target.getZ() + 0.5, 1.0);
        return false;
    }

    static Container storage(ServerLevel level, CityData city, BlockPos position) {
        if (!accessible(level, city, position)) return null;
        var entity = level.getBlockEntity(position);
        if (!(entity instanceof ChestBlockEntity || entity instanceof BarrelBlockEntity)) return null;
        var container = (BaseContainerBlockEntity) entity;
        return container.isLocked() ? null : container;
    }

    private static List<Container> containers(ServerLevel level, CityData city, ProductionSite site, List<BlockPos> points) {
        var found = new ArrayList<Container>();
        for (var point : points) {
            var container = storage(level, city, IndustryCatalog.placed(site, point));
            if (container == null) return List.of();
            found.add(container);
        }
        return found;
    }

    static String industry(ServerLevel level, CityData city, ProductionSite site, CitizenEntity worker) {
        var plan = IndustryCatalog.find(site.structure());
        var recipe = plan == null ? null : plan.recipe(site.recipe());
        if (recipe == null) return "invalid";
        long time = Math.floorMod(level.getOverworldClockTime(), 24000L);
        if (time < plan.start() || time >= plan.end()) return "night";
        var input = containers(level, city, site, plan.inputs());
        var output = containers(level, city, site, plan.outputs());
        if (input.isEmpty() || output.isEmpty()) return "storage";
        if (recipe.operation() == IndustryCatalog.Operation.CHEESE)
            return CheeseWork.work(level,city,site,worker,recipe,input,output);
        if (recipe.operation() == IndustryCatalog.Operation.CLAY)
            return ClayWork.work(level, city, site, worker, recipe, input, output);
        if (recipe.operation() == IndustryCatalog.Operation.LOGGING)
            return LumberWork.work(level, city, site, worker, plan, recipe, input, output);
        var target = recipe.step(site.progress()).points().stream().map(point -> IndustryCatalog.placed(site, point))
                .min(Comparator.comparingDouble(pos -> worker.distanceToSqr(Vec3.atCenterOf(pos)))).orElseThrow();
        if (!accessible(level, city, target)) return "outside";
        // The four 9x9 pens are fenced. Their control and supplies are in the middle, reachable from the perimeter.
        if (!near(worker, target, plan.animal() == null ? 3.5 : 6.75)) return "route";
        if (plan.animal() != null && !AnimalWork.prepare(level, city, site, plan)) return "pen";
        var stock = new ProductionStock();
        for (var material : recipe.materials()) {
            if (!stock.take(input, material.item(), material.amount())) return "missing";
        }
        // Reserve the worst possible roll before processing. Discard this simulation, including all inputs.
        for (var product : recipe.products()) if (!stock.put(output, product.maximum())) return "full";
        if (site.progress() + 10 < recipe.duration()) {
            site.progress(site.progress() + 10);
            return "work";
        }
        var transfer = new ProductionStock();
        for (var material : recipe.materials()) {
            if (!transfer.take(input, material.item(), material.amount())) return "missing";
        }
        String result;
        if (recipe.operation() != IndustryCatalog.Operation.CRAFT) {
            result = AnimalWork.perform(level, site, plan, recipe, transfer, output);
            if (recipe.operation() == IndustryCatalog.Operation.SHEAR && "done".equals(result)) {
                CitizenVoice.play(level, worker, city.life(worker.getUUID()), CitizenVoice.Cue.SHEARS);
            }
        } else {
            if (plan.animal() != null && AnimalWork.adults(level, site, plan).isEmpty()) return "animals";
            var random = level.getRandom();
            boolean produced = false;
            for (var product : recipe.products()) {
                if (random.nextDouble() >= product.chance()) continue;
                int count = product.base() + random.nextInt(product.range());
                if (!transfer.put(output, new ItemStack(product.item(), count))) return "full";
                produced = true;
            }
            transfer.commit();
            result = produced ? "done" : "empty";
        }
        site.progress(0);
        return result;
    }

    // Server thread, validated non-container positions only. Do not pay out for a partially changed batch.
    static boolean apply(ServerLevel level, Map<BlockPos, BlockState> changes) {
        int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
        var before = new LinkedHashMap<BlockPos, BlockState>();
        for (var entry : changes.entrySet()) {
            var cell = entry.getKey();
            var state = level.getBlockState(cell);
            if (state.hasBlockEntity() || !level.setBlock(cell, entry.getValue(), flags)) {
                before.forEach((p, old) -> level.setBlock(p, old, flags));
                return false;
            }
            before.put(cell, state);
        }
        return true;
    }
}
