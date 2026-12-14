package common.cn.nsimu.simukraft.exchange;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.FinanceTransactionData;
import common.cn.nsimu.simukraft.city.ServiceOffice.Kind;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/** One exchange per world. Quotes, pending orders and holdings share the same save as city balances. */
public final class StockExchange {
    private static final int HOURS = ExchangeMarketClock.HOURS_PER_SESSION;
    private static final int HISTORY = 30 * HOURS;
    private static final int MAX_SHARES = 10_000_000;
    private static final long MAX_CENTS = 1_000_000_000_000L;
    private final Map<String, Stock> stocks = new HashMap<>();
    private long period = Long.MIN_VALUE;
    private ExchangeMarketRegime regime = ExchangeMarketRegime.MIXED;

    private record Holding(int shares, long cost) {}
    private static final class Stock {
        final List<ExchangeCandle> candles = new ArrayList<>();
        final Map<UUID, Holding> holdings = new HashMap<>();
        double price, previous;
        int volume, pending, net;
        Stock(double price) { this.price = this.previous = price; }
        Holding holding(UUID owner) { return holdings.getOrDefault(owner, new Holding(0, 0)); }
    }

    static double money(double amount) { return Math.round(amount * 100.0) / 100.0; }
    public ExchangeMarketRegime regime() { return regime; }

    private static ExchangeEconomySnapshot economy(List<CityData> cities) {
        if (cities.isEmpty()) return ExchangeEconomySnapshot.idle();
        int population = 0, beds = 0, farms = 0, factories = 0, banks = 0, brokers = 0, rigs = 0;
        int levels = 0, builders = 0, markets = 0, traders = 0, exchanges = 0, farmers = 0, industry = 0, clinics = 0, doctors = 0;
        double funds = 0, revenue = 0, costs = 0, construction = 0, sales = 0;
        long since = System.currentTimeMillis() - 1_200_000L;
        for (var city : cities) {
            levels += city.cityLevel();
            population += city.population();
            funds += city.funds();
            beds += city.residences().stream().flatMap(r -> r.households().stream()).mapToInt(h -> h.beds().size()).sum();
            builders += city.constructionJobs().size();
            banks += city.bankCount();
            for (var site : city.productionSites()) {
                if (site.farm()) { farms++; if (site.worker() != null) farmers++; }
                else { factories++; if (site.worker() != null) industry++; }
            }
            for (var office : city.offices()) {
                if (office.kind() == Kind.DRILL) rigs++;
                if (office.kind() == Kind.EXCHANGE) { exchanges++; if (office.worker() != null) brokers++; }
                if (office.kind() == Kind.MARKET || office.kind() == Kind.SHOP) {
                    markets++;
                    if (city.onDuty(office.worker())) traders++;
                }
                if (office.kind() == Kind.CLINIC) { clinics++; if (city.onDuty(office.worker())) doctors++; }
            }
            for (var entry : city.financeTransactions()) {
                String reason = entry.reason();
                if (entry.time() < since || reason == null || reason.startsWith("exchange_") || reason.startsWith("bank_")
                        || reason.startsWith("command_") || reason.startsWith("logistics_")) continue;
                if (entry.type() == FinanceTransactionData.Type.INCOME) {
                    revenue += entry.amount();
                    if (reason.startsWith("market_") || reason.startsWith("commercial_")) sales += entry.amount();
                } else if (entry.type() == FinanceTransactionData.Type.EXPENSE) {
                    costs += entry.amount();
                    if (reason.equals("construction")) construction += entry.amount();
                }
            }
        }
        return new ExchangeEconomySnapshot(true, population, beds, funds, revenue, costs, construction, 0, sales,
                markets, factories, farms, clinics, banks, exchanges, rigs, builders, farmers, industry, doctors, traders, brokers,
                (double) levels / cities.size());
    }

    public boolean update(long time, List<CityData> cities) {
        long day = ExchangeMarketClock.dayIndex(time);
        int hour = ExchangeMarketClock.maxValidHour(time);
        long target = day * HOURS + hour;
        if (period == target) return false;
        var snapshot = economy(cities);
        regime = ExchangeFundamentals.regime(snapshot);
        for (var company : ExchangeCompanyLoader.INSTANCE.companies()) {
            var s = stocks.computeIfAbsent(company.id(), ignored -> new Stock(company.basePrice()));
            if (target < period) {
                s.candles.removeIf(c -> c.marketDay() * HOURS + c.hourIndex() > target);
                s.price = s.candles.isEmpty() ? company.basePrice() : s.candles.getLast().close();
            }
            long first = Math.max(target - HISTORY + 1, s.candles.isEmpty() ? 0 :
                    s.candles.getLast().marketDay() * HOURS + s.candles.getLast().hourIndex() + 1);
            if (first < target) {
                // Keep the last recorded close as the opening price after a skipped hour or a night of sleep.
                var anchor = s.candles.isEmpty() ? null : s.candles.getLast();
                boolean continuous = anchor != null && anchor.marketDay() * HOURS + anchor.hourIndex() == first - 1;
                s.candles.addAll(ExchangeHistoryBackfill.missing(company, snapshot, regime,
                        continuous ? List.of(anchor) : List.of(),
                        continuous ? anchor.marketDay() : Math.floorDiv(first, HOURS), Math.floorDiv(target - 1, HOURS), Math.floorMod(target - 1, HOURS))
                        .stream().filter(c -> c.marketDay() * HOURS + c.hourIndex() >= first).toList());
                if (!s.candles.isEmpty()) s.price = s.candles.getLast().close();
            }
            if (target > period && target >= 0) {
                long currentDay = Math.floorDiv(target, HOURS);
                int currentHour = Math.floorMod(target, HOURS);
                double open = s.price;
                double marked = ExchangePriceMath.tradeImpact(open, company, s.net, 0);
                double fair = ExchangeFundamentals.fairPrice(company, snapshot);
                s.price = ExchangePriceMath.nextPrice(marked, company, fair, regime,
                        ExchangeFundamentals.shock(company.id(), currentDay, currentHour));
                int volume = ExchangePriceMath.volume(open, s.price, s.pending,
                        ExchangeFundamentals.sectorScore(company.sector(), snapshot));
                s.candles.add(new ExchangeCandle(currentDay, currentHour, open, Math.max(marked, open),
                        Math.min(marked, open), s.price, volume));
                s.net = s.pending = 0;
            }
            if (s.candles.size() > HISTORY) s.candles.subList(0, s.candles.size() - HISTORY).clear();
            s.volume = 0;
            s.previous = s.price;
            for (var candle : s.candles) {
                if (candle.marketDay() < day) s.previous = candle.close();
                else if (candle.marketDay() == day) {
                    if (candle.hourIndex() == 0) s.previous = candle.open();
                    s.volume = (int) Math.min(Integer.MAX_VALUE, (long) s.volume + candle.volume());
                }
            }
        }
        period = target;
        return true;
    }

    public List<ExchangeQuote> quotes(UUID owner) {
        var result = new ArrayList<ExchangeQuote>();
        for (var company : ExchangeCompanyLoader.INSTANCE.companies()) {
            var stock = stocks.get(company.id());
            if (stock == null) continue;
            var held = stock.holding(owner);
            result.add(new ExchangeQuote(company.id(), company.localizedName(), stock.price, stock.previous,
                    stock.volume, held.shares(), held.cost() / 100.0, stock.candles));
        }
        return result;
    }

    public String trade(CityData city, UUID player, String name, long time, ExchangeQuote shown, int quantity, boolean buy) {
        if (!ExchangeMarketClock.isOpen(time)) return "closed";
        if (!city.hasPermission(player, common.cn.nsimu.simukraft.city.CityPermissionLevel.OFFICIAL)) return "denied";
        if (quantity < 1 || quantity > MAX_SHARES) return "quantity";
        var stock = stocks.get(shown.id());
        if (stock == null || stock.price != shown.price() || !Double.isFinite(stock.price) || stock.price <= 0
                || stock.price > MAX_CENTS / 100.0 || stock.pending > Integer.MAX_VALUE - quantity) return "changed";
        var held = stock.holding(city.cityId());
        if (held.shares() != shown.sharesHeld()) return "changed";
        long cost = Math.round(stock.price * 100) * quantity;
        long balance = Math.round(city.funds() * 100);
        if (cost < 1 || cost > MAX_CENTS || (buy ? cost > balance : balance > MAX_CENTS - cost)) return "funds";
        if (buy ? held.shares() > MAX_SHARES - quantity : held.shares() < quantity) return "quantity";
        int next = held.shares() + (buy ? quantity : -quantity);
        long basis = buy ? held.cost() + cost : Math.round((double) held.cost() * next / held.shares());
        if (next == 0) stock.holdings.remove(city.cityId());
        else stock.holdings.put(city.cityId(), new Holding(next, basis));
        city.setFunds((balance + (buy ? -cost : cost)) / 100.0);
        city.addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), player, name, cost / 100.0,
                city.funds(), buy ? FinanceTransactionData.Type.EXPENSE : FinanceTransactionData.Type.INCOME,
                buy ? "exchange_buy" : "exchange_sell"), 200);
        stock.pending += quantity;
        stock.net += buy ? quantity : -quantity;
        return "ok";
    }

    public CompoundTag save() {
        var data = new CompoundTag();
        data.putLong("Period", period);
        data.putString("Regime", regime.name());
        var list = new ListTag();
        stocks.forEach((id, s) -> {
            var row = new CompoundTag();
            row.putString("Id", id);
            row.putDouble("Price", s.price);
            row.putDouble("Previous", s.previous);
            row.putInt("Volume", s.volume);
            row.putInt("Pending", s.pending);
            row.putInt("Net", s.net);
            var owners = new ListTag();
            s.holdings.forEach((owner, held) -> {
                var position = new CompoundTag();
                position.store("City", UUIDUtil.CODEC, owner);
                position.putInt("Shares", held.shares());
                position.putLong("Cost", held.cost());
                owners.add(position);
            });
            row.put("Holdings", owners);
            var history = new ListTag();
            for (var c : s.candles) {
                var candle = new CompoundTag();
                candle.putLong("Day", c.marketDay());
                candle.putInt("Hour", c.hourIndex());
                candle.putDouble("Open", c.open());
                candle.putDouble("High", c.high());
                candle.putDouble("Low", c.low());
                candle.putDouble("Close", c.close());
                candle.putInt("Volume", c.volume());
                history.add(candle);
            }
            row.put("History", history);
            list.add(row);
        });
        data.put("Stocks", list);
        return data;
    }

    public void load(CompoundTag data) {
        period = data.getLongOr("Period", Long.MIN_VALUE);
        regime = ExchangeMarketRegime.fromName(data.getStringOr("Regime", "MIXED"));
        for (var value : data.getListOrEmpty("Stocks")) {
            if (!(value instanceof CompoundTag row)) continue;
            var stock = new Stock(row.getDoubleOr("Price", 1));
            stock.previous = row.getDoubleOr("Previous", stock.price);
            stock.volume = row.getIntOr("Volume", 0);
            stock.pending = row.getIntOr("Pending", 0);
            stock.net = row.getIntOr("Net", 0);
            for (var child : row.getListOrEmpty("Holdings")) {
                if (!(child instanceof CompoundTag position)) continue;
                var owner = position.read("City", UUIDUtil.CODEC).orElse(null);
                int shares = position.getIntOr("Shares", 0);
                if (owner != null && shares > 0 && shares <= MAX_SHARES)
                    stock.holdings.put(owner, new Holding(shares, Math.max(0, position.getLongOr("Cost", 0))));
            }
            for (var child : row.getListOrEmpty("History")) {
                if (!(child instanceof CompoundTag c) || stock.candles.size() >= HISTORY) continue;
                stock.candles.add(new ExchangeCandle(c.getLongOr("Day", 0), c.getIntOr("Hour", 0),
                        c.getDoubleOr("Open", 1), c.getDoubleOr("High", 1), c.getDoubleOr("Low", 1),
                        c.getDoubleOr("Close", 1), c.getIntOr("Volume", 0)));
            }
            stocks.put(row.getStringOr("Id", ""), stock);
        }
    }
}
