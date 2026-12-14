package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityData;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.ServiceOffice;
import common.cn.nsimu.simukraft.mineraldrilling.MineralDrillingDepthCost;
import common.cn.nsimu.simukraft.virtualvein.*;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ToolMaterial;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

final class Drilling {
    private static Item shallow, deep, rod;
    private Drilling() {}

    static List<Item> register() {
        shallow = tool("shallow_drill_bit", 500);
        deep = tool("deep_drill_bit", 900);
        rod = tool("drill_rod_segment", 0);
        var id = Identifier.fromNamespaceAndPath("simukraft", "geological_hammer");
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))
                .pickaxe(ToolMaterial.IRON, 1, -2.8F).durability(800);
        var hammer = Registry.register(BuiltInRegistries.ITEM, id, new Item(properties) {
            @Override
            public InteractionResult useOn(UseOnContext context) {
                if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer player))
                    return InteractionResult.SUCCESS;
                var stack = context.getItemInHand();
                if (player.getCooldowns().isOnCooldown(stack)) return InteractionResult.CONSUME;
                if (level.dimension() != Level.OVERWORLD) {
                    player.sendOverlayMessage(Component.translatable("message.simukraft.geological_hammer.not_overworld"));
                    return InteractionResult.FAIL;
                }
                player.getCooldowns().addCooldown(stack, 20);
                var message = survey(level, context.getClickedPos());
                ServerPlayNetworking.send(player, new GeologicalSurveyHintPacket(message, true, 4000));
                stack.hurtAndBreak(1, player, context.getHand());
                return InteractionResult.CONSUME;
            }
        });
        return List.of(hammer, rod, shallow, deep);
    }

    private static Item tool(String name, int durability) {
        var id = Identifier.fromNamespaceAndPath("simukraft", name);
        var properties = new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id));
        if (durability > 0) properties.durability(durability);
        return Registry.register(BuiltInRegistries.ITEM, id, new Item(properties));
    }

    static Component survey(ServerLevel level, BlockPos point) {
        var field = VeinSurvey.survey(level, point);
        var message = Component.empty();
        if (field != null) for (var slot : field.slots()) {
            if (!slot.intersectsYRange(point.getY() - 256, point.getY() + 256) || slot.remainingReserve() == 0) continue;
            if (!message.getString().isEmpty()) message.append("   ");
            message.append(VirtualVeinDefinitionLoader.INSTANCE.localizedName(slot.veinId(), slot.displayName()))
                    .append("  Y " + slot.minY() + " ~ " + slot.maxY() + "  × " + slot.remainingReserve());
        }
        return message.getString().isEmpty() ? Component.translatable("gui.simukraft.office.no_vein") : message;
    }

    static String setDepth(ServerLevel level, CityData city, ServiceOffice drill, int y) {
        if (drill.kind() != ServiceOffice.Kind.DRILL || drill.running() || level.dimension() != Level.OVERWORLD
                || y > drill.box().getY() || y < level.getMinY()) return "depth_error";
        int rods = MineralDrillingDepthCost.additionalSegments(drill.box().getY(), drill.lowest(), y);
        if (drill.containers().size() < 2) return "storage";
        var input = ProductionWork.storage(level, city, drill.containers().getFirst());
        if (input == null) return "storage";
        if (rods > 0) {
            var stock = new ProductionStock();
            if (!stock.take(List.of(input), rod, rods)) return "rods";
            stock.commit();
        }
        drill.depth(y);
        CityLedger.get(level).setDirty();
        return "ok";
    }

    static List<BlockPos> ports(ServiceOffice drill, boolean input) {
        var boxes = drill.containers();
        if (boxes.size() < 2) return List.of();
        return input ? List.of(boxes.getFirst()) : boxes.subList(1, boxes.size());
    }

    private static int findBit(Container input, int y) {
        for (int i = 0; i < input.getContainerSize(); i++) {
            var stack = input.getItem(i);
            if (stack.is(y >= 10 ? shallow : deep) && stack.getDamageValue() < stack.getMaxDamage()) return i;
        }
        return -1;
    }

    static String work(ServerLevel level, CityData city, ServiceOffice drill, int elapsed) {
        if (drill.worker() == null || !drill.running() || drill.kind() != ServiceOffice.Kind.DRILL) return "idle";
        var field = VeinSurvey.survey(level, drill.box());
        if (field == null) return "no_vein";
        var active = field.slotsAtY(drill.depth()).stream().filter(s -> s.remainingReserve() > 0).toList();
        if (active.isEmpty()) return "no_vein";
        var stores = WarehouseService.storage(level, city, drill.containers());
        if (stores.size() < 2 || stores.size() != drill.containers().size()) return "storage";
        var input = stores.getFirst();
        int slot = findBit(input, drill.depth());
        if (slot < 0) return drill.depth() >= 10 ? "shallow" : "deep";
        int period = active.stream().mapToInt(VirtualVeinSlot::periodTicks).min().orElseThrow();
        if (drill.progress() < period - elapsed) {
            drill.progress(drill.progress() + elapsed);
            return "working";
        }
        var output = stores.subList(1, stores.size());
        var shipment = new ProductionStock();
        int[] used = new int[active.size()];
        int total = 0;
        for (int i = 0; i < active.size(); i++) {
            var vein = active.get(i);
            var ore = BuiltInRegistries.ITEM.get(vein.productId()).orElse(null);
            if (ore == null) return "no_vein";
            used[i] = Math.min(vein.remainingReserve(), Math.max(1, vein.amount() / active.size()));
            if (!shipment.put(output, new ItemStack(ore.value(), used[i]))) return "full";
            total += used[i];
        }
        var next = VeinFields.consume(field, active, used);
        shipment.commit();
        CityLedger.get(level).storeField(next);
        var bit = input.getItem(slot);
        if (bit.getMaxDamage() - bit.getDamageValue() <= total) input.setItem(slot, ItemStack.EMPTY);
        else bit.setDamageValue(bit.getDamageValue() + total);
        input.setChanged();
        drill.progress(0);
        for (var stack : DrillingProducts.extraOutputs(level.getRandom(), drill.depth(), period)) {
            var extra = new ProductionStock();
            if (extra.put(output, stack)) extra.commit();
        }
        if (next.slotsAtY(drill.depth()).stream().noneMatch(s -> s.remainingReserve() > 0)) return "depleted";
        return input.getItem(slot).isEmpty() ? "broken" : "working";
    }
}
