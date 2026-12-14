package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingBlockData;
import common.cn.nsimu.simukraft.building.BuildingCatalog.BuildingDefinition;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import common.cn.nsimu.simukraft.city.ServiceOffice.Kind;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

final class OfficeService {
    record Desk(CityData city, ServiceOffice office) {}
    private OfficeService() {}

    static Kind kind(BuildingDefinition building, BlockState state) {
        if (building.isMedical() && ServiceBoxBlock.isClinic(state)) return Kind.CLINIC;
        if ("commercial".equals(building.category()) && ServiceBoxBlock.isShop(state)) return Kind.SHOP;
        if (building.isExchange() && ServiceBoxBlock.isExchange(state)) return Kind.EXCHANGE;
        if (building.isGlobalMarket() && ServiceBoxBlock.isMarket(state)) return Kind.MARKET;
        if (building.isDrillingPlatform() && ServiceBoxBlock.isDrill(state)) return Kind.DRILL;
        return null;
    }

    static boolean register(ServerLevel level, CityLedger ledger, CityData city, BuildingDefinition building,
                            String hash, List<BuildingBlockData> blocks) {
        if (!building.isExchange() && !building.isGlobalMarket() && !building.isDrillingPlatform()
                && !building.isMedical() && !"commercial".equals(building.category())) return true;
        for (var block : blocks) {
            var type = kind(building, block.state());
            if (type == null) continue;
            var pos = block.relativePos();
            if (!level.hasChunkAt(pos)) return false;
            if (kind(building, level.getBlockState(pos)) != type) continue;
            if (type == Kind.SHOP || type == Kind.CLINIC) {
                var facility = ShopCatalog.lookup(building.structureFileName(), hash);
                if (facility == null || (facility.rings() > 0) != (type == Kind.CLINIC)) continue;
                var points = blocks.stream().filter(b -> type == Kind.CLINIC
                        ? b.state().is(Blocks.WHITE_BED) && b.state().getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.BED_PART)
                                == net.minecraft.world.level.block.state.properties.BedPart.HEAD
                        : facility.stores().contains(b.originalStructurePos()))
                        .map(BuildingBlockData::relativePos).distinct().toList();
                var office = new ServiceOffice(pos, type, points, facility.name());
                if (city.registerOffice(office)) {
                    if (type == Kind.SHOP) {
                        ShopCatalog.restock(office, level.getGameTime());
                        common.cn.nsimu.simukraft.advancement.CityStory.SHOP.grantToMembers(level, city);
                    }
                    ledger.setDirty();
                }
                continue;
            }
            var storage = type == Kind.EXCHANGE ? List.<BlockPos>of() : blocks.stream()
                    .filter(b -> b.state().is(Blocks.BARREL) || b.state().is(Blocks.CHEST))
                    .sorted(Comparator.comparingInt((BuildingBlockData b) -> b.originalStructurePos().getX())
                            .thenComparingInt(b -> b.originalStructurePos().getZ()))
                    .map(BuildingBlockData::relativePos).limit(64).toList();
            if (city.registerOffice(new ServiceOffice(pos, type, storage))) ledger.setDirty();
        }
        return true;
    }

    static boolean present(ServerLevel level, CityData city, ServiceOffice office) {
        if (city.office(office.box()) != office || !ProductionWork.accessible(level, city, office.box())) return false;
        var state = level.getBlockState(office.box());
        return switch (office.kind()) {
            case SHOP -> ServiceBoxBlock.isShop(state);
            case CLINIC -> ServiceBoxBlock.isClinic(state);
            case EXCHANGE -> ServiceBoxBlock.isExchange(state);
            case MARKET -> ServiceBoxBlock.isMarket(state);
            case DRILL -> ServiceBoxBlock.isDrill(state);
        };
    }

    static Desk resolve(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        if (!player.blockPosition().closerThan(pos, 16.0) || !level.hasChunkAt(pos)) return null;
        for (var city : CityLedger.get(level).citiesIn(level.dimension().identifier().toString())) {
            var office = city.office(pos);
            if (office != null && city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)
                    && present(level, city, office)) return new Desk(city, office);
        }
        return null;
    }

    static void tick(ServerLevel level) {
        if (level.getGameTime() % 20 != 0) return;
        var ledger = CityLedger.get(level);
        var cities = ledger.citiesIn(level.dimension().identifier().toString());
        if (level.dimension() == Level.OVERWORLD && !cities.isEmpty()
                && ledger.exchange().update(level.getOverworldClockTime(), cities)) ledger.setDirty();
        for (var city : cities) for (var office : city.offices()) {
            if (!city.onDuty(office.worker())) continue;
            if (level.getGameTime() % 100 == 0 && office.kind() == Kind.MARKET && office.worker() != null
                    && present(level, city, office)) MarketService.restock(level, city, office);
            if (!office.running() || office.kind() != Kind.DRILL || !present(level, city, office)) continue;
            var result = Drilling.work(level, city, office, 20);
            if (!result.equals("working")) office.stop(result);
            ledger.setDirty();
        }
    }
}
