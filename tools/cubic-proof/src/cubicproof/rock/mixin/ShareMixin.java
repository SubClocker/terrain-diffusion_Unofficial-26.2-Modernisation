package cubicproof.rock.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import cubicproof.rock.Share;
import net.minecraft.server.level.ServerChunkCache;
import org.spongepowered.asm.mixin.Mixin;

/** Only counts, in the feel test: when does the server get to its share of the making of columns? */
@Mixin(ServerChunkCache.class)
public class ShareMixin {
    @WrapMethod(method = "pollTask")
    private boolean cubicproof$count(Operation<Boolean> op) {
        long t = System.nanoTime();
        boolean something = op.call();
        Share.piece(System.nanoTime() - t, something);
        return something;
    }
}
