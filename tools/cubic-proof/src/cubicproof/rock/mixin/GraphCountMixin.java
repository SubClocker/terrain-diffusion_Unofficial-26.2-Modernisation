package cubicproof.rock.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import cubicproof.rock.GraphCount;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.renderer.SectionOcclusionGraph;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Counts only, changes nothing. */
@Mixin(SectionOcclusionGraph.class)
public class GraphCountMixin {
    @Shadow @Final private LongOpenHashSet emptySections;

    @Inject(method = "updateEmptySections", at = @At("HEAD"))
    private void td$most(LongOpenHashSet added, LongOpenHashSet removed, CallbackInfo ci) {
        GraphCount.most = Math.max(GraphCount.most, (long) emptySections.size() + added.size());
    }

    @WrapOperation(method = "scheduleFullUpdate", at = @At(value = "INVOKE", target = "Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;clone()Lit/unimi/dsi/fastutil/longs/LongOpenHashSet;", ordinal = 0))
    private LongOpenHashSet td$copy(LongOpenHashSet set, Operation<LongOpenHashSet> copy) {
        long t = System.nanoTime();
        LongOpenHashSet r = copy.call(set);
        GraphCount.copied(System.nanoTime() - t);
        return r;
    }
}
