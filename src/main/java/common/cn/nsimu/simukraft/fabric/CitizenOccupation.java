package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.ProductionSite;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import java.util.Locale;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;

/** Resolve the current assignment from the employer. There is no second, stale profession field to save. */
record CitizenOccupation(String role, BlockPos box) {
    private static final String GUI = "gui.simukraft.occupation.";

    static String productionRole(ProductionSite site) {
        if (site.farm()) return "farmer";
        var plan = IndustryCatalog.find(site.structure());
        return plan == null ? "industry" : plan.name();
    }

    static String officeRole(ServiceOffice office) {
        if (office.kind() == ServiceOffice.Kind.SHOP && ShopCatalog.plan(office) != null)
            return ShopCatalog.plan(office).name().replace(".nbt", "");
        return office.kind().name().toLowerCase(Locale.ROOT);
    }

    static Component title(String role) { return Component.translatable(GUI + role); }

    static CitizenOccupation desk(CityData city, UUID worker) {
        var bank = city.bankFor(worker);
        if (bank != null) return new CitizenOccupation("bank", bank.box());
        for (var node : city.logisticsNodes()) if (worker.equals(node.worker()))
            return new CitizenOccupation("storage", node.box());
        for (var office : city.offices()) if (worker.equals(office.worker()))
            return new CitizenOccupation(officeRole(office), office.box());
        return null;
    }

    static CitizenOccupation find(CityData city, UUID worker) {
        var job = city.jobForWorker(worker);
        if (job != null) return new CitizenOccupation(job.planningActive() ? "planner" : "builder", job.workplace());
        var site = city.productionFor(worker);
        return site == null ? desk(city, worker) : new CitizenOccupation(productionRole(site), site.box());
    }

    static Component details(ServerLevel level, CityData city, UUID worker) {
        var job = find(city, worker);
        if (job == null) return title(city.life(worker).child() ? "child" : "vacant");
        var site = city.productionFor(worker);
        var status = !city.onDuty(worker) ? title("leave")
                : site != null && !site.running() ? Component.translatable("gui.simukraft.production.stopped")
                : CitizenRest.isRestTime(level) ? Component.translatable("gui.simukraft.production.night")
                : site != null ? Component.translatable("gui.simukraft.production." + site.status())
                : title("assigned");
        return Component.translatable(GUI + "details", title(job.role()), job.box().toShortString(), status);
    }
}
