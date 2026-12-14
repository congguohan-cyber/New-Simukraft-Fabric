package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;

public final class BankTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            assert BankService.parseCents(" 12,34 ") == 1234;
            assert BankService.parseCents("0.01") == 1;
            assert BankService.parseCents("1.2") == 120;
            for (String text : List.of("-1", "NaN", "1.234", "3e2", "", "1234567890", "0.00"))
                assert BankService.parseCents(text) <= 0 : text;
            assert BankService.amount(1005).equals("10.05");
            var ledger = new CityLedger();
            var core = new BlockPos(0, 72, 0);
            var city = ledger.interact(UUID.randomUUID(), "Mayor", "minecraft:overworld", core).city();
            var worker = UUID.randomUUID();
            var teller = UUID.randomUUID();
            ledger.recordBuilder(city, worker);

            var box = core.east();
            var counter = core.west();
            assert ledger.assignBuilder(city, box, worker);
            var job = city.constructionJob(box);
            ledger.queueConstruction(city, new ConstructionSite(UUID.randomUUID(), worker, box, "public",
                    "bank.sk", "bank.nbt", "Bank", core.north(), 0, false, 0, 1, "test"));
            ledger.registerBank(city, job, counter);
            assert city.bank(counter) == null;
            ledger.advanceConstruction(city, job, 0, false);
            ledger.registerBank(city, job, counter);
            var bed = core.south();
            ledger.finishResidenceCheck(city, job, new common.cn.nsimu.simukraft.building.Residence(
                    UUID.randomUUID(), "Home", List.of(), List.of(new common.cn.nsimu.simukraft.building.Residence.Household("A", List.of(bed)))));
            assert ledger.addResident(city, teller, bed);
            var opened = city.bank(counter);
            assert opened != null && opened.teller() == null;
            assert !ledger.changeTeller(city, opened, worker);
            assert ledger.changeTeller(city, opened, teller);
            assert !ledger.changeTeller(city, opened, teller);
            ledger.releaseBuildBox(city.dimensionId(), box);
            assert !ledger.assignBuilder(city, box, teller);
            var restored = CityData.fromTag(city.toTag());
            assert restored.bank(counter).teller().equals(teller) && !restored.availableForWork(teller);
            ledger.releaseResident(teller);
            assert city.bank(counter).teller() == null;
            assert ledger.changeTeller(city, city.bank(counter), worker);
            ledger.removeBank(city.dimensionId(), counter);
            assert city.bank(counter) == null && city.availableForWork(worker);
            assert CityData.fromTag(city.toTag()).bank(counter) == null;
            System.out.println("Bank amounts, job exclusion, removal and persistence passed");
        } finally {
            Util.shutdownExecutors();
        }
    }
}
