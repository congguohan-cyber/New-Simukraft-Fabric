package common.cn.nsimu.simukraft.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ServiceOffice.Kind;
import common.cn.nsimu.simukraft.city.ServiceOffice.Side;
import common.cn.nsimu.simukraft.exchange.ExchangeMarketClock;
import common.cn.nsimu.simukraft.exchange.ExchangePriceMath;
import common.cn.nsimu.simukraft.exchange.ExchangeQuote;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.dialog.ActionButton;
import net.minecraft.server.dialog.CommonButtonData;
import net.minecraft.server.dialog.CommonDialogData;
import net.minecraft.server.dialog.DialogAction;
import net.minecraft.server.dialog.Input;
import net.minecraft.server.dialog.MultiActionDialog;
import net.minecraft.server.dialog.NoticeDialog;
import net.minecraft.server.dialog.action.StaticAction;
import net.minecraft.server.dialog.body.DialogBody;
import net.minecraft.server.dialog.body.PlainMessage;
import net.minecraft.server.dialog.input.TextInput;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;

final class OfficePanel {
    private static final String GUI = "gui.simukraft.office.";
    private static final Map<ServerPlayer, Session> SESSIONS = new WeakHashMap<>();
    private record Session(String token, OfficeService.Desk desk, long revision, ExchangeQuote quote,
                           List<MarketService.Listing> listings, List<WarehouseService.Entry> inventory) {}

    private OfficePanel() {}

    static LiteralArgumentBuilder<CommandSourceStack> command() {
        return Commands.literal("office").then(Commands.argument("entry", StringArgumentType.greedyString())
                .executes(ctx -> submit(ctx.getSource().getPlayerOrException(), StringArgumentType.getString(ctx, "entry"))));
    }

    static void open(ServerPlayer player, BlockPos pos) {
        SESSIONS.remove(player);
        var desk = OfficeService.resolve(player, pos);
        if (desk == null) player.sendOverlayMessage(Component.translatable(GUI + "denied"));
        else display(player, desk, "main", 0, null);
    }

    private static int number(String value) {
        try { return Integer.parseInt(value); }
        catch (NumberFormatException invalid) { return Integer.MIN_VALUE; }
    }

    static int submit(ServerPlayer player, String entry) {
        var args = entry.split(" ", 3);
        var session = SESSIONS.get(player);
        if (session == null || args.length < 2 || !session.token().equals(args[0])) return 0;
        SESSIONS.remove(player);
        var desk = session.desk();
        var office = desk.office();
        var city = desk.city();
        if (!desk.equals(OfficeService.resolve(player, office.box()))) return 0;
        if (office.revision() != session.revision()) {
            display(player, desk, "main", 0, "changed");
            return 0;
        }
        var level = player.level();
        var ledger = CityLedger.get(level);
        var command = args[1];
        String value = args.length == 3 ? args[2] : "";
        int index = number(value);
        var kind = office.kind();
        String result = "invalid", page = "main";
        int selection = 0;
        switch (command) {
            case "goods" -> {
                if (kind != Kind.SHOP || index < 0 || office.worker() == null) return 0;
                display(player,desk,"main",Math.min(index,1000),null);
                return 1;
            }
            case "main", "choose", "details", "orders", "browse", "inventory", "create" -> {
                if (command.equals("details") && (kind != Kind.EXCHANGE || index < 0)) return 0;
                if (!command.equals("details") && !command.equals("main") && !command.equals("choose")
                        && kind != Kind.MARKET) return 0;
                display(player, desk, command, Math.clamp(index, 0, 10000), null);
                return 1;
            }
            case "history" -> {
                if (kind != Kind.EXCHANGE || session.quote() == null || index < 0 || office.worker() == null) return 0;
                refreshExchange(player);
                var quotes = ledger.exchange().quotes(city.cityId());
                for (int i = 0; i < quotes.size(); i++) {
                    if (quotes.get(i).id().equals(session.quote().id())) {
                        history(player, desk, quotes.get(i), i, index);
                        return 1;
                    }
                }
                return 0;
            }
            case "hire", "fire" -> {
                UUID next = null;
                if (command.equals("hire")) {
                    try { next = UUID.fromString(value); }
                    catch (IllegalArgumentException invalid) { return 0; }
                }
                if (city.staff(office, next)) {
                    if (next != null) CityStory.HIRED.grant(player);
                    result = "ok";
                }
            }
            default -> {
                if (!city.onDuty(office.worker())) {
                    display(player,desk,"main",0,"leave");
                    return 0;
                }
                switch (kind) {
                    case CLINIC -> { return 0; }
                    case SHOP -> {
                        var parts = value.split(" ", 2);
                        if (!command.equals("purchase") || parts.length != 2) return 0;
                        int row = number(parts[0]);
                        var plan = ShopCatalog.plan(office);
                        if (plan == null || row < 0 || row >= plan.deals().size()) return 0;
                        selection = row / 4;
                        result = ShopTrade.trade(level,city,office,plan.deals().get(row),player,number(parts[1]));
                    }
                    case EXCHANGE -> {
                        var quote = session.quote();
                        if (quote == null || !(command.equals("buy") || command.equals("sell"))) return 0;
                        refreshExchange(player);
                        result = ledger.exchange().trade(city, player.getUUID(), player.getName().getString(),
                                level.getOverworldClockTime(), quote, index, command.equals("buy"));
                        var quotes = ledger.exchange().quotes(city.cityId());
                        for (int i = 0; i < quotes.size(); i++) if (quotes.get(i).id().equals(quote.id())) {
                            page = "details";
                            selection = i;
                        }
                    }
                    case DRILL -> {
                        switch (command) {
                            case "depth" -> result = Drilling.setDepth(level, city, office, index);
                            case "start" -> {
                                office.start();
                                result = Drilling.work(level, city, office, 0);
                                if (!result.equals("working")) office.stop(result);
                                else result = "ok";
                            }
                            case "stop" -> { office.stop("idle"); result = "ok"; }
                            default -> { return 0; }
                        }
                    }
                    case MARKET -> {
                        page = "orders";
                        switch (command) {
                            case "SELL", "BUY", "SWAP", "RESTOCK" -> {
                                var offer = MarketService.parse(Side.valueOf(command), value);
                                if (offer != null && office.list(offer)) result = "ok";
                            }
                            case "cancel" -> {
                                if (index < 0 || index >= session.listings().size()) return 0;
                                var listing = session.listings().get(index);
                                if (listing.office() == office && office.cancel(listing.offer().id())) result = "ok";
                            }
                            case "deal" -> {
                                var parts = value.split(" ", 2);
                                if (parts.length != 2) return 0;
                                int id = number(parts[0]);
                                if (id < 0 || id >= session.listings().size()) return 0;
                                result = MarketService.deal(level, player, desk, session.listings().get(id), number(parts[1]));
                                page = "browse";
                            }
                            case "take", "deposit" -> {
                                var stores = MarketService.stores(level, city, office);
                                List<Container> inventory = List.of(player.getInventory());
                                int moved;
                                if (command.equals("take")) {
                                    if (index < 0 || index >= session.inventory().size()) return 0;
                                    var selected = session.inventory().get(index);
                                    moved = WarehouseService.move(stores, inventory, selected.stack(), selected.count(), city, 0);
                                } else {
                                    if (index < 1 || index > net.minecraft.world.entity.player.Inventory.INVENTORY_SIZE) return 0;
                                    var transfer = new ProductionStock();
                                    moved = transfer.depositSlot(player.getInventory(), index - 1, stores);
                                    if (moved > 0) transfer.commit();
                                }
                                player.inventoryMenu.broadcastChanges();
                                result = moved > 0 ? "ok" : "full";
                                page = "inventory";
                            }
                            default -> { return 0; }
                        }
                    }
                }
            }
        }
        ledger.setDirty();
        display(player, desk, page, selection, result);
        return result.equals("ok") ? 1 : 0;
    }

    private static void refreshExchange(ServerPlayer player) {
        var level = player.level().getServer().overworld();
        var ledger = CityLedger.get(level);
        if (ledger.exchange().update(level.getOverworldClockTime(), ledger.citiesIn(level.dimension().identifier().toString())))
            ledger.setDirty();
    }

    private static void display(ServerPlayer player, OfficeService.Desk desk, String page, int selection, String result) {
        String token = UUID.randomUUID().toString();
        String prefix = "/simukraft office " + token + " ";
        var office = desk.office();
        var city = desk.city();
        var level = player.level();
        var lines = new ArrayList<DialogBody>();
        var inputs = new ArrayList<Input>();
        var actions = new ArrayList<ActionButton>();
        var worker = office.worker() == null ? Component.translatable(GUI + "vacant")
                : BuildBoxNetwork.citizenName(level, city, office.worker());
        lines.add(line("summary", city.cityName(), worker, BankService.amount(BankService.balance(city))));
        lines.add(new PlainMessage(CitizenOccupation.title(CitizenOccupation.officeRole(office)), 300));
        if (result != null) lines.add(line(result));
        List<MarketService.Listing> listings = List.of();
        List<WarehouseService.Entry> inventory = List.of();
        ExchangeQuote selected = null;
        if (page.equals("choose")) {
            var candidates = BuildBoxNetwork.candidates(level, city);
            if (candidates.isEmpty()) lines.add(line("none"));
            for (var candidate : candidates) actions.add(button(candidate.label(), prefix + "hire " + candidate.worker()));
        } else if (office.worker() == null) {
            actions.add(button("hire", prefix + "choose"));
        } else if (!city.onDuty(office.worker())) {
            lines.add(line("leave"));
        } else if (office.kind() == Kind.CLINIC) {
            var plan = ShopCatalog.plan(office);
            var beds = office.containers();
            var patients = city.people().stream().map(city::life).filter(l -> l.ward()!=null && beds.contains(l.ward())).toList();
            long ready = beds.stream().filter(pos -> CitizenRoutine.freeBed(level,city,pos)
                    && patients.stream().noneMatch(p -> pos.equals(p.ward()))).count();
            long resting = patients.stream().filter(p -> CitizenRoutine.inWard(level.getEntity(p.id()), p)).count();
            lines.add(line("capacity", resting, patients.size() - resting, ready, beds.size(), plan == null ? 0 : plan.rings()));
            lines.add(line("clinic_help"));
            for (var patient : patients) lines.add(line("patient", BuildBoxNetwork.citizenName(level, city, patient.id()),
                    LifePanel.condition(patient), LifePanel.wardStatus(level.getEntity(patient.id()), patient),
                    patient.ward().toShortString(), patient.treatment()));
        } else if (office.kind() == Kind.SHOP) {
            ShopCatalog.restock(office,level.getGameTime());
            var deals = ShopCatalog.plan(office).deals();
            int start = Math.min(selection * 4, Math.max(0, (deals.size() - 1) / 4 * 4));
            lines.add(line("shop_help", BankService.amount(city.sales())));
            inputs.add(input("times","1"));
            var rows = Component.empty();
            for (int i = start; i < Math.min(start+4,deals.size()); i++) {
                var deal = deals.get(i);
                var cost = Component.empty();
                for (var item : deal.cost()) {
                    if (!cost.getString().isEmpty()) cost.append(" + ");
                    cost.append(product(item));
                }
                if (i > start) rows.append("\n\n");
                rows.append(Component.translatable(GUI + "sale",i+1,cost,product(deal.result()),
                        ShopTrade.available(level,city,office,deal)));
                if (!deal.ingredients().isEmpty()) {
                    rows.append(Component.translatable(GUI + "needs"));
                    for (var item : deal.ingredients()) rows.append(" ").append(product(item));
                }
                actions.add(new ActionButton(new CommonButtonData(Component.translatable(GUI + "deal", i+1), 150),
                        Optional.of(CityTerritoryPanel.template(prefix + "purchase " + i + " $(times)"))));
            }
            lines.add(new PlainMessage(rows,400));
            pages(actions,prefix+"goods ",start,4,deals.size());
        } else if (office.kind() == Kind.EXCHANGE) {
            refreshExchange(player);
            var market = CityLedger.get(level).exchange();
            var quotes = market.quotes(city.cityId());
            boolean open = ExchangeMarketClock.isOpen(level.getOverworldClockTime());
            lines.add(line("hours", Component.translatable(GUI + (open ? "open" : "closed")),
                    Component.translatable(market.regime().translationKey())));
            if (page.equals("details") && selection < quotes.size()) {
                selected = quotes.get(selection);
                lines.add(line("price", selected.displayName(), money(selected.price()), money(selected.previousClose()), selected.volume()));
                lines.add(line("holding", selected.sharesHeld(), money(selected.costBasis()), money(selected.holdingValue()),
                        money(selected.holdingValue() - selected.costBasis())));
                var candles = selected.candles();
                var chart = Component.empty();
                int shown = 0;
                for (var c : candles.subList(Math.max(0, candles.size() - 6), candles.size())) {
                    if (shown > 0) chart.append(shown % 3 == 0 ? "\n" : "    ");
                    chart.append(Component.literal(ExchangeMarketClock.clockLabel(c.hourIndex()) + "  " + money(c.close()))
                            .withColor(c.close() >= c.open() ? 0xffa39a : 0x85dfb2));
                    shown++;
                }
                if (!candles.isEmpty()) lines.add(line("trend", chart));
                if (open) {
                    inputs.add(input("shares", "1"));
                    for (var side : List.of("buy", "sell"))
                        actions.add(CityTerritoryPanel.button(GUI + side, CityTerritoryPanel.template(prefix + side + " $(shares)")));
                }
                if (!candles.isEmpty()) actions.add(button("history", prefix + "history 0"));
            } else {
                for (int i = 0; i < quotes.size(); i++) {
                    var q = quotes.get(i);
                    actions.add(button(Component.literal(q.displayName() + "  " + money(q.price()) + "  ×" + q.sharesHeld()),
                            prefix + "details " + i));
                }
            }
        } else if (office.kind() == Kind.DRILL) {
            lines.add(new PlainMessage(Drilling.survey(level, office.box()), 300));
            lines.add(line("current", office.depth(), office.lowest(), Component.translatable(GUI + office.status()), office.progress()));
            if (!office.containers().isEmpty()) lines.add(line("drill_hint", office.containers().getFirst().toShortString()));
            if (!office.running()) {
                inputs.add(input("y", Integer.toString(office.depth())));
                actions.add(CityTerritoryPanel.button(GUI + "depth", CityTerritoryPanel.template(prefix + "depth $(y)")));
                actions.add(button("start", prefix + "start"));
            } else actions.add(button("stop", prefix + "stop"));
        } else if (page.equals("create")) {
            lines.add(line("order_hint"));
            lines.add(line("auto_hint"));
            inputs.add(input("order", ""));
            for (var side : Side.values()) actions.add(CityTerritoryPanel.button(GUI + side.name(),
                    CityTerritoryPanel.template(prefix + side.name() + " $(order)")));
        } else if (page.equals("inventory")) {
            var stores = MarketService.stores(level, city, office);
            inventory = WarehouseService.inventory(stores);
            lines.add(line("storage_hint", stores.size(), office.containers().size()));
            inputs.add(input("slot", "1"));
            actions.add(CityTerritoryPanel.button(GUI + "deposit", CityTerritoryPanel.template(prefix + "deposit $(slot)")));
            int start = Math.min(selection * 8, Math.max(0, (inventory.size() - 1) / 8 * 8));
            for (int i = start; i < Math.min(inventory.size(), start + 8); i++) {
                var item = inventory.get(i);
                actions.add(button(item.stack().getHoverName().copy().append(" × " + item.count()), prefix + "take " + i));
            }
            pages(actions, prefix + page + " ", start, 8, inventory.size());
        } else if (page.equals("orders") || page.equals("browse")) {
            boolean manage = page.equals("orders");
            listings = MarketService.listings(level, city, office, manage);
            if (listings.isEmpty()) lines.add(line("empty"));
            else if (!manage) inputs.add(input("times", "1"));
            int start = Math.min(selection * 4, Math.max(0, (listings.size() - 1) / 4 * 4));
            for (int i = start; i < Math.min(listings.size(), start + 4); i++) {
                var listing = listings.get(i);
                var offer = listing.offer();
                var item = MarketService.stack(offer.item()).getHoverName().copy().append(" × " + offer.amount());
                var price = offer.payment() == null ? Component.literal(BankService.amount(offer.cents()))
                        : MarketService.stack(offer.payment()).getHoverName().copy().append(" × " + offer.paymentAmount());
                if (offer.side() == Side.RESTOCK) {
                    lines.add(line("restock_order", i + 1, item, price, offer.remaining()));
                } else {
                    int available = MarketService.available(level, listing);
                    lines.add(line("offer", i + 1, listing.city().cityName(), Component.translatable(GUI + offer.side().name()),
                            item, price, available, offer.remaining()));
                }
                if (manage) actions.add(button(Component.translatable(GUI + "cancel", i + 1), prefix + "cancel " + i));
                else actions.add(new ActionButton(new CommonButtonData(Component.translatable(GUI + "deal", i + 1), 150),
                        Optional.of(CityTerritoryPanel.template(prefix + "deal " + i + " $(times)"))));
            }
            pages(actions, prefix + page + " ", start, 4, listings.size());
        } else {
            lines.add(line("market_hint"));
            for (var action : List.of("inventory", "create", "orders", "browse")) actions.add(button(action, prefix + action));
        }
        if (page.equals("main") && office.worker() != null) {
            actions.add(button("fire", prefix + "fire"));
            actions.add(button("refresh", prefix + "main"));
        } else if (!page.equals("main")) actions.add(button("back", prefix + "main"));
        SESSIONS.put(player, new Session(token, desk, office.revision(), selected, listings, inventory));
        String title = page.equals("main") ? office.kind().name() : page;
        var panel = new CommonDialogData(Component.translatable(GUI + title), Optional.empty(), true, false,
                DialogAction.CLOSE, lines, inputs);
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static Component product(ShopCatalog.Good good) {
        if (good.money()) return Component.translatable(GUI + "money",BankService.amount(good.cents()));
        return good.stack().getHoverName().copy().append(" × " + good.count());
    }

    private static void history(ServerPlayer player, OfficeService.Desk desk, ExchangeQuote quote, int company, int page) {
        var candles = quote.candles();
        if (candles.isEmpty()) return;
        int size = 6;
        int first = Math.min(page, (candles.size() - 1) / size) * size;
        int end = candles.size() - first;
        var token = UUID.randomUUID().toString();
        var prefix = "/simukraft office " + token + " ";
        var lines = new ArrayList<DialogBody>();
        var actions = new ArrayList<ActionButton>();
        var ma = ExchangePriceMath.simpleMovingAverage(candles, end - 1, 5);
        lines.add(line("series", quote.displayName(), first / size + 1, (candles.size() + size - 1) / size,
                Double.isFinite(ma) ? money(ma) : "—"));
        var body = Component.empty();
        for (int i = end - 1; i >= Math.max(0, end - size); i--) {
            var c = candles.get(i);
            if (i < end - 1) body.append("\n\n");
            body.append(Component.translatable(GUI + "bar", c.marketDay() + 1,
                    ExchangeMarketClock.clockLabel(c.hourIndex()), money(c.open()), money(c.high()), money(c.low()),
                    money(c.close()), c.volume()).withColor(c.close() >= c.open() ? 0xffa39a : 0x85dfb2));
        }
        lines.add(new PlainMessage(body, 400));
        pages(actions, prefix + "history ", first, size, candles.size());
        actions.add(button("back", prefix + "details " + company));
        SESSIONS.put(player, new Session(token, desk, desk.office().revision(), quote, List.of(), List.of()));
        var panel = new CommonDialogData(Component.translatable(GUI + "history"), Optional.empty(), true, false,
                DialogAction.CLOSE, lines, List.of());
        player.openDialog(Holder.direct(new MultiActionDialog(panel, actions, Optional.of(NoticeDialog.DEFAULT_ACTION), 2)));
    }

    private static void pages(List<ActionButton> actions, String command, int start, int size, int total) {
        if (start > 0) actions.add(button("previous", command + (start / size - 1)));
        if (start + size < total) actions.add(button("next", command + (start / size + 1)));
    }

    private static String money(double value) {
        return String.format(java.util.Locale.ROOT, "%.2f", value);
    }

    private static Input input(String key, String value) {
        return new Input(key, new TextInput(280, Component.translatable(GUI + key + "_label"), true, value, 120, Optional.empty()));
    }

    private static PlainMessage line(String key, Object... args) {
        return new PlainMessage(Component.translatable(GUI + key, args), 300);
    }

    private static ActionButton button(String key, String command) {
        return button(Component.translatable(GUI + key), command);
    }

    private static ActionButton button(Component label, String command) {
        return new ActionButton(new CommonButtonData(label, 150), Optional.of(new StaticAction(new ClickEvent.RunCommand(command))));
    }
}
