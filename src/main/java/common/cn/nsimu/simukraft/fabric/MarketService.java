package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import common.cn.nsimu.simukraft.city.ServiceOffice.Kind;
import common.cn.nsimu.simukraft.city.ServiceOffice.Offer;
import common.cn.nsimu.simukraft.city.ServiceOffice.Side;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;

final class MarketService {
    record Listing(CityData city, ServiceOffice office, Offer offer) {}
    private MarketService() {}

    static ItemStack stack(Identifier id) {
        return BuiltInRegistries.ITEM.get(id).map(item -> new ItemStack(item.value())).orElse(ItemStack.EMPTY);
    }

    static Offer parse(Side side, String line) {
        var words = line.strip().split("\\s+");
        if (words.length != (side == Side.SWAP ? 5 : 4)) return null;
        try {
            var item = Identifier.tryParse(words[0]);
            if (item == null || stack(item).isEmpty()) return null;
            var pay = side == Side.SWAP ? Identifier.tryParse(words[2]) : null;
            if (side == Side.SWAP && (pay == null || stack(pay).isEmpty())) return null;
            var offer = new Offer(UUID.randomUUID(), side, item, Integer.parseInt(words[1]),
                    pay == null ? BankService.parseCents(words[2]) : 0, pay, pay == null ? 0 : Integer.parseInt(words[3]),
                    Integer.parseInt(words[words.length - 1]));
            return offer.valid() ? offer : null;
        } catch (NumberFormatException invalid) { return null; }
    }

    static List<Listing> listings(ServerLevel level, CityData local, ServiceOffice current, boolean manage) {
        var rows = new ArrayList<Listing>();
        for (var city : CityLedger.get(level).citiesIn(local.dimensionId())) {
            if (manage != (city == local)) continue;
            for (var site : city.offices()) {
                if (site.kind() != Kind.MARKET || (manage ? site != current : !city.onDuty(site.worker()))) continue;
                if (!OfficeService.present(level, city, site)) continue;
                for (var offer : site.offers()) {
                    if (manage || offer.side() != Side.RESTOCK) rows.add(new Listing(city, site, offer));
                }
            }
        }
        return List.copyOf(rows);
    }

    static List<Container> stores(ServerLevel level, CityData city, ServiceOffice market) {
        if (market.kind() != Kind.MARKET || !OfficeService.present(level, city, market)) return List.of();
        return WarehouseService.storage(level, city, market.containers());
    }

    static int count(List<Container> stores, ItemStack example) {
        int amount = 0;
        for (var store : stores) for (int i = 0; i < ProductionStock.slots(store); i++) {
            var item = store.getItem(i);
            if (ItemStack.isSameItemSameComponents(item, example)) amount += item.getCount();
        }
        return amount;
    }

    /** Batches the seller can currently supply or the buyer can currently afford. Recheck on settlement. */
    static int available(ServerLevel level, Listing listing) {
        var offer = listing.offer();
        if (offer.side() == Side.BUY) return (int) Math.min(offer.remaining(), BankService.balance(listing.city()) / offer.cents());
        int stock = count(stores(level, listing.city(), listing.office()), stack(offer.item()));
        return Math.min(offer.remaining(), stock / offer.amount());
    }

    /** Stage both inventories first. No city balance changes until the complete order fits. */
    static String deal(ServerLevel level, ServerPlayer player, OfficeService.Desk local, Listing remote, int times) {
        var city = local.city();
        var other = remote.city();
        var office = local.office();
        var source = remote.office();
        var offer = remote.offer();
        if (city == other || office.kind() != Kind.MARKET || source.kind() != Kind.MARKET
                || !city.dimensionId().equals(other.dimensionId()) || !city.dimensionId().equals(level.dimension().identifier().toString())
                || !OfficeService.present(level, city, office) || !OfficeService.present(level, other, source)
                || !city.onDuty(office.worker()) || !other.onDuty(source.worker()) || !source.offers().contains(offer)
                || offer.side() == Side.RESTOCK || player == null && offer.side() != Side.SELL) return "changed";
        if (player != null && !local.equals(OfficeService.resolve(player, office.box()))) return "denied";
        if (times <= 0 || times > 64 || times > offer.remaining()) return "quantity";
        List<Container> localStock = player == null ? stores(level, city, office) : List.of(player.getInventory());
        var remoteStock = stores(level, other, source);
        if (remoteStock.isEmpty() || localStock.isEmpty() || remoteStock.stream().anyMatch(localStock::contains)) return "storage";
        boolean buying = offer.side() == Side.BUY;
        var payer = buying ? other : city;
        var payee = buying ? city : other;
        long cents = offer.cents() * times;
        if (BankService.balance(payer) < cents || !BankService.canReceive(payee, cents)) return "funds";
        var item = stack(offer.item());
        var payment = offer.payment() == null ? ItemStack.EMPTY : stack(offer.payment());
        if (item.isEmpty() || offer.side() == Side.SWAP && payment.isEmpty()) return "invalid";
        var transfer = new ProductionStock();
        int amount = offer.amount() * times;
        int cost = offer.paymentAmount() * times;
        if (!transfer.take(buying ? localStock : remoteStock, item, amount)
                || cost > 0 && !transfer.take(localStock, payment, cost)) return "stock";
        if (!transfer.put(buying ? remoteStock : localStock, item.copyWithCount(amount))
                || cost > 0 && !transfer.put(remoteStock, payment.copyWithCount(cost))) return "full";
        transfer.commit();
        if (cents > 0) {
            BankService.post(player, payer, -cents, player == null ? "market_restock" : "market_buy");
            BankService.post(player, payee, cents, "market_sell");
        }
        source.fill(offer, times);
        CityLedger.get(level).setDirty();
        if (player != null) player.inventoryMenu.broadcastChanges();
        return "ok";
    }

    /** A private order caps both unit price and total batches. Replenish only while below one target batch. */
    static void restock(ServerLevel level, CityData city, ServiceOffice market) {
        for (var request : market.offers()) {
            if (request.side() != Side.RESTOCK) continue;
            var stock = stores(level, city, market);
            if (stock.size() != market.containers().size() || stock.isEmpty()) return;
            int needed = request.amount() - count(stock, stack(request.item()));
            if (needed <= 0) continue;
            var candidates = listings(level, city, market, false).stream()
                    .filter(l -> l.offer().side() == Side.SELL && l.offer().item().equals(request.item())
                            && l.offer().amount() <= needed && l.offer().cents() <= request.cents() * l.offer().amount())
                    .sorted(Comparator.comparingDouble(l -> (double) l.offer().cents() / l.offer().amount())).toList();
            for (var listing : candidates) {
                if (deal(level, null, new OfficeService.Desk(city, market), listing, 1).equals("ok")) {
                    market.fill(request, 1);
                    return;
                }
            }
        }
    }
}
