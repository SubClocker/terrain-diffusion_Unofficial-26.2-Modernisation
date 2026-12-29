package com.github.xandergos.terraindiffusionmc.world;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.DirectMethodHandleDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Finds what the client queues for its own thread when a world is left. While leaving, Minecraft throws the whole queue away
 * ({@code Minecraft.disconnect} drops all tasks), so a village mark or the snow of the last world would stay. The compiled classes are followed from
 * every listener of the disconnect event through the mod's own methods and lambdas. Remedy: {@code WorldLeft.then}.
 *
 * <p>Arguments: the class folders.
 */
public final class WorldLeftCheck {
    private static final String OWN = "com/github/xandergos/", EVENT = "net/fabricmc/fabric/api/client/networking/v1/ClientPlayConnectionEvents$Disconnect";
    private static final Set<String> CLIENT = Set.of("net/minecraft/client/Minecraft", "net/minecraft/util/thread/BlockableEventLoop", "net/minecraft/util/thread/ReentrantBlockableEventLoop");
    private static final Set<String> QUEUES = Set.of("execute", "submit", "submitAsync", "schedule", "executeIfPossible", "executeBlocking", "wrapRunnable");

    private final Map<String, ClassModel> classes = new TreeMap<>();
    private final Map<String, MethodModel> methods = new LinkedHashMap<>();

    public static void main(String[] args) throws IOException {
        WorldLeftCheck c = new WorldLeftCheck();
        for (String a : String.join(java.io.File.pathSeparator, args).split(java.io.File.pathSeparator)) c.read(Path.of(a));
        Map<String, String> listeners = new LinkedHashMap<>(), lost = new LinkedHashMap<>();
        for (var e : c.methods.entrySet()) {
            for (CodeElement x : code(e.getValue())) {
                if (x instanceof InvokeDynamicInstruction i && i.typeSymbol().returnType().descriptorString().equals("L" + EVENT + ";")) {
                    for (String m : handles(i)) {
                        listeners.put(m, e.getKey());
                        c.follow(m, lost);
                    }
                }
            }
        }
        for (ClassModel m : c.classes.values()) {
            if (m.interfaces().stream().noneMatch(i -> i.asInternalName().equals(EVENT))) continue;
            for (MethodModel q : m.methods()) if (q.methodName().equalsString("onPlayDisconnect")) {
                String k = key(m.thisClass().asInternalName(), q);
                listeners.put(k, k);
                c.follow(k, lost);
            }
        }
        System.out.printf("what happens when a world is left: %d listeners in %d classes, %d of them queue something for the client's thread%n", listeners.size(), c.classes.size(), lost.size());
        lost.forEach((m, way) -> System.out.println("  LOST: " + way));
        if (listeners.isEmpty()) System.out.println("  no listener found at all: this check no longer sees them");
        if (!lost.isEmpty()) System.out.println("  Minecraft drops that queue while the world is left. Hand it to WorldLeft.then instead.");
        System.exit(lost.isEmpty() && !listeners.isEmpty() ? 0 : 1);
    }

    private void read(Path folder) throws IOException {
        if (!Files.isDirectory(folder)) return;
        try (var files = Files.walk(folder)) {
            for (Path p : files.filter(f -> f.toString().endsWith(".class")).sorted().toList()) {
                String name = folder.relativize(p).toString().replace('\\', '/').replace(".class", "");
                if (!name.startsWith(OWN)) continue;
                ClassModel m = ClassFile.of().parse(p);
                classes.put(name, m);
                for (MethodModel q : m.methods()) methods.put(key(name, q), q);
            }
        }
    }

    /** From one listener on, through everything of ours that it calls or hands on, the shortest way first. */
    private void follow(String listener, Map<String, String> lost) {
        Map<String, String> way = new LinkedHashMap<>();
        ArrayDeque<String> open = new ArrayDeque<>(List.of(listener));
        way.put(listener, shown(listener));
        while (!open.isEmpty()) {
            String at = open.poll();
            MethodModel m = methods.get(at);
            if (m == null) continue;
            for (CodeElement x : code(m)) {
                List<String> next = List.of();
                if (x instanceof InvokeInstruction i) {
                    if (CLIENT.contains(i.owner().asInternalName()) && QUEUES.contains(i.name().stringValue())) {
                        lost.putIfAbsent(listener, way.get(at) + " -> " + i.owner().asInternalName().replaceAll(".*/", "") + "." + i.name().stringValue());
                        return;
                    }
                    next = List.of(i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue());
                } else if (x instanceof InvokeDynamicInstruction i) next = handles(i);
                for (String n : next) if (n.startsWith(OWN) && !way.containsKey(n)) {
                    way.put(n, way.get(at) + " -> " + shown(n));
                    open.add(n);
                }
            }
        }
    }

    private static List<String> handles(InvokeDynamicInstruction i) {
        return i.bootstrapArgs().stream().filter(DirectMethodHandleDesc.class::isInstance).map(DirectMethodHandleDesc.class::cast)
                .map(h -> h.owner().descriptorString().replaceAll("^L|;$", "") + "." + h.methodName() + h.lookupDescriptor()).toList();
    }

    private static List<CodeElement> code(MethodModel m) {
        return m.code().map(c -> c.elementList()).orElse(List.of());
    }

    private static String key(String owner, MethodModel m) {
        return owner + "." + m.methodName().stringValue() + m.methodType().stringValue();
    }

    private static String shown(String key) {
        return key.replaceAll("\\(.*", "").replaceAll(".*/", "");
    }
}
