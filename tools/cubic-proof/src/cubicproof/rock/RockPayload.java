package cubicproof.rock;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** The true content of one section for the window, or, without content, the word to take the stand-in again. */
public record RockPayload(int x, int y, int z, byte[] content) implements CustomPacketPayload {
    public static final Type<RockPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("cubicproof", "rock"));
    public static final StreamCodec<FriendlyByteBuf, RockPayload> CODEC = CustomPacketPayload.codec((p, b) -> {
        b.writeInt(p.x);
        b.writeInt(p.y);
        b.writeInt(p.z);
        b.writeByteArray(p.content == null ? new byte[0] : p.content);
    }, b -> {
        int x = b.readInt(), y = b.readInt(), z = b.readInt();
        byte[] c = b.readByteArray();
        return new RockPayload(x, y, z, c.length == 0 ? null : c);
    });

    static byte[] bytes(LevelChunkSection s) {
        FriendlyByteBuf b = new FriendlyByteBuf(Unpooled.buffer(s.getSerializedSize()));
        s.write(b);
        byte[] a = new byte[b.readableBytes()];
        b.readBytes(a);
        return a;
    }

    @Override
    public Type<RockPayload> type() {
        return TYPE;
    }
}
