package cubicproof.cubes;

import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The client's side: columns full of stand-ins, cubes put in and taken out as the server says. */
public final class CubesClient {
    public static int refused;
    static int orphans, unknown;
    private static final Set<LevelChunk> COLUMNS = new HashSet<>();
    private static PalettedContainerFactory factory;
    private static SleepingSection sleeping;

    static void register() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level.getHeight() <= 4064) return;
            if (sleeping == null) sleeping = new SleepingSection(factory = PalettedContainerFactory.create(level.registryAccess()));
            LevelChunkSection[] s = chunk.getSections();
            for (int i = 0; i < s.length; i++) {
                if (s[i] != sleeping && !s[i].hasOnlyAir()) changed(level, chunk, i, true);
                s[i] = sleeping;
            }
            COLUMNS.add(chunk);
        });
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> COLUMNS.remove(chunk));
        ClientPlayNetworking.registerGlobalReceiver(CubePayload.TYPE, (p, ctx) -> receive(p));
    }

    private static void receive(CubePayload p) {
        ClientLevel level = Minecraft.getInstance().level;
        LevelChunk chunk = level == null ? null : level.getChunkSource().getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
        if (chunk == null) {
            if (p.content() != null) orphans++;
            return;
        }
        int i = level.getSectionIndexFromSectionY(p.y());
        LevelChunkSection[] s = chunk.getSections();
        if (p.content() == null) {
            if (s[i] == sleeping) unknown++;
            s[i] = sleeping;
        } else {
            LevelChunkSection n = new LevelChunkSection(factory);
            n.read(new FriendlyByteBuf(Unpooled.wrappedBuffer(p.content())));
            s[i] = n;
        }
        changed(level, chunk, i, s[i].hasOnlyAir());
    }

    private static void changed(ClientLevel level, LevelChunk chunk, int i, boolean empty) {
        int x = chunk.getPos().x(), y = level.getSectionYFromSectionIndex(i), z = chunk.getPos().z();
        level.getChunkSource().onSectionEmptinessChanged(x, y, z, empty);
        level.setSectionDirtyWithNeighbors(x, y, z);
    }

    static Map<Long, Integer> picture() {
        Map<Long, Integer> m = new HashMap<>();
        for (LevelChunk c : COLUMNS) {
            LevelChunkSection[] s = c.getSections();
            for (int i = 0; i < s.length; i++)
                if (s[i] != sleeping) m.put(SectionPos.asLong(c.getPos().x(), c.getSectionYFromSectionIndex(i), c.getPos().z()), Cubes.digest(s[i]));
        }
        return m;
    }

    private CubesClient() {
    }
}
