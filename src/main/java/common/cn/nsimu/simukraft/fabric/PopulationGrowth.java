package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.CityLedger;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;

final class PopulationGrowth {
    private PopulationGrowth() {}

    static void tick(ServerLevel level) {
        if (level.getGameTime() % 100L != 0 || level.players().isEmpty()) {
            return;
        }
        var ledger = CityLedger.get(level);
        long time = level.getOverworldClockTime();
        long day = Math.floorDiv(time, 24000L);
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            var core = city.cityCorePos();
            if (!level.hasChunkAt(core) || !(level.getBlockState(core).getBlock() instanceof CityCoreBlock)
                    || level.players().stream().noneMatch(player -> !player.isSpectator()
                            && player.distanceToSqr(Vec3.atCenterOf(core)) <= 64.0D * 64.0D)) {
                continue;
            }
            ResidentialHousing.assignHomes(level, ledger, city);
            if (day < city.lastPopulationDay()) {
                ledger.markPopulationDay(city, day);
                continue;
            }
            if (day == city.lastPopulationDay() || Math.floorMod(time, 24000L) < 6000) {
                continue;
            }
            ledger.markPopulationDay(city, day);
            var bed = ResidentialHousing.vacantBed(level, city);
            if (bed == null) {
                continue;
            }
            var resident = CitizenRecruitment.spawn(level, bed, "entity.simukraft.resident");
            if (resident == null) {
                resident = CitizenRecruitment.spawn(level, core, "entity.simukraft.resident");
            }
            if (resident != null) {
                if (ledger.addResident(city, resident.getUUID(), bed)) {
                    CityStory.MOVED_IN.grantToMembers(level, city);
                    var person = city.life(resident.getUUID());
                    if (person != null) resident.display(person);
                } else resident.discard();
            }
        }
    }
}
