package cubicproof.cubes;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerFactory;

/** What stands in a column for every cube that is not loaded: one object for all of them. Reads as air, takes no blocks. */
public final class SleepingSection extends LevelChunkSection {
    private final PalettedContainerFactory factory;

    public SleepingSection(PalettedContainerFactory factory) {
        super(factory);
        this.factory = factory;
    }

    @Override
    public BlockState setBlockState(int x, int y, int z, BlockState state, boolean lock) {
        throw new IllegalStateException("a block set in a sleeping cube");
    }

    @Override
    public void read(FriendlyByteBuf buf) {
        new LevelChunkSection(factory).read(buf);
    }

    @Override
    public void readBiomes(FriendlyByteBuf buf) {
        new LevelChunkSection(factory).readBiomes(buf);
    }

    @Override
    public LevelChunkSection copy() {
        return this;
    }
}
