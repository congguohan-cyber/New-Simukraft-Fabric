package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import common.cn.nsimu.simukraft.fabric.ShopCatalog.Deal;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;

final class ShopTrade {
    private ShopTrade() {}

    static void tax(ServerLevel level, CityData city) {
        long day = Math.floorDiv(level.getOverworldClockTime(), 24000L);
        if (city.sales() <= 0 || city.salesDay() >= day) return;
        long due = Math.round(city.sales() * 0.25);
        if (!BankService.canReceive(city, due)) return;
        if (due > 0) BankService.post(null, city, due, "commercial_enterprise_tax");
        city.closeSales();
        CityLedger.get(level).setDirty();
    }

    static int available(ServerLevel level, CityData city, ServiceOffice shop, Deal deal) {
        var plan = ShopCatalog.plan(shop);
        if (plan == null) return 0;
        int available = 64;
        for (var cost : deal.cost()) {
            var rule = plan.stock().get(cost.id());
            if (rule != null) available = Math.min(available, (rule.max() - shop.stock(cost.id())) / cost.count());
        }
        if (!deal.ingredients().isEmpty()) {
            var storage = WarehouseService.storage(level, city, shop.containers());
            for (var need : deal.ingredients())
                available = Math.min(available, MarketService.count(storage, need.stack()) / need.count());
        } else if (!deal.result().money()) {
            available = Math.min(available, shop.stock(deal.result().id()) / deal.result().count());
        }
        return Math.max(0, available);
    }

    static int nutrition(Deal deal) {
        if (!deal.servesFood() || deal.price() <= 0 || deal.result().money()) return 0;
        var food = deal.result().stack().get(DataComponents.FOOD);
        return food == null ? 0 : food.nutrition() * deal.result().count();
    }

    /** Stage goods and check both balances before committing the transaction on the server thread. */
    static String trade(ServerLevel level, CityData city, ServiceOffice shop, Deal deal, ServerPlayer player, int count) {
        var plan = ShopCatalog.plan(shop);
        if (shop.kind() != ServiceOffice.Kind.SHOP || plan == null || !plan.deals().contains(deal)
                || !city.onDuty(shop.worker()) || !OfficeService.present(level, city, shop)) return "changed";
        if (player != null) {
            if (!new OfficeService.Desk(city,shop).equals(OfficeService.resolve(player, shop.box()))) return "denied";
        } else if (nutrition(deal) == 0 || count != 1) return "denied";
        if (count < 1 || count > 64) return "quantity";
        ShopCatalog.restock(shop, level.getGameTime());
        if (count > available(level, city, shop, deal)) return "stock";
        var product = deal.result();
        long payment = deal.price() * count;
        long income = player == null ? Math.round(payment * 0.4) : product.cents() * count;
        if (player != null && BankService.balance(city) < payment || !BankService.canReceive(city, income)) return "funds";
        var change = new ProductionStock();
        var stores = WarehouseService.storage(level, city, shop.containers());
        for (var need : deal.ingredients()) {
            if (!change.take(stores, need.stack(), need.count() * count)) return "stock";
        }
        if (player != null) {
            List<Container> bag = List.of(player.getInventory());
            for (var cost : deal.cost()) {
                if (!cost.money() && !change.take(bag, cost.stack(), cost.count() * count)) return "stock";
            }
            if (!product.money() && !change.put(bag, product.stack().copyWithCount(product.count() * count))) return "full";
        }
        change.commit();
        for (var cost : deal.cost()) if (plan.stock().containsKey(cost.id())) shop.adjust(cost.id(), cost.count()*count);
        if (!product.money() && deal.ingredients().isEmpty()) shop.adjust(product.id(), -product.count()*count);
        if (player != null && payment > 0) {
            tax(level, city);
            BankService.post(player, city, -payment, "commercial_trade");
            city.recordSales(Math.floorDiv(level.getOverworldClockTime(),24000L), payment);
        }
        if (income > 0) BankService.post(player, city, income, player == null ? "commercial_npc_food_tax" : "commercial_trade");
        if (player != null) player.inventoryMenu.broadcastChanges();
        CityLedger.get(level).setDirty();
        return "ok";
    }
}
