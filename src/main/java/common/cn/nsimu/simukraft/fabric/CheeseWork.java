package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ProductionSite;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** Each filled vat owns its milk. No virtual inventory is recreated on reload. */
final class CheeseWork {
    static Block milk, cheese;
    static final int SET_TIME = 1200;
    private CheeseWork() {}

    static final class MilkVat extends Block {
        MilkVat(Properties properties) { super(properties); }
        @Override protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState old, boolean moved) {
            super.onPlace(state,level,pos,old,moved);
            if (level instanceof ServerLevel server && !old.is(this)) server.scheduleTick(pos,this,SET_TIME);
        }
        @Override protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
            if (level.getBlockState(pos).is(this)) level.setBlockAndUpdate(pos,cheese.defaultBlockState());
        }
    }

    static String work(ServerLevel level, CityData city, ProductionSite site, CitizenEntity worker,
                       IndustryCatalog.Recipe recipe, List<Container> input, List<Container> output) {
        var pool = recipe.vats();
        int size = pool.size(), solid = 0, filled = 0;
        BlockPos next = null;
        for (var point : pool) {
            var pos = IndustryCatalog.placed(site,point);
            if (!ProductionWork.accessible(level,city,pos)) return "outside";
            var state = level.getBlockState(pos);
            if (state.is(cheese)) { solid++; filled++; }
            else if (state.is(milk)) filled++;
            else if (!state.isAir()) return "vat_blocked";
            else if (next == null) next = pos;
        }
        if (next != null) {
            var step = recipe.steps().get(1);
            var stand = IndustryCatalog.placed(site,step.points().getFirst());
            if (!ProductionWork.accessible(level,city,stand)) return "outside";
            if (!ProductionWork.near(worker,stand)) return "route";
            if (MarketService.count(input,new ItemStack(Items.MILK_BUCKET)) < size-filled) return "missing";
            var change = new ProductionStock();
            if (!change.take(input,Items.MILK_BUCKET,1)) return "missing";
            if (!change.put(output,new ItemStack(Items.BUCKET))) return "full";
            if (!level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new net.minecraft.world.phys.AABB(next)).isEmpty())
                return "vat_blocked";
            if (site.progress()!=filled*20+10) {
                site.progress(filled*20+10);
                return "work";
            }
            if (!level.setBlockAndUpdate(next,milk.defaultBlockState())) return "vat_blocked";
            change.commit();
            site.progress((filled+1)*20);
            return "work";
        }
        var stir = recipe.steps().get(2);
        int progress = Math.max(size*20,site.progress());
        if (solid < size || progress < size*20 + 220) {
            var stand = IndustryCatalog.placed(site,stir.points().getFirst());
            if (!ProductionWork.accessible(level,city,stand)) return "outside";
            if (!ProductionWork.near(worker, stand)) return "route";
            if (progress >= size*20+140 && solid<size) return "setting";
            site.progress(progress+10);
            return "work";
        }
        if (!ProductionWork.near(worker,IndustryCatalog.placed(site,recipe.steps().getLast().points().getFirst()))) return "route";
        var change = new ProductionStock();
        if (!change.put(output,new ItemStack(cheese,size))) return "full";
        // All slots were validated together on this server tick. Never collect a replaced block.
        for (var point : pool) {
            var pos = IndustryCatalog.placed(site,point);
            if (!level.getBlockState(pos).is(cheese) || !level.setBlock(pos,Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)) return "vat_blocked";
        }
        change.commit();
        site.progress(0);
        return "done";
    }
}
