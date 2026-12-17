package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.building.BuildingLocale;
import common.cn.nsimu.simukraft.city.CityLedger;
import common.cn.nsimu.simukraft.city.CityLevelDefinitionLoader;
import common.cn.nsimu.simukraft.city.CityUpgradeService;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.PackType;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SimukraftFabric implements ModInitializer {
    static final Logger LOGGER = LoggerFactory.getLogger("simukraft");
    private static final ResourceKey<EntityType<?>> CITIZEN_KEY = ResourceKey.create(Registries.ENTITY_TYPE,
            Identifier.fromNamespaceAndPath("simukraft", "citizen"));
    static final EntityType<CitizenEntity> CITIZEN = Registry.register(BuiltInRegistries.ENTITY_TYPE, CITIZEN_KEY,
            EntityType.Builder.of(CitizenEntity::new, MobCategory.CREATURE).sized(0.6F, 1.8F).build(CITIZEN_KEY));

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.clientboundPlay().register(GeologicalSurveyHintPacket.TYPE, GeologicalSurveyHintPacket.STREAM_CODEC);
        BuildBoxNetwork.register();
        CityTerritoryMap.register();
        CityHudNetwork.register();
        DistrictPanel.register();
        ConstructionNetwork.register();
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> CityStory.FIRST_DREAM.grant(handler.player));
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(
                Identifier.fromNamespaceAndPath("simukraft", "city_levels"), CityLevelDefinitionLoader.INSTANCE);
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(
                Identifier.fromNamespaceAndPath("simukraft", "virtual_veins"),
                common.cn.nsimu.simukraft.virtualvein.VirtualVeinDefinitionLoader.INSTANCE);
        ResourceLoader.get(PackType.SERVER_DATA).registerReloadListener(
                Identifier.fromNamespaceAndPath("simukraft", "exchange_companies"),
                common.cn.nsimu.simukraft.exchange.ExchangeCompanyLoader.INSTANCE);
        DecorativeBlocks.register();
        ServerLifecycleEvents.SERVER_STARTED.register(BuildingLocale::setServer);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            BuildingLocale.setServer(null);
            CitizenVoice.clearSession();
        });
        FabricDefaultAttributeRegistry.register(CITIZEN, CitizenEntity.attributes());
        ServerTickEvents.END_SERVER_TICK.register(server -> server.getAllLevels().forEach(level -> {
            PopulationGrowth.tick(level);
            CitizenRoutine.tick(level);
            OfficeService.tick(level);
            WarehouseService.tick(level);
            CityUpgradeService.tick(level);
        }));
        CommandRegistrationCallback.EVENT.register((dispatcher, registries, environment) ->
                dispatcher.register(Commands.literal("simukraft").then(Commands.literal("recruit")
                        .executes(context -> CitizenRecruitment.hire(context.getSource().getPlayerOrException())))
                        .then(CityUpgradePanel.command())
                        .then(CityNamingPanel.command())
                        .then(DistrictPanel.command())
                        .then(CityRtsActions.command())
                        .then(BankPanel.command())
                        .then(ProductionPanel.command())
                        .then(OfficePanel.command())
                        .then(LifePanel.command())
                        .then(WorksPanel.command())
                        .then(WarehousePanel.command())
                        .then(BuildingPackageControls.command())
                        .then(CityTerritoryPanel.command())));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof CitizenEntity citizen && entity.level() instanceof ServerLevel level) {
                citizen.releaseBed(level);
                var ledger = CityLedger.get(level);
                ledger.releaseBuilder(entity.getUUID());
                ledger.releaseResident(entity.getUUID());
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamageTaken, damageTaken, blocked) -> {
            if (damageTaken > 0 && entity instanceof CitizenEntity citizen && entity.level() instanceof ServerLevel level) {
                var city = CityLedger.get(level).cityForCitizen(level.dimension().identifier().toString(), citizen.getUUID());
                CitizenVoice.play(level, citizen, city == null ? null : city.life(citizen.getUUID()), CitizenVoice.Cue.HURT);
            }
        });
        Identifier cityCoreId = Identifier.fromNamespaceAndPath("simukraft", "city_core");
        var blockProperties = BlockBehaviour.Properties.of().setId(ResourceKey.create(Registries.BLOCK, cityCoreId))
                .mapColor(MapColor.METAL).strength(1.0F, 3_600_000.0F).sound(SoundType.METAL).pushReaction(PushReaction.BLOCK);
        var cityCore = Registry.register(BuiltInRegistries.BLOCK, cityCoreId, new CityCoreBlock(blockProperties));
        var item = Registry.register(BuiltInRegistries.ITEM, cityCoreId, new BlockItem(cityCore,
                new Item.Properties().setId(ResourceKey.create(Registries.ITEM, cityCoreId)).useBlockDescriptionPrefix()));
        var buildBoxKey = ResourceKey.create(Registries.BLOCK, BuildBoxBlock.ID);
        var buildBox = Registry.register(BuiltInRegistries.BLOCK, buildBoxKey, new BuildBoxBlock(BlockBehaviour.Properties.of().setId(buildBoxKey)));
        var buildBoxItemKey = ResourceKey.create(Registries.ITEM, BuildBoxBlock.ID);
        var buildBoxItem = Registry.register(BuiltInRegistries.ITEM, buildBoxItemKey, new BlockItem(buildBox,
                new Item.Properties().setId(buildBoxItemKey).useBlockDescriptionPrefix()));
        var residentialBoxKey = ResourceKey.create(Registries.BLOCK, ResidentialControlBoxBlock.ID);
        var residentialBox = Registry.register(BuiltInRegistries.BLOCK, residentialBoxKey,
                new ResidentialControlBoxBlock(BlockBehaviour.Properties.of().setId(residentialBoxKey)));
        var residentialBoxItemKey = ResourceKey.create(Registries.ITEM, ResidentialControlBoxBlock.ID);
        var residentialBoxItem = Registry.register(BuiltInRegistries.ITEM, residentialBoxItemKey, new BlockItem(residentialBox,
                new Item.Properties().setId(residentialBoxItemKey).useBlockDescriptionPrefix()));
        var serviceBoxes = ServiceBoxBlock.registerBoxes();
        var coins = BankCash.register();
        var drillingItems = Drilling.register();
        var lifeItems = LifeItems.register();
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath("simukraft", "main"));
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, tab,
                FabricCreativeModeTab.builder().title(Component.translatable("itemGroup.simukraft.main"))
                        .icon(buildBoxItem::getDefaultInstance).build());
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> {
            output.accept(item);
            output.accept(buildBoxItem);
            output.accept(residentialBoxItem);
            serviceBoxes.forEach(output::accept);
            coins.forEach(output::accept);
            drillingItems.forEach(output::accept);
            lifeItems.forEach(output::accept);
        });
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, blockEntity) -> {
            if (state.is(cityCore) && level instanceof ServerLevel serverLevel
                    && CityLedger.get(serverLevel).isBound(level.dimension().identifier().toString(), pos)) {
                player.sendOverlayMessage(Component.translatable("message.simukraft.fabric.protected"));
                return false;
            }
            return true;
        });
        LOGGER.info("Registered Sim-U-Kraft Fabric city core: {}", cityCoreId);
    }
}
