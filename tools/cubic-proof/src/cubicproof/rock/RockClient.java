package cubicproof.rock;

import com.github.xandergos.terraindiffusionmc.cubic.SharedSection;
import io.netty.buffer.Unpooled;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The window's side: puts the true sections in as the server sends them. */
final class RockClient {
    static int orphans;
    private static final Set<LevelChunk> COLUMNS = new HashSet<>();

    static void register() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> COLUMNS.add(chunk));
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> COLUMNS.remove(chunk));
        ClientPlayNetworking.registerGlobalReceiver(RockPayload.TYPE, (p, ctx) -> receive(p));
    }

    static void forget() {
        COLUMNS.clear();
    }

    private static void receive(RockPayload p) {
        ClientLevel level = Minecraft.getInstance().level;
        LevelChunk chunk = level == null ? null : level.getChunkSource().getChunk(p.x(), p.z(), ChunkStatus.FULL, false);
        if (chunk == null) {
            if (p.content() != null) orphans++;
            return;
        }
        int i = level.getSectionIndexFromSectionY(p.y());
        LevelChunkSection[] s = chunk.getSections();
        LevelChunkSection n;
        if (p.content() == null) n = ((SharedSection) s[s.length - 1]).of(Blocks.DEEPSLATE.defaultBlockState());
        else {
            PalettedContainerFactory f = PalettedContainerFactory.create(level.registryAccess());
            n = new MadeRock(f.createForBlockStates(), f.createForBiomes());
            n.read(new FriendlyByteBuf(Unpooled.wrappedBuffer(p.content())));
        }
        SharedSection.put(s, i, n);
        level.setSectionDirtyWithNeighbors(p.x(), p.y(), p.z());
    }

    static Map<Long, Integer> picture() {
        Map<Long, Integer> m = new HashMap<>();
        for (LevelChunk c : COLUMNS) Rock.picture(m, c.getSections(), c, c.getSectionIndexFromSectionY(-1));
        return m;
    }

    static Set<Long> columns() {
        Set<Long> l = new HashSet<>();
        for (LevelChunk c : COLUMNS) l.add(c.getPos().pack());
        return l;
    }

    private RockClient() {
    }
}
