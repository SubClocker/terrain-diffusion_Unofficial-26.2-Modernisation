package com.github.xandergos.terraindiffusionmc.mixin.section;

import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * Leaves the lock objects of the chunk sections alone where another mod sees to them: Lithium takes them out altogether,
 * and FerriteCore puts smaller ones in their place if it is told to (it is not by default).
 */
public final class SectionMixinPlugin implements IMixinConfigPlugin {
    private static final boolean LOCKS_TAKEN = FabricLoader.getInstance().isModLoaded("lithium") || ferriteCoreTakesThem();

    private static boolean ferriteCoreTakesThem() {
        if (!FabricLoader.getInstance().isModLoaded("ferritecore")) return false;
        try {
            Object option = Class.forName("malte0811.ferritecore.mixin.config.FerriteConfig").getField("THREADING_DETECTOR").get(null);
            return (boolean) option.getClass().getMethod("isEnabled").invoke(option);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            return true;   // a version that does it some other way: keep out of it
        }
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return !(LOCKS_TAKEN && mixinClassName.endsWith("PalettedContainerGuardMixin"));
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
