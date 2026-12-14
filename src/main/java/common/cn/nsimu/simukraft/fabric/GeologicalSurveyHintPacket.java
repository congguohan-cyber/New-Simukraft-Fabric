package common.cn.nsimu.simukraft.fabric;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

record GeologicalSurveyHintPacket(Component message, boolean typewriter, int lingerMillis) implements CustomPacketPayload {
    static final Type<GeologicalSurveyHintPacket> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath("simukraft", "geological_survey_hint"));
    static final StreamCodec<RegistryFriendlyByteBuf, GeologicalSurveyHintPacket> STREAM_CODEC =
            StreamCodec.of(GeologicalSurveyHintPacket::encode, GeologicalSurveyHintPacket::decode);

    @Override
    public Type<GeologicalSurveyHintPacket> type() {
        return TYPE;
    }

    private static void encode(RegistryFriendlyByteBuf buffer, GeologicalSurveyHintPacket packet) {
        ComponentSerialization.STREAM_CODEC.encode(buffer, packet.message());
        buffer.writeBoolean(packet.typewriter());
        buffer.writeVarInt(packet.lingerMillis());
    }

    private static GeologicalSurveyHintPacket decode(RegistryFriendlyByteBuf buffer) {
        return new GeologicalSurveyHintPacket(ComponentSerialization.STREAM_CODEC.decode(buffer),
                buffer.readBoolean(), Math.max(0, buffer.readVarInt()));
    }
}
