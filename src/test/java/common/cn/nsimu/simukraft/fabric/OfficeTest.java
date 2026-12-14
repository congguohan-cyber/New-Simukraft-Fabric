package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import common.cn.nsimu.simukraft.exchange.ExchangeMarketClock;
import common.cn.nsimu.simukraft.exchange.StockExchange;
import common.cn.nsimu.simukraft.mineraldrilling.MineralDrillingDepthCost;
import common.cn.nsimu.simukraft.virtualvein.*;
import java.util.List;
import java.util.UUID;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Util;

public final class OfficeTest {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        try {
            var lookup = net.minecraft.data.registries.VanillaRegistries.createLookup();
            if (!net.minecraft.world.item.Items.STONE.builtInRegistryHolder().areComponentsBound()) {
                net.minecraft.core.registries.BuiltInRegistries.DATA_COMPONENT_INITIALIZERS.build(lookup)
                        .forEach(pending -> pending.apply());
            }
            var ledger = new CityLedger();
            var mayor = UUID.randomUUID();
            var core = new BlockPos(0, 80, 0);
            var city = ledger.interact(mayor, "Mayor", "minecraft:overworld", core).city();
            var worker = UUID.randomUUID();
            ledger.recordBuilder(city, worker);
            var drill = new ServiceOffice(core.east(), ServiceOffice.Kind.DRILL, List.of(core.north(), core.south()));
            var market = new ServiceOffice(core.west(), ServiceOffice.Kind.MARKET, List.of(core.north()));
            assert city.registerOffice(drill) && city.registerOffice(market);
            assert city.staff(drill, worker) && !city.staff(market, worker) && !ledger.assignBuilder(city, core.south(), worker);
            drill.depth(-10);
            drill.depth(10);
            drill.start();
            drill.progress(520);
            assert MineralDrillingDepthCost.additionalSegments(80, drill.lowest(), -11) == 1;
            assert MineralDrillingDepthCost.additionalSegments(80, drill.lowest(), 5) == 0;
            var offer = MarketService.parse(ServiceOffice.Side.SELL, "minecraft:stone 3 2.15 8");
            assert offer != null && market.list(offer) && !market.list(offer);
            market.fill(offer, 3);
            assert MarketService.parse(ServiceOffice.Side.SELL, "stone 3 0 5") == null;
            assert MarketService.parse(ServiceOffice.Side.BUY, "stone 1 -1 4") == null;
            assert MarketService.parse(ServiceOffice.Side.SWAP, "stone 2 stone 3 3") == null;
            assert MarketService.parse(ServiceOffice.Side.RESTOCK, "stone 64 0.21 4").cents() == 21;
            assert MarketService.parse(ServiceOffice.Side.SWAP, "stone 2 wheat 5 1") != null;
            assert MarketService.parse(ServiceOffice.Side.RESTOCK, "missing:item 2 3 4") == null;
            var copy = CityData.fromTag(city.toTag());
            var restored = copy.office(drill.box());
            assert restored.running() && restored.progress() == 520 && restored.lowest() == -10 && restored.depth() == 10;
            assert !copy.availableForWork(worker) && copy.removeOffice(drill.box()) && copy.availableForWork(worker);
            assert copy.office(market.box()).offers().equals(List.of(offer.withRemaining(5)));
            var marketClock = ledger.exchange();
            assert !ExchangeMarketClock.isOpen(1999) && ExchangeMarketClock.isOpen(2000)
                    && ExchangeMarketClock.isOpen(13999) && !ExchangeMarketClock.isOpen(14000);
            assert marketClock.update(6000, List.of(city));
            var prices = marketClock.quotes(city.cityId());
            assert prices.size() == 9 && prices.getFirst().candles().size() == 5;
            var first = prices.getFirst();
            assert marketClock.trade(city, mayor, "Mayor", 14000, first, 1, true).equals("closed");
            assert marketClock.trade(city, UUID.randomUUID(), "Visitor", 6000, first, 1, true).equals("denied");
            assert marketClock.trade(city, mayor, "Mayor", 6000, first, 10000, true).equals("funds");
            assert marketClock.trade(city, mayor, "Mayor", 6000, first, 0, true).equals("quantity");
            assert marketClock.trade(city, mayor, "Mayor", 6000, first, 5, true).equals("ok");
            assert marketClock.trade(city, mayor, "Mayor", 6000, first, 5, true).equals("changed");
            var loaded = new StockExchange();
            loaded.load(marketClock.save());
            var held = loaded.quotes(city.cityId()).getFirst();
            assert held.sharesHeld() == 5 && Math.round(held.costBasis()*100) == Math.round(first.price()*500);
            assert loaded.trade(city, mayor, "Mayor", 6000, held, 6, false).equals("quantity");
            assert loaded.trade(city, mayor, "Mayor", 6000, held, 5, false).equals("ok");
            assert BankService.balance(city) == 2000 && loaded.quotes(city.cityId()).getFirst().costBasis() == 0;
            assert loaded.update(7000, List.of(city)) && !loaded.update(7000, List.of(city));
            assert loaded.quotes(city.cityId()).getFirst().candles().getLast().volume() >= 10;
            assert loaded.update(6000, List.of(city)) && loaded.quotes(city.cityId()).getFirst().candles().size() == 5;
            assert loaded.update(24000L + 3000, List.of(city));
            var overnight = loaded.quotes(city.cityId()).getFirst().candles();
            assert overnight.size() == 14;
            for (int i = 1; i < overnight.size(); i++) assert overnight.get(i).open() == overnight.get(i - 1).close();
            assert loaded.update(24000L * 1000 + 3000, List.of(city));
            assert loaded.quotes(city.cityId()).getFirst().candles().size() == 360;
            var key = VirtualVeinFieldResolver.resolve(42, -18, 3, "minecraft:plains");
            var slot = new VirtualVeinSlot("iron", "Iron", Identifier.parse("minecraft:raw_iron"), -10, 20,
                    12, 1200, 4000, 9, VirtualVeinSlotState.ACTIVE);
            var field = new VirtualVeinFieldProfile("minecraft:overworld", key, key.biomeId(), 12, List.of(slot));
            assert field.slotsAtY(21).isEmpty() && field.slotsAtY(-10).size() == 1;
            var fields = new VeinFields();
            fields.put(VeinFields.consume(field, field.slots(), new int[]{9}));
            var read = new VeinFields();
            read.load(fields.save());
            assert read.get(key).slots().getFirst().state() == VirtualVeinSlotState.DEPLETED;
            System.out.println("Vein exhaustion, rod cost, listings, jobs, exchange clock, history and holdings passed");
        } finally {
            Util.shutdownExecutors();
        }
    }
}
