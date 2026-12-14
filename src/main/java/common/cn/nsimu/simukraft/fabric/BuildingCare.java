package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.*;
import common.cn.nsimu.simukraft.city.*;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

final class BuildingCare {
    private BuildingCare() {}
    record Target(BlockPos pos, BlockState state) {}
    record Report(ConstructionSite site, int total, int intact, int manual, int shared, int blocked,
                  List<Target> paid, List<Target> carried, List<Target> removable, List<UUID> decor) {
        long price() { return 5L * paid.size(); }
        int percent() { return total == 0 ? 0 : 100 * intact / total; }
    }

    private static BuildingStructure load(ConstructionSite site) {
        var structure = BuildingStructureService.loadStructure(site.category(),site.buildingFile()).orElse(null);
        return structure != null && structure.sha256().equals(site.structureHash())
                && structure.structureFileName().equals(site.structureFile()) && structure.blockCount()==site.totalBlocks()
                ? structure : null;
    }

    // A plan may share walls or foundations with another project. Never assume an unknown footprint is empty.
    static Set<BlockPos> reserved(CityData city, UUID except) {
        var protectedCells = new HashSet<BlockPos>();
        var plans = new LinkedHashMap<UUID,ConstructionSite>();
        for (var site : city.buildings()) plans.put(site.id(),site);
        for (var job : city.constructionJobs()) if (job.site()!=null) plans.put(job.site().id(),job.site());
        for (var site : plans.values()) {
            if (site.id().equals(except) || city.addFootprint(site.id(),protectedCells)) continue;
            var structure = load(site);
            if (structure == null) return null;
            var placed = BuildingStructureService.resolvePlacedBlocks(structure, site.origin(), site.rotationDegrees());
            city.rememberFootprint(site.id(), placed);
            for (var cell : placed) if (!cell.state().isAir()) protectedCells.add(cell.relativePos());
        }
        return protectedCells;
    }

    static Report survey(ServerPlayer player, CityData city, ConstructionSite site) {
        var level = player.level();
        if (!city.buildings().contains(site)
                || !DistrictPanel.canBuild(level, city, player.getUUID(), site.origin())) return null;
        var structure = load(site);
        if (structure == null) return null;
        var others = reserved(city,site.id());
        if (others == null) return null;
        var blocks = BuildingStructureService.resolvePlacedBlocks(structure,site.origin(),site.rotationDegrees());
        if (!DistrictPanel.canCoverBlocks(player,city,blocks)) return null;
        city.rememberFootprint(site.id(),blocks);
        var paid = new ArrayList<Target>();
        var carried = new ArrayList<Target>();
        var removable = new ArrayList<Target>();
        var remaining = new HashMap<Item,Integer>();
        var decor = new ArrayList<UUID>();
        int total=0, intact=0, shared=0, blocked=0, manual=0;
        for (var cell : blocks) {
            var expected = cell.state();
            if (expected.isAir()) continue;
            var pos = cell.relativePos();
            if (level.isOutsideBuildHeight(pos) || !ProductionWork.accessible(level,city,pos)) return null;
            var found = level.getBlockState(pos);
            total++;
            boolean matches = found.is(expected.getBlock());
            if (matches) intact++;
            if (others.contains(pos)) { shared++; continue; }
            if (matches) {
                var entity = level.getBlockEntity(pos);
                if (found.getBlock() instanceof CityCoreBlock || found.getBlock() instanceof BuildBoxBlock
                        || found.is(Blocks.BEDROCK) || found.getDestroySpeed(level,pos)<0
                        || (entity instanceof Container box && !box.isEmpty())
                        || (entity instanceof BaseContainerBlockEntity chest && chest.isLocked())
                        || found.getValueOrElse(BlockStateProperties.OCCUPIED,false)) blocked++;
                removable.add(new Target(pos,found));
            } else if (!found.isAir() || expected.hasBlockEntity() || expected.getBlock() instanceof ServiceBoxBlock
                    || expected.getBlock() instanceof ResidentialControlBoxBlock || ConstructionMaterials.isProtected(expected)
                    || !level.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,new AABB(pos)).isEmpty()) {
                manual++;
            } else if (BuildingRepairBlacklist.requiresCarriedBlock(expected)) {
                var item = BuildingRepairBlacklist.carriedItem(expected);
                int held = remaining.computeIfAbsent(item, key -> MarketService.count(List.of(player.getInventory()),new ItemStack(key)));
                if (held < 1) manual++;
                else { carried.add(new Target(pos,expected)); remaining.put(item,held-1); }
            } else if (!ConstructionMaterials.acceptedItems(expected).isEmpty()) manual++;
            else paid.add(new Target(pos,expected));
        }
        var decorations = ConstructionDecorations.prepare(level,CityLedger.get(level),city,site,structure);
        if (decorations.isEmpty()) return null;
        for (var placement : decorations.get()) {
            var planned = placement.entity();
            if (!level.hasChunkAt(planned.blockPosition())
                    || !DistrictPanel.canCover(player, city, ConstructionDecorations.corner(planned,false),
                            ConstructionDecorations.corner(planned,true))) return null;
            var current = level.getEntity(planned.getUUID());
            if (current == null) continue;
            if (ConstructionDecorations.matches(current,planned)) decor.add(planned.getUUID());
            else blocked++;
        }
        return new Report(site,total,intact,manual,shared,blocked,paid,carried,removable,decor);
    }

    static String repair(ServerPlayer player, CityData city, Report report) {
        if (report.paid().isEmpty() && report.carried().isEmpty()) return "nothing";
        if (BankService.balance(city)<report.price()) return "funds";
        var level = player.level();
        int paid = 0, supplied = 0;
        for (var cell : report.paid()) if (place(level,cell)) paid++;
        for (var cell : report.carried()) {
            var stock = new ProductionStock();
            if (stock.take(List.of(player.getInventory()),BuildingRepairBlacklist.carriedItem(cell.state()),1)
                    && place(level,cell)) {
                stock.commit();
                supplied++;
            }
        }
        if (paid > 0) BankService.post(player,city,-paid*5L,"building_repair");
        if (supplied > 0) player.inventoryMenu.broadcastChanges();
        CityLedger.get(level).setDirty();
        return paid+supplied == report.paid().size()+report.carried().size() ? "repaired" : "partial";
    }

    private static boolean place(net.minecraft.server.level.ServerLevel level, Target cell) {
        return level.getBlockState(cell.pos()).isAir() && level.setBlock(cell.pos(),cell.state(),
                Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE) && level.getBlockState(cell.pos()).is(cell.state().getBlock());
    }

    static String demolish(ServerPlayer player, CityData city, Report report) {
        var level = player.level();
        if (report.blocked()>0) return "occupied";
        // Work from the roof down. Do not notify adjacent builds to break or drop their contents.
        var cells = new ArrayList<>(report.removable());
        cells.sort(Comparator.comparingInt((Target t) -> t.pos().getY()).reversed());
        for (var cell : cells) {
            var pos = cell.pos();
            if (!level.getBlockState(pos).is(cell.state().getBlock())) continue;
            if (!level.setBlock(pos,Blocks.AIR.defaultBlockState(),
                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS)) return "partial";
            // Bulk block updates can skip affectNeighborsAfterRemoval. Retire linked jobs and routes explicitly.
            if (cell.state().getBlock() instanceof ServiceBoxBlock) {
                city.removeOffice(pos);
                city.removeProduction(pos);
                city.removeLogistics(pos);
                if (city.bank(pos) != null) CityLedger.get(level).removeBank(city.dimensionId(),pos);
                CityLedger.get(level).setDirty();
            }
        }
        for (var id : report.decor()) {
            var entity = level.getEntity(id);
            if (entity != null) entity.discard();
        }
        city.forgetBuilding(report.site().id());
        CityLedger.get(level).setDirty();
        return "removed";
    }
}
