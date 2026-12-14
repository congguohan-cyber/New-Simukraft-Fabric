package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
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
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

final class BuildBoxBlock extends Block {
    static final Identifier ID = Identifier.fromNamespaceAndPath("simukraft", "build_box");
    private static final SoundEvent PLACE = registerSound("block.build_box.place");
    private static final SoundEvent BREAK = registerSound("block.build_box.break");
    private static final SoundEvent OPEN = registerSound("ui.build_box.open");

    BuildBoxBlock(Properties properties) {
        super(properties.mapColor(MapColor.WOOD).strength(0.8F).sound(SoundType.WOOD).pushReaction(PushReaction.BLOCK));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer) {
            level.playSound(null, pos, OPEN, SoundSource.BLOCKS, 1.0F, 1.0F);
            BuildBoxNetwork.sendState(serverPlayer, pos, true);
            return InteractionResult.SUCCESS_SERVER;
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        if (level instanceof ServerLevel && !oldState.is(this)) {
            level.playSound(null, pos, PLACE, SoundSource.BLOCKS, 1.0F, 1.0F);
        }
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean movedByPiston) {
        super.affectNeighborsAfterRemoval(state, level, pos, movedByPiston);
        level.playSound(null, pos, BREAK, SoundSource.BLOCKS, 1.0F, 1.0F);
        CityLedger.get(level).releaseBuildBox(level.dimension().identifier().toString(), pos);
    }

    private static SoundEvent registerSound(String path) {
        Identifier id = Identifier.fromNamespaceAndPath("simukraft", path);
        return Registry.register(BuiltInRegistries.SOUND_EVENT, id, SoundEvent.createVariableRangeEvent(id));
    }
}
