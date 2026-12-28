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
 *
 * <p>And every mouth keeps the form of delta it once got, by its number in {@code river_mouths.txt}, when there are later forms.
 */
public final class KeptMouthsSetCheck {
    private static final String ROOT = "com/github/xandergos/terraindiffusionmc/", LINE = "KeptMouths.things(SavedThings::in);";

    /** Mouths of an older world with every sort of answer in its file, and one not asked about yet. */
    private static void forms() throws Exception {
        Path world = Files.createTempDirectory("kept-mouths");
        try {
            Path file = world.resolve("river_mouths.txt");
            Files.writeString(file, "# River mouths\n18 5 new 1\n18 6 old 1 # part of it is made\n-3 -7 new 2\n18 8 new 1");
            KeptMouths.open(world, world.resolve("region"), 7L);
            int[] near = {0, 0, 64, 64};
            int[] is = {KeptMouths.form(7L, 18, 5, () -> near), KeptMouths.form(7L, 18, 6, () -> near), KeptMouths.form(7L, -3, -7, () -> near), KeptMouths.form(7L, 18, 8, () -> near),
                    KeptMouths.form(7L, 1, 1, () -> null), KeptMouths.form(8L, 18, 5, () -> near)};
            int[] wanted = {1, 0, 2, WorldDeltas.FORM, 0, 0};   // (the fourth line was cut off: its answer was never given)
            KeptMouths.open(world, world.resolve("region"), 7L);
            int again = KeptMouths.form(7L, 18, 8, () -> null);
            if (!java.util.Arrays.equals(is, wanted) || again != WorldDeltas.FORM)
                throw new IllegalStateException("the forms of the river mouths are " + java.util.Arrays.toString(is) + " and " + again + ", not " + java.util.Arrays.toString(wanted));
            System.out.println("river mouths keep the form of delta they got: " + java.util.Arrays.toString(is));
        } finally {
            KeptMouths.close();
            try (java.util.stream.Stream<Path> all = Files.walk(world)) {
                for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    public static void main(String[] args) throws Exception {
        forms();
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
