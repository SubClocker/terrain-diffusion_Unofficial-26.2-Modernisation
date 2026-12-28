package com.github.xandergos.terraindiffusionmc.world;

import java.io.IOException;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.instruction.*;
import java.lang.constant.ConstantDescs;
import java.lang.constant.ClassDesc;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Finds where a place in the world becomes a 32-bit float. Such a number tells only every second block apart 19.9 million blocks
 * out, and every half block at 5 million. The compiled classes are followed: a coordinate comes from the game (a block's place, the
 * camera, a chunk), runs through sums, products, calls, fields and lambdas, and is reported where it turns into a float, also where
 * the source shows no cast (an int handed to a float parameter). The difference of two coordinates of the same axis is a near
 * distance and no longer counts, nor does what is taken modulo a small number.
 *
 * <p>The build fails when a method has more such places than {@code coordinate_floats.txt} grants it. Remedies, in this order:
 * count from an origin near by (whole blocks, taken away before the cast); multiply and divide in double and round last;
 * {@code ExactPlaces.of} and {@code FastNoiseLite.at} where the land of worlds of scale 1 to 8 has to stay as it is. Harmless, and
 * to be granted with a reason, are waves of 200 metres and more, and numbers of tiles or grid cells.
 *
 * <p>Arguments: the class folders, the list, the source folders; {@code -Dlist=true} prints the findings in the list's own form.
 */
public final class CoordinateFloatCheck {
    static final String OWN = "com/github/xandergos/";
    static final int X = 1, Z = 2;
    static final boolean FOLLOW = Boolean.getBoolean("follow");

    // --- values ------------------------------------------------------------------------------------------

    /** src: axes it holds of itself; deps: the method's parameters it comes from; cell: blocks between two values; c: a constant. */
    record V(int src, long deps, double cell, double c, int cat, Set<String> syms) {
        static final V ONE = new V(0, 0, 1, Double.NaN, 1, Set.of()), TWO = new V(0, 0, 1, Double.NaN, 2, Set.of());

        static final Set<String> MANY = Set.of("*");

        static V of(int cat) { return cat == 2 ? TWO : ONE; }

        static V konst(double c, int cat) { return new V(0, 0, 1, c, cat, Set.of()); }

        static V world(int axes, double cell, int cat) { return new V(axes, 0, cell, Double.NaN, cat, Set.of()); }

        boolean plain() { return src == 0 && deps == 0 && syms.isEmpty(); }

        V cat(int k) { return k == cat ? this : new V(src, deps, cell, c, k, syms); }

        V join(V o) {
            if (equals(o)) return this;
            Set<String> s = syms;
            if (s == MANY || o.syms == MANY) s = MANY;
            else if (!o.syms.equals(s)) {
                s = new HashSet<>(syms);
                s.addAll(o.syms);
                if (s.size() > 6) s = MANY;
            }
            boolean a = src != 0 || deps != 0, b = o.src != 0 || o.deps != 0;
            return new V(src | o.src, deps | o.deps, a && b ? Math.min(cell, o.cell) : a ? cell : o.cell, c == o.c ? c : Double.NaN, cat, s);
        }
    }

    static final class M {
        final String owner, name, desc;
        final boolean fixed;
        final MethodModel model;
        final int[] axes;          // what callers hand over, per parameter (this = 0 unless static)
        final double[] cells;
        final int[] written;       // what the method writes into arrays it is given
        final TypeKind[] kinds;
        String[] names;
        V ret;
        boolean called;
        Object[] code;
        Map<Label, Integer> at;
        java.util.BitSet meets;

        M(ClassModel c, MethodModel m) {
            owner = c.thisClass().asInternalName();
            name = m.methodName().stringValue();
            desc = m.methodType().stringValue();
            model = m;
            fixed = m.flags().has(java.lang.reflect.AccessFlag.STATIC);
            MethodTypeDesc t = m.methodTypeSymbol();
            int n = t.parameterCount() + (fixed ? 0 : 1);
            axes = new int[n];
            cells = new double[n];
            Arrays.fill(cells, 1e9);
            written = new int[n];
            kinds = new TypeKind[n];
            if (!fixed) kinds[0] = TypeKind.REFERENCE;
            for (int i = 0; i < t.parameterCount(); i++) kinds[i + (fixed ? 0 : 1)] = TypeKind.from(t.parameterType(i));
        }

        String key() { return owner + "." + name + desc; }
    }

    /** One finding. */
    record Hit(String file, int line, String method, int axes, double cell) { }

    // --- the program ---------------------------------------------------------------------------------------

    final Map<String, ClassModel> classes = new HashMap<>();
    final Map<String, M> methods = new HashMap<>();
    final Map<String, List<String>> below = new HashMap<>();
    final Map<String, List<M>> lambdas = new HashMap<>();
    final Map<String, Integer> fields = new HashMap<>();
    final Map<String, Double> fieldCells = new HashMap<>();
    final Map<String, Integer> allocs = new HashMap<>();
    // (sets of methods keep the order they were filled in: by the methods' own numbers it changed from run to run, and so did now and then a finding)
    final Map<String, Set<M>> readers = new HashMap<>(), callers = new HashMap<>();
    final ArrayDeque<M> todo = new ArrayDeque<>();
    final Set<M> waiting = new HashSet<>();
    final Map<String, Map<String, Hit>> hits = new TreeMap<>();
    boolean report;

    static final java.util.regex.Pattern NAMED = java.util.regex.Pattern.compile(
            "(?:[bwmpvck]?[xz]|(?:block|world|real|chunk|min|max|start|from|to|base|centre|center|origin|cam|eye|player|abs|metre|meter|tile)[XZ]\\d?|[xz](?:0|1|Block|World|m|M|b|w|Real)|w[mx]?[xz]|[xz][01]?)");
    static final java.util.regex.Pattern PLACE = java.util.regex.Pattern.compile("(?i).*(pos|position|camera|eye|origin|centre|center|place|at)$");

    void load(Path root) throws IOException {
        if (!Files.isDirectory(root)) throw new IOException("no classes in " + root);
        List<Path> all;
        try (var s = Files.walk(root)) {
            all = s.filter(p -> p.toString().endsWith(".class")).sorted().toList();
        }
        for (Path p : all) {
            ClassModel c = ClassFile.of().parse(p);
            String n = c.thisClass().asInternalName();
            // (the explorer draws maps of whole regions; the noise itself is what the coordinates are handed to)
            if (!n.startsWith(OWN) || n.endsWith("pipeline/FastNoiseLite") || n.contains("/explorer/")) continue;
            classes.put(n, c);
            for (MethodModel m : c.methods()) methods.put(n + "." + m.methodName().stringValue() + m.methodType().stringValue(), new M(c, m));
            c.superclass().ifPresent(s -> below.computeIfAbsent(s.asInternalName(), k -> new ArrayList<>()).add(n));
            for (ClassEntry i : c.interfaces()) below.computeIfAbsent(i.asInternalName(), k -> new ArrayList<>()).add(n);
        }
    }

    /** What was taken away at each difference in the pass before, so that a place that is only found out later does not linger. */
    private Map<String, Integer> taken = new HashMap<>(), before = Map.of();

    void run() {
        for (M m : methods.values()) prepare(m);
        for (int pass = 0; pass < 3; pass++) {
            before = taken;
            taken = new HashMap<>();
            fields.clear();
            fieldCells.clear();
            allocs.clear();
            for (M m : methods.values()) {
                Arrays.fill(m.axes, 0);
                Arrays.fill(m.cells, 1e9);
                Arrays.fill(m.written, 0);
                m.ret = null;
            }
            pass();
            if (taken.equals(before)) break;
        }
        report = true;
        for (M m : methods.values()) if (m.code != null) flow(m);
    }

    private void pass() {
        for (M m : methods.values()) push(m);
        settle();
        // what nobody of ours calls is called by the game: its parameters go by their names
        for (M m : methods.values()) {
            if (m.called || m.names == null) continue;
            for (int i = m.fixed ? 0 : 1; i < m.axes.length; i++) {
                String n = m.names[i];
                if (n == null) continue;
                TypeKind k = m.kinds[i];
                int axes = 0;
                if ((k == TypeKind.INT || k == TypeKind.DOUBLE || k == TypeKind.LONG) && NAMED.matcher(n).matches()) axes = n.toLowerCase().contains("x") ? X : Z;
                if (k == TypeKind.REFERENCE && PLACE.matcher(n).matches() && m.model.methodTypeSymbol().parameterType(i - (m.fixed ? 0 : 1)).displayName().equals("Vec3")) axes = X | Z;
                if (axes != 0) give(m, i, axes, n.toLowerCase().contains("chunk") || n.startsWith("c") && !n.startsWith("ce") && !n.startsWith("ca") ? 16 : 1);
            }
        }
        settle();
    }

    void settle() {
        long steps = 0;
        while (!todo.isEmpty()) {
            M m = todo.poll();
            waiting.remove(m);
            flow(m);
            if (++steps > 2_000_000) throw new IllegalStateException("does not settle");
        }
    }

    void push(M m) {
        if (m.code != null && waiting.add(m)) todo.add(m);
    }

    void prepare(M m) {
        CodeModel cm = m.model.code().orElse(null);
        if (cm == null) return;
        List<Object> list = new ArrayList<>();
        m.at = new IdentityHashMap<>();
        m.names = new String[m.axes.length];
        int[] slot = new int[m.axes.length];
        for (int i = 0, s = 0; i < slot.length; s += m.kinds[i].slotSize(), i++) slot[i] = s;
        for (CodeElement e : cm.elementList()) {
            if (e instanceof LabelTarget t) m.at.put(t.label(), list.size());
            else if (e instanceof LineNumber || e instanceof Instruction) list.add(e);
            else if (e instanceof LocalVariable v) for (int i = 0; i < slot.length; i++) if (slot[i] == v.slot() && m.names[i] == null) m.names[i] = v.name().stringValue();
        }
        m.code = list.toArray();
        m.meets = new java.util.BitSet();
        for (Object e : list) {
            if (e instanceof BranchInstruction b) m.meets.set(m.at.get(b.target()));
            if (e instanceof TableSwitchInstruction t) { m.meets.set(m.at.get(t.defaultTarget())); for (SwitchCase c : t.cases()) m.meets.set(m.at.get(c.target())); }
            if (e instanceof LookupSwitchInstruction t) { m.meets.set(m.at.get(t.defaultTarget())); for (SwitchCase c : t.cases()) m.meets.set(m.at.get(c.target())); }
        }
        for (ExceptionCatch x : cm.exceptionHandlers()) m.meets.set(m.at.get(x.handler()));
        for (ExceptionCatch x : cm.exceptionHandlers()) handlers.computeIfAbsent(m, k -> new ArrayList<>()).add(x);
    }

    final Map<String, Set<M>> users = new HashMap<>();
    final Map<M, List<ExceptionCatch>> handlers = new HashMap<>();

    void give(M m, int i, int axes, double cell) {
        if ((m.axes[i] | axes) == m.axes[i] && (axes == 0 || m.cells[i] <= cell)) return;
        m.axes[i] |= axes;
        if (axes != 0) m.cells[i] = Math.min(m.cells[i], cell);
        push(m);
    }

    // --- one method ------------------------------------------------------------------------------------------

    M now;
    int line, here;

    int axes(V v) {
        int a = v.src;
        for (long d = v.deps; d != 0; d &= d - 1) a |= now.axes[Long.numberOfTrailingZeros(d)];
        for (String s : v.syms) a |= allocs.getOrDefault(s, 0);
        return a;
    }

    double cell(V v) {
        double c = v.src != 0 || !v.syms.isEmpty() ? v.cell : 1e9;
        for (long d = v.deps; d != 0; d &= d - 1) {
            int i = Long.numberOfTrailingZeros(d);
            if (now.axes[i] != 0) c = Math.min(c, now.cells[i] * v.cell);
        }
        return c == 1e9 ? 1 : c;
    }

    static final class State {
        final V[] locals;
        final V[] stack;
        int top;

        State(int l, int s) {
            locals = new V[l];
            stack = new V[s];
        }

        State(State o) {
            locals = o.locals.clone();
            stack = o.stack.clone();
            top = o.top;
        }

        void push(V v) { stack[top++] = v; }

        V pop() { return stack[--top]; }

        boolean join(State o) {
            boolean more = false;
            for (int i = 0; i < locals.length; i++) {
                V a = locals[i], b = o.locals[i];
                if (a == null && b != null) { locals[i] = b; more = true; continue; }
                if (b == null || a.equals(b)) continue;
                V j = a.join(b);
                if (!j.equals(a)) { locals[i] = j; more = true; }
            }
            for (int i = 0; i < Math.min(top, o.top); i++) {
                V j = stack[i].join(o.stack[i]);
                if (!j.equals(stack[i])) { stack[i] = j; more = true; }
            }
            return more;
        }
    }

    void flow(M m) {
        now = m;
        CodeModel cm = m.model.code().get();
        var ca = m.model.findAttribute(Attributes.code()).get();
        State s = new State(ca.maxLocals() + 2, ca.maxStack() + 8);
        for (int i = 0, slot = 0; i < m.axes.length; slot += m.kinds[i].slotSize(), i++) {
            s.locals[slot] = new V(0, 1L << Math.min(i, 63), 1, Double.NaN, m.kinds[i].slotSize(), Set.of());
        }
        if (!m.fixed) s.locals[0] = V.ONE;
        State[] in = new State[m.code.length + 1];
        in[0] = s;
        java.util.BitSet work = new java.util.BitSet();
        work.set(0);
        int rounds = 0;
        int[] lines = new int[m.code.length];
        for (int i = 0, l = 0; i < lines.length; i++) lines[i] = l = m.code[i] instanceof LineNumber n ? n.line() : l;
        List<int[]> covers = new ArrayList<>();
        for (ExceptionCatch x : handlers.getOrDefault(m, List.of())) covers.add(new int[]{m.at.get(x.tryStart()), m.at.get(x.tryEnd()), m.at.get(x.handler())});
        while (!work.isEmpty()) {
            int pc = work.nextSetBit(0);
            work.clear(pc);
            if (++rounds > 200_000) throw new IllegalStateException("does not settle: " + m.key());
            State st = new State(in[pc]);
            boolean begin = true;
            while (true) {
                if (pc >= m.code.length) break;
                if (begin || m.code[pc] instanceof StoreInstruction || m.code[pc] instanceof LineNumber) for (int[] c : covers) {
                    if (pc < c[0] || pc >= c[1]) continue;
                    State h = new State(st);
                    h.top = 0;
                    h.push(V.ONE);
                    go(in, c[2], h, work);
                }
                line = lines[pc];
                Object e = m.code[pc];
                boolean on = true;
                if (e instanceof BranchInstruction b) {
                    int n = switch (b.opcode()) {
                        case GOTO, GOTO_W -> 0;
                        case IF_ACMPEQ, IF_ACMPNE, IF_ICMPEQ, IF_ICMPNE, IF_ICMPLT, IF_ICMPGE, IF_ICMPGT, IF_ICMPLE -> 2;
                        default -> 1;
                    };
                    for (int i = 0; i < n; i++) st.pop();
                    go(in, m.at.get(b.target()), st, work);
                    on = n != 0;
                } else if (e instanceof TableSwitchInstruction t) {
                    st.pop();
                    go(in, m.at.get(t.defaultTarget()), st, work);
                    for (SwitchCase c : t.cases()) go(in, m.at.get(c.target()), st, work);
                    on = false;
                } else if (e instanceof LookupSwitchInstruction t) {
                    st.pop();
                    go(in, m.at.get(t.defaultTarget()), st, work);
                    for (SwitchCase c : t.cases()) go(in, m.at.get(c.target()), st, work);
                    on = false;
                } else if (e instanceof ReturnInstruction r) {
                    if (r.typeKind() != TypeKind.VOID) {
                        V v = st.pop();
                        V old = m.ret;
                        m.ret = old == null ? v : old.join(v);
                        if (!m.ret.equals(old)) for (M c : callers.getOrDefault(m.key(), Set.of())) push(c);
                    }
                    on = false;
                } else if (e instanceof ThrowInstruction) {
                    on = false;
                } else if (e instanceof Instruction i) {
                    step(st, i, pc);
                }
                if (!on) break;
                begin = false;
                pc++;
                // (states are kept only where ways meet)
                if (pc < m.code.length && m.meets.get(pc)) {
                    if (in[pc] == null) in[pc] = new State(st);
                    else {
                        if (!in[pc].join(st)) break;
                        st = new State(in[pc]);
                    }
                }
            }
        }
    }

    static void go(State[] in, int to, State s, java.util.BitSet work) {
        if (in[to] == null) {
            in[to] = new State(s);
            work.set(to);
        } else if (in[to].join(s)) work.set(to);
    }

    // --- instructions -------------------------------------------------------------------------------------------

    V times(V a, V b, int cat, boolean whole) {
        if (a.plain() && b.plain()) return Double.isNaN(a.c) || Double.isNaN(b.c) ? V.of(cat) : V.konst(a.c * b.c, cat);
        // (a whole number times a large odd one is the beginning of a hash)
        if (whole && (Math.abs(a.c) > 40000 || Math.abs(b.c) > 40000)) return V.of(cat);
        return new V(a.src | b.src, a.deps | b.deps, a.plain() ? b.cell : b.plain() ? a.cell : Math.min(a.cell, b.cell), Double.NaN, cat, Set.of());
    }

    V less(V a, V b, int cat) {
        int p = axes(a), q = axes(b);
        String at = now.key() + here;
        if (q != 0) taken.merge(at, q, (u, v) -> u | v);
        q |= before.getOrDefault(at, 0);
        if (p != 0 && q != 0 && (p & q) != 0 && (p == q || p == 3 || q == 3)) return V.of(cat);
        // (a parameter minus a parameter may be a distance with one caller and a place with the next: it goes by all of them)
        return plus(a, b, cat);
    }

    V plus(V a, V b, int cat) {
        if (a.plain() && b.plain()) return V.of(cat);
        double cell = a.plain() ? Double.isNaN(a.c) ? 1 : b.cell : b.plain() ? Double.isNaN(b.c) ? 1 : a.cell : Math.min(a.cell, b.cell);
        return new V(a.src | b.src, a.deps | b.deps, cell, Double.NaN, cat, Set.of());
    }

    V part(V a, double by, int cat, boolean whole) {
        if (a.plain()) return V.of(cat);
        return new V(a.src, a.deps, whole && !Double.isNaN(by) ? a.cell * Math.abs(by) : a.cell, Double.NaN, cat, Set.of());
    }

    void step(State s, Instruction i, int pc) {
        here = pc;
        switch (i) {
            case LoadInstruction l -> {
                V v = s.locals[l.slot()];
                s.push(v == null ? V.of(l.typeKind().slotSize()) : v.cat(l.typeKind().slotSize()));
            }
            case StoreInstruction t -> s.locals[t.slot()] = s.pop();
            case IncrementInstruction n -> {
                V v = s.locals[n.slot()];
                if (v != null && !Double.isNaN(v.c)) s.locals[n.slot()] = V.of(1);
            }
            case ConstantInstruction c -> {
                Object o = c.constantValue();
                if (o instanceof Number n) s.push(V.konst(n.doubleValue(), o instanceof Long || o instanceof Double ? 2 : 1));
                else s.push(V.of(c.typeKind().slotSize()));
            }
            case OperatorInstruction o -> operator(s, o.opcode());
            case ConvertInstruction c -> {
                V v = s.pop();
                int cat = c.toType().slotSize();
                if (c.toType() == TypeKind.FLOAT) found(v, c.fromType().toString().toLowerCase(), s, pc);
                // (what comes of a coordinate that has become a float need not be told again)
                s.push(c.toType() == TypeKind.FLOAT && !FOLLOW ? V.of(cat) : v.cat(cat));
            }
            case ArrayLoadInstruction a -> {
                s.pop();
                V r = s.pop();
                int cat = a.typeKind().slotSize();
                s.push(new V(r.src, r.deps, r.cell, Double.NaN, cat, r.syms));
            }
            case ArrayStoreInstruction a -> {
                V v = s.pop();
                s.pop();
                V r = s.pop();
                int x = axes(v);
                if (x != 0) wrote(r, x);
            }
            case FieldInstruction f -> field(s, f);
            case InvokeInstruction c -> invoke(s, c);
            case InvokeDynamicInstruction d -> dynamic(s, d);
            case NewObjectInstruction n -> s.push(V.ONE);
            case NewPrimitiveArrayInstruction n -> { s.pop(); s.push(new V(0, 0, 1, Double.NaN, 1, Set.of("A " + now.key() + "@" + pc))); }
            case NewReferenceArrayInstruction n -> { s.pop(); s.push(new V(0, 0, 1, Double.NaN, 1, Set.of("A " + now.key() + "@" + pc))); }
            case NewMultiArrayInstruction n -> {
                for (int k = 0; k < n.dimensions(); k++) s.pop();
                s.push(new V(0, 0, 1, Double.NaN, 1, Set.of("A " + now.key() + "@" + pc)));
            }
            case TypeCheckInstruction t -> { if (t.opcode() == Opcode.INSTANCEOF) { s.pop(); s.push(V.ONE); } }
            case MonitorInstruction m -> s.pop();
            case NopInstruction n -> { }
            case StackInstruction k -> stack(s, k.opcode());
            default -> throw new IllegalStateException("instruction " + i);
        }
    }

    void stack(State s, Opcode o) {
        V a = s.pop();
        switch (o) {
            case POP -> { }
            case POP2 -> { if (a.cat == 1) s.pop(); }
            case DUP -> { s.push(a); s.push(a); }
            case DUP_X1 -> { V b = s.pop(); s.push(a); s.push(b); s.push(a); }
            case DUP_X2 -> {
                V b = s.pop();
                if (b.cat == 2) { s.push(a); s.push(b); s.push(a); }
                else { V c = s.pop(); s.push(a); s.push(c); s.push(b); s.push(a); }
            }
            case DUP2 -> {
                if (a.cat == 2) { s.push(a); s.push(a); }
                else { V b = s.pop(); s.push(b); s.push(a); s.push(b); s.push(a); }
            }
            case DUP2_X1 -> {
                V b = s.pop();
                if (a.cat == 2) { s.push(a); s.push(b); s.push(a); }
                else { V c = s.pop(); s.push(b); s.push(a); s.push(c); s.push(b); s.push(a); }
            }
            case DUP2_X2 -> {
                V b = s.pop();
                if (a.cat == 2 && b.cat == 2) { s.push(a); s.push(b); s.push(a); }
                else if (a.cat == 2) { V c = s.pop(); s.push(a); s.push(c); s.push(b); s.push(a); }
                else {
                    V c = s.pop();
                    if (c.cat == 2) { s.push(b); s.push(a); s.push(c); s.push(b); s.push(a); }
                    else { V d = s.pop(); s.push(b); s.push(a); s.push(d); s.push(c); s.push(b); s.push(a); }
                }
            }
            case SWAP -> { V b = s.pop(); s.push(a); s.push(b); }
            default -> throw new IllegalStateException(o.toString());
        }
    }

    void operator(State s, Opcode o) {
        String n = o.name();
        if (n.endsWith("NEG")) { V a = s.pop(); s.push(Double.isNaN(a.c) ? a : V.konst(-a.c, a.cat)); return; }
        if (o == Opcode.ARRAYLENGTH) { s.pop(); s.push(V.ONE); return; }
        V b = s.pop(), a = s.pop();
        if (n.contains("CMP")) { s.push(V.ONE); return; }
        int cat = a.cat;
        boolean whole = n.charAt(0) == 'I' || n.charAt(0) == 'L';
        String k = n.substring(1);
        s.push(switch (k) {
            case "ADD" -> plus(a, b, cat);
            case "SUB" -> less(a, b, cat);
            case "MUL" -> times(a, b, cat, whole);
            case "DIV" -> axes(a) == 0 && a.plain() ? V.of(cat) : part(a, b.c, cat, whole);
            case "REM" -> modulo(a, b, cat);
            case "SHL" -> part(a, Double.NaN, cat, false);
            case "SHR" -> part(a, Math.pow(2, b.c), cat, true);
            case "USHR", "XOR" -> V.of(cat);
            case "AND" -> {
                V v = a.plain() ? b : a, mask = a.plain() ? a : b;
                yield Double.isNaN(mask.c) || mask.c >= 0 && mask.c < 0xffffff ? V.of(cat) : mask.c < 0 ? part(v, -mask.c, cat, true) : v.cat(cat);
            }
            case "OR" -> plus(a, b, cat);
            default -> throw new IllegalStateException(n);
        });
    }

    /** Modulo a small number nothing is left of the place; modulo the planet's girth all of it is. */
    V modulo(V a, V b, int cat) {
        return !Double.isNaN(b.c) && Math.abs(b.c) < 200_000 ? V.of(cat) : part(a, Double.NaN, cat, false);
    }

    void wrote(V array, int axes) {
        for (String y : array.syms) {
            int was = allocs.getOrDefault(y, 0);
            if ((was | axes) == was) continue;
            allocs.put(y, was | axes);
            for (M r : readers.getOrDefault(y, Set.of())) push(r);
            push(now);
        }
        for (long d = array.deps; d != 0; d &= d - 1) {
            int i = Long.numberOfTrailingZeros(d);
            if ((now.written[i] | axes) == now.written[i]) continue;
            now.written[i] |= axes;
            for (M c : callers.getOrDefault(now.key(), Set.of())) push(c);
        }
    }

    void field(State s, FieldInstruction f) {
        String owner = f.owner().asInternalName(), name = f.name().stringValue(), key = "F " + owner + "." + name;
        int cat = TypeKind.from(f.typeSymbol()).slotSize();
        switch (f.opcode()) {
            case GETSTATIC, GETFIELD -> {
                V o = f.opcode() == Opcode.GETFIELD ? s.pop() : V.ONE;
                if (!owner.startsWith(OWN)) { s.push(gameField(owner, name, o, cat)); return; }
                readers.computeIfAbsent(key, k -> new LinkedHashSet<>()).add(now);
                boolean ref = TypeKind.from(f.typeSymbol()) == TypeKind.REFERENCE;
                s.push(new V(fields.getOrDefault(key, 0), 0, fieldCells.getOrDefault(key, 1.0), Double.NaN, cat, ref ? Set.of(key) : Set.of()));
            }
            default -> {
                V v = s.pop();
                if (f.opcode() == Opcode.PUTFIELD) s.pop();
                int a = axes(v), was = fields.getOrDefault(key, 0);
                if (a != 0 && owner.startsWith(OWN)) {
                    double c = cell(v), old = fieldCells.getOrDefault(key, 1e9);
                    if ((was | a) != was || c < old) {
                        fields.put(key, was | a);
                        fieldCells.put(key, Math.min(c, old));
                        for (M r : readers.getOrDefault(key, Set.of())) push(r);
                    }
                }
            }
        }
    }

    static V gameField(String owner, String name, V o, int cat) {
        if (owner.endsWith("/Vec3")) return name.equals("x") && o.src != 0 ? V.world(X, 1, cat) : name.equals("z") && o.src != 0 ? V.world(Z, 1, cat) : new V(0, name.equals("y") ? 0 : o.deps, 1, Double.NaN, cat, Set.of());
        if (owner.endsWith("/AABB")) return name.endsWith("X") ? V.world(X, 1, cat) : name.endsWith("Z") ? V.world(Z, 1, cat) : V.of(cat);
        if (owner.contains("world/entity") || owner.contains("client/player")) {
            if (name.equals("xo") || name.equals("xOld")) return V.world(X, 1, cat);
            if (name.equals("zo") || name.equals("zOld")) return V.world(Z, 1, cat);
        }
        if (owner.contains("client/particle") && (name.equals("x") || name.equals("xo"))) return V.world(X, 1, cat);
        if (owner.contains("client/particle") && (name.equals("z") || name.equals("zo"))) return V.world(Z, 1, cat);
        if (owner.endsWith("/ChunkPos")) return name.equals("x") ? V.world(X, 16, cat) : name.equals("z") ? V.world(Z, 16, cat) : V.of(cat);
        if (cat == 1 && (name.toLowerCase().contains("campos") || name.toLowerCase().contains("cameraposition"))) return V.world(X | Z, 1, 1);
        return V.of(cat);
    }

    void invoke(State s, InvokeInstruction c) {
        MethodTypeDesc t = c.typeSymbol();
        boolean st = c.opcode() == Opcode.INVOKESTATIC;
        V[] a = new V[t.parameterCount() + (st ? 0 : 1)];
        for (int i = a.length - 1; i >= 0; i--) a[i] = s.pop();
        String owner = c.owner().asInternalName(), name = c.name().stringValue(), desc = c.type().stringValue();
        TypeKind rk = TypeKind.from(t.returnType());
        V r = null;
        List<M> to = targets(owner, name, desc, c.opcode() == Opcode.INVOKEVIRTUAL || c.opcode() == Opcode.INVOKEINTERFACE);
        List<M> lam = lambdas.get(owner + "." + name);
        users.computeIfAbsent(owner + "." + name, k -> new LinkedHashSet<>()).add(now);
        if (lam != null) {
            for (M l : lam) {
                // (the parameters of the lambda itself come last)
                int shift = l.axes.length - t.parameterCount();
                if (shift < 0) continue;
                V[] b = new V[l.axes.length];
                Arrays.fill(b, 0, shift, V.ONE);
                System.arraycopy(a, st ? 0 : 1, b, shift, t.parameterCount());
                V v = call(l, b, rk.slotSize());
                if (rk != TypeKind.VOID) r = r == null ? v : r.join(v);
            }
        }
        if (!to.isEmpty()) {
            for (M m : to) {
                V v = call(m, a, rk.slotSize());
                if (rk != TypeKind.VOID) r = r == null ? v : r.join(v);
            }
        } else if (rk != TypeKind.VOID && !owner.startsWith(OWN)) {
            V v = game(owner, name, a, st, rk, c);
            r = r == null ? v : r.join(v);
        }
        if (rk != TypeKind.VOID) s.push((r == null ? V.of(rk.slotSize()) : r).cat(rk.slotSize()));
    }

    List<M> targets(String owner, String name, String desc, boolean open) {
        List<M> out = new ArrayList<>(2);
        for (String o = owner; o != null; ) {
            M m = methods.get(o + "." + name + desc);
            if (m != null) { out.add(m); break; }
            ClassModel c = classes.get(o);
            o = c == null ? null : c.superclass().map(ClassEntry::asInternalName).orElse(null);
        }
        if (open && !name.equals("<init>") && (owner.startsWith(OWN) || below.containsKey(owner))) under(owner, name, desc, out, 0);
        return out;
    }

    private void under(String owner, String name, String desc, List<M> out, int deep) {
        if (deep > 8) return;
        for (String b : below.getOrDefault(owner, List.of())) {
            M m = methods.get(b + "." + name + desc);
            if (m != null && !out.contains(m)) out.add(m);
            under(b, name, desc, out, deep + 1);
        }
    }

    V call(M m, V[] a, int cat) {
        m.called = true;
        callers.computeIfAbsent(m.key(), k -> new LinkedHashSet<>()).add(now);
        for (int i = 0; i < a.length && i < m.axes.length; i++) {
            int x = axes(a[i]);
            if (x != 0) give(m, i, x, cell(a[i]));
            if (m.written[i] != 0) wrote(a[i], m.written[i]);
        }
        if (m.ret == null) return V.of(Math.max(1, cat));
        V r = m.ret;
        int src = r.src;
        long deps = 0;
        double cell = r.src != 0 ? r.cell : 1e9;
        for (String y : r.syms) src |= allocs.getOrDefault(y, 0);
        for (long d = r.deps; d != 0; d &= d - 1) {
            int i = Long.numberOfTrailingZeros(d);
            if (i >= a.length) continue;
            src |= a[i].src;
            deps |= a[i].deps;
            if (a[i].src != 0 || a[i].deps != 0) cell = Math.min(cell, a[i].cell * r.cell);
        }
        for (String y : r.syms) readers.computeIfAbsent(y, k -> new LinkedHashSet<>()).add(now);
        return new V(src, deps, cell == 1e9 ? 1 : cell, Double.NaN, Math.max(1, cat), r.syms);
    }

    static final Set<String> KEEP = Set.of("floor", "ceil", "round", "rint", "abs", "toIntExact", "lfloor", "ceilLong", "floorToInt", "nextUp", "nextDown", "intValue", "longValue", "doubleValue", "floatValue", "valueOf");

    V game(String owner, String name, V[] a, boolean st, TypeKind rk, InvokeInstruction c) {
        int cat = rk.slotSize();
        V me = a.length > 0 ? a[0] : V.ONE;
        if (owner.equals("java/lang/Math") || owner.equals("java/lang/StrictMath") || owner.endsWith("util/Mth") || owner.startsWith("java/lang/") && KEEP.contains(name)) {
            switch (name) {
                case "min", "max", "clamp", "fma" -> {
                    V r = a[0];
                    for (V v : a) r = r.join(v);
                    return new V(r.src, r.deps, r.cell, Double.NaN, cat, Set.of());
                }
                case "floorDiv" -> { return part(a[0], a[1].c, cat, true); }
                case "floorMod", "positiveModulo", "IEEEremainder" -> { return modulo(a[0], a[1], cat); }
                case "lerp" -> { return plus(a[1], a[2], cat); }
                case "addExact" -> { return plus(a[0], a[1], cat); }
                case "subtractExact" -> { return less(a[0], a[1], cat); }
                case "multiplyExact" -> { return times(a[0], a[1], cat, true); }
                default -> { return KEEP.contains(name) && a.length > 0 ? new V(a[0].src, a[0].deps, a[0].cell, Double.NaN, cat, Set.of()) : V.of(cat); }
            }
        }
        if (owner.endsWith("core/SectionPos") && st) {
            if (name.equals("blockToSectionCoord")) return part(a[0], 16, cat, true);
            if (name.equals("sectionToBlockCoord")) return a[0].cat(cat);
        }
        if (owner.endsWith("core/QuartPos") && st) return name.equals("fromBlock") ? part(a[0], 4, cat, true) : name.equals("toBlock") ? a[0].cat(cat) : V.of(cat);
        boolean num = rk == TypeKind.INT || rk == TypeKind.DOUBLE || rk == TypeKind.LONG || rk == TypeKind.FLOAT;
        if (num) {
            boolean blocks = owner.endsWith("BlockPos") || owner.endsWith("MutableBlockPos") || owner.endsWith("core/Vec3i") || owner.endsWith("FunctionContext") || owner.contains("world/entity") || owner.contains("client/player")
                    || owner.contains("server/level/Server") || owner.endsWith("SectionPos") || owner.endsWith("ChunkPos") || owner.endsWith("BlockHitResult");
            if (blocks) {
                double cell = owner.endsWith("ChunkPos") && (name.equals("x") || name.equals("z")) || owner.endsWith("SectionPos") && (name.equals("x") || name.equals("z") || name.equals("getX") || name.equals("getZ")) ? 16 : 1;
                switch (name) {
                    case "getX", "x", "blockX", "getMinBlockX", "getMaxBlockX", "getMiddleBlockX", "getBlockX", "minBlockX", "maxBlockX", "getRandomX" -> { return V.world(X, cell, cat); }
                    case "getZ", "z", "blockZ", "getMinBlockZ", "getMaxBlockZ", "getMiddleBlockZ", "getBlockZ", "minBlockZ", "maxBlockZ", "getRandomZ" -> { return V.world(Z, cell, cat); }
                    default -> { }
                }
            }
            if (owner.endsWith("/Vec3")) {
                if (me.src != 0 || me.deps != 0) {
                    if (name.equals("x")) return new V(me.src & X, me.deps, 1, Double.NaN, cat, Set.of());
                    if (name.equals("z")) return new V(me.src & Z, me.deps, 1, Double.NaN, cat, Set.of());
                }
                return V.of(cat);
            }
            return V.of(cat);
        }
        // things that hold a place
        String to = c.typeSymbol().returnType().displayName();
        if (to.equals("Vec3")) {
            switch (name) {
                case "position", "getEyePosition", "getPosition", "getCenter", "atCenterOf", "atBottomCenterOf", "atLowerCornerOf", "getLocation", "getBottomCenter", "oldPosition", "getRopeHoldPosition" -> { return V.world(X | Z, 1, 1); }
                case "add", "with", "relative", "lerp" -> {
                    V r = V.ONE;
                    for (V v : a) r = r.join(v);
                    return new V(r.src, r.deps, 1, Double.NaN, 1, Set.of());
                }
                case "subtract", "vectorTo" -> {
                    if (a.length > 1 && (a[1].src != 0 || a[1].deps != 0) || a.length > 2) return V.ONE;
                    return me;
                }
                default -> { return V.ONE; }
            }
        }
        return V.of(cat);
    }

    void dynamic(State s, InvokeDynamicInstruction d) {
        MethodTypeDesc t = d.typeSymbol();
        V[] a = new V[t.parameterCount()];
        for (int i = a.length - 1; i >= 0; i--) a[i] = s.pop();
        if (d.bootstrapMethod().owner().displayName().equals("LambdaMetafactory")) {
            for (Object o : d.bootstrapArgs()) {
                if (!(o instanceof DirectMethodHandleDesc h)) continue;
                String owner = h.owner().descriptorString();
                owner = owner.substring(1, owner.length() - 1);
                M m = methods.get(owner + "." + h.methodName() + h.lookupDescriptor());
                if (m == null) continue;
                m.called = true;
                String face = t.returnType().descriptorString();
                face = face.substring(1, face.length() - 1) + "." + d.name().stringValue();
                List<M> all = lambdas.computeIfAbsent(face, k -> new ArrayList<>());
                if (!all.contains(m)) {
                    all.add(m);
                    for (M x : users.getOrDefault(face, Set.of())) push(x);
                }
                for (int i = 0; i < a.length && i < m.axes.length; i++) {
                    int x = axes(a[i]);
                    if (x != 0) give(m, i, x, cell(a[i]));
                    if (m.written[i] != 0) wrote(a[i], m.written[i]);
                }
            }
        }
        s.push(V.of(TypeKind.from(t.returnType()).slotSize()));
    }

    // --- findings ------------------------------------------------------------------------------------------------

    void found(V v, String from, State s, int pc) {
        if (!report) return;
        int a = axes(v);
        if (a == 0) return;
        String f = now.owner.substring(OWN.length()).replace("terraindiffusionmc/", "").replaceAll("\\$.*", "") + ".java";
        String m = now.name.startsWith("lambda$") ? now.name.replaceAll("^lambda\\$|\\$\\d+$", "") : now.name;
        Hit h = new Hit(f, line, m, a, cell(v));
        hits.computeIfAbsent(f + " " + m, k -> new TreeMap<>()).putIfAbsent(String.format("%06d %s %05d", line, now.desc, pc), h);
    }

    /** What the list grants: file, method (* = all of the file, or of the folder that ends in /), how many, why. */
    record Leave(String file, String method, int most, String why) {
        boolean fits(Hit h) {
            return (file.endsWith("/") ? h.file.startsWith(file) : h.file.equals(file)) && (method.equals("*") || h.method.equals(method));
        }
    }

    static List<Leave> leaves(Path list) throws IOException {
        List<Leave> out = new ArrayList<>();
        for (String l : Files.readAllLines(list)) {
            if (l.isBlank() || l.startsWith("#")) continue;
            String[] p = l.split("\\s*\\|\\s*", 4);
            if (p.length < 4 || p[3].isBlank()) throw new IOException("line without a reason in " + list + ": " + l);
            out.add(new Leave(p[0].strip(), p[1], p[2].equals("*") ? Integer.MAX_VALUE : Integer.parseInt(p[2]), p[3]));
        }
        return out;
    }

    public static void main(String[] args) throws IOException {
        long t0 = System.nanoTime();
        CoordinateFloatCheck c = new CoordinateFloatCheck();
        for (String p : args[0].split(java.io.File.pathSeparator)) if (Files.isDirectory(Path.of(p))) c.load(Path.of(p));
        if (c.classes.isEmpty()) throw new IOException("no classes in " + args[0]);
        c.run();
        List<Leave> leaves = leaves(Path.of(args[1]));
        Path[] src = Arrays.stream(args.length > 2 ? args[2].split(java.io.File.pathSeparator) : new String[0]).map(Path::of).toArray(Path[]::new);
        boolean list = Boolean.getBoolean("list");
        int places = 0, wrong = 0;
        Set<Leave> used = new HashSet<>();
        for (Map<String, Hit> of : c.hits.values()) {
            Hit h = of.values().iterator().next();
            places += of.size();
            // (the nearest line of the list counts: the method's own before the file's, the file's before the folder's)
            Leave l = leaves.stream().filter(q -> q.fits(h)).min(java.util.Comparator.comparingInt((Leave q) -> q.method.equals("*") ? 1 : 0).thenComparingInt(q -> -q.file.length())).orElse(null);
            if (l != null) used.add(l);
            int most = l == null ? 0 : l.most;
            if (list) System.out.println(h.file + " | " + h.method + " | " + of.size() + " | " + (l == null ? "?" : l.why));
            if (of.size() <= most) continue;
            wrong++;
            if (list) continue;
            System.err.println(h.file + ", " + h.method + ": " + of.size() + " times a place in the world becomes a 32-bit float, " + (most == 0 ? "none is granted" : most + " granted"));
            of.values().stream().map(q -> "    line " + q.line + " (" + (q.axes == 3 ? "x, z" : q.axes == 1 ? "x" : "z") + (q.cell > 1 ? ", in steps of " + (long) q.cell : "") + ")  " + text(src, q)).distinct().forEach(System.err::println);
        }
        for (Leave l : leaves) if (!used.contains(l)) System.out.println("no longer needed in the list: " + l.file + " | " + l.method);
        System.out.printf("coordinates as floats: %d methods looked at, %d places in %d methods, %.1f s%n", c.methods.size(), places, c.hits.size(), (System.nanoTime() - t0) / 1e9);
        if (wrong == 0 || list) return;
        System.err.println("""
                A 32-bit float tells only every half block apart 5 million blocks from the middle and every second one at 20 million.
                Count from an origin near by, or reckon in double (ExactPlaces.of and FastNoiseLite.at keep the land of older worlds).
                If the cast does no harm, grant it with a reason in""" + " " + args[1]);
        System.exit(1);
    }

    static final Map<Path, List<String>> TEXT = new HashMap<>();

    static String text(Path[] src, Hit h) {
        for (Path r : src) {
            Path p = r.resolve(OWN + "terraindiffusionmc/" + h.file);
            if (!Files.exists(p)) continue;
            List<String> l = TEXT.computeIfAbsent(p, q -> {
                try {
                    return Files.readAllLines(q);
                } catch (IOException e) {
                    return List.of();
                }
            });
            return h.line > 0 && h.line <= l.size() ? l.get(h.line - 1).strip() : "";
        }
        return "";
    }
}
