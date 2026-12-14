package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.building.Residence;
import common.cn.nsimu.simukraft.medical.DiseaseType;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;

public final class CitizenLifeTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            var city = new CityData(UUID.randomUUID(),"Town",UUID.randomUUID(),"Mayor",BlockPos.ZERO);
            var man = new UUID(0,2);
            var woman = new UUID(0,1);
            var child = new UUID(0,3);
            var a = new BlockPos(1,64,0);
            var b = a.south();
            var crib = b.south();
            var single = a.east(4);
            city.recordCompletedResidence(new Residence(UUID.randomUUID(),"H",List.of(),List.of(
                    new Residence.Household("A",List.of(a,b,crib)), new Residence.Household("B",List.of(single)))));
            city.setBuilderId(man);
            assert city.setBuilderHome(a) && city.addResident(woman,single);
            assert !city.moveIn(woman,b);
            assert city.life(woman).marry(city.life(man)) && city.moveIn(woman,b);
            assert city.life(man).susceptible(2) && !city.life(man).susceptible(1);
            assert city.life(woman).expect(5,crib);
            assert !city.availableForWork(woman) && !city.addConstructionJob(new ConstructionJob(woman,single));
            assert !city.newborn(child,woman,crib,7) && !city.onDuty(woman);
            city = CityData.fromTag(city.toTag());
            assert city.homeOf(woman).equals(b) && city.life(woman).nursery().equals(crib);
            assert city.newborn(child,woman,crib,8);
            assert !city.newborn(UUID.randomUUID(),woman,crib,8);
            assert city.occupiedBeds().size()==3 && !city.availableForWork(child);
            city = CityData.fromTag(city.toTag());
            assert city.homeOf(child).equals(crib) && city.life(child).father().equals(man);
            assert !city.onDuty(woman);
            city.life(woman).nextDay(9);
            assert city.onDuty(woman);
            var person = city.life(child);
            assert person.nextDay(24) && person.age()==17 && !person.nextDay(23);
            assert person.nextDay(25) && person.age()==18 && city.availableForWork(child);
            assert person.nextDay(28) && person.age()==18 && person.nextDay(29) && person.age()==19;
            assert !person.marry(city.life(man)) && person.closeKin(city.life(man));
            assert city.addConstructionJob(new ConstructionJob(child,single));
            person.sicken(DiseaseType.COLD);
            person.admit(a.above(10));
            person.care(50,true);
            assert person.care(12050,true)==120;
            assert !person.susceptible(10);
            city = CityData.fromTag(city.toTag());
            person = city.life(child);
            assert city.jobForWorker(child)!=null && !city.onDuty(child) && person.treatment()==12000;
            person.care(10,true);
            person.care(12009,true);
            assert person.disease().isActive();
            person.care(12010,true);
            assert !person.disease().isActive();
            person.admit(null);
            assert city.onDuty(child);
            person.metabolize(0);
            person.metabolize(7200*15);
            assert person.hunger()==5;
            person.eat(25);
            assert person.hunger()==20;
            assert city.removeResident(woman) && city.life(man).partner()==null;
            System.out.println("Family beds, birth, growth, jobs, leave, treatment, time reversal and save/load passed");
        } finally { Util.shutdownExecutors(); }
    }
}
