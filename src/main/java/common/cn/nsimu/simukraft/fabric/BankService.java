package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.BankBranch;
import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityPermissionLevel;
import common.cn.nsimu.simukraft.city.FinanceTransactionData;
import java.math.BigDecimal;
import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;

final class BankService {
    private static final String MESSAGE = "message.simukraft.bank.";
    private static final long MAX_BALANCE = 1_000_000_000_000L;

    record Result(String key, String argument) {}
    record Desk(CityData city, BankBranch branch) {}

    private BankService() {}

    static Desk resolve(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        if (!player.blockPosition().closerThan(pos, 16.0) || !level.hasChunkAt(pos)
                || !ServiceBoxBlock.isBank(level.getBlockState(pos))) return null;
        var ledger = CityLedger.get(level);
        var city = ledger.cityForBank(level.dimension().identifier().toString(), pos);
        if (city == null || !ledger.canConstructInOwnedChunk(city, pos.getX() >> 4, pos.getZ() >> 4)) return null;
        return new Desk(city, city.bank(pos));
    }

    static long parseCents(String input) {
        String value = input.strip().replace(',', '.');
        if (!value.matches("[0-9]{1,9}([.][0-9]{1,2})?")) return -1;
        return new BigDecimal(value).movePointRight(2).longValueExact();
    }

    static String amount(long cents) {
        return String.format(Locale.ROOT, "%d.%02d", cents / 100, cents % 100);
    }

    static long balance(CityData city) {
        return Math.round(city.funds() * 100.0);
    }

    static Result execute(ServerPlayer player, Desk expected, String action, String input, String target) {
        var desk = resolve(player, expected.branch().box());
        if (!expected.equals(desk) || !desk.city().onDuty(desk.branch().teller())) return result("not_open");
        var city = desk.city();
        if (!city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return result("no_permission");
        var ledger = CityLedger.get(player.level());
        var inventory = player.getInventory();
        long requested = action.equals("all") ? BankCash.count(inventory) : parseCents(input);
        if (requested == 0 && action.equals("all")) return result("no_cash");
        if (requested <= 0 || balance(city) > MAX_BALANCE) return result("invalid_amount");
        switch (action) {
            case "deposit", "all" -> {
                var change = BankCash.deposit(inventory, requested);
                if (change.cents() == 0) return result("no_matching_coins");
                if (!canReceive(city, change.cents())) return result("deposit_failed");
                change.apply(inventory);
                post(player, city, change.cents(), "bank_deposit");
                ledger.setDirty();
                return new Result(MESSAGE + "deposit_received", amount(change.cents()));
            }
            case "withdraw" -> {
                if (requested > balance(city)) return result("not_enough_funds");
                var change = BankCash.withdraw(inventory, requested);
                if (change == null) return result("inventory_full");
                post(player, city, -requested, "bank_withdraw");
                change.apply(inventory);
            }
            case "transfer" -> {
                if (target.isBlank()) return result("transfer_no_target");
                var matches = ledger.citiesNamed(target.strip());
                if (matches.isEmpty()) return new Result(MESSAGE + "transfer_city_missing", target.strip());
                if (matches.size() != 1) return result("ambiguous_city");
                var other = matches.getFirst();
                if (other == city) return result("transfer_same_city");
                if (requested > balance(city)) return result("not_enough_funds");
                if (!canReceive(other, requested)) return result("transfer_failed");
                post(player, city, -requested, "bank_transfer_out");
                post(player, other, requested, "bank_transfer_in");
            }
            default -> { return result("invalid_amount"); }
        }
        ledger.setDirty();
        return result(action + "_ok");
    }

    static boolean canReceive(CityData city, long cents) {
        return balance(city) <= MAX_BALANCE - cents;
    }

    private static Result result(String key) { return new Result(MESSAGE + key, ""); }

    // Both sides live in the same SavedData and are modified on the server thread, after all checks.
    static void post(ServerPlayer player, CityData city, long delta, String reason) {
        city.setFunds((balance(city) + delta) / 100.0);
        city.addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), player == null ? null : player.getUUID(),
                player == null ? "" : player.getName().getString(), Math.abs(delta) / 100.0, city.funds(),
                delta > 0 ? FinanceTransactionData.Type.INCOME : FinanceTransactionData.Type.EXPENSE, reason), 200);
    }
}
