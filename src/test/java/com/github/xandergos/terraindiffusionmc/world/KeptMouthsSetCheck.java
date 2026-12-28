package com.github.xandergos.terraindiffusionmc.world;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * {@link KeptMouths} must be told, when the mod starts, how the lists of settlements, ports, lights, monasteries, castles and
 * roads are read ({@code village.SavedThings}). Without that line nothing breaks, but every river mouth of a world made before
 * the deltas would keep its form as soon as any list is there. Fails when the class that reads them is there and
 * {@code TerrainDiffusionMc.onInitialize} does not hand it over; looks into the class files, a moment. Argument: another
 * folder of classes.
 */
public final class KeptMouthsSetCheck {
    private static final String ROOT = "com/github/xandergos/terraindiffusionmc/", LINE = "KeptMouths.things(SavedThings::in);";

    public static void main(String[] args) throws Exception {
        Path dir = args.length > 0 ? Path.of(args[0]) : Path.of(KeptMouths.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        if (!Files.exists(dir.resolve(ROOT + "village/SavedThings.class"))) {
            System.out.println("village.SavedThings is not part of the mod: nothing to hand over");
            return;
        }
        ClassModel mod = ClassFile.of().parse(Files.readAllBytes(dir.resolve(ROOT + "TerrainDiffusionMc.class")));
        MethodModel start = mod.methods().stream().filter(m -> m.methodName().equalsString("onInitialize")).findFirst().orElseThrow();
        boolean handed = false;
        Object last = null;
        for (CodeElement e : start.code().orElseThrow()) {
            // the call that takes what was made just before it out of the method that reads the lists
            if (e instanceof InvokeDynamicInstruction i) last = i.bootstrapArgs().stream().anyMatch(b -> b instanceof DirectMethodHandleDesc h
                    && h.owner().descriptorString().equals("L" + ROOT + "village/SavedThings;") && h.methodName().equals("in")) ? i : null;
            else if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(ROOT + "world/KeptMouths") && i.name().equalsString("things"))
                handed = last != null;
            else if (e instanceof InvokeInstruction) last = null;
        }
        if (!handed) throw new IllegalStateException("TerrainDiffusionMc.onInitialize lacks the line " + LINE
                + " Without it the river mouths of worlds made before the deltas all stay as they were wherever a settlement is saved.");
        System.out.println("the river mouths of older worlds are told what is saved in them");
    }
}
