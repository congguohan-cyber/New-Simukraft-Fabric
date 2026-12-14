package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.building.Residence;
import common.cn.nsimu.simukraft.building.ConstructionSite;
import common.cn.nsimu.simukraft.building.ConstructionPhase;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

public final class CityDataRoundTripTest {
    public static void main(String[] args) throws Exception {
        UUID cityId = UUID.fromString("ac077ce4-27b0-4d13-97a8-a47b2920448e");
        UUID mayorId = UUID.fromString("6be8912e-01b4-4180-a4c6-76a257440528");
        BlockPos cityCore = new BlockPos(-120, 64, 234);
        CityData initial = new CityData(cityId, "测试城", mayorId, "TestMayor", cityCore);
        initial.setDimensionId("minecraft:the_nether");
        initial.depositFunds(17.43);
        FinanceTransactionData donation = new FinanceTransactionData(10L, mayorId, "TestMayor", 17.43D, 37.43D,
                FinanceTransactionData.Type.INCOME, "donation");
        FinanceTransactionData systemNote = new FinanceTransactionData(20L, null, "", 0.0D, 37.43D,
                FinanceTransactionData.Type.SYSTEM, "audit");
        initial.addFinanceTransaction(donation, 10);
        initial.addFinanceTransaction(systemNote, 10);

        CompoundTag tag = initial.toTag();
        assert tag.getIntArray("CityId").orElseThrow().length == 4 : "Changed the original UUID tag format";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(tag, bytes);
        CompoundTag reloaded = NbtIo.readCompressed(new ByteArrayInputStream(bytes.toByteArray()), NbtAccounter.unlimitedHeap());
        CityData copy = CityData.fromTag(reloaded);

        assert copy.cityId().equals(cityId) : "City ID was lost";
        assert copy.cityName().equals("测试城") : "City name was lost";
        assert copy.cityCorePos().equals(cityCore) : "Core position was lost";
        assert copy.dimensionId().equals("minecraft:the_nether") : "Dimension was lost";
        assert copy.funds() == 37.43D : "Funds were changed";
        assert copy.member(mayorId).orElseThrow().permissionLevel() == CityPermissionLevel.MAYOR : "Mayor was lost";
        assert !copy.upgradeState().active() : "A missing upgrade must stay inactive";
        assert copy.financeTransactions().equals(List.of(systemNote, donation)) : "Transaction order or owner changed";
        verifyPopulation(copy);

        reloaded.remove("DimensionId");
        assert CityData.fromTag(reloaded).dimensionId().equals("minecraft:overworld") : "Legacy data lost default dimension";
        reloaded.remove("CityId");
        try {
            CityData.fromTag(reloaded);
            throw new AssertionError("Accepted city data without an ID");
        } catch (IllegalArgumentException expected) {
            assert expected.getMessage().equals("Missing or invalid CityId");
        }
        System.out.println("CityData round trip passed on the Minecraft 26.1.2 NBT API");
    }

    private static void verifyPopulation(CityData legacy) {
        assert legacy.residents().isEmpty() && legacy.lastPopulationDay() == Long.MIN_VALUE :
                "Reading a legacy city populated new fields";
        var builder = UUID.randomUUID();
        var resident = UUID.randomUUID();
        var builderBed = new BlockPos(-119, 64, 234);
        var spareBedInSameHousehold = builderBed.east();
        var residentBed = builderBed.south();
        var control = builderBed.north();
        legacy.setBuilderId(builder);
        legacy.recordCompletedResidence(new Residence(UUID.randomUUID(), "Test house", List.of(control),
                List.of(new Residence.Household("one", List.of(builderBed, spareBedInSameHousehold)),
                        new Residence.Household("two", List.of(residentBed)))));
        assert legacy.setBuilderHome(builderBed);
        assert !legacy.addResident(resident, spareBedInSameHousehold) : "Unrelated residents shared a household";
        assert legacy.addResident(resident, residentBed) : "An empty household was not assigned";
        assert !legacy.addResident(resident, residentBed) : "The same citizen was registered twice";
        var workplace = control.west();
        var legacyAssignment = legacy.toTag();
        legacyAssignment.store("BuilderWorkplace", BlockPos.CODEC, workplace);
        assert CityData.fromTag(legacyAssignment).constructionJob(workplace).worker().equals(builder) : "Lost old employment";
        legacyAssignment.store("BuilderEmployee", UUIDUtil.CODEC, resident);
        assert CityData.fromTag(legacyAssignment).constructionJob(workplace).worker().equals(resident) : "Lost legacy selected resident";
        var first = new ConstructionJob(resident, workplace);
        var second = new ConstructionJob(builder, workplace.south());
        var site = new ConstructionSite(UUID.randomUUID(), resident, workplace, "residential", "fixture.sk",
                "fixture.nbt", "Test", workplace.south(3), 0, false, 45, 3, "hash");
        legacyAssignment.store("ConstructionSite", ConstructionSite.CODEC, site);
        legacyAssignment.putInt("ConstructionEntries", 1);
        legacyAssignment.store("ConstructionPhase", ConstructionPhase.CODEC, ConstructionPhase.MATERIALS);
        var migratedJob = CityData.fromTag(legacyAssignment).constructionJob(workplace);
        assert migratedJob.site().equals(site) && migratedJob.entries() == 1 && migratedJob.phase() == ConstructionPhase.MATERIALS :
                "Migrating single-worksite data changed pending work";
        first.setSite(site);
        first.advance(false);
        assert legacy.addConstructionJob(first) && legacy.addConstructionJob(second);
        assert !legacy.addConstructionJob(new ConstructionJob(resident, workplace.north()));
        legacy.setLastPopulationDay(4L);
        var reloaded = CityData.fromTag(legacy.toTag());
        assert reloaded.homeOf(builder).equals(builderBed) && reloaded.homeOf(resident).equals(residentBed);
        assert reloaded.lastPopulationDay() == 4L && reloaded.residents().equals(List.of(resident));
        assert resident.equals(reloaded.constructionJob(workplace).worker());
        assert reloaded.constructionJob(workplace).site().equals(site) && reloaded.constructionJob(workplace).entries() == 1;
        var decorating = reloaded.constructionJob(workplace);
        decorating.advance(true);
        decorating.advance(true);
        assert ConstructionJob.read(decorating.save(), null).phase() == ConstructionPhase.FINISHING;
        decorating.setPhase(ConstructionPhase.DECORATIONS_BLOCKED);
        assert ConstructionJob.read(decorating.save(), null).phase() == ConstructionPhase.DECORATIONS_BLOCKED;
        assert reloaded.constructionJob(workplace.south()).site() == null;
        reloaded.setBuilderId(null);
        assert reloaded.constructionJob(workplace.south()) == null;
        assert resident.equals(reloaded.constructionJob(workplace).worker()) : "Original builder removal cleared another citizen's job";
        assert reloaded.removeResidence(control);
        assert reloaded.homeOf(builder) == null && reloaded.homeOf(resident) == null;
        assert reloaded.residents().equals(List.of(resident)) : "Losing a home unregistered a live resident";
        assert reloaded.removeResident(resident) && reloaded.residents().isEmpty();
        assert reloaded.constructionJob(workplace) == null;
    }
}
