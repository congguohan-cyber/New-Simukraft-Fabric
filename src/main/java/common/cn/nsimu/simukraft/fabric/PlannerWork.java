package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.ConstructionMaterials;
import common.cn.nsimu.simukraft.city.*;
import common.cn.nsimu.simukraft.city.PlanningOrder.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** One builder can operate the planning tools or execute a blueprint, never both. */
final class PlannerWork {
    private PlannerWork() {}
    record Survey(List<Cell> targets, Map<String,Integer> source, Map<String,Integer> needs) {}

    private static String id(BlockState state) {
        return BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString();
    }

    private static boolean protectedBlock(BlockState state) {
        var block = state.getBlock();
        return state.hasBlockEntity() || block == CheeseWork.milk || block instanceof CityCoreBlock || block instanceof BuildBoxBlock
                || block instanceof ServiceBoxBlock || block instanceof ResidentialControlBoxBlock
                || state.is(Blocks.BEDROCK) || ConstructionMaterials.isProtected(state);
    }

    private static BlockState resolve(String name) {
        var key = Identifier.tryParse(name);
        if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) return null;
        var block = BuiltInRegistries.BLOCK.getValue(key);
        if (block == null || !(block.asItem() instanceof BlockItem item) || item.getBlock() != block) return null;
        var state = block.defaultBlockState();
        if (protectedBlock(state) || block instanceof BedBlock || block instanceof DoorBlock
                || block instanceof DoublePlantBlock || !state.getFluidState().isEmpty()) return null;
        return state;
    }

    static Map<String,String> rules(Mode mode, String input) {
        Map<String,String> result = new LinkedHashMap<>();
        if (mode == Mode.REMOVE) return result;
        for (String pair : input.trim().split("[,，]",-1)) {
            String[] terms = pair.trim().split("=",-1);
            if (terms.length != (mode == Mode.FILL ? 1 : 2) || result.size() >= 256) return null;
            var target = resolve(terms[terms.length-1].trim());
            if (target == null) return null;
            String from = "*";
            if (mode == Mode.REPLACE) {
                var key = Identifier.tryParse(terms[0].trim());
                if (key == null || !BuiltInRegistries.BLOCK.containsKey(key)) return null;
                from = key.toString();
            }
            if (from.equals(id(target)) || result.putIfAbsent(from,id(target)) != null) return null;
        }
        return Map.copyOf(result);
    }

    private static boolean editable(ServerLevel level, BlockPos pos, BlockState state, Mode operation) {
        if (protectedBlock(state) || state.getDestroySpeed(level,pos) < 0 || level.getBlockEntity(pos) != null) return false;
        return operation == Mode.FILL ? state.isAir() || state.canBeReplaced() : !state.isAir();
    }

    static Survey scan(ServerLevel level, CityData city, BlockPos box, BlockPos a, BlockPos b,
                       Mode mode, Map<String,String> rules) {
        if (!PlanningOrder.validSelection(box,a,b) || rules == null) return null;
        List<Cell> cells = new ArrayList<>();
        Map<String,Integer> source = new TreeMap<>(), needs = new TreeMap<>();
        var low = new BlockPos(Math.min(a.getX(),b.getX()),Math.min(a.getY(),b.getY()),Math.min(a.getZ(),b.getZ()));
        var high = new BlockPos(Math.max(a.getX(),b.getX()),Math.max(a.getY(),b.getY()),Math.max(a.getZ(),b.getZ()));
        for (var pos : BlockPos.betweenClosed(low,high)) {
            if (level.isOutsideBuildHeight(pos) || !ProductionWork.accessible(level,city,pos)) return null;
            var state = level.getBlockState(pos);
            if (!editable(level,pos,state,mode)) continue;
            String before = id(state);
            source.merge(before,1,Integer::sum);
            String after = mode == Mode.REMOVE ? "minecraft:air" : rules.get(mode == Mode.FILL ? "*" : before);
            if (after == null) continue;
            if (mode != Mode.REMOVE) needs.merge(after,1,Integer::sum);
            cells.add(new Cell(pos.immutable(),before,after));
        }
        return new Survey(List.copyOf(cells),source,needs);
    }

    static boolean start(ServerLevel level, CityData city, ConstructionJob job, PlanningOrder order) {
        if (job == null || !job.canPlan() || job.planningActive() || !city.onDuty(job.worker())
                || city.constructionJob(job.workplace()) != job || order.cursor()!=0
                || BankService.balance(city) < order.charge()) return false;
        job.plan(order);
        BankService.post(null,city,-order.charge(),"planner");
        CityLedger.get(level).setDirty();
        return true;
    }

    static void tick(ServerLevel level, CityData city, ConstructionJob job, CitizenEntity worker) {
        var plan = job.planning();
        if (plan == null || !plan.active() || !worker.getUUID().equals(job.worker())) return;
        var next = step(level,city,job.workplace(),worker,plan);
        if (plan != next) {
            job.plan(next);
            CityLedger.get(level).setDirty();
        }
    }

    private static PlanningOrder step(ServerLevel level, CityData city, BlockPos box, CitizenEntity worker, PlanningOrder order) {
        if (CitizenRest.isRestTime(level) || worker.isSleeping() || !city.onDuty(worker.getUUID()))
            return order.pause(State.RESTING);
        Cell cell = order.cells().get(order.cursor());
        var pos = cell.pos();
        if (!ProductionWork.accessible(level,city,box) || !(level.getBlockState(box).getBlock() instanceof BuildBoxBlock)
                || !PlanningOrder.inRange(box,pos) || level.isOutsideBuildHeight(pos)
                || !ProductionWork.accessible(level,city,pos)) return order.pause(State.BLOCKED);
        var current = level.getBlockState(pos);
        if (!id(current).equals(cell.from()) || !editable(level,pos,current,order.mode())) return order.advance(false);
        boolean removing = order.mode() == Mode.REMOVE;
        var target = removing ? Blocks.AIR.defaultBlockState() : resolve(cell.to());
        if (target == null || !target.canSurvive(level,pos) || !removing
                && !level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(pos)).isEmpty())
            return order.pause(State.BLOCKED);
        var stores = WarehouseService.storage(level,city,Arrays.stream(Direction.values()).map(box::relative)
                .filter(container -> DistrictPanel.sameStockArea(level,city,box,container)).toList());
        var change = new ProductionStock();
        if (!removing && !change.take(stores,target.getBlock().asItem(),1)) return order.pause(State.MATERIALS);
        var drops = order.mode() == Mode.FILL ? List.<ItemStack>of() : Block.getDrops(current,level,pos,null);
        if (!level.setBlock(pos,target,Block.UPDATE_ALL | Block.UPDATE_SUPPRESS_DROPS)) return order.pause(State.BLOCKED);
        change.commit();
        for (var drop : drops) {
            var output = new ProductionStock();
            if (output.put(stores,drop)) output.commit();
            else Block.popResource(level,pos,drop);
        }
        worker.swing(InteractionHand.MAIN_HAND);
        return order.advance(true);
    }
}
