package org.fractalizer.engine;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

import org.fractalizer.engine.FloatFloatSource.*;

/**
 * A shader source reduced to what one scene uses: every uniform with a value becomes a
 * constant, the branches those constants close are cut, and only what {@code main} still
 * reaches is kept, under its own names.
 *
 * The driver does the same after {@link ShaderSwitches}, in its own memory. Here the result
 * is text to be read, copied and compiled elsewhere (ShadertoyExport). It is a program with
 * the same mathematics: arithmetic is never rearranged, only conditions are evaluated.
 *
 * Text in, text out: no OpenGL. The syntax tree is FloatFloatSource's.
 */
final class ShaderReducer {

    // The program: what a source holds at its top level.
    record Param(List<String> quals, String type, String name, Ex size) {
        boolean writes() { return quals.contains("out") || quals.contains("inout"); }
    }
    record Fn(String ret, String name, List<Param> params, List<St> body) {}
    record Struct(String name, List<Decl> fields) {}
    /** A global: {@code constant} when nothing writes it. {@code array} is its size, or null. */
    record Global(String type, String name, Ex array, boolean isArray, Ex init, boolean constant) {}

    final Map<String, Struct> structs = new LinkedHashMap<>();
    final Map<String, Global> globals = new LinkedHashMap<>();
    final Map<String, List<Fn>> functions = new LinkedHashMap<>();
    private final Set<String> structNames = new HashSet<>();
    private final Map<String, Object> uniforms;
    private final Set<String> live;
    private final Set<String> positive;

    /** What is known of the globals: a Boolean, a Long (int, uint), a Float, or a List of
     *  Floats for a vector. */
    private final Map<String, Object> known = new HashMap<>();
    /** After {@link #inline}: operations that do nothing go too. */
    private boolean inlined;
    /** The same of parameters every call gives one value, by function then by name. */
    private Map<Fn, Map<String, Object>> given = new IdentityHashMap<>();
    /** Functions whose call does something besides returning a value, and those that do it to
     *  more than their own out parameters. */
    private Set<String> impure = new HashSet<>(), reaching = new HashSet<>();

    /**
     * @param uniforms values by name (Integer, Float, float[], or an Ex for anything else); one
     *                 that is missing is zero
     * @param live     names the caller sets or reads itself (uniforms, inputs, outputs): they
     *                 stay variables
     * @param positive those among them known to be above zero
     */
    ShaderReducer(String source, Map<String, Object> uniforms, Set<String> live, Set<String> positive) {
        this.uniforms = uniforms;
        this.live = live;
        this.positive = positive;
        parse(preprocess(FloatFloatSource.lex(DeepSource.stripComments(source.replace("\r", "")))));
    }

    // =====================================================================================
    // Preprocessor
    // =====================================================================================

    private record Macro(List<String> params, List<Tok> body) {}

    private static List<Tok> preprocess(List<Tok> in) {
        Map<String, Macro> macros = new HashMap<>();
        List<Tok> out = new ArrayList<>();
        Deque<boolean[]> open = new ArrayDeque<>();     // {this part is kept, a part was kept already, the outside is kept}
        List<Tok> run = new ArrayList<>();
        for (Tok t : in) {
            if (t.k() != K.PP) {
                if (open.isEmpty() || open.peek()[0]) run.add(t);
                continue;
            }
            out.addAll(expand(run, macros, Set.of()));
            run.clear();
            String line = t.s().substring(1).replace("\\\n", " ").trim();
            String word = line.split("\\W", 2)[0], rest = line.substring(word.length()).trim();
            boolean here = open.isEmpty() || open.peek()[0];
            switch (word) {
                case "ifdef", "ifndef", "if" -> {
                    boolean yes = here && switch (word) {
                        case "ifdef" -> macros.containsKey(rest);
                        case "ifndef" -> !macros.containsKey(rest);
                        default -> condition(rest, macros);
                    };
                    open.push(new boolean[]{yes, yes, here});
                }
                case "elif" -> { boolean[] f = open.peek(); f[0] = f[2] && !f[1] && condition(rest, macros); f[1] |= f[0]; }
                case "else" -> { boolean[] f = open.peek(); f[0] = f[2] && !f[1]; f[1] = true; }
                case "endif" -> open.pop();
                case "define" -> { if (here) define(rest, macros); }
                case "undef" -> { if (here) macros.remove(rest); }
                default -> { }                            // version, extension, pragma: the caller's business
            }
        }
        out.addAll(expand(run, macros, Set.of()));
        return out;
    }

    private static void define(String text, Map<String, Macro> macros) {
        int e = 0;
        while (e < text.length() && (Character.isLetterOrDigit(text.charAt(e)) || text.charAt(e) == '_')) e++;
        String name = text.substring(0, e);
        List<String> params = null;
        if (e < text.length() && text.charAt(e) == '(') {
            int close = text.indexOf(')', e);
            params = new ArrayList<>();
            for (String p : text.substring(e + 1, close).split(",")) if (!p.isBlank()) params.add(p.trim());
            e = close + 1;
        }
        List<Tok> body = FloatFloatSource.lex(text.substring(e));
        macros.put(name, new Macro(params, body.subList(0, body.size() - 1)));
    }

    private static List<Tok> expand(List<Tok> in, Map<String, Macro> macros, Set<String> busy) {
        List<Tok> out = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) {
            Tok t = in.get(i);
            Macro m = t.k() == K.ID && !busy.contains(t.s()) ? macros.get(t.s()) : null;
            if (m == null || (m.params() != null && (i + 1 >= in.size() || !in.get(i + 1).is("(")))) { out.add(t); continue; }
            Set<String> inside = new HashSet<>(busy);
            inside.add(t.s());
            if (m.params() == null) { out.addAll(expand(m.body(), macros, inside)); continue; }
            List<List<Tok>> args = new ArrayList<>();
            args.add(new ArrayList<>());
            int depth = 1, j = i + 2;
            for (; j < in.size(); j++) {
                Tok a = in.get(j);
                if (a.is("(") || a.is("[")) depth++;
                if ((a.is(")") || a.is("]")) && --depth == 0) break;
                if (depth == 1 && a.is(",")) args.add(new ArrayList<>());
                else args.get(args.size() - 1).add(a);
            }
            List<Tok> body = new ArrayList<>();
            for (Tok b : m.body()) {
                int k = b.k() == K.ID ? m.params().indexOf(b.s()) : -1;
                if (k >= 0 && k < args.size()) body.addAll(expand(args.get(k), macros, busy)); else body.add(b);
            }
            out.addAll(expand(body, macros, inside));
            i = j;
        }
        return out;
    }

    private static boolean condition(String text, Map<String, Macro> macros) {
        List<Tok> in = FloatFloatSource.lex(text), out = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) {
            if (!in.get(i).is("defined")) { out.add(in.get(i)); continue; }
            boolean paren = in.get(i + 1).is("(");
            String name = in.get(i + (paren ? 2 : 1)).s();
            out.add(new Tok(K.NUM, macros.containsKey(name) ? "1" : "0"));
            i += paren ? 3 : 1;
        }
        return truth(evalCondition(parser(expand(out, macros, Set.of()), Set.of()).expr()));
    }

    /** In a directive a number is a truth value and an unknown name is zero. */
    private static Object evalCondition(Ex e) {
        if (e instanceof Bin b && (b.op().equals("&&") || b.op().equals("||"))) {
            boolean x = truth(evalCondition(b.a())), y = truth(evalCondition(b.b()));
            return b.op().equals("&&") ? x && y : x || y;
        }
        if (e instanceof Un u && u.op().equals("!")) return !truth(evalCondition(u.e()));
        if (e instanceof Bin b) return binary(b.op(), evalCondition(b.a()), evalCondition(b.b()));
        if (e instanceof Lit l) return literal(l.text());
        return 0L;
    }

    private static boolean truth(Object v) { return v instanceof Boolean b ? b : v instanceof Long l && l != 0; }

    // =====================================================================================
    // Top level
    // =====================================================================================

    private static Parser parser(List<Tok> t, Set<String> structs) {
        List<Tok> l = new ArrayList<>(t);
        if (l.isEmpty() || l.get(l.size() - 1).k() != K.EOF) l.add(new Tok(K.EOF, ""));
        Parser p = new Parser(l, structs);
        p.arrays = true;
        return p;
    }

    private void parse(List<Tok> tokens) {
        Parser p = parser(tokens, structNames);
        while (p.peek().k() != K.EOF) {
            if (p.eat(";")) continue;
            if (p.eat("precision")) { while (!p.eat(";")) p.next(); continue; }
            if (p.eat("layout")) skip(p, "(", ")");
            if (p.at("readonly") || p.at("writeonly") || p.at("buffer") || p.at("coherent") || p.at("restrict")) {
                while (!p.at("{") && !p.at(";")) p.next();   // a table: the caller gives it as a constant
                if (p.at("{")) skip(p, "{", "}");
                while (!p.eat(";")) p.next();
                continue;
            }
            if (p.eat("struct")) {
                String name = p.next().s();
                structNames.add(name);
                p.expect("{");
                List<Decl> fields = new ArrayList<>();
                while (!p.eat("}")) fields.add(p.declaration());
                p.expect(";");
                structs.put(name, new Struct(name, fields));
                continue;
            }
            List<String> quals = new ArrayList<>();
            while (FloatFloatSource.QUALS.contains(p.peek().s())) quals.add(p.next().s());
            String type = p.next().s(), name = p.next().s();
            if (p.eat("(")) function(p, type, name);
            else global(p, quals, type, name);
        }
    }

    private static void skip(Parser p, String open, String close) {
        p.expect(open);
        for (int d = 1; d > 0; ) { Tok t = p.next(); if (t.is(open)) d++; if (t.is(close)) d--; }
    }

    private void function(Parser p, String type, String name) {
        List<Param> params = new ArrayList<>();
        if (p.at("void") && p.peek(1).is(")")) p.next();
        while (!p.eat(")")) {
            List<String> quals = new ArrayList<>();
            while (FloatFloatSource.QUALS.contains(p.peek().s())) quals.add(p.next().s());
            String t = p.next().s(), n = p.at(",") || p.at(")") ? "" : p.next().s();
            Ex size = null;
            if (p.eat("[")) { size = p.expr(); p.expect("]"); }
            params.add(new Param(quals, t, n, size));
            p.eat(",");
        }
        if (p.eat(";")) return;                             // a prototype: definitions are put in order instead
        p.expect("{");
        List<St> body = p.statements();
        p.expect("}");
        functions.computeIfAbsent(name, k -> new ArrayList<>()).add(new Fn(type, name, params, body));
    }

    private static boolean opaque(String type) { return type.contains("sampler") || type.contains("image"); }

    private void global(Parser p, List<String> quals, String type, String name) {
        boolean uniform = quals.contains("uniform"), constant = quals.contains("const");
        while (true) {
            Ex size = null, init = null;
            boolean array = false;
            if (p.eat("[")) { array = true; if (!p.at("]")) size = p.expr(); p.expect("]"); }
            if (p.eat("=")) init = p.assign();
            if (uniform && !live.contains(name) && !opaque(type)) {
                if (!array) init = value(type, uniforms.get(name));
                globals.putIfAbsent(name, new Global(type, name, size, array, init, true));
            } else {
                globals.putIfAbsent(name, new Global(type, name, size, array, init, constant));
            }
            if (!p.eat(",")) break;
            name = p.next().s();
        }
        p.expect(";");
    }

    /** A table the source reads through a buffer, as a constant array of its struct. */
    void table(String struct, String name, float[] data) {
        int fields = 0;
        for (Decl d : structs.get(struct).fields()) fields += d.vars().size();
        int n = data.length / fields;
        List<Ex> rows = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<Ex> row = new ArrayList<>();
            for (int k = 0; k < fields; k++) row.add(signed(data[i * fields + k]));
            rows.add(new Call(struct, row));
        }
        globals.put(name, new Global(struct, name, new Lit(String.valueOf(n)), true, new Call(struct + "[" + n + "]", rows), true));
    }

    static String number(float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) v = 0f;
        return Float.toString(v).replace("E", "e").replace(".0e", "e");
    }

    static Ex signed(float v) { return v < 0 ? new Un("-", new Lit(number(-v))) : new Lit(number(v)); }

    /** A uniform's value as a constant of its type. */
    static Ex value(String type, Object v) {
        if (v instanceof Ex x) return x;
        switch (type) {
            case "float": return signed(v instanceof Number n ? n.floatValue() : 0f);
            case "int": {
                long i = v instanceof Number n ? n.intValue() : 0;
                return i < 0 ? new Un("-", new Lit(String.valueOf(-i))) : new Lit(String.valueOf(i));
            }
            case "uint": return new Lit((v instanceof Number n ? n.intValue() : 0) + "u");
            case "bool": return new Id(v instanceof Number n && n.intValue() != 0 ? "true" : "false");
            default:
        }
        int side = Character.digit(type.charAt(type.length() - 1), 10);
        int size = type.startsWith("mat") ? side * side : side;
        float[] f = v instanceof float[] a ? a : new float[Math.max(size, 1)];
        List<Ex> args = new ArrayList<>();
        for (int i = 0; i < size; i++) args.add(signed(i < f.length ? f[i] : 0f));
        return new Call(type, args);
    }

    /** More functions and globals, for what a rewrite calls. */
    void add(String source) { parse(preprocess(FloatFloatSource.lex(source))); }

    /** Every function body with {@code names} replaced by their expressions, where no local
     *  hides them, then {@code f} applied to each expression, the innermost first. */
    void rewrite(UnaryOperator<Ex> f, Map<String, Ex> names) {
        for (List<Fn> fs : functions.values()) fs.replaceAll(fn -> {
            Set<String> own = locals(fn);
            return new Fn(fn.ret(), fn.name(), fn.params(), map(fn.body(), new UnaryOperator<Ex>() {
                @Override public Ex apply(Ex e) {
                    if (e instanceof Member m && m.e() instanceof Id i && names.get(i.name()) instanceof Member n && !own.contains(i.name()) && n.field().startsWith("xy"))
                        return new Member(n.e(), m.field());           // iResolution.xy.x is iResolution.x
                    if (e instanceof Id i && names.containsKey(i.name()) && !own.contains(i.name())) return names.get(i.name());
                    return f.apply(map(e, this));
                }
            }));
        });
        globals.keySet().removeAll(names.keySet());
    }

    /** Functions and globals under other names; a local that has the old one keeps it. */
    void rename(UnaryOperator<String> to) {
        Map<String, List<Fn>> fns = new LinkedHashMap<>(functions);
        Set<String> top = new HashSet<>(globals.keySet());
        functions.clear();
        for (List<Fn> fs : fns.values()) for (Fn f : fs) {
            Set<String> own = locals(f);
            UnaryOperator<Ex> r = new UnaryOperator<>() {
                @Override public Ex apply(Ex e) {
                    if (e instanceof Id i && top.contains(i.name()) && !own.contains(i.name())) return new Id(to.apply(i.name()));
                    Ex x = map(e, this);
                    return x instanceof Call c && fns.containsKey(c.name()) ? new Call(to.apply(c.name()), c.args()) : x;
                }
            };
            functions.computeIfAbsent(f.name().equals("main") ? "main" : to.apply(f.name()), k -> new ArrayList<>())
                    .add(new Fn(f.ret(), f.name().equals("main") ? "main" : to.apply(f.name()), f.params(), map(f.body(), r)));
        }
        List<Global> gs = new ArrayList<>(globals.values());
        globals.clear();
        UnaryOperator<Ex> r = new UnaryOperator<>() {
            @Override public Ex apply(Ex e) { return e instanceof Id i && top.contains(i.name()) ? new Id(to.apply(i.name())) : map(e, this); }
        };
        for (Global g : gs) globals.put(to.apply(g.name()), new Global(g.type(), to.apply(g.name()), g.array() == null ? null : r.apply(g.array()), g.isArray(),
                g.init() == null ? null : r.apply(g.init()), g.constant()));
    }

    // =====================================================================================
    // Reduction
    // =====================================================================================

    /** Reduce to what {@code main} needs. */
    ShaderReducer reduce() {
        for (int round = 0; round < 40; round++) {
            String before = fingerprint();
            keepReached();
            learnGlobals();
            learnImpure();
            learnParams();
            Set<String> read = globalReads();
            for (List<Fn> fs : functions.values()) {
                fs.replaceAll(f -> new Fn(f.ret(), f.name(), f.params(), new FnPass(f, read).run()));
            }
            dropParams();
            if (fingerprint().equals(before) && !mergeTwins()) return this;
        }
        return this;
    }

    /** Structs with the same fields and functions with the same text, as the graph compiler
     *  writes one of per node, become one. */
    private boolean mergeTwins() {
        Map<String, String> to = new HashMap<>();
        Map<Object, String> first = new HashMap<>();
        for (Struct s : structs.values()) {
            String one = first.putIfAbsent(s.fields(), s.name());
            if (one != null) to.put(s.name(), one);
        }
        first.clear();
        for (List<Fn> fs : functions.values()) {
            if (fs.size() != 1 || fs.get(0).name().equals("main")) continue;
            Fn f = fs.get(0);
            String one = first.putIfAbsent(List.of(f.ret(), f.params(), f.body()), f.name());
            if (one != null) to.put(f.name(), one);
        }
        if (to.isEmpty()) return false;
        structs.keySet().removeAll(to.keySet());
        functions.keySet().removeAll(to.keySet());
        structs.replaceAll((n, s) -> new Struct(n, retyped(s.fields(), to)));
        UnaryOperator<Ex> r = new UnaryOperator<>() {
            @Override public Ex apply(Ex e) { Ex x = map(e, this); return x instanceof Call c && to.containsKey(c.name()) ? new Call(to.get(c.name()), c.args()) : x; }
        };
        for (List<Fn> fs : functions.values()) fs.replaceAll(f -> {
            List<Param> ps = new ArrayList<>();
            for (Param p : f.params()) ps.add(new Param(p.quals(), to.getOrDefault(p.type(), p.type()), p.name(), p.size()));
            return new Fn(to.getOrDefault(f.ret(), f.ret()), f.name(), ps, retype(map(f.body(), r), to));
        });
        globals.replaceAll((n, g) -> new Global(to.getOrDefault(g.type(), g.type()), n, g.array(), g.isArray(), g.init() == null ? null : r.apply(g.init()), g.constant()));
        return true;
    }

    private static List<Decl> retyped(List<Decl> ds, Map<String, String> to) {
        List<Decl> out = new ArrayList<>();
        for (Decl d : ds) out.add(new Decl(d.quals(), to.getOrDefault(d.type(), d.type()), d.vars()));
        return out;
    }

    private static List<St> retype(List<St> body, Map<String, String> to) { List<St> out = new ArrayList<>(); for (St s : body) out.add(retype(s, to)); return out; }

    private static St retype(St s, Map<String, String> to) {
        if (s instanceof Decl d) return retyped(List.of(d), to).get(0);
        if (s instanceof Block b) return new Block(retype(b.body(), to));
        if (s instanceof If i) return new If(i.c(), retype(i.a(), to), i.b() == null ? null : retype(i.b(), to));
        if (s instanceof For l) return new For(retype(l.init(), to), l.cond(), l.incr(), retype(l.body(), to));
        if (s instanceof While w) return new While(w.c(), retype(w.body(), to));
        if (s instanceof DoWhile w) return new DoWhile(retype(w.body(), to), w.c());
        if (s instanceof Switch w) return new Switch(w.e(), (Block) retype(w.body(), to));
        return s;
    }

    /** Single numbers written where they are used instead of under a name: shorter, and more
     *  functions turn out to be the same. For a scene too long otherwise. */
    ShaderReducer inline() {
        inlined = true;
        Map<String, Ex> values = new HashMap<>();
        for (Global g : globals.values()) {
            if (!g.constant() || g.isArray() || g.init() == null || !Set.of("float", "int", "uint").contains(g.type())) continue;
            Ex v = g.init() instanceof Un u && u.op().equals("-") ? u.e() : g.init();
            if (!(v instanceof Lit l) || (g.type().equals("float") && l.text().matches("\\d+"))) continue;
            values.put(g.name(), g.init());
        }
        rewrite(e -> e, values);
        globals.replaceAll((n, g) -> g.array() instanceof Id i && values.containsKey(i.name())
                ? new Global(g.type(), n, values.get(i.name()), true, g.init(), g.constant()) : g);
        UnaryOperator<Ex> r = new UnaryOperator<>() {
            @Override public Ex apply(Ex e) { return e instanceof Id i && values.containsKey(i.name()) ? values.get(i.name()) : map(e, this); }
        };
        globals.replaceAll((n, g) -> g.init() == null ? g : new Global(g.type(), n, g.array(), g.isArray(), r.apply(g.init()), g.constant()));
        structs.replaceAll((n, s) -> { List<Decl> f = new ArrayList<>(); for (Decl d : s.fields()) f.add((Decl) map(d, r)); return new Struct(n, f); });
        return reduce();
    }

    private String fingerprint() {
        StringBuilder b = new StringBuilder();
        for (List<Fn> fs : functions.values()) for (Fn f : fs) b.append(f.name()).append(f.body().hashCode()).append(' ');
        for (List<Fn> fs : functions.values()) for (Fn f : fs) b.append(f.params().size()).append(' ');
        return b.append(globals.keySet()).append(known).toString();
    }

    private void keepReached() {
        Set<String> seen = new LinkedHashSet<>();
        Deque<String> todo = new ArrayDeque<>(List.of("main"));
        while (!todo.isEmpty()) {
            String name = todo.pop();
            if (!seen.add(name)) continue;
            List<Fn> fs = functions.get(name);
            if (fs != null) for (Fn f : fs) {
                walk(f.body(), e -> todo.add(nameOf(e)));
                types(f, todo::add);
            }
            Global g = globals.get(name);
            if (g != null) {
                todo.add(g.type());
                if (g.init() != null) walk(g.init(), e -> todo.add(nameOf(e)));
                if (g.array() != null) walk(g.array(), e -> todo.add(nameOf(e)));
            }
            Struct s = structs.get(name);
            if (s != null) for (Decl d : s.fields()) todo.add(d.type());
        }
        functions.keySet().retainAll(seen);
        globals.keySet().retainAll(seen);
        structs.keySet().retainAll(seen);
    }

    /** The name an expression node refers to, by itself. */
    private static String nameOf(Ex e) {
        if (e instanceof Id i) return i.name();
        if (e instanceof Call c) { int k = c.name().indexOf('['); return k < 0 ? c.name() : c.name().substring(0, k); }
        return "";
    }

    private static void types(Fn f, Consumer<String> to) {
        to.accept(f.ret());
        for (Param p : f.params()) to.accept(p.type());
        walkStatements(f.body(), s -> { if (s instanceof Decl d) to.accept(d.type()); });
    }

    /** Globals nothing writes are constants; those with a scalar value are known. */
    private void learnGlobals() {
        Set<String> written = new HashSet<>(live);
        for (List<Fn> fs : functions.values()) for (Fn f : fs) written.addAll(writes(f));
        for (Map.Entry<String, Global> e : globals.entrySet()) {
            Global g = e.getValue();
            if (opaque(g.type()) || g.init() == null || written.contains(g.name())) continue;
            if (!g.constant()) e.setValue(g = new Global(g.type(), g.name(), g.array(), g.isArray(), g.init(), true));
            Object v = g.isArray() ? null : convert(g.type(), eval(g.init(), Map.of()));
            if (v != null) known.put(g.name(), v);
        }
    }

    /** Parameters that are the same constant at every call. */
    private void learnParams() {
        given = new IdentityHashMap<>();
        Map<String, List<Object[]>> calls = new HashMap<>();
        for (List<Fn> fs : functions.values()) for (Fn f : fs) {
            Map<String, Object> hidden = new HashMap<>();
            for (String n : locals(f)) hidden.put(n, null);
            walk(f.body(), e -> {
                if (!(e instanceof Call c) || !functions.containsKey(c.name())) return;
                Object[] v = new Object[c.args().size()];
                for (int i = 0; i < v.length; i++) v[i] = eval(c.args().get(i), hidden);
                calls.computeIfAbsent(c.name(), k -> new ArrayList<>()).add(v);
            });
        }
        for (Map.Entry<String, List<Object[]>> e : calls.entrySet()) {
            List<Fn> fs = functions.get(e.getKey());
            if (fs.size() != 1) continue;
            Map<String, Object> out = new HashMap<>();
            Set<String> written = writes(fs.get(0));
            for (int i = 0; i < fs.get(0).params().size(); i++) {
                Param p = fs.get(0).params().get(i);
                Object v = e.getValue().get(0)[i];
                for (Object[] a : e.getValue()) if (v == null || !v.equals(a[i])) v = null;
                if (v != null && !p.writes() && !written.contains(p.name())) out.put(p.name(), convert(p.type(), v));
            }
            given.put(fs.get(0), out);
        }
    }

    /** Parameters a function does not mention go, with what its calls gave them. */
    private void dropParams() {
        for (String name : List.copyOf(functions.keySet())) {
            List<Fn> fs = functions.get(name);
            if (fs.size() != 1 || name.equals("main")) continue;
            Fn f = fs.get(0);
            Set<String> used = new HashSet<>();
            walk(f.body(), e -> { if (e instanceof Id i) used.add(i.name()); });
            Set<Integer> gone = new TreeSet<>(Comparator.reverseOrder());
            for (int i = 0; i < f.params().size(); i++) if (!used.contains(f.params().get(i).name())) gone.add(i);
            for (List<Fn> all : functions.values()) for (Fn g : all) walk(g.body(), e -> {
                if (e instanceof Call c && c.name().equals(name)) gone.removeIf(i -> !pure(c.args().get(i)));
            });
            if (gone.isEmpty()) continue;
            List<Param> left = new ArrayList<>(f.params());
            for (int i : gone) left.remove(i);
            fs.set(0, new Fn(f.ret(), name, left, f.body()));
            UnaryOperator<Ex> cut = new UnaryOperator<>() {
                @Override public Ex apply(Ex e) {
                    Ex x = map(e, this);
                    if (!(x instanceof Call c) || !c.name().equals(name)) return x;
                    List<Ex> args = new ArrayList<>(c.args());
                    for (int i : gone) args.remove(i);
                    return new Call(name, args);
                }
            };
            for (List<Fn> all : functions.values()) all.replaceAll(g -> new Fn(g.ret(), g.name(), g.params(), map(g.body(), cut)));
        }
    }

    private static boolean steps(Ex e) {
        return e instanceof Post || (e instanceof Un u && (u.op().equals("++") || u.op().equals("--")));
    }

    private static Ex stepped(Ex e) { return e instanceof Post p ? p.e() : ((Un) e).e(); }

    /** Names a function may write: assigned, stepped, or handed to an out parameter. */
    Set<String> writes(Fn f) {
        Set<String> out = new HashSet<>();
        walk(f.body(), e -> {
            if (e instanceof Asg a) out.add(root(a.lhs()));
            else if (steps(e)) out.add(root(stepped(e)));
            else if (e instanceof Call c) {
                List<Fn> callee = functions.get(c.name());
                for (int i = 0; i < c.args().size(); i++) {
                    if (callee != null ? writesArg(callee, i) : c.name().equals("modf") && i == 1) out.add(root(c.args().get(i)));
                }
            }
        });
        return out;
    }

    private static boolean writesArg(List<Fn> callee, int i) {
        for (Fn g : callee) if (i < g.params().size() && g.params().get(i).writes()) return true;
        return false;
    }

    static String root(Ex e) {
        while (true) {
            if (e instanceof Member m) e = m.e();
            else if (e instanceof Index x) e = x.e();
            else return e instanceof Id i ? i.name() : "";
        }
    }

    private void learnImpure() {
        reaching = new HashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (List<Fn> fs : functions.values()) for (Fn f : fs) {
                if (reaching.contains(f.name())) continue;
                boolean[] bad = {false};
                Set<String> own = locals(f);
                for (String w : writes(f)) bad[0] |= !own.contains(w);
                walk(f.body(), e -> { if (e instanceof Call c && (reaching.contains(c.name()) || c.name().startsWith("image"))) bad[0] = true; });
                walkStatements(f.body(), s -> { if (s instanceof Jump j && j.kw().equals("discard")) bad[0] = true; });
                if (bad[0]) { reaching.add(f.name()); grew = true; }
            }
        }
        impure = new HashSet<>(reaching);
        for (List<Fn> fs : functions.values()) for (Fn f : fs) for (Param p : f.params()) if (p.writes()) impure.add(f.name());
    }

    /** Whether evaluating {@code e} changes nothing but variables outside {@code read}. */
    private boolean idle(Ex e, Set<String> read) {
        boolean[] ok = {true};
        walk(e, x -> {
            if (x instanceof Asg || steps(x)) ok[0] = false;
            if (!(x instanceof Call c)) return;
            if (reaching.contains(c.name()) || c.name().equals("modf") || c.name().startsWith("image")) ok[0] = false;
            List<Fn> callee = functions.get(c.name());
            if (callee != null) for (int i = 0; i < c.args().size(); i++) if (writesArg(callee, i) && read.contains(root(c.args().get(i)))) ok[0] = false;
        });
        return ok[0];
    }

    private static Set<String> locals(Fn f) {
        Set<String> own = new HashSet<>();
        for (Param p : f.params()) own.add(p.name());
        walkStatements(f.body(), s -> { if (s instanceof Decl d) for (Dcl v : d.vars()) own.add(v.name()); });
        return own;
    }

    private boolean pure(Ex e) {
        boolean[] ok = {true};
        walk(e, x -> {
            if (x instanceof Asg || steps(x)) ok[0] = false;
            if (x instanceof Call c && (impure.contains(c.name()) || c.name().equals("modf") || c.name().startsWith("image"))) ok[0] = false;
        });
        return ok[0];
    }

    /** Names read anywhere: a statement that only assigns a name does not read it. */
    private Set<String> globalReads() {
        Set<String> out = new HashSet<>(live);
        for (List<Fn> fs : functions.values()) for (Fn f : fs) reads(f.body(), out);
        for (Global g : globals.values()) if (g.init() != null) ids(g.init(), out);
        return out;
    }

    private void reads(List<St> body, Set<String> out) {
        walkStatements(body, s -> {
            if (s instanceof ExprSt x) {
                if (x.e() instanceof Asg a) { subscripts(a.lhs(), out); ids(a.rhs(), out); return; }
                if (steps(x.e())) { subscripts(stepped(x.e()), out); return; }
            }
            for (Ex e : expressions(s)) ids(e, out);
        });
    }

    /** The names whose value {@code e} uses: what it hands to an out parameter is not. */
    private void ids(Ex e, Set<String> out) {
        if (e instanceof Id i) { out.add(i.name()); return; }
        List<Fn> callee = e instanceof Call c ? functions.get(c.name()) : null;
        if (callee == null) { map(e, x -> { ids(x, out); return x; }); return; }
        List<Ex> args = ((Call) e).args();
        for (int i = 0; i < args.size(); i++) if (onlyOut(callee, i)) subscripts(args.get(i), out); else ids(args.get(i), out);
    }

    private static boolean onlyOut(List<Fn> callee, int i) {
        for (Fn g : callee) if (i < g.params().size() && !g.params().get(i).quals().contains("out")) return false;
        return true;
    }

    private void subscripts(Ex e, Set<String> out) {
        while (true) {
            if (e instanceof Member m) e = m.e();
            else if (e instanceof Index x) { ids(x.i(), out); e = x.e(); }
            else return;
        }
    }

    // --------------------------------------------------------------------------------- values

    private static Object literal(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        if (t.startsWith("0x")) return Long.parseLong(t.substring(2).replace("u", ""), 16);
        if (t.matches("\\d+u?")) return Long.parseLong(t.replace("u", ""));
        return Float.parseFloat(t.replace("lf", "").replace("f", ""));
    }

    private static Object convert(String type, Object v) {
        if (v == null) return null;
        if (v instanceof List<?> l) return type.equals("vec" + l.size()) ? v : null;
        double d = v instanceof Boolean b ? (b ? 1 : 0) : ((Number) v).doubleValue();
        switch (type) {
            case "float": return (float) d;
            case "int": case "uint": return (long) d;
            case "bool": return d != 0;
            default: return null;
        }
    }

    /** The value of a scalar expression made of constants, or null. */
    private Object eval(Ex e, Map<String, Object> local) {
        if (e instanceof Lit l) return literal(l.text());
        if (e instanceof Id i) {
            if (i.name().equals("true")) return true;
            if (i.name().equals("false")) return false;
            return local.containsKey(i.name()) ? local.get(i.name()) : known.get(i.name());
        }
        if (e instanceof Un u) {
            Object v = eval(u.e(), local);
            if (v == null) return null;
            if (u.op().equals("+")) return v;
            if (u.op().equals("!") && v instanceof Boolean b) return !b;
            if (u.op().equals("-") && v instanceof Long l) return -l;
            if (u.op().equals("-") && v instanceof Float f) return -f;
            return null;
        }
        if (e instanceof Bin b) {
            Object x = eval(b.a(), local), y = eval(b.b(), local);
            if (b.op().equals("&&")) {
                if (Boolean.FALSE.equals(x) || (Boolean.FALSE.equals(y) && pure(b.a()))) return false;
                if (Boolean.TRUE.equals(x) && Boolean.TRUE.equals(y)) return true;
                return null;
            }
            if (b.op().equals("||")) {
                if (Boolean.TRUE.equals(x) || (Boolean.TRUE.equals(y) && pure(b.a()))) return true;
                if (Boolean.FALSE.equals(x) && Boolean.FALSE.equals(y)) return false;
                return null;
            }
            if (b.op().equals(">") && b.a() instanceof Id i && positive.contains(i.name()) && !local.containsKey(i.name())
                    && y instanceof Number n && n.doubleValue() == 0) return true;
            return x == null || y == null ? null : binary(b.op(), x, y);
        }
        if (e instanceof Tern t) {
            Object c = eval(t.c(), local);
            return c instanceof Boolean b ? eval(b ? t.a() : t.b(), local) : null;
        }
        if (e instanceof Call c) {
            if (c.args().size() == 1 && Set.of("int", "uint", "float", "bool").contains(c.name())) return convert(c.name(), eval(c.args().get(0), local));
            if (c.name().matches("vec[234]")) {
                List<Float> v = new ArrayList<>();
                for (Ex a : c.args()) {
                    Object x = eval(a, local);
                    if (x instanceof Number n) v.add(n.floatValue()); else if (x instanceof List<?> l) for (Object o : l) v.add((Float) o); else return null;
                }
                int n = c.name().charAt(3) - '0';
                return v.size() == 1 ? Collections.nCopies(n, v.get(0)) : v.size() == n ? v : null;
            }
            if (c.name().equals("dot") && eval(c.args().get(0), local) instanceof List<?> a && eval(c.args().get(1), local) instanceof List<?> b) {
                float d = 0f;
                for (int i = 0; i < a.size(); i++) d += (Float) a.get(i) * (Float) b.get(i);
                return d;
            }
            // A function whose one return, its last statement, gives a constant.
            List<Fn> fs = functions.get(c.name());
            if (fs != null && fs.size() == 1 && !fs.get(0).body().isEmpty() && fs.get(0).body().get(fs.get(0).body().size() - 1) instanceof Ret r && r.e() != null) {
                int[] returns = {0};
                walkStatements(fs.get(0).body(), s -> { if (s instanceof Ret) returns[0]++; });
                boolean simple = r.e() instanceof Lit || r.e() instanceof Un || r.e() instanceof Id || (r.e() instanceof Call k && !functions.containsKey(k.name()));
                if (returns[0] != 1 || !simple) return null;
                Map<String, Object> hidden = new HashMap<>();
                for (String n : locals(fs.get(0))) hidden.put(n, null);
                return convert(fs.get(0).ret(), eval(r.e(), hidden));
            }
        }
        if (e instanceof Member m && m.field().length() == 1 && eval(m.e(), local) instanceof List<?> v) {
            int i = "xyzw".indexOf(m.field());
            if (i < 0) i = "rgba".indexOf(m.field());
            return i >= 0 && i < v.size() ? v.get(i) : null;
        }
        return null;
    }

    private static Object binary(String op, Object a, Object b) {
        if (a instanceof Boolean x && b instanceof Boolean y) {
            if (op.equals("==")) return x.equals(y);
            return op.equals("!=") || op.equals("^^") ? (Object) !x.equals(y) : null;
        }
        if (!(a instanceof Number m) || !(b instanceof Number n)) return null;
        if (a instanceof Long && b instanceof Long) {
            long x = m.longValue(), y = n.longValue();
            switch (op) {
                case "+": return x + y;
                case "-": return x - y;
                case "*": return x * y;
                case "/": if (y == 0) return null; return x / y;
                case "%": if (y == 0) return null; return x % y;
                case "<": return x < y;
                case ">": return x > y;
                case "<=": return x <= y;
                case ">=": return x >= y;
                case "==": return x == y;
                case "!=": return x != y;
                default: return null;
            }
        }
        float x = m.floatValue(), y = n.floatValue();
        switch (op) {
            case "+": return x + y;
            case "-": return x - y;
            case "*": return x * y;
            case "/": return x / y;
            case "<": return x < y;
            case ">": return x > y;
            case "<=": return x <= y;
            case ">=": return x >= y;
            case "==": return x == y;
            case "!=": return x != y;
            default: return null;
        }
    }

    // ----------------------------------------------------------------------- one function, once

    private final class FnPass {
        private final Fn f;
        private final Map<String, Object> local = new HashMap<>();
        private final Set<String> read = new HashSet<>(), mentioned = new HashSet<>();
        private final Map<String, Integer> declared = new HashMap<>();
        private final Map<String, String> types = new HashMap<>();

        FnPass(Fn f, Set<String> globalRead) {
            this.f = f;
            Set<String> own = locals(f);
            reads(f.body(), read);
            for (String g : globalRead) if (!own.contains(g)) read.add(g);
            walk(f.body(), e -> { if (e instanceof Call c) for (Ex a : c.args()) mentioned.add(root(a)); });
            for (Param p : f.params()) { declared.merge(p.name(), 1, Integer::sum); if (p.writes()) read.add(p.name()); }
            walkStatements(f.body(), s -> { if (s instanceof Decl d) for (Dcl v : d.vars()) declared.merge(v.name(), 1, Integer::sum); });
            for (String n : own) local.put(n, null);         // a local hides a global of its name
            given.getOrDefault(f, Map.of()).forEach((n, v) -> { if (declared.get(n) == 1) local.put(n, v); });
            Set<String> written = writes(f);
            for (Param p : f.params()) types.put(p.name(), p.size() == null ? p.type() : null);
            walkStatements(f.body(), s -> {
                if (s instanceof Decl d) for (Dcl v : d.vars()) types.merge(v.name(), v.sized() ? "[]" : d.type(), (a, b) -> a.equals(b) ? a : "?");
            });
            walkStatements(f.body(), s -> {
                if (!(s instanceof Decl d)) return;
                for (Dcl v : d.vars()) {
                    if (v.init() == null || v.sized() || written.contains(v.name()) || declared.get(v.name()) != 1) continue;
                    Object x = convert(d.type(), eval(v.init(), local));
                    if (x != null) local.put(v.name(), x);
                }
            });
        }

        List<St> run() { return list(f.body()); }

        private List<St> list(List<St> in) {
            List<St> out = new ArrayList<>();
            for (St s : in) {
                for (St x : statement(s)) {
                    out.add(x);
                    if (ends(x)) return joined(out);           // nothing after it runs
                }
            }
            return joined(out);
        }

        private static boolean ends(St s) {
            if (s instanceof Block b) return !b.body().isEmpty() && ends(b.body().get(b.body().size() - 1));
            if (s instanceof If i) return i.b() != null && ends(i.a()) && ends(i.b());
            return s instanceof Ret || s instanceof Jump;
        }

        /** A variable declared bare and given its value further on is declared there. */
        private static List<St> joined(List<St> body) {
            for (int i = 0; i < body.size(); i++) {
                if (!(body.get(i) instanceof Decl d) || !d.quals().isEmpty()) continue;
                for (Dcl v : List.copyOf(d.vars())) {
                    if (v.init() != null || v.sized()) continue;
                    int k = i + 1;
                    while (k < body.size() && !mentions(body.get(k), v.name())) k++;
                    if (k == body.size() || !(body.get(k) instanceof ExprSt x) || !(x.e() instanceof Asg a) || !a.op().equals("=")
                            || !(a.lhs() instanceof Id) || mentions(new ExprSt(a.rhs()), v.name())) continue;
                    body.set(k, new Decl(List.of(), d.type(), List.of(new Dcl(v.name(), null, false, a.rhs()))));
                    List<Dcl> rest = new ArrayList<>(((Decl) body.get(i)).vars());
                    rest.remove(v);
                    body.set(i, new Decl(d.quals(), d.type(), rest));
                }
                if (((Decl) body.get(i)).vars().isEmpty()) body.remove(i--);
            }
            return body;
        }

        private static boolean mentions(St s, String name) {
            boolean[] yes = {false};
            walk(List.of(s), e -> { if (e instanceof Id i && i.name().equals(name)) yes[0] = true; });
            return yes[0];
        }

        /** The statements of a branch that is always taken, in place of the branch; in a block
         *  of their own when a name they declare means something else outside. */
        private List<St> inline(St s) {
            List<St> r = s instanceof Block b ? list(b.body()) : statement(s);
            for (St x : r) if (x instanceof Decl d) for (Dcl v : d.vars()) {
                if (declared.get(v.name()) != 1 || globals.containsKey(v.name()) || functions.containsKey(v.name())) return List.of(new Block(r));
            }
            return r;
        }

        private St body(St s) {
            List<St> r = s instanceof Block b ? list(b.body()) : statement(s);
            return r.size() == 1 && !(r.get(0) instanceof Decl) ? r.get(0) : new Block(r);
        }

        private boolean empty(St s) { return s == null || s instanceof Empty || (s instanceof Block b && b.body().isEmpty()); }

        private List<St> statement(St s) {
            if (s instanceof Block) return empty(s) ? List.of() : inline(s);
            if (s instanceof Decl d) return declaration(d);
            if (s instanceof ExprSt x) return expression(x.e());
            if (s instanceof If i) {
                Ex c = ex(i.c());
                if (eval(c, local) instanceof Boolean b && pure(c)) return b ? inline(i.a()) : i.b() == null ? List.of() : inline(i.b());
                St a = body(i.a()), b = i.b() == null ? null : body(i.b());
                if (empty(b)) b = null;
                if (empty(a) && b == null) return pure(c) ? List.of() : List.of(new ExprSt(c));
                if (empty(a)) return List.of(new If(new Un("!", c), b, null));
                return List.of(new If(c, a, b));
            }
            if (s instanceof For l) {
                Ex c = l.cond() == null ? null : ex(l.cond());
                if (c != null && Boolean.FALSE.equals(eval(c, local)) && l.init() instanceof Decl) return List.of();
                St init = l.init() instanceof Decl d ? new Decl(d.quals(), d.type(), inits(d)) : l.init() instanceof ExprSt e ? new ExprSt(ex(e.e())) : l.init();
                return List.of(new For(init, c, l.incr() == null ? null : ex(l.incr()), body(l.body())));
            }
            if (s instanceof While w) {
                Ex c = ex(w.c());
                return Boolean.FALSE.equals(eval(c, local)) ? List.of() : List.of(new While(c, body(w.body())));
            }
            if (s instanceof DoWhile w) return List.of(new DoWhile(body(w.body()), ex(w.c())));
            if (s instanceof Switch w) return choice(w);
            if (s instanceof Ret r) return List.of(r.e() == null ? r : new Ret(ex(r.e())));
            if (s instanceof CaseLabel || s instanceof Jump) return List.of(s);
            return List.of();
        }

        private List<Dcl> inits(Decl d) {
            List<Dcl> v = new ArrayList<>();
            for (Dcl x : d.vars()) v.add(new Dcl(x.name(), x.size(), x.sized(), x.init() == null ? null : ex(x.init())));
            return v;
        }

        /** Variables nothing reads go, unless their value comes with an effect. */
        private List<St> declaration(Decl d) {
            List<Dcl> keep = new ArrayList<>();
            for (Dcl v : inits(d)) if (read.contains(v.name()) || mentioned.contains(v.name()) || (v.init() != null && !ShaderReducer.this.idle(v.init(), read))) keep.add(v);
            return keep.isEmpty() ? List.of() : List.of(new Decl(d.quals(), d.type(), keep));
        }

        private List<St> expression(Ex e) {
            Ex x = ex(e);
            if (ShaderReducer.this.idle(x, read)) return List.of();
            if (inlined && x instanceof Asg a && a.lhs() instanceof Id && (a.op().equals("=") ? a.lhs().equals(a.rhs()) : (a.op().equals("-=") || a.op().equals("+=")) && is(a.rhs(), 0f))) return List.of();
            if (x instanceof Asg a && !read.contains(root(a.lhs())) && pure(a.lhs())) return ShaderReducer.this.idle(a.rhs(), read) ? List.of() : List.of(new ExprSt(a.rhs()));
            if (steps(x) && !read.contains(root(stepped(x)))) return List.of();
            return List.of(new ExprSt(x));
        }

        /** A switch on a constant: its case, up to the break. */
        private List<St> choice(Switch w) {
            Ex e = ex(w.e());
            List<St> body = w.body().body();
            if (eval(e, local) instanceof Long v) {
                int start = -1;
                for (int k = 0; k < body.size() && start < 0; k++)
                    if (body.get(k) instanceof CaseLabel c && c.label() != null && v.equals(eval(c.label(), local))) start = k;
                for (int k = 0; k < body.size() && start < 0; k++) if (body.get(k) instanceof CaseLabel c && c.label() == null) start = k;
                List<St> run = new ArrayList<>();
                for (int k = start; k >= 0 && k < body.size(); k++) {
                    St s = body.get(k);
                    if (s instanceof Jump j && j.kw().equals("break")) break;
                    if (s instanceof CaseLabel) continue;
                    run.add(s);
                    if (s instanceof Ret) break;
                }
                boolean[] inner = {false};                   // a break inside an if would lose its switch
                walkStatements(run, s -> { if (s instanceof Jump j && j.kw().equals("break")) inner[0] = true; });
                if (!inner[0]) return inline(new Block(run));
            }
            List<St> out = new ArrayList<>();
            for (St s : body) if (s instanceof CaseLabel || s instanceof Jump) out.add(s); else out.addAll(statement(s));
            return List.of(new Switch(e, new Block(out)));
        }

        /** The same expression with its constant conditions resolved. */
        private Ex ex(Ex e) {
            if (e instanceof Bin b) {
                Ex x = ex(b.a()), y = ex(b.b());
                Ex n = new Bin(b.op(), x, y);
                if (FloatFloatSource.PREC.get(b.op()) <= 8 && eval(n, local) instanceof Boolean v && pure(n)) return new Id(v ? "true" : "false");
                if (b.op().equals("&&") && Boolean.FALSE.equals(eval(x, local)) && pure(x)) return new Id("false");     // y is not evaluated
                if (b.op().equals("||") && Boolean.TRUE.equals(eval(x, local)) && pure(x)) return new Id("true");
                if (b.op().equals("&&")) { if (Boolean.TRUE.equals(eval(x, local))) return y; if (Boolean.TRUE.equals(eval(y, local))) return x; }
                if (b.op().equals("||")) { if (Boolean.FALSE.equals(eval(x, local))) return y; if (Boolean.FALSE.equals(eval(y, local))) return x; }
                return inlined ? idle((Bin) n) : n;
            }
            if (e instanceof Asg a) {                        // the left side is a place, not a value
                Ex to = a.lhs() instanceof Id ? a.lhs() : map(a.lhs(), this::ex);
                return new Asg(a.op(), to, ex(a.rhs()));
            }
            if (e instanceof Tern t) {
                Ex c = ex(t.c());
                if (eval(c, local) instanceof Boolean v && pure(c)) return ex(v ? t.a() : t.b());
                return new Tern(c, ex(t.a()), ex(t.b()));
            }
            Ex x = map(e, this::ex);
            if (!inlined) return x;
            if (x instanceof Id i && local.get(i.name()) instanceof Float v) return signed(v);
            if (x instanceof Call c && c.args().size() == 1 && is(c.args().get(0), 0f)) {
                if (c.name().equals("cos")) return new Lit("1.0");
                if (c.name().equals("sin") || c.name().equals("radians")) return new Lit("0.0");
            }
            if (x instanceof Call c && c.name().equals("vec3") && c.args().size() == 3 && c.args().get(0) instanceof Member m && m.e() instanceof Id v && "vec3".equals(type(v.name()))
                    && c.args().equals(List.of(new Member(v, "x"), new Member(v, "y"), new Member(v, "z")))) return v;
            return x;
        }

        private static boolean is(Ex e, float v) { return e instanceof Lit l && !l.text().matches("\\d+u?") && literal(l.text()) instanceof Float f && f == v; }

        /** {@code a op b} without an operand that changes nothing. The other operand must be made
         *  of floats: an integer would lose its conversion, a vector its size. */
        private Ex idle(Bin n) {
            Ex a = n.a(), b = n.b();
            switch (n.op()) {
                case "*":
                    if (is(b, 1f) && floats(a, false)) return a;
                    if (is(a, 1f) && floats(b, false)) return b;
                    return (is(a, 0f) && floats(b, true)) || (is(b, 0f) && floats(a, true)) ? new Lit("0.0") : n;
                case "/": return is(b, 1f) && floats(a, false) ? a : n;
                case "+": return is(b, 0f) && floats(a, false) ? a : is(a, 0f) && floats(b, false) ? b : n;
                case "-": return is(b, 0f) && floats(a, false) ? a : n;
                default: return n;
            }
        }

        private boolean floats(Ex e, boolean single) {
            if (e instanceof Lit l) return !l.text().matches("\\d+u?");
            if (e instanceof Id i) { String t = type(i.name()); return "float".equals(t) || (!single && t != null && t.matches("vec[234]")); }
            if (e instanceof Member m && m.e() instanceof Id i) { String t = type(i.name()); return t != null && t.matches("vec[234]") && (!single || m.field().length() == 1); }
            if (e instanceof Un u) return !u.op().equals("!") && floats(u.e(), single);
            if (e instanceof Bin b) return "+-*/".contains(b.op()) && floats(b.a(), single) && floats(b.b(), single);
            if (e instanceof Call c && functions.containsKey(c.name())) { String t = functions.get(c.name()).get(0).ret(); return "float".equals(t) || (!single && t.matches("vec[234]")); }
            return false;
        }

        /** The type of a name all its declarations agree on, or null. */
        private String type(String name) {
            if (!types.containsKey(name)) return globals.containsKey(name) && !globals.get(name).isArray() ? globals.get(name).type() : null;
            return types.get(name);
        }
    }

    // =====================================================================================
    // Walks
    // =====================================================================================

    static Ex map(Ex e, UnaryOperator<Ex> f) {
        if (e instanceof Un u) return new Un(u.op(), f.apply(u.e()));
        if (e instanceof Post p) return new Post(p.op(), f.apply(p.e()));
        if (e instanceof Bin b) return new Bin(b.op(), f.apply(b.a()), f.apply(b.b()));
        if (e instanceof Tern t) return new Tern(f.apply(t.c()), f.apply(t.a()), f.apply(t.b()));
        if (e instanceof Asg a) return new Asg(a.op(), f.apply(a.lhs()), f.apply(a.rhs()));
        if (e instanceof Call c) { List<Ex> l = new ArrayList<>(); for (Ex x : c.args()) l.add(f.apply(x)); return new Call(c.name(), l); }
        if (e instanceof Member m) return new Member(f.apply(m.e()), m.field());
        if (e instanceof Index i) return new Index(f.apply(i.e()), f.apply(i.i()));
        if (e instanceof Comma c) { List<Ex> l = new ArrayList<>(); for (Ex x : c.es()) l.add(f.apply(x)); return new Comma(l); }
        return e;
    }

    static void walk(Ex e, Consumer<Ex> f) {
        f.accept(e);
        map(e, x -> { walk(x, f); return x; });
    }

    static List<St> map(List<St> body, UnaryOperator<Ex> f) { List<St> out = new ArrayList<>(); for (St s : body) out.add(map(s, f)); return out; }

    static St map(St s, UnaryOperator<Ex> f) {
        if (s instanceof Block b) return new Block(map(b.body(), f));
        if (s instanceof Decl d) {
            List<Dcl> v = new ArrayList<>();
            for (Dcl x : d.vars()) v.add(new Dcl(x.name(), on(x.size(), f), x.sized(), on(x.init(), f)));
            return new Decl(d.quals(), d.type(), v);
        }
        if (s instanceof ExprSt x) return new ExprSt(f.apply(x.e()));
        if (s instanceof If i) return new If(f.apply(i.c()), map(i.a(), f), i.b() == null ? null : map(i.b(), f));
        if (s instanceof For l) return new For(map(l.init(), f), on(l.cond(), f), on(l.incr(), f), map(l.body(), f));
        if (s instanceof While w) return new While(f.apply(w.c()), map(w.body(), f));
        if (s instanceof DoWhile w) return new DoWhile(map(w.body(), f), f.apply(w.c()));
        if (s instanceof Switch w) return new Switch(f.apply(w.e()), (Block) map(w.body(), f));
        if (s instanceof CaseLabel c) return new CaseLabel(on(c.label(), f));
        if (s instanceof Ret r) return new Ret(on(r.e(), f));
        return s;
    }

    private static Ex on(Ex e, UnaryOperator<Ex> f) { return e == null ? null : f.apply(e); }

    static List<Ex> expressions(St s) {
        List<Ex> out = new ArrayList<>();
        if (s instanceof Decl d) for (Dcl v : d.vars()) { if (v.size() != null) out.add(v.size()); if (v.init() != null) out.add(v.init()); }
        if (s instanceof ExprSt x) out.add(x.e());
        if (s instanceof If i) out.add(i.c());
        if (s instanceof For l) { if (l.cond() != null) out.add(l.cond()); if (l.incr() != null) out.add(l.incr()); }
        if (s instanceof While w) out.add(w.c());
        if (s instanceof DoWhile w) out.add(w.c());
        if (s instanceof Switch w) out.add(w.e());
        if (s instanceof CaseLabel c && c.label() != null) out.add(c.label());
        if (s instanceof Ret r && r.e() != null) out.add(r.e());
        return out;
    }

    static void walkStatements(List<St> body, Consumer<St> f) { for (St s : body) walkStatement(s, f); }

    private static void walkStatement(St s, Consumer<St> f) {
        if (s == null) return;
        f.accept(s);
        if (s instanceof Block b) walkStatements(b.body(), f);
        if (s instanceof If i) { walkStatement(i.a(), f); walkStatement(i.b(), f); }
        if (s instanceof For l) { walkStatement(l.init(), f); walkStatement(l.body(), f); }
        if (s instanceof While w) walkStatement(w.body(), f);
        if (s instanceof DoWhile w) walkStatement(w.body(), f);
        if (s instanceof Switch w) walkStatement(w.body(), f);
    }

    static void walk(List<St> body, Consumer<Ex> f) {
        walkStatements(body, s -> { for (Ex e : expressions(s)) walk(e, f); });
    }

    /** Every function after the ones it calls, {@code main} last. */
    List<Fn> ordered() {
        List<Fn> out = new ArrayList<>();
        order("main", new HashSet<>(), out);
        return out;
    }

    private void order(String name, Set<String> seen, List<Fn> out) {
        if (!functions.containsKey(name) || !seen.add(name)) return;
        for (Fn f : functions.get(name)) walk(f.body(), e -> { if (e instanceof Call c) order(c.name(), seen, out); });
        out.addAll(functions.get(name));
    }
}
