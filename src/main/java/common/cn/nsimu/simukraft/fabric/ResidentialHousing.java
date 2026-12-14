package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.building.BuildingCatalog;
import common.cn.nsimu.simukraft.building.BuildingMetadataReader;
import common.cn.nsimu.simukraft.building.Residence;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ConstructionJob;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class ResidentialHousing {
    private ResidentialHousing() {}

    static void registerCompleted(ServerLevel level, CityLedger ledger, CityData city, ConstructionJob job,
                                  List<BuildingBlockData> blocks) {
        var site = job.site();
        var redBeds = blocks.stream().filter(block -> isRedBedHead(block.state())).toList();
        var controlPlans = blocks.stream()
                .filter(block -> block.state().getBlock() instanceof ResidentialControlBoxBlock).toList();
        if (redBeds.stream().anyMatch(bed -> !bedChunksLoaded(level, bed.relativePos(), bed.state()))
                || controlPlans.stream().anyMatch(box -> !level.hasChunkAt(box.relativePos()))) {
            return;
        }
        List<BlockPos> controls = controlPlans.stream().map(BuildingBlockData::relativePos)
                .filter(pos -> level.getBlockState(pos).getBlock() instanceof ResidentialControlBoxBlock).toList();
        var validBeds = redBeds.stream().filter(bed -> validBed(level, bed.relativePos())).toList();
        var definition = BuildingCatalog.findBuilding(site.category(), site.buildingFile()).orElse(null);
        if (definition != null && !OfficeService.register(level, ledger, city, definition, site.structureHash(), blocks)) return;
        if (definition != null && definition.acceptsBankBox()) {
            var banks = blocks.stream().filter(b -> ServiceBoxBlock.isBank(b.state()))
                    .map(BuildingBlockData::relativePos).toList();
            if (banks.stream().anyMatch(pos -> !level.hasChunkAt(pos))) return;
            for (var pos : banks) {
                if (ServiceBoxBlock.isBank(level.getBlockState(pos))) ledger.registerBank(city, job, pos);
            }
        }
        if ("industry".equals(site.category())) {
            var key = IndustryCatalog.key(site.structureFile(), site.structureHash());
            var plan = IndustryCatalog.find(key);
            if (plan != null) {
                for (var block : blocks) {
                    if (!ServiceBoxBlock.isIndustry(block.state())) continue;
                    var pos = block.relativePos();
                    if (!level.hasChunkAt(pos)) return;
                    if (ServiceBoxBlock.isIndustry(level.getBlockState(pos)) && city.registerProduction(
                            new common.cn.nsimu.simukraft.city.ProductionSite(pos, site.origin(), site.rotationDegrees(),
                                    key, plan.recipes().getFirst().id()))) ledger.setDirty();
                }
            }
        }
        List<Residence.Household> households = new ArrayList<>();
        var unassigned = new LinkedHashSet<>(validBeds);
        for (var unit : BuildingMetadataReader.readUnitDefinitions(definition)) {
            var members = unassigned.stream().filter(block -> unit.contains(block.originalStructurePos())).toList();
            if (!members.isEmpty()) {
                households.add(new Residence.Household(unit.label(), members.stream().map(BuildingBlockData::relativePos).toList()));
                unassigned.removeAll(members);
            }
        }
        if (!unassigned.isEmpty()) {
            households.add(new Residence.Household("", unassigned.stream().map(BuildingBlockData::relativePos).toList()));
        }
        Residence residence = controls.isEmpty() && households.isEmpty() ? null
                : new Residence(site.id(), site.displayName(), controls, households);
        ledger.finishResidenceCheck(city, job, residence);
        city.rememberFootprint(site.id(),blocks);
        assignAvailableHome(level, ledger, city);
    }

    static boolean validBed(ServerLevel level, BlockPos head) {
        return bedAvailability(level, head) == BedAvailability.VALID;
    }

    static BedAvailability bedAvailability(ServerLevel level, BlockPos head) {
        return bedAvailability(level, head, false);
    }

    static BedAvailability bedAvailability(ServerLevel level, BlockPos head, boolean medical) {
        if (!level.hasChunkAt(head)) {
            return BedAvailability.UNLOADED;
        }
        BlockState state = level.getBlockState(head);
        var color = medical ? Blocks.WHITE_BED : Blocks.RED_BED;
        if (!state.is(color) || state.getValue(BlockStateProperties.BED_PART) != BedPart.HEAD) {
            return BedAvailability.INVALID;
        }
        if (!bedChunksLoaded(level, head, state)) {
            return BedAvailability.UNLOADED;
        }
        var direction = state.getValue(BlockStateProperties.HORIZONTAL_FACING);
        var foot = level.getBlockState(head.relative(direction.getOpposite()));
        return foot.is(color) && foot.getValue(BlockStateProperties.BED_PART) == BedPart.FOOT
                && foot.getValue(BlockStateProperties.HORIZONTAL_FACING) == direction
                ? BedAvailability.VALID : BedAvailability.INVALID;
    }

    static void assignAvailableHome(ServerLevel level, CityLedger ledger, CityData city) {
        if (city.builderId() == null) {
            return;
        }
        BlockPos current = city.builderHome();
        if (current != null && bedAvailability(level, current) != BedAvailability.INVALID) {
            return;
        }
        ledger.updateBuilderHome(city, null);
        ledger.updateBuilderHome(city, vacantBed(level, city));
    }

    static void assignHomes(ServerLevel level, CityLedger ledger, CityData city) {
        // Release invalid slots before trying to place anyone, so they cannot block a whole household.
        for (var resident : city.residents()) {
            BlockPos home = city.homeOf(resident);
            if (home != null && bedAvailability(level, home) == BedAvailability.INVALID) {
                ledger.updateResidentHome(city, resident, null);
            }
        }
        assignAvailableHome(level, ledger, city);
        for (var resident : city.residents()) {
            if (city.homeOf(resident) == null) {
                BlockPos free = vacantBed(level, city);
                if (free == null) {
                    break;
                }
                ledger.updateResidentHome(city, resident, free);
            }
        }
    }

    static BlockPos vacantBed(ServerLevel level, CityData city) {
        var occupied = city.occupiedBeds();
        return city.residences().stream().flatMap(residence -> residence.households().stream())
                .filter(unit -> unit.beds().stream().noneMatch(occupied::contains))
                .flatMap(unit -> unit.beds().stream()).filter(bed -> validBed(level, bed)).findFirst().orElse(null);
    }

    enum BedAvailability { VALID, INVALID, UNLOADED }

    private static boolean isRedBedHead(BlockState state) {
        return state.is(Blocks.RED_BED) && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    private static boolean bedChunksLoaded(ServerLevel level, BlockPos head, BlockState state) {
        return level.hasChunkAt(head)
                && level.hasChunkAt(head.relative(state.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite()));
    }
}
