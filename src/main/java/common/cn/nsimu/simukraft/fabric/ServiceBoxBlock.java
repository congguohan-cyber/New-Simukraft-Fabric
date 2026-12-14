package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.city.CityLedger;
import net.minecraft.server.level.ServerLevel;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.BlockHitResult;

// Non-residential controls and the standalone farmland box.
class ServiceBoxBlock extends Block {
    private static Block bank, farm, industry, server, client, exchange, market, platform, medical, shop;
    static boolean isClinic(BlockState state) { return state.getBlock() == medical; }
    static boolean isShop(BlockState state) { return state.getBlock() == shop; }
    static boolean isExchange(BlockState state) { return state.getBlock() == exchange; }
    static boolean isMarket(BlockState state) { return state.getBlock() == market; }
    static boolean isDrill(BlockState state) { return state.getBlock() == platform; }
    static boolean isServer(BlockState state) { return state.getBlock() == server; }
    static boolean isClient(BlockState state) { return state.getBlock() == client; }

    static boolean isFarm(BlockState state) { return state.getBlock() == farm; }
    static boolean isIndustry(BlockState state) { return state.getBlock() == industry; }

    static boolean isBank(BlockState state) { return state.getBlock() == bank; }

    private ServiceBoxBlock(Properties properties) {
        super(properties.pushReaction(PushReaction.BLOCK));
    }

    static List<BlockItem> registerBoxes() {
        var items = new ArrayList<BlockItem>();
        for (String name : List.of("bank_control_box", "commercial_control_box", "exchange_control_box",
                "global_market_control_box", "industrial_control_box", "logistics_client_box", "logistics_server_box",
                "medical_control_box", "mineral_drilling_control_box", "nsuk_farmland_box", "other_control_box")) {
            var id = Identifier.fromNamespaceAndPath("simukraft", name);
            var color = switch (name) {
                case "nsuk_farmland_box" -> MapColor.WOOD;
                case "logistics_client_box" -> MapColor.COLOR_ORANGE;
                case "logistics_server_box" -> MapColor.COLOR_BLUE;
                default -> MapColor.METAL;
            };
            boolean drill = name.equals("mineral_drilling_control_box");
            boolean field = name.equals("nsuk_farmland_box");
            var properties = Properties.of().setId(ResourceKey.create(Registries.BLOCK, id)).mapColor(color)
                    .sound(field ? SoundType.WOOD : SoundType.METAL)
                    .strength(field || drill || name.equals("industrial_control_box") || name.equals("other_control_box") ? 0.8F : 1.0F);
            Block box = switch (name) {
                // Upstream deliberately registers the miscellaneous box as a plain block without a hiring menu.
                case "other_control_box" -> new Block(properties);
                case "bank_control_box", "exchange_control_box", "global_market_control_box",
                        "mineral_drilling_control_box" -> new Directional(properties, drill);
                default -> new ServiceBoxBlock(properties);
            };
            if (name.equals("commercial_control_box")) shop = box;
            if (name.equals("medical_control_box")) medical = box;
            if (name.equals("bank_control_box")) bank = box;
            if (field) farm = box;
            if (name.equals("exchange_control_box")) exchange = box;
            if (name.equals("global_market_control_box")) market = box;
            if (drill) platform = box;
            if (name.equals("logistics_server_box")) server = box;
            if (name.equals("logistics_client_box")) client = box;
            if (name.equals("industrial_control_box")) industry = box;
            Registry.register(BuiltInRegistries.BLOCK, id, box);
            var item = new BlockItem(box, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id))
                    .useBlockDescriptionPrefix());
            items.add(Registry.register(BuiltInRegistries.ITEM, id, item));
        }
        return List.copyOf(items);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer serverPlayer) {
            if (this == bank) BankPanel.open(serverPlayer, pos);
            else if (this == server || this == client) WarehousePanel.open(serverPlayer, pos);
            else if (this == exchange || this == market || this == platform || this == medical || this == shop) OfficePanel.open(serverPlayer, pos);
            else if (this == industry || this == farm) ProductionPanel.open(serverPlayer, pos);
            else serverPlayer.sendOverlayMessage(Component.translatable("message.simukraft.fabric.box_structure_only", getName()));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
        if ((this == server || this == client) && !level.getBlockState(pos).is(this)) {
            var ledger = CityLedger.get(level);
            for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
                if (city.removeLogistics(pos)) ledger.setDirty();
            }
        }
        if ((this == exchange || this == market || this == platform || this == medical || this == shop) && !level.getBlockState(pos).is(this)) {
            var ledger = CityLedger.get(level);
            for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
                if (city.removeOffice(pos)) ledger.setDirty();
            }
        }
        if ((this == farm || this == industry) && !level.getBlockState(pos).is(this)) {
            var ledger = CityLedger.get(level);
            for (var city : ledger.citiesIn(level.dimension().identifier().toString())) {
                if (city.removeProduction(pos)) ledger.setDirty();
            }
        }
        if (this == bank && !isBank(level.getBlockState(pos))) {
            CityLedger.get(level).removeBank(level.dimension().identifier().toString(), pos);
        }
    }

    private static final class Directional extends ServiceBoxBlock {
        private final boolean facePlayer;

        Directional(Properties properties, boolean facePlayer) {
            super(properties);
            this.facePlayer = facePlayer;
            registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.HORIZONTAL_FACING);
        }

        @Override
        public BlockState getStateForPlacement(BlockPlaceContext context) {
            var side = context.getClickedFace();
            var facing = !facePlayer && side.getAxis().isHorizontal() ? side : context.getHorizontalDirection().getOpposite();
            return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing);
        }

        @Override
        protected BlockState rotate(BlockState state, Rotation rotation) {
            var facing = BlockStateProperties.HORIZONTAL_FACING;
            return state.setValue(facing, rotation.rotate(state.getValue(facing)));
        }

        @Override
        protected BlockState mirror(BlockState state, Mirror mirror) {
            return rotate(state, mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING)));
        }
    }
}
