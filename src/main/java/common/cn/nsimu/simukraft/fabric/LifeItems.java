package common.cn.nsimu.simukraft.fabric;

import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.consume_effects.ApplyStatusEffectsConsumeEffect;
import net.minecraft.world.level.Level;

final class LifeItems {
    private LifeItems() {}
    static List<Item> register() {
        return List.of(book("guide_book","guide 0"),book("manifest","manifest list"),
                food("hamburger",8,0.8F,effect(MobEffects.SATURATION,1,0,1),effect(MobEffects.STRENGTH,600,0,0.8F)),
                food("french_fries",4,0.4F,effect(MobEffects.SPEED,400,0,1),effect(MobEffects.HASTE,300,0,0.6F)),
                food("cheese_chunk",2,0.3F,effect(MobEffects.REGENERATION,200,0,1),effect(MobEffects.RESISTANCE,300,0,0.5F)),
                food("cheese_burger",12,1,effect(MobEffects.SATURATION,1,0,1),effect(MobEffects.STRENGTH,1200,1,1),
                        effect(MobEffects.REGENERATION,300,0,1),effect(MobEffects.ABSORPTION,1200,0,0.8F)));
    }

    private static ApplyStatusEffectsConsumeEffect effect(Holder<MobEffect> type, int ticks, int amplifier, float chance) {
        return new ApplyStatusEffectsConsumeEffect(new MobEffectInstance(type,ticks,amplifier),chance);
    }

    private static Item food(String name,int points,float saturation, ApplyStatusEffectsConsumeEffect... effects) {
        var id = Identifier.fromNamespaceAndPath("simukraft",name);
        var food = new FoodProperties.Builder().nutrition(points).saturationModifier(saturation).build();
        var consumable = Consumables.defaultFood();
        for (var effect : effects) consumable.onConsume(effect);
        return Registry.register(BuiltInRegistries.ITEM,id,new Item(new Item.Properties()
                .setId(ResourceKey.create(Registries.ITEM,id)).food(food,consumable.build())));
    }

    static boolean holds(ServerPlayer player, String name) {
        var id = Identifier.fromNamespaceAndPath("simukraft",name);
        return id.equals(BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()))
                || id.equals(BuiltInRegistries.ITEM.getKey(player.getOffhandItem().getItem()));
    }

    private static Item book(String name, String page) {
        var id = Identifier.fromNamespaceAndPath("simukraft",name);
        var settings = new Item.Properties().setId(ResourceKey.create(Registries.ITEM,id)).stacksTo(1);
        return Registry.register(BuiltInRegistries.ITEM,id,new Item(settings) {
            @Override
            public InteractionResult use(Level level, Player player, InteractionHand hand) {
                if (player instanceof ServerPlayer server && LifePanel.open(server,page) == 0)
                    server.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("gui.simukraft.life.no_projects"));
                return InteractionResult.SUCCESS;
            }
        });
    }
}
