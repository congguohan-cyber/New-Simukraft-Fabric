package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.building.ConstructionSite;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;

public final class PlanningOrderTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            var box = new BlockPos(0,64,0);
            assert PlanningOrder.validSelection(box,box,box.offset(63,7,15));
            assert !PlanningOrder.validSelection(box,box,box.offset(63,8,15));
            assert !PlanningOrder.validSelection(box,box,box.above(65));
            assert !PlanningOrder.validSelection(box,box,box.east(97));
            assert !PlanningOrder.validSelection(box,box,new BlockPos(Integer.MIN_VALUE,64,0));
            var city = new CityData(UUID.randomUUID(),"Plan",UUID.randomUUID(),"Builder",box);
            var worker = UUID.randomUUID();
            city.setBuilderId(worker);
            var job = new ConstructionJob(worker,box);
            assert city.addConstructionJob(job);
            var site = new ConstructionSite(UUID.randomUUID(),worker,box,"public","a.json","a.nbt","A",
                    box.above(),90,false,5,1,"test");
            job.setSite(site);
            assert !job.canPlan();
            job.advance(false);
            job.markResidenceChecked();
            assert CityData.fromTag(city.toTag()).buildings().contains(site);
            city.recordBuilding(job);
            city.recordBuilding(job);
            var plan = new PlanningOrder(PlanningOrder.Mode.REPLACE,List.of(
                    new PlanningOrder.Cell(box.west(),"minecraft:stone","minecraft:dirt"),
                    new PlanningOrder.Cell(box.north(),"minecraft:stone","minecraft:dirt")),0,0,PlanningOrder.State.QUEUED);
            assert plan.charge()==8;
            job.plan(plan.advance(true).pause(PlanningOrder.State.MATERIALS));
            city = CityData.fromTag(city.toTag());
            job = city.constructionJob(box);
            assert job.planningActive() && job.planning().cursor()==1 && job.planning().state()==PlanningOrder.State.MATERIALS;
            job.plan(job.planning().advance(false));
            assert !job.planningActive() && job.planning().completed()==1;
            assert city.buildings().size()==1;
            city.forgetBuilding(site.id());
            assert job.site()==null && CityData.fromTag(city.toTag()).buildings().isEmpty();
            System.out.println("Planning limits, charges, pause, old complete orders and building retirement passed");
        } finally { Util.shutdownExecutors(); }
    }
}
