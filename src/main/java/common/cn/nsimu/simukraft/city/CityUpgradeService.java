package common.cn.nsimu.simukraft.city;

import common.cn.nsimu.simukraft.advancement.CityStory;
import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

public final class CityUpgradeService {
    private CityUpgradeService() {}

    public static Status start(ServerPlayer player, CityData city, int expectedLevel, int targetLevel) {
        if (city == null || !city.dimensionId().equals(player.level().dimension().identifier().toString())
                || !city.hasPermission(player.getUUID(), CityPermissionLevel.OFFICIAL)) return Status.NO_PERMISSION;
        synchronized (city) {
            if (city.upgradeState().active()) return Status.UPGRADE_IN_PROGRESS;
            if (city.cityLevel() != expectedLevel) return Status.STALE_REQUEST;
            var definition = CityLevelDefinitionLoader.INSTANCE.nextLevel(city.cityLevel());
            if (definition == null) return Status.NO_NEXT_LEVEL;
            if (definition.level() != targetLevel) return Status.STALE_REQUEST;
            double cost = definition.requiredFunds();
            if (city.funds() < cost) return Status.NOT_ENOUGH_FUNDS;
            if (city.population() < definition.requiredPopulation()) return Status.NOT_ENOUGH_POPULATION;
            var inventory = player.getInventory();
            int[] consumption = planConsumption(inventory, definition.items());
            if (consumption == null) return Status.NOT_ENOUGH_ITEMS;
            if (cost > 0 && !city.withdrawFunds(cost)) return Status.NOT_ENOUGH_FUNDS;
            for (int slot = 0; slot < consumption.length; slot++) {
                if (consumption[slot] != 0) inventory.removeItem(slot, consumption[slot]);
            }
            city.beginUpgrade(targetLevel, player.level().getGameTime(), definition.durationTicks());
            if (cost > 0) {
                city.addFinanceTransaction(new FinanceTransactionData(System.currentTimeMillis(), player.getUUID(),
                        player.getName().getString(), cost, city.funds(), FinanceTransactionData.Type.EXPENSE,
                        "city_upgrade"), 200);
            }
            CityLedger.get(player.level()).setDirty();
            inventory.setChanged();
            player.containerMenu.broadcastChanges();
            return Status.STARTED;
        }
    }

    public static void tick(ServerLevel level) {
        var ledger = CityLedger.get(level);
        for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
            var completed = city.completeUpgrade(level.getGameTime());
            if (!completed.active()) continue;
            ledger.setDirty();
            CityStory.UPGRADED.grantToMembers(level, city);
            var message = Component.translatable("message.simukraft.city_upgrade.completed", completed.targetLevel());
            for (var player : level.getServer().getPlayerList().getPlayers()) {
                if (city.hasPermission(player.getUUID(), CityPermissionLevel.CITIZEN)) player.sendSystemMessage(message);
            }
        }
    }

    private static int[] planConsumption(Inventory inventory, List<CityLevelDefinition.ItemRequirement> requirements) {
        int[] reserved = new int[inventory.getContainerSize()];
        for (var requirement : requirements) {
            int remaining = requirement.count();
            for (int slot = 0; slot < reserved.length && remaining > 0; slot++) {
                var stack = inventory.getItem(slot);
                if (!requirement.matches(stack)) continue;
                int amount = Math.min(remaining, stack.getCount() - reserved[slot]);
                reserved[slot] += amount;
                remaining -= amount;
            }
            if (remaining > 0) return null;
        }
        return reserved;
    }

    public enum Status {
        STARTED, NO_PERMISSION, UPGRADE_IN_PROGRESS, STALE_REQUEST, NO_NEXT_LEVEL,
        NOT_ENOUGH_FUNDS, NOT_ENOUGH_POPULATION, NOT_ENOUGH_ITEMS
    }
}
