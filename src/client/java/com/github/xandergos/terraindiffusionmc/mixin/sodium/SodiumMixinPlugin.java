package com.github.xandergos.terraindiffusionmc.mixin.sodium;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Applies the Sodium mixins only when Sodium is installed, and those about Iris's vertex data only with Iris too. */
public final class SodiumMixinPlugin implements IMixinConfigPlugin {
    private static final boolean SODIUM = FabricLoader.getInstance().isModLoaded("sodium");
    private static final boolean IRIS = FabricLoader.getInstance().isModLoaded("iris");

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return SODIUM && (IRIS || !mixinClassName.contains("Iris")) && (!mixinClassName.endsWith("SectionWindowMixin") || knowsItsSections(targetClassName));
    }

    /** The window of a tall world needs all of Sodium's places at once: with one missing, whole layers of the ground would stay undrawn. */
    private static boolean knowsItsSections(String target) {
        Set<String> needed = new HashSet<>(Set.of("onChunkAdded(II)V", "onChunkRemoved(II)V", "onSectionAdded(III)V", "onSectionRemoved(III)V",
                "prepareFrame(Lorg/joml/Vector3dc;)V", "renderDistance I", "level Lnet/minecraft/client/multiplayer/ClientLevel;"));
        try {
            ClassNode c = MixinService.getService().getBytecodeProvider().getClassNode(target, false);
            c.methods.forEach(m -> needed.remove(m.name + m.desc));
            c.fields.forEach(f -> needed.remove(f.name + " " + f.desc));
        } catch (Exception e) {
            return false;
        }
        return needed.isEmpty();
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
