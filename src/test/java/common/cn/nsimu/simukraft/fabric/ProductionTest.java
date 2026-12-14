package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ProductionSite;
import common.cn.nsimu.simukraft.city.LogisticsNode;
import common.cn.nsimu.simukraft.farmland.FarmCrop;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipInputStream;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class ProductionTest {
    public static void main(String[] args) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            var lookup = net.minecraft.data.registries.VanillaRegistries.createLookup();
            if (!Items.CLAY_BALL.builtInRegistryHolder().areComponentsBound()) {
                net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup)
                        .forEach(pending -> pending.apply());
            }
            stock();
            orders();
            logistics();
            plans();
            System.out.println("Production, warehouse fees and transfers, workers, fields, official recipes and persistence passed");
        } finally {
            Util.shutdownExecutors();
        }
    }

    private static void stock() {
        var left = new SimpleContainer(1);
        var right = new SimpleContainer(1);
        left.setItem(0, new ItemStack(Items.CLAY_BALL, 13));
        right.setItem(0, new ItemStack(Items.CLAY_BALL, 20));
        List<Container> chests = List.of(left, right);
        var attempt = new ProductionStock();
        assert !attempt.take(chests, Items.CLAY_BALL, 34);
        assert left.countItem(Items.CLAY_BALL) == 13 && right.countItem(Items.CLAY_BALL) == 20;
        attempt = new ProductionStock();
        assert attempt.take(chests, Items.CLAY_BALL, 32);
        assert !attempt.put(chests, new ItemStack(Items.BRICK, 65));
        assert left.countItem(Items.CLAY_BALL) == 13 && right.countItem(Items.CLAY_BALL) == 20;
        attempt = new ProductionStock();
        assert attempt.take(chests, Items.CLAY_BALL, 32);
        assert attempt.put(chests, new ItemStack(Items.BRICK, 32));
        attempt.commit();
        assert left.countItem(Items.BRICK) == 32 && right.countItem(Items.CLAY_BALL) == 1;
        assert !new ProductionStock().put(chests, new ItemStack(Items.MILK_BUCKET));
    }

    private static void orders() {
        var ledger = new CityLedger();
        var core = new BlockPos(0, 70, 0);
        var city = ledger.interact(UUID.randomUUID(), "Mayor", "minecraft:overworld", core).city();
        var worker = UUID.randomUUID();
        ledger.recordBuilder(city, worker);
        var box = core.east();
        var field = new ProductionSite(box, box, 0, "", "wheat");
        assert city.registerProduction(field) && !city.registerProduction(field);
        assert !field.setRunning(true) && city.changeProducer(field, worker) && !field.setRunning(true);
        assert CitizenOccupation.find(city, worker).equals(new CitizenOccupation("farmer", box));
        assert !field.setArea(box, box.east(33)) && !field.setArea(box, box.above());
        assert field.setArea(box, box.east(32).south(32)) && field.overlaps(box.above(), box.above());
        assert !field.overlaps(box.above(2), box.above(2)) && !field.overlaps(box.west(), box.west());
        assert field.setRunning(true) && !field.setArea(box, box) && !field.select("melon");
        assert !ledger.assignBuilder(city, core.west(), worker);
        field.progress(19);
        var read = CityData.fromTag(city.toTag());
        assert read.production(box).progress() == 19 && read.production(box).running() && !read.availableForWork(worker);
        assert read.production(box).max().equals(box.east(32).south(32));
        assert read.changeProducer(read.production(box), null) && read.availableForWork(worker);
        assert !read.production(box).running();
        ledger.releaseBuilder(worker);
        assert field.worker() == null && !field.running();
        assert CitizenOccupation.find(city, worker) == null;
        assert FarmCrop.values().length == 6 && FarmCrop.MELON.shouldPlantAt(-1, -1)
                && !FarmCrop.PUMPKIN.shouldPlantAt(-1, 0);
    }

    private static void logistics() {
        var ledger = new CityLedger();
        var box = new BlockPos(1, 71, 3);
        var city = ledger.interact(UUID.randomUUID(), "Mayor", "minecraft:overworld", box.west()).city();
        var worker = UUID.randomUUID();
        ledger.recordBuilder(city, worker);
        var warehouse = new LogisticsNode(box, true);
        var client = new LogisticsNode(box.east(8), false);
        assert city.registerLogistics(warehouse) && city.registerLogistics(client);
        assert !city.changeStorageWorker(client, worker) && city.changeStorageWorker(warehouse, worker);
        assert CitizenOccupation.find(city, worker).equals(new CitizenOccupation("storage", box));
        assert !ledger.assignBuilder(city, box.north(), worker);
        assert warehouse.bind(List.of(box.east(), box.east(), box.south()));
        assert warehouse.containers().size() == 2 && !warehouse.bind(List.of(box.east()));
        assert !warehouse.bind(java.util.stream.IntStream.rangeClosed(1, 65).mapToObj(box::west).toList());
        var route = new LogisticsNode.Route(client.box(), true, "minecraft:sugar", 4, 35, true);
        assert warehouse.add(route) && !warehouse.add(route);
        assert warehouse.edit(0, false) && !warehouse.routes().getFirst().enabled();
        var restored = CityData.fromTag(city.toTag());
        assert restored.logistics(box).routes().equals(List.of(route.toggle()));
        assert restored.logistics(box).worker().equals(worker) && !restored.availableForWork(worker);
        assert restored.removeLogistics(client.box()) && restored.logistics(box).routes().isEmpty();
        assert restored.removeLogistics(box) && restored.availableForWork(worker);
        assert WarehouseService.fee(box, box.east(256)) == 0.02 && WarehouseService.fee(box, box.east(257)) == 0.03;
        assert WarehouseService.fee(box, box.east(320)) == 0.03 && WarehouseService.fee(box, box.east(321)) == 0.04;
        var from = new SimpleContainer(2);
        var to = new SimpleContainer(1);
        from.setItem(0, new ItemStack(Items.SUGAR, 4));
        from.setItem(1, new ItemStack(Items.SUGAR, 12));
        to.setItem(0, new ItemStack(Items.SUGAR, 58));
        var item = from.getItem(0);
        assert WarehouseService.inventory(List.of(from)).getFirst().count() == 16;
        city.setFunds(0);
        assert WarehouseService.move(List.of(from), List.of(to), item, 14, city, 0.02) == 0;
        assert from.countItem(Items.SUGAR) == 16 && to.countItem(Items.SUGAR) == 58;
        city.setFunds(1);
        assert WarehouseService.move(List.of(from), List.of(to), item, 14, city, 0.02) == 6;
        assert city.funds() == 0.98 && from.countItem(Items.SUGAR) == 10 && to.countItem(Items.SUGAR) == 64;
        assert WarehouseService.move(List.of(from), List.of(to), from.getItem(1), 14, city, 0.02) == 0;
        assert city.funds() == 0.98 && from.countItem(Items.SUGAR) == 10;
    }

    private static void plans() throws Exception {
        int found = 0, recipes = 0;
        try (var stream = new ZipInputStream(ProductionTest.class.getResourceAsStream(
                "/assets/simukraft/building/official_building.zip"))) {
            var digest = MessageDigest.getInstance("SHA-256");
            for (var entry = stream.getNextEntry(); entry != null; entry = stream.getNextEntry()) {
                if (!entry.getName().startsWith("buildings/industry/") || !entry.getName().endsWith(".nbt")) continue;
                var hash = HexFormat.of().formatHex(digest.digest(stream.readAllBytes()));
                var key = IndustryCatalog.key(entry.getName().substring("buildings/industry/".length()), hash);
                var plan = IndustryCatalog.find(key);
                if (plan == null) continue;
                found++;
                assert entry.getName().endsWith("/" + plan.name() + ".nbt");
                recipes += plan.recipes().size();
                for (var recipe : plan.recipes()) {
                    assert !recipe.products().isEmpty() && recipe.duration() > 0;
                    assert recipe.steps().stream().noneMatch(s -> s.points().isEmpty());
                }
                if (plan.name().equals("brick_kiln")) {
                    var rule = plan.recipe("clay_ball_to_brick");
                    assert rule.duration() == 140 && rule.materials().getFirst().amount() == 32;
                    assert rule.products().getFirst().item() == Items.BRICK;
                    var site = new ProductionSite(BlockPos.ZERO, new BlockPos(12, 70, 7), 90, key, rule.id());
                    assert IndustryCatalog.placed(site, plan.inputs().getFirst()).equals(new BlockPos(11, 70, 13));
                }
                if (plan.name().equals("brick_factory")) {
                    var rule = plan.recipe("dirt_water_to_clay_ball");
                    var batch = new ProductionSite(BlockPos.ZERO,BlockPos.ZERO,0,"brick_factory","dirt_water_to_clay_ball");
                    batch.progress(60);
                    assert !batch.select("brick") && batch.progress()==60;
                    assert batch.select("dirt_water_to_clay_ball") && batch.progress()==60;
                    batch.progress(0);
                    assert batch.select("brick");
                    assert rule.operation() == IndustryCatalog.Operation.CLAY && rule.duration() == 220;
                    assert rule.vats().size() == 10 && rule.vats().stream().distinct().count() == 10;
                    assert rule.materials().getFirst().item() == Items.DIRT && rule.materials().getFirst().amount() == 10;
                    assert rule.materials().getLast().item() == Items.POTION;
                    assert rule.products().getFirst().maximum().getCount() == 40;
                    var bottles = new SimpleContainer(1);
                    bottles.setItem(0, net.minecraft.world.item.alchemy.PotionContents.createItemStack(
                            Items.POTION, net.minecraft.world.item.alchemy.Potions.AWKWARD));
                    assert !new ProductionStock().take(List.of(bottles), ClayWork.water(), 1);
                    bottles.setItem(0, ClayWork.water());
                    assert new ProductionStock().take(List.of(bottles), ClayWork.water(), 1);
                    assert bottles.countItem(Items.POTION) == 1;
                }
                if (plan.name().equals("lumberjacks_house")) {
                    var rule = plan.recipe("harvest_natural_trees");
                    assert rule.operation() == IndustryCatalog.Operation.LOGGING && rule.duration() == 140;
                    assert plan.inputs().size() == 4 && plan.outputs().equals(plan.inputs());
                    var forest = plan.forest();
                    assert forest.size().equals(new BlockPos(12, 8, 12)) && forest.radius() == 32;
                    assert forest.columns() == 128 && forest.minLeaves() == 4 && forest.maxBlocks() == 160;
                    assert !LumberWork.inArea(forest, new BlockPos(11, 0, 11));
                    assert LumberWork.inArea(forest, new BlockPos(12, 0, 11));
                    assert LumberWork.inArea(forest, new BlockPos(-32, -4, 43));
                    assert !LumberWork.inArea(forest, new BlockPos(-33, 0, 1));
                    assert !LumberWork.inArea(forest, new BlockPos(1, 33, 12));
                    var job = new ProductionSite(BlockPos.ZERO, new BlockPos(5, 70, 6), 90, key, rule.id());
                    assert CitizenOccupation.productionRole(job).equals("lumberjacks_house");
                    assert IndustryCatalog.placed(job, plan.inputs().getFirst()).equals(new BlockPos(-2, 71, 15));
                }
            }
        }
        // A plain bootstrap lacks the registered Sim-U-Kraft ironworks and cheese products.
        assert found == 10 && recipes == 19 : found + " plans, " + recipes + " recipes";
        assert IndustryCatalog.find("not an official blueprint") == null;
    }
}
