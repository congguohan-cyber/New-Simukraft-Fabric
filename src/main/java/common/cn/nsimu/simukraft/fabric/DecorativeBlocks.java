package common.cn.nsimu.simukraft.fabric;

import common.cn.nsimu.simukraft.block.IndustrialHousingTrapdoorBlock;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class DecorativeBlocks {
    private DecorativeBlocks() {
    }

    static void register() {
        var items = new ArrayList<Item>();
        items.add(registerBlock("cheese_block",Block::new,BlockBehaviour.Properties.ofLegacyCopy(Blocks.SLIME_BLOCK)));
        CheeseWork.cheese = BuiltInRegistries.BLOCK.getValue(Identifier.fromNamespaceAndPath("simukraft","cheese_block"));
        var vatKey = ResourceKey.create(Registries.BLOCK,Identifier.fromNamespaceAndPath("simukraft","curdling_milk"));
        CheeseWork.milk = Registry.register(BuiltInRegistries.BLOCK,vatKey,new CheeseWork.MilkVat(
                BlockBehaviour.Properties.of().setId(vatKey).noLootTable().noCollision().strength(0.2F)));
        items.add(registerBlock("industrial_housing", Block::new, ironProperties()));
        items.add(registerBlock("industrial_housing_stairs", IndustrialHousingStairs::new, ironProperties()));
        items.add(registerBlock("industrial_housing_slab", SlabBlock::new, ironProperties()));
        items.add(registerBlock("industrial_housing_trapdoor", IndustrialHousingTrapdoorBlock::new,
                ironProperties().noOcclusion().isViewBlocking((state, level, pos) -> false)
                        .isSuffocating((state, level, pos) -> false)));
        items.add(registerBlock("metal_railing", DecorativeBlocks::metalRailing, BlockBehaviour.Properties.of()));

        Item redLight = registerBlock("red_light_block", TalkingLightBlock::new, BlockBehaviour.Properties.of());
        items.add(redLight);
        for (String color : List.of("orange", "yellow", "green", "blue", "purple", "white", "rainbow")) {
            items.add(registerBlock(color + "_light_block", TalkingLightBlock::new, BlockBehaviour.Properties.of()));
        }

        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.fromNamespaceAndPath("simukraft", "building_blocks_tab"));
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, tab, FabricCreativeModeTab.builder()
                .title(Component.translatable("itemGroup.simukraft.building_blocks"))
                .icon(redLight::getDefaultInstance)
                .build());
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> items.forEach(output::accept));
    }

    private static Item registerBlock(String name, Function<BlockBehaviour.Properties, Block> factory,
                                      BlockBehaviour.Properties properties) {
        Identifier id = Identifier.fromNamespaceAndPath("simukraft", name);
        var blockKey = ResourceKey.create(Registries.BLOCK, id);
        var itemKey = ResourceKey.create(Registries.ITEM, id);
        var block = Registry.register(BuiltInRegistries.BLOCK, blockKey, factory.apply(properties.setId(blockKey)));
        return Registry.register(BuiltInRegistries.ITEM, itemKey,
                new BlockItem(block, new Item.Properties().setId(itemKey).useBlockDescriptionPrefix()));
    }

    private static BlockBehaviour.Properties ironProperties() {
        return BlockBehaviour.Properties.ofLegacyCopy(Blocks.IRON_BLOCK);
    }

    private static final class IndustrialHousingStairs extends StairBlock {
        private IndustrialHousingStairs(BlockBehaviour.Properties properties) {
            super(Blocks.IRON_BLOCK.defaultBlockState(), properties);
        }
    }

    /**
     * metalRailing: 金属栏杆，属性与铁块一致，需铁镐采集。水平朝向，碰撞箱跟随朝向旋转。
     */
    private static Block metalRailing(BlockBehaviour.Properties properties) {
        // 碰撞形状：与模型的6个element精确对应（单位1/16）
        // 朝向NORTH时的形状（默认，模型z轴薄面朝南北）
        VoxelShape shapeNorth = Shapes.or(
                Shapes.box(2.0 / 16, 0.0 / 16, 0.0 / 16, 4.0 / 16, 13.0 / 16, 2.0 / 16),   // 左柱
                Shapes.box(12.0 / 16, 0.0 / 16, 0.0 / 16, 14.0 / 16, 13.0 / 16, 2.0 / 16), // 右柱
                Shapes.box(0.0 / 16, 13.0 / 16, 0.0 / 16, 16.0 / 16, 15.0 / 16, 2.0 / 16), // 顶部横梁
                Shapes.box(4.0 / 16, 3.0 / 16, 0.0 / 16, 12.0 / 16, 4.0 / 16, 1.0 / 16),   // 下横杠
                Shapes.box(4.0 / 16, 6.0 / 16, 0.0 / 16, 12.0 / 16, 7.0 / 16, 1.0 / 16),   // 中横杠
                Shapes.box(4.0 / 16, 9.0 / 16, 0.0 / 16, 12.0 / 16, 10.0 / 16, 1.0 / 16)   // 上横杠
        );
        // EAST: 绕Y轴旋转90°，box(z1, y1, 16-x2, z2, y2, 16-x1)
        VoxelShape shapeEast = Shapes.or(
                Shapes.box(0.0 / 16, 0.0 / 16, 12.0 / 16, 2.0 / 16, 13.0 / 16, 14.0 / 16),
                Shapes.box(0.0 / 16, 0.0 / 16, 2.0 / 16, 2.0 / 16, 13.0 / 16, 4.0 / 16),
                Shapes.box(0.0 / 16, 13.0 / 16, 0.0 / 16, 2.0 / 16, 15.0 / 16, 16.0 / 16),
                Shapes.box(0.0 / 16, 3.0 / 16, 4.0 / 16, 1.0 / 16, 4.0 / 16, 12.0 / 16),
                Shapes.box(0.0 / 16, 6.0 / 16, 4.0 / 16, 1.0 / 16, 7.0 / 16, 12.0 / 16),
                Shapes.box(0.0 / 16, 9.0 / 16, 4.0 / 16, 1.0 / 16, 10.0 / 16, 12.0 / 16)
        );
        // SOUTH: 绕Y轴旋转180°，box(16-x2, y1, 16-z2, 16-x1, y2, 16-z1)
        VoxelShape shapeSouth = Shapes.or(
                Shapes.box(12.0 / 16, 0.0 / 16, 14.0 / 16, 14.0 / 16, 13.0 / 16, 16.0 / 16),
                Shapes.box(2.0 / 16, 0.0 / 16, 14.0 / 16, 4.0 / 16, 13.0 / 16, 16.0 / 16),
                Shapes.box(0.0 / 16, 13.0 / 16, 14.0 / 16, 16.0 / 16, 15.0 / 16, 16.0 / 16),
                Shapes.box(4.0 / 16, 3.0 / 16, 15.0 / 16, 12.0 / 16, 4.0 / 16, 16.0 / 16),
                Shapes.box(4.0 / 16, 6.0 / 16, 15.0 / 16, 12.0 / 16, 7.0 / 16, 16.0 / 16),
                Shapes.box(4.0 / 16, 9.0 / 16, 15.0 / 16, 12.0 / 16, 10.0 / 16, 16.0 / 16)
        );
        // WEST: 绕Y轴旋转270°，box(16-z2, y1, x1, 16-z1, y2, x2)
        VoxelShape shapeWest = Shapes.or(
                Shapes.box(14.0 / 16, 0.0 / 16, 2.0 / 16, 16.0 / 16, 13.0 / 16, 4.0 / 16),
                Shapes.box(14.0 / 16, 0.0 / 16, 12.0 / 16, 16.0 / 16, 13.0 / 16, 14.0 / 16),
                Shapes.box(14.0 / 16, 13.0 / 16, 0.0 / 16, 16.0 / 16, 15.0 / 16, 16.0 / 16),
                Shapes.box(15.0 / 16, 3.0 / 16, 4.0 / 16, 16.0 / 16, 4.0 / 16, 12.0 / 16),
                Shapes.box(15.0 / 16, 6.0 / 16, 4.0 / 16, 16.0 / 16, 7.0 / 16, 12.0 / 16),
                Shapes.box(15.0 / 16, 9.0 / 16, 4.0 / 16, 16.0 / 16, 10.0 / 16, 12.0 / 16)
        );

        return new Block(properties
                .mapColor(MapColor.METAL)
                .requiresCorrectToolForDrops()
                .strength(5.0F, 6.0F)
                .sound(SoundType.METAL)
                .noOcclusion()) {
            @Override
            protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                return shapeFor(state);
            }

            private VoxelShape shapeFor(BlockState state) {
                return switch (state.getValue(BlockStateProperties.HORIZONTAL_FACING)) {
                    case NORTH -> shapeNorth;
                    case EAST -> shapeWest;
                    case SOUTH -> shapeSouth;
                    case WEST -> shapeEast;
                    default -> shapeNorth;
                };
            }

            @Override
            protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
                return getShape(state, level, pos, context);
            }

            @Override
            protected VoxelShape getOcclusionShape(BlockState state) {
                return shapeFor(state);
            }

            @Override
            public BlockState getStateForPlacement(BlockPlaceContext ctx) {
                return this.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, ctx.getHorizontalDirection());
            }

            @Override
            protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
                builder.add(BlockStateProperties.HORIZONTAL_FACING);
            }
        };
    }
}
