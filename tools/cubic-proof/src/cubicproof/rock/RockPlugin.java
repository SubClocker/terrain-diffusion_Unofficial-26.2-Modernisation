package cubicproof.rock;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** The second proof's hooks, only with -Dtd.rock=true. */
public final class RockPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String target, String mixin) {
        if (mixin.endsWith("ServerPauseMixin") || mixin.endsWith("PathMixin") && !System.getProperty("td.run", "").equals("feel") || mixin.endsWith("HoldMixin")) return Boolean.getBoolean("td.pauses"); // (not by the class itself: it would load game classes before the mixins are ready)
        if (mixin.endsWith("ShareMixin")) return System.getProperty("td.run", "").equals("feel");
        return Boolean.getBoolean("td.rock") || (mixin.endsWith("GraphCountMixin") || mixin.endsWith("PathMixin")) && System.getProperty("td.run", "").equals("feel"); // that one only counts, in ordinary worlds too
    }

    @Override
    public void acceptTargets(Set<String> mine, Set<String> others) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {
    }

    @Override
    public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {
    }
}
