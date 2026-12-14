package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.advancement.CityStory;
import common.cn.nsimu.simukraft.block.LightBlockSpeech;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.BlockHitResult;

final class TalkingLightBlock extends Block {
    private static final Identifier SOUND_ID = Identifier.fromNamespaceAndPath("simukraft", "block.light.use");
    private static final SoundEvent SPEECH = Registry.register(BuiltInRegistries.SOUND_EVENT, SOUND_ID,
            SoundEvent.createVariableRangeEvent(SOUND_ID));

    TalkingLightBlock(Properties properties) {
        super(properties.mapColor(MapColor.METAL).strength(1.0F).sound(SoundType.GLASS).lightLevel(state -> 15));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer) {
            CityStory.TALKING_LIGHT.grant(serverPlayer);
            level.playSound(null, pos, SPEECH, SoundSource.BLOCKS, 1.0F, 1.0F);
            Component message = Component.translatable(LightBlockSpeech.KEY);
            if (ServerPlayNetworking.canSend(serverPlayer, GeologicalSurveyHintPacket.TYPE)) {
                ServerPlayNetworking.send(serverPlayer, new GeologicalSurveyHintPacket(message, true, LightBlockSpeech.SPEECH_MILLIS));
            } else {
                serverPlayer.sendSystemMessage(message);
            }
            return InteractionResult.SUCCESS_SERVER;
        }
        return InteractionResult.SUCCESS;
    }
}
