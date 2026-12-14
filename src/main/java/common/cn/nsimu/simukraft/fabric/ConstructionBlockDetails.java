package common.cn.nsimu.simukraft.fabric;

import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import common.cn.nsimu.simukraft.building.BuildingBlockData;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.chat.Style;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.Container;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BannerPatternLayers;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.TagValueInput;

final class ConstructionBlockDetails {
    private static final Set<String> METADATA = Set.of("id", "x", "y", "z", "keepPacked");
    private static final Set<String> SUPPORTED = Set.of("minecraft:sign", "minecraft:hanging_sign", "minecraft:skull",
            "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel", "minecraft:bed", "minecraft:beehive",
            "minecraft:decorated_pot", "minecraft:banner", "minecraft:chiseled_bookshelf",
            "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace",
            "minecraft:campfire", "minecraft:brewing_stand", "minecraft:hopper", "minecraft:dispenser",
            "minecraft:dropper", "minecraft:jukebox", "minecraft:beacon", "minecraft:lectern",
            "minecraft:daylight_detector", "minecraft:bell", "minecraft:enchanting_table",
            "minecraft:ender_chest", "minecraft:conduit");
    private static final Pattern TEXTURE_PATH = Pattern.compile("/texture/[0-9a-fA-F]{32,64}");

    private ConstructionBlockDetails() {}

    static Optional<Map<BlockPos, CompoundTag>> prepare(ServerLevel level, List<BuildingBlockData> blocks,
                                                         int dataVersion) {
        Map<BlockPos, CompoundTag> details = new HashMap<>();
        for (var block : blocks) {
            var source = block.blockEntityData();
            var state = block.state();
            boolean occupiedBookshelf = state.getBlock() instanceof ChiseledBookShelfBlock
                    && ChiseledBookShelfBlock.SLOT_OCCUPIED_PROPERTIES.stream().anyMatch(state::getValue);
            if (source == null) {
                if (occupiedBookshelf) return Optional.empty();
                continue;
            }
            if (!(block.state().getBlock() instanceof EntityBlock entityBlock)) return Optional.empty();
            var prototype = entityBlock.newBlockEntity(block.relativePos(), block.state());
            String id = source.getStringOr("id", "");
            if (prototype == null || !SUPPORTED.contains(id)
                    || !id.equals(BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(prototype.getType()).toString())
                    || hasOccupiedSlots(id, block.state())) {
                return Optional.empty();
            }
            var data = relevantData(source);
            if (data.isEmpty() || usesDefaults(id, data)) {
                if (occupiedBookshelf) return Optional.empty();
                continue;
            }
            CompoundTag normalized = switch (id) {
                case "minecraft:sign", "minecraft:hanging_sign" -> sign(level, data);
                case "minecraft:skull" -> skull(level, data);
                case "minecraft:banner" -> banner(level, data, dataVersion);
                case "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel",
                     "minecraft:dispenser", "minecraft:dropper" -> prototype instanceof Container container
                        ? ConstructionContainerData.prepare(level, id, data, container.getContainerSize(), dataVersion)
                        : null;
                case "minecraft:chiseled_bookshelf" ->
                        ConstructionContainerData.prepareBookshelf(level, data, dataVersion, state);
                case "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace" ->
                        prototype instanceof Container container
                            ? ConstructionContainerData.prepareIdleFurnace(level, id, data, dataVersion,
                                    state, container.getContainerSize())
                            : null;
                default -> null;
            };
            if (normalized == null) return Optional.empty();
            details.put(block.relativePos(), normalized);
        }
        return Optional.of(Map.copyOf(details));
    }

    static boolean matches(ServerLevel level, BlockPos pos, CompoundTag expected) {
        if (expected == null) return true;
        var entity = level.getBlockEntity(pos);
        if (entity == null) return false;
        var actual = entity.saveWithoutMetadata(level.registryAccess());
        return expected.keySet().stream().allMatch(key -> expected.get(key).equals(actual.get(key)));
    }

    static boolean apply(ServerLevel level, BlockPos pos, CompoundTag details) {
        if (details == null) return true;
        var entity = level.getBlockEntity(pos);
        if (entity == null) return false;
        try {
            entity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), details.copy()));
        } catch (RuntimeException incompatible) {
            return false;
        }
        if (!matches(level, pos, details)) return false;
        entity.setChanged();
        var state = level.getBlockState(pos);
        level.sendBlockUpdated(pos, state, state, Block.UPDATE_CLIENTS);
        return true;
    }

    private static CompoundTag relevantData(CompoundTag source) {
        var result = source.copy();
        METADATA.forEach(result::remove);
        if (result.get("ForgeCaps") instanceof CompoundTag caps && caps.isEmpty()) result.remove("ForgeCaps");
        return result;
    }

    private static boolean usesDefaults(String id, CompoundTag data) {
        return switch (id) {
            case "minecraft:chest", "minecraft:trapped_chest", "minecraft:barrel",
                 "minecraft:dispenser", "minecraft:dropper" ->
                    data.keySet().equals(Set.of("Items")) && emptyList(data.get("Items"));
            case "minecraft:beehive" -> data.size() == 1 && (emptyList(data.get("bees")) || emptyList(data.get("Bees")));
            case "minecraft:banner" -> data.size() == 1 && (emptyList(data.get("patterns")) || emptyList(data.get("Patterns")));
            case "minecraft:decorated_pot" -> data.size() == 1 && data.get("sherds") instanceof ListTag sherds
                    && sherds.size() == 4 && sherds.stream().allMatch(tag -> tag instanceof StringTag item
                            && item.value().equals("minecraft:brick"));
            case "minecraft:hopper" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "Items" -> emptyList(data.get(key));
                case "TransferCooldown" -> data.getIntOr(key, 1) == -1 || data.getIntOr(key, 1) == 0;
                default -> false;
            });
            case "minecraft:campfire" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "Items" -> emptyList(data.get(key));
                case "CookingTimes", "CookingTotalTimes" -> data.getIntArray(key)
                        .filter(times -> times.length == 4 && Arrays.stream(times).allMatch(ticks -> ticks == 0))
                        .isPresent();
                default -> false;
            });
            case "minecraft:brewing_stand" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "Items" -> emptyList(data.get(key));
                case "BrewTime", "Fuel" -> data.getIntOr(key, -1) == 0;
                default -> false;
            });
            case "minecraft:jukebox" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "TickCount", "RecordStartTick" -> data.getLongOr(key, -1) == 0;
                case "IsPlaying" -> !data.getBooleanOr(key, true);
                default -> false;
            });
            case "minecraft:beacon" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "Levels" -> data.getIntOr(key, -1) == 0;
                case "Primary", "Secondary" -> data.getIntOr(key, 0) == -1;
                default -> false;
            });
            case "minecraft:chiseled_bookshelf" -> data.keySet().stream().allMatch(key -> switch (key) {
                case "Items" -> emptyList(data.get(key));
                case "last_interacted_slot" -> data.getIntOr(key, 0) == -1;
                default -> false;
            });
            case "minecraft:furnace", "minecraft:smoker", "minecraft:blast_furnace" ->
                    data.keySet().stream().allMatch(key -> switch (key) {
                        case "Items" -> emptyList(data.get(key));
                        case "RecipesUsed" -> data.get(key) instanceof CompoundTag recipes && recipes.isEmpty();
                        case "BurnTime", "CookTime" -> data.getIntOr(key, -1) == 0;
                        case "CookTimeTotal" -> data.getIntOr(key, -1) == 0 || data.getIntOr(key, -1) == 200;
                        default -> false;
                    });
            default -> false;
        };
    }

    private static boolean emptyList(Tag tag) {
        return tag instanceof ListTag list && list.isEmpty();
    }

    private static boolean hasOccupiedSlots(String id, BlockState state) {
        return switch (id) {
            case "minecraft:lectern" -> state.getOptionalValue(BlockStateProperties.HAS_BOOK).orElse(false);
            case "minecraft:jukebox" -> state.getOptionalValue(BlockStateProperties.HAS_RECORD).orElse(false);
            case "minecraft:brewing_stand" -> state.getOptionalValue(BlockStateProperties.HAS_BOTTLE_0).orElse(false)
                    || state.getOptionalValue(BlockStateProperties.HAS_BOTTLE_1).orElse(false)
                    || state.getOptionalValue(BlockStateProperties.HAS_BOTTLE_2).orElse(false);
            default -> false;
        };
    }

    private static CompoundTag sign(ServerLevel level, CompoundTag data) {
        if (!Set.of("front_text", "back_text", "is_waxed").containsAll(data.keySet())) return null;
        var result = new CompoundTag();
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        for (String side : List.of("front_text", "back_text")) {
            if (!data.contains(side)) continue;
            if (!(data.get(side) instanceof CompoundTag text)) return null;
            var normalized = signText(level, text);
            if (normalized == null) return null;
            result.store(side, SignText.DIRECT_CODEC, ops, normalized);
        }
        if (data.contains("is_waxed")) result.putBoolean("is_waxed", data.getBooleanOr("is_waxed", false));
        return result;
    }

    private static SignText signText(ServerLevel level, CompoundTag data) {
        if (!Set.of("messages", "filtered_messages", "color", "has_glowing_text").containsAll(data.keySet())) return null;
        var messages = data.getListOrEmpty("messages");
        var filtered = data.getListOrEmpty("filtered_messages");
        if (messages.size() != 4 || data.contains("filtered_messages") && filtered.size() != 4) return null;
        var color = DyeColor.byName(data.getStringOr("color", "black"), null);
        if (color == null) return null;
        var text = new SignText().setColor(color).setHasGlowingText(data.getBooleanOr("has_glowing_text", false));
        for (int line = 0; line < 4; line++) {
            var message = visibleText(level, messages.get(line));
            var filteredMessage = filtered.isEmpty() ? message : visibleText(level, filtered.get(line));
            if (message == null || filteredMessage == null) return null;
            text = text.setMessage(line, message, filteredMessage);
        }
        return text;
    }

    private static CompoundTag banner(ServerLevel level, CompoundTag data, int dataVersion) {
        if (data.size() != 1) return null;
        boolean legacy = data.contains("Patterns");
        if (!(data.get(legacy ? "Patterns" : "patterns") instanceof ListTag layers)
                || layers.isEmpty() || layers.size() > 20) return null;
        for (var entry : layers) {
            if (!(entry instanceof CompoundTag layer)) return null;
            if (legacy) {
                int color = layer.getIntOr("Color", -1);
                if (color < 0 || color > 15 || !layer.keySet().equals(Set.of("Pattern", "Color"))
                        || layer.getStringOr("Pattern", "").isBlank()) return null;
            } else if (!layer.keySet().equals(Set.of("pattern", "color"))) return null;
        }
        var updated = ConstructionContainerData.upgrade("minecraft:banner", data, dataVersion);
        if (updated == null || !(updated.get("patterns") instanceof ListTag patterns)) return null;
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        var decoded = BannerPatternLayers.CODEC.parse(ops, patterns).result().orElse(null);
        if (decoded == null || decoded.layers().size() != layers.size()) return null;
        var result = new CompoundTag();
        result.store("patterns", BannerPatternLayers.CODEC, ops, decoded);
        return result;
    }

    private static CompoundTag skull(ServerLevel level, CompoundTag data) {
        if (!Set.of("profile", "custom_name", "components").containsAll(data.keySet())) return null;
        var result = new CompoundTag();
        var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
        if (data.contains("components")) {
            if (!(data.get("components") instanceof CompoundTag components)
                    || !components.keySet().equals(Set.of("minecraft:lore"))
                    || !(components.get("minecraft:lore") instanceof ListTag lines)
                    || lines.isEmpty() || lines.size() > ItemLore.MAX_LINES) return null;
            var lore = new ArrayList<Component>();
            for (var line : lines) {
                var text = visibleText(level, line);
                if (text == null) return null;
                lore.add(text);
            }
            var normalized = new CompoundTag();
            normalized.store("minecraft:lore", ItemLore.CODEC, ops, new ItemLore(lore));
            result.put("components", normalized);
        }
        if (data.contains("profile")) {
            if (!(data.get("profile") instanceof CompoundTag profile) || !textureProfile(profile)) return null;
            var decoded = ResolvableProfile.CODEC.parse(ops, profile).result().orElse(null);
            if (decoded == null) return null;
            result.store("profile", ResolvableProfile.CODEC, ops, decoded);
        }
        if (data.contains("custom_name")) {
            var name = visibleText(level, data.get("custom_name"));
            if (name == null) return null;
            result.store("custom_name", ComponentSerialization.CODEC, ops, name);
        }
        return result;
    }

    private static boolean textureProfile(CompoundTag profile) {
        if (!Set.of("id", "name", "properties").containsAll(profile.keySet())
                || profile.getIntArray("id").filter(id -> id.length == 4).isEmpty()) return false;
        var properties = profile.getListOrEmpty("properties");
        if (properties.size() != 1 || !(properties.getFirst() instanceof CompoundTag texture)
                || !Set.of("name", "value", "signature").containsAll(texture.keySet())
                || !texture.getStringOr("name", "").equals("textures")) return false;
        String value = texture.getStringOr("value", "");
        if (value.length() > 8192 || texture.getStringOr("signature", "").length() > 4096) return false;
        try {
            var decoded = JsonParser.parseString(new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8)).getAsJsonObject();
            var textures = decoded.getAsJsonObject("textures");
            if (textures == null || !textures.keySet().equals(Set.of("SKIN"))) return false;
            var url = URI.create(textures.getAsJsonObject("SKIN").get("url").getAsString());
            return ("https".equals(url.getScheme()) || "http".equals(url.getScheme()))
                    && "textures.minecraft.net".equals(url.getHost()) && url.getPort() == -1
                    && url.getRawUserInfo() == null && url.getRawQuery() == null && url.getRawFragment() == null
                    && TEXTURE_PATH.matcher(url.getRawPath()).matches();
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    private static Component visibleText(ServerLevel level, Tag value) {
        try {
            Component decoded;
            if (value instanceof StringTag string) {
                String text = string.value();
                if (text.length() > 8192) return null;
                String trimmed = text.stripLeading();
                if (trimmed.startsWith("{") || trimmed.startsWith("[") || trimmed.startsWith("\"")) {
                    var ops = level.registryAccess().createSerializationContext(JsonOps.INSTANCE);
                    decoded = ComponentSerialization.CODEC.parse(ops, JsonParser.parseString(text)).result().orElse(null);
                } else {
                    decoded = Component.literal(text);
                }
            } else {
                var ops = level.registryAccess().createSerializationContext(NbtOps.INSTANCE);
                decoded = ComponentSerialization.CODEC.parse(ops, value).result().orElse(null);
            }
            if (decoded == null || decoded.getString().length() > 1024) return null;
            var style = decoded.getStyle();
            // Copy visible text and formatting, leaving dynamic and interactive components behind.
            return Component.literal(decoded.getString()).setStyle(Style.EMPTY.withColor(style.getColor())
                    .withBold(style.isBold()).withItalic(style.isItalic()).withUnderlined(style.isUnderlined())
                    .withStrikethrough(style.isStrikethrough()).withObfuscated(style.isObfuscated()));
        } catch (RuntimeException invalid) {
            return null;
        }
    }
}
