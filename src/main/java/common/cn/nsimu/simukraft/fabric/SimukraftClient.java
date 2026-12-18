package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.building.BuildingLocale;
import common.cn.nsimu.simukraft.city.CitizenLife;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.core.ClientAsset;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;
import org.lwjgl.glfw.GLFW;

public final class SimukraftClient implements ClientModInitializer {
    static KeyMapping rts, miniMap, demolish, hud;

    private static KeyMapping key(String name, int code, KeyMapping.Category category) {
        return KeyMappingHelper.registerKeyMapping(new KeyMapping("key.simukraft." + name, code, category));
    }

    @Override
    public void onInitializeClient() {
        BuildingPreviewRenderer.register();
        var category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("simukraft", "city"));
        rts = key("rts.toggle", GLFW.GLFW_KEY_F12, category);
        // M only applies inside our screen. Do not claim a global binding used by JourneyMap.
        miniMap = key("rts.minimap_toggle", GLFW.GLFW_KEY_UNKNOWN, category);
        demolish = key("rts.delete", GLFW.GLFW_KEY_DELETE, category);
        hud = key("hud", GLFW.GLFW_KEY_F8, category);
        CityTerritoryTerrain.register();
        CityHudOverlay.register();
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            CityTerritoryTerrain.tick(client.level);
            boolean toggle = rts.consumeClick();
            boolean edit = hud.consumeClick();
            miniMap.consumeClick();
            demolish.consumeClick();
            if (client.level == null || client.player == null || client.screen != null) return;
            if (toggle) client.setScreen(new CityRtsScreen());
            else if (edit) client.setScreen(new CityHudScreen());
        });
        ClientPlayNetworking.registerGlobalReceiver(CityTerritoryMap.Snapshot.TYPE, (packet, context) ->
                context.client().execute(() -> {
                    if (context.client().level != null) {
                        if (context.client().screen instanceof CityTerritoryMapScreen map) map.refresh(packet);
                        else context.client().setScreen(new CityTerritoryMapScreen(packet));
                    }
                }));
        ClientPlayNetworking.registerGlobalReceiver(ConstructionNetwork.Reply.TYPE, (packet, context) ->
                context.client().execute(() -> {
                    if (context.client().screen instanceof BuildingPreviewScreen preview) {
                        preview.constructionReply(packet);
                    }
                }));
        BuildingLocale.setClientLanguage(() -> Minecraft.getInstance().getLanguageManager().getSelected());
        EntityRendererRegistry.register(SimukraftFabric.CITIZEN, CitizenRenderer::new);
        ClientPlayNetworking.registerGlobalReceiver(BuildBoxNetwork.State.TYPE, (packet, context) ->
                context.client().execute(() -> {
                    var client = context.client();
                    if (packet.open()) {
                        if (client.level != null) {
                            client.setScreen(new BuildBoxScreen(packet));
                        }
                    } else if (client.screen instanceof BuildBoxScreen screen) {
                        screen.refresh(packet);
                    }
                }));
        ClientPlayNetworking.registerGlobalReceiver(GeologicalSurveyHintPacket.TYPE, (packet, context) ->
                context.client().execute(() -> GeologicalSurveyHintOverlay.show(packet.message(), packet.typewriter(), packet.lingerMillis())));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> GeologicalSurveyHintOverlay.clear());
        HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath("simukraft", "geological_survey_hint"),
                (graphics, deltaTracker) -> GeologicalSurveyHintOverlay.render(graphics));
    }

    private static final class CitizenRenderer extends MobRenderer<CitizenEntity, CitizenRenderState, PlayerModel> {
        CitizenRenderer(EntityRendererProvider.Context context) {
            // 官方对男女居民都使用 PLAYER_SLIM 细臂模型。
            super(context, new CitizenModel(context.bakeLayer(ModelLayers.PLAYER_SLIM)), 0.45F);
        }

        @Override
        public CitizenRenderState createRenderState() {
            return new CitizenRenderState();
        }

        @Override
        public void extractRenderState(CitizenEntity citizen, CitizenRenderState state, float partialTick) {
            super.extractRenderState(citizen, state, partialTick);
            state.id = citizen.getId();
            var texture = CitizenLife.texture(Math.max(0, citizen.skinIndex()), citizen.female());
            // Avatar layers and renderer extensions also read the skin directly from the state.
            state.skin = PlayerSkin.insecure(new ClientAsset.ResourceTexture(texture, texture),
                    null, null, PlayerModelType.SLIM);
            state.working = citizen.working();
            // 皮肤第二层（帽子、外套、袖子、裤腿）全部启用，与官方渲染一致。
            state.showHat = true;
            state.showJacket = true;
            state.showLeftPants = true;
            state.showRightPants = true;
            state.showLeftSleeve = true;
            state.showRightSleeve = true;
        }

        @Override
        public Identifier getTextureLocation(CitizenRenderState state) {
            // 皮肤序号未同步时（例如实体刚生成）回退到官方默认男性 0 号皮肤。
            return state.skin.body().texturePath();
        }
    }
}
