package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ProductionSite;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.animal.sheep.Sheep;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.phys.AABB;

final class AnimalWork {
    private AnimalWork() {}

    private static String mark(ProductionSite site) { return "simukraft.pen." + site.box().asLong(); }
    private static AABB pen(ProductionSite site) {
        return new AABB(site.box().offset(-3, 0, -3)).expandTowards(6, 3, 6);
    }

    static boolean prepare(ServerLevel level, CityData city, ProductionSite site, IndustryCatalog.Plan plan) {
        var center = site.box().above();
        for (var side : Direction.Plane.HORIZONTAL) {
            for (int i = -4; i <= 4; i++) {
                var fence = center.relative(side, 4).relative(side.getClockWise(), i);
                if (!ProductionWork.accessible(level, city, fence)) return false;
                var block = level.getBlockState(fence).getBlock();
                if (!(block instanceof FenceBlock || block instanceof FenceGateBlock)) return false;
            }
        }
        if (site.stocked()) return true;
        int count = level.getEntitiesOfClass(Animal.class, pen(site), animal -> animal.getType() == plan.animal()).size();
        for (var point : BlockPos.betweenClosed(center.offset(-3, 0, -3), center.offset(3, 0, 3))) {
            if (count >= plan.initialCount()) break;
            if (!level.getBlockState(point.below()).isFaceSturdy(level, point.below(), Direction.UP)) continue;
            var animal = plan.animal().create(level, EntitySpawnReason.EVENT);
            if (animal == null) return false;
            animal.snapTo(point, 0, 0);
            if (!level.noCollision(animal) || !level.getEntities(animal, animal.getBoundingBox()).isEmpty()) continue;
            animal.addTag(mark(site));
            animal.setPersistenceRequired();
            if (level.addFreshEntity(animal)) count++;
        }
        if (count < plan.initialCount()) return false;
        site.markStocked();
        return true;
    }

    static List<Animal> adults(ServerLevel level, ProductionSite site, IndustryCatalog.Plan plan) {
        return level.getEntitiesOfClass(Animal.class, pen(site), animal -> animal.getType() == plan.animal()
                && animal.isAlive() && !animal.isBaby() && !animal.hasCustomName() && !animal.isLeashed());
    }

    static String perform(ServerLevel level, ProductionSite site, IndustryCatalog.Plan plan,
                          IndustryCatalog.Recipe recipe, ProductionStock transfer, List<Container> output) {
        var animals = adults(level, site, plan);
        if (recipe.operation() == IndustryCatalog.Operation.SHEAR) {
            for (var animal : animals) {
                if (animal instanceof Sheep sheep && sheep.readyForShearing() && sheep.getColor() == DyeColor.WHITE) {
                    sheep.shear(level, SoundSource.NEUTRAL, new ItemStack(Items.SHEARS));
                    break;
                }
            }
        } else if (recipe.operation() == IndustryCatalog.Operation.BREED) {
            // Never cull player livestock, named animals or the last breeding pair.
            var herd = animals.stream().filter(a -> a.entityTags().contains(mark(site))).toList();
            var parents = herd.stream().filter(a -> a.getAge() == 0 && a.canFallInLove()).limit(2).toList();
            if (parents.size() < 2 || herd.size() < 3) return "animals";
            var first = parents.getFirst();
            var second = parents.getLast();
            var victim = herd.stream().filter(a -> !parents.contains(a)).findFirst().orElseThrow();
            var child = first.getBreedOffspring(level, second);
            if (child == null) return "animals";
            child.setBaby(true);
            child.addTag(mark(site));
            child.setPersistenceRequired();
            child.snapTo(first.position(), 0, 0);
            if (!level.addFreshEntity(child)) return "animals";
            first.finalizeSpawnChildFromBreeding(level, second, child);
            transfer.commit();
            victim.hurtServer(level, level.damageSources().generic(), Float.MAX_VALUE);
        }
        // Collect vanilla drops only. Never mint products from the nominal yields of animal recipes.
        var drops = level.getEntitiesOfClass(ItemEntity.class, pen(site), item -> item.isAlive() && item.getOwner() == null
                && recipe.products().stream().anyMatch(product -> item.getItem().is(product.item())));
        if (drops.isEmpty()) return "animals";
        var delivery = new ProductionStock();
        for (var drop : drops) if (!delivery.put(output, drop.getItem())) return "full";
        delivery.commit();
        drops.forEach(ItemEntity::discard);
        return "done";
    }
}
