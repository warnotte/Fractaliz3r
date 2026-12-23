package org.fractalizer.engine;

import java.util.*;

import org.fractalizer.engine.FloatFloatSource.*;
import org.fractalizer.engine.ShaderReducer.*;
import org.fractalizer.engine.ShaderReducer.Fn;
import org.fractalizer.engine.ShaderReducer.Param;

/**
 * A reduced program (ShaderReducer) written as GLSL ES 3.00, the language of WebGL 2.
 *
 * What the desktop language allows and this one does not is written out: an integer used
 * where a float is expected gets its conversion, a local {@code const} whose value is not a
 * constant expression loses the word, a name the language reserves gets an underscore.
 */
final class EsslWriter {

    /** Words GLSL ES 3.00 keeps for itself and a desktop shader may use as names. */
    private static final Set<String> RESERVED = Set.of("active", "asm", "attribute", "cast", "class", "coherent", "common", "enum", "extern",
            "external", "filter", "fixed", "goto", "half", "hvec2", "hvec3", "hvec4", "fvec2", "fvec3", "fvec4", "inline", "input", "interface",
            "long", "namespace", "noinline", "noperspective", "output", "partition", "patch", "public", "readonly", "resource", "restrict",
            "sample", "short", "sizeof", "static", "subroutine", "superp", "template", "this", "typedef", "union", "unsigned", "using",
            "varying", "volatile", "writeonly", "double");

    private final ShaderReducer program;
    private final Map<String, String> external;           // names the host declares, with their types
    private final Deque<Map<String, String>> scopes = new ArrayDeque<>();
    private final Deque<Set<String>> constants = new ArrayDeque<>();

    EsslWriter(ShaderReducer program, Map<String, String> external) {
        this.program = program;
        this.external = external;
    }

    static String safe(String name) { return RESERVED.contains(name) || name.contains("__") ? name.replace("__", "_") + "_" : name; }

    // =====================================================================================
    // Types: a GLSL type name, "T[]" for an array, null when unknown
    // =====================================================================================

    private record Typed(Ex e, String t) {}

    private static final Set<String> SCALARS = Set.of("float", "int", "uint", "bool");
    private static final Set<String> COMPARE = Set.of("<", ">", "<=", ">=", "==", "!=", "&&", "||", "^^");

    static String base(String t) {
        if (t == null) return null;
        if (SCALARS.contains(t)) return t;
        if (t.matches("vec[234]|mat[234](x[234])?")) return "float";
        if (t.matches("ivec[234]")) return "int";
        if (t.matches("uvec[234]")) return "uint";
        if (t.matches("bvec[234]")) return "bool";
        return null;
    }

    static int size(String t) { return t != null && t.matches("[iub]?vec[234]") ? t.charAt(t.length() - 1) - '0' : 1; }

    static String vector(String base, int n) {
        if (n == 1) return base;
        return switch (base) { case "int" -> "ivec"; case "uint" -> "uvec"; case "bool" -> "bvec"; default -> "vec"; } + n;
    }

    private static boolean isType(String n) { return base(n) != null; }

    private String lookup(String name) {
        for (Map<String, String> s : scopes) if (s.containsKey(name)) return s.get(name);
        Global g = program.globals.get(name);
        if (g != null) return g.isArray() ? g.type() + "[]" : g.type();
        return external.get(name);
    }

    /** The expression as a value over {@code to} ("float", "uint"), converted only if it is not one. */
    private static Ex as(Typed v, String to) {
        String from = base(v.t());
        if (from == null || to == null || from.equals(to) || from.equals("bool") || to.equals("bool") || to.equals("int")) return v.e();
        if (from.equals("float")) return v.e();
        return literal(v.e(), to) instanceof Ex x ? x : new Call(vector(to, size(v.t())), List.of(v.e()));
    }

    private static Ex literal(Ex e, String to) {
        if (e instanceof Lit l && l.text().matches("\\d+u?")) return new Lit(l.text().replace("u", "") + (to.equals("float") ? ".0" : "u"));
        if (e instanceof Un u && u.op().equals("-") && to.equals("float") && literal(u.e(), to) instanceof Ex x) return new Un("-", x);
        return null;
    }

    private static String wider(String a, String b) {
        if (a == null || b == null) return null;
        if (a.equals("float") || b.equals("float")) return "float";
        return a.equals("uint") || b.equals("uint") ? "uint" : a;
    }

    private Typed typed(Ex e) {
        if (e instanceof Lit l) {
            String s = l.text();
            if (s.startsWith("0x") || s.startsWith("0X")) return new Typed(e, s.endsWith("u") ? "uint" : "int");
            return new Typed(e, s.endsWith("u") || s.endsWith("U") ? "uint" : s.matches("\\d+") ? "int" : "float");
        }
        if (e instanceof Id i) return new Typed(e, i.name().equals("true") || i.name().equals("false") ? "bool" : lookup(i.name()));
        if (e instanceof Un u) { Typed x = typed(u.e()); return new Typed(new Un(u.op(), x.e()), u.op().equals("!") ? "bool" : x.t()); }
        if (e instanceof Post p) { Typed x = typed(p.e()); return new Typed(new Post(p.op(), x.e()), x.t()); }
        if (e instanceof Bin b) return binary(b.op(), typed(b.a()), typed(b.b()));
        if (e instanceof Tern t) {
            Typed a = typed(t.a()), b = typed(t.b());
            String to = wider(base(a.t()), base(b.t()));
            return new Typed(new Tern(typed(t.c()).e(), as(a, to), as(b, to)), to == null ? a.t() : vector(to, size(a.t())));
        }
        if (e instanceof Asg a) {
            Typed l = typed(a.lhs()), r = typed(a.rhs());
            boolean shift = a.op().equals("<<=") || a.op().equals(">>=");
            return new Typed(new Asg(a.op(), l.e(), shift ? r.e() : as(r, base(l.t()))), l.t());
        }
        if (e instanceof Member m) {
            Typed x = typed(m.e());
            Struct s = program.structs.get(x.t());
            String t = null;
            if (s != null) { for (Decl d : s.fields()) for (Dcl v : d.vars()) if (v.name().equals(m.field())) t = v.sized() ? d.type() + "[]" : d.type(); }
            else if (base(x.t()) != null) t = vector(base(x.t()), m.field().length());
            return new Typed(new Member(x.e(), m.field()), t);
        }
        if (e instanceof Index i) {
            Typed x = typed(i.e());
            String t = x.t() == null ? null : x.t().endsWith("[]") ? x.t().substring(0, x.t().length() - 2)
                    : x.t().startsWith("mat") ? "vec" + x.t().charAt(x.t().length() - 1) : base(x.t());
            return new Typed(new Index(x.e(), typed(i.i()).e()), t);
        }
        if (e instanceof Comma c) {
            List<Ex> l = new ArrayList<>();
            String t = null;
            for (Ex x : c.es()) { Typed y = typed(x); l.add(y.e()); t = y.t(); }
            return new Typed(new Comma(l), t);
        }
        return call((Call) e);
    }

    private static Typed binary(String op, Typed a, Typed b) {
        boolean shift = op.equals("<<") || op.equals(">>");
        String to = shift ? null : wider(base(a.t()), base(b.t()));
        Ex e = shift ? new Bin(op, a.e(), b.e()) : new Bin(op, as(a, to), as(b, to));
        if (COMPARE.contains(op)) return new Typed(e, "bool");
        if (shift) return new Typed(e, a.t());
        if (to == null) return new Typed(e, null);
        boolean ma = a.t().startsWith("mat"), mb = b.t().startsWith("mat");
        if (ma || mb) {
            if (op.equals("*") && ma && size(b.t()) > 1) return new Typed(e, b.t());
            if (op.equals("*") && mb && size(a.t()) > 1) return new Typed(e, a.t());
            return new Typed(e, ma ? a.t() : b.t());
        }
        return new Typed(e, vector(to, Math.max(size(a.t()), size(b.t()))));
    }

    private Typed call(Call c) {
        List<Typed> args = new ArrayList<>();
        for (Ex x : c.args()) args.add(typed(x));
        String name = c.name();
        int bracket = name.indexOf('[');
        if (bracket > 0) {
            String elem = name.substring(0, bracket);
            return new Typed(new Call(name, all(args, base(elem))), elem + "[]");
        }
        if (isType(name)) return new Typed(new Call(name, all(args, null)), name);
        Struct s = program.structs.get(name);
        if (s != null) {
            List<Ex> out = new ArrayList<>();
            for (Decl d : s.fields()) for (int k = 0; k < d.vars().size() && out.size() < args.size(); k++) out.add(as(args.get(out.size()), base(d.type())));
            return new Typed(new Call(name, out), name);
        }
        List<Fn> fs = program.functions.get(name);
        if (fs != null) {
            Fn f = overload(fs, args);
            List<Ex> out = new ArrayList<>();
            for (int k = 0; k < args.size(); k++) {
                Param p = k < f.params().size() ? f.params().get(k) : null;
                out.add(p == null || p.writes() ? args.get(k).e() : as(args.get(k), base(p.type())));
            }
            return new Typed(new Call(name, out), f.ret());
        }
        return builtin(name, args);
    }

    private static Fn overload(List<Fn> fs, List<Typed> args) {
        Fn best = fs.get(0);
        int score = -1;
        for (Fn f : fs) {
            if (f.params().size() != args.size()) continue;
            int n = 0;
            for (int k = 0; k < args.size(); k++) {
                String want = f.params().get(k).type(), have = args.get(k).t();
                if (want.equals(have)) n += 2; else if (base(want) != null && base(have) != null && size(want) == size(have)) n++;
            }
            if (n > score) { score = n; best = f; }
        }
        return best;
    }

    private static List<Ex> all(List<Typed> args, String to) {
        List<Ex> out = new ArrayList<>();
        for (Typed a : args) out.add(to == null ? a.e() : as(a, to));
        return out;
    }

    private static Typed builtin(String name, List<Typed> args) {
        String first = args.isEmpty() ? null : args.get(0).t();
        if (name.startsWith("texture") || name.startsWith("texelFetch")) {
            return new Typed(new Call(name, all(args, null)), name.equals("textureSize") ? "ivec2" : "vec4");
        }
        switch (name) {
            case "floatBitsToUint": return new Typed(new Call(name, all(args, "float")), vector("uint", size(first)));
            case "floatBitsToInt": return new Typed(new Call(name, all(args, "float")), vector("int", size(first)));
            case "uintBitsToFloat": case "intBitsToFloat": return new Typed(new Call(name, all(args, null)), vector("float", size(first)));
            case "any": case "all": return new Typed(new Call(name, all(args, null)), "bool");
            case "not": return new Typed(new Call(name, all(args, null)), first);
            default:
        }
        // The family of the arguments: integers stay integers only where the function has an integer form.
        String to = args.isEmpty() ? null : base(first);
        for (Typed a : args) if (!"bool".equals(base(a.t()))) to = wider(to, base(a.t()));
        boolean relational = Set.of("lessThan", "lessThanEqual", "greaterThan", "greaterThanEqual", "equal", "notEqual").contains(name);
        if (to != null && !relational && !Set.of("abs", "sign", "min", "max", "clamp").contains(name)) to = "float";
        Call c = new Call(name, all(args, to));
        if (relational || name.equals("isnan") || name.equals("isinf")) return new Typed(c, vector("bool", size(first)));
        if (Set.of("length", "distance", "dot", "determinant").contains(name)) return new Typed(c, "float");
        if (name.equals("outerProduct")) return new Typed(c, "mat" + size(first));
        if (to == null) return new Typed(c, first);
        if (first.startsWith("mat")) return new Typed(c, first);
        int n = 1;                                     // step(float, vec3), max(vec3, float): the widest
        for (Typed a : args) n = Math.max(n, size(a.t()));
        return new Typed(c, vector(to, n));
    }

    // =====================================================================================
    // Text
    // =====================================================================================

    private boolean constant(Ex e) {
        boolean[] ok = {true};
        ShaderReducer.walk(e, x -> {
            if (x instanceof Asg || x instanceof Post) ok[0] = false;
            if (x instanceof Call c && program.functions.containsKey(c.name())) ok[0] = false;
            if (x instanceof Call c && c.name().startsWith("tex")) ok[0] = false;
            if (x instanceof Id i && !isConstant(i.name())) ok[0] = false;
        });
        return ok[0];
    }

    private boolean isConstant(String name) {
        if (name.equals("true") || name.equals("false")) return true;
        Iterator<Set<String>> c = constants.iterator();
        for (Map<String, String> s : scopes) { boolean yes = c.next().contains(name); if (s.containsKey(name)) return yes; }
        Global g = program.globals.get(name);
        return g != null && g.constant();
    }

    private static int prec(Ex e) {
        if (e instanceof Comma) return -2;
        if (e instanceof Asg) return -1;
        if (e instanceof Tern) return 0;
        if (e instanceof Bin b) return FloatFloatSource.PREC.get(b.op());
        if (e instanceof Un) return 20;
        return 30;
    }

    private static String wrap(Ex e, int least) { String s = text(e); return prec(e) < least ? "(" + s + ")" : s; }

    static String text(Ex e) {
        if (e instanceof Lit l) return l.text().replaceAll("[fF]$", "").replaceAll("^(\\d+\\.\\d*?)0+$", "$1").replaceAll("\\.$", ".0");
        if (e instanceof Id i) return safe(i.name());
        if (e instanceof Un u) return u.op() + (u.e() instanceof Un ? "(" + text(u.e()) + ")" : wrap(u.e(), 20));
        if (e instanceof Post p) return wrap(p.e(), 30) + p.op();
        if (e instanceof Bin b) { int k = prec(b); return wrap(b.a(), k) + " " + b.op() + " " + wrap(b.b(), k + 1); }
        if (e instanceof Tern t) return wrap(t.c(), 1) + " ? " + wrap(t.a(), 0) + " : " + wrap(t.b(), 0);
        if (e instanceof Asg a) return wrap(a.lhs(), 20) + " " + a.op() + " " + wrap(a.rhs(), -1);
        if (e instanceof Member m) return wrap(m.e(), 30) + "." + safe(m.field());
        if (e instanceof Index i) return wrap(i.e(), 30) + "[" + text(i.i()) + "]";
        List<String> parts = new ArrayList<>();
        for (Ex x : e instanceof Call c ? c.args() : ((Comma) e).es()) parts.add(wrap(x, -1));
        return e instanceof Call c ? safe(c.name()) + "(" + String.join(", ", parts) + ")" : String.join(", ", parts);
    }

    String struct(Struct s) {
        StringBuilder b = new StringBuilder("struct " + safe(s.name()) + " {\n");
        for (Decl d : s.fields()) {
            List<String> v = new ArrayList<>();
            for (Dcl x : d.vars()) v.add(safe(x.name()) + (x.sized() ? "[" + text(x.size()) + "]" : ""));
            b.append('\t').append(safe(d.type())).append(' ').append(String.join(", ", v)).append(";\n");
        }
        return b.append("};\n").toString();
    }

    String global(Global g) {
        String size = !g.isArray() ? "" : "[" + (g.array() == null ? "" : text(g.array())) + "]";
        if (g.init() != null && !constant(g.init())) throw new FloatFloatSource.Unsupported("the value of " + g.name());
        String init = g.init() == null ? "" : " = " + text(as(typed(g.init()), base(g.type())));
        return (g.constant() ? "const " : "") + safe(g.type()) + " " + safe(g.name()) + size + init + ";\n";
    }

    String function(Fn f, String name) {
        List<String> ps = new ArrayList<>();
        open();
        for (Param p : f.params()) {
            String q = p.quals().contains("inout") ? "inout " : p.quals().contains("out") ? "out " : "";
            ps.add(q + safe(p.type()) + " " + safe(p.name()) + (p.size() == null ? "" : "[" + text(p.size()) + "]"));
            scopes.peek().put(p.name(), p.size() == null ? p.type() : p.type() + "[]");
        }
        StringBuilder b = new StringBuilder(safe(f.ret()) + " " + safe(name) + "(" + String.join(", ", ps) + ") {\n");
        for (St s : f.body()) statement(s, 1, f, b);
        close();
        return b.append("}\n").toString();
    }

    private void open() { scopes.push(new HashMap<>()); constants.push(new HashSet<>()); }

    private void close() { scopes.pop(); constants.pop(); }

    private void statement(St s, int depth, Fn f, StringBuilder b) {
        String in = "\t".repeat(depth);
        if (s instanceof Decl d) b.append(in).append(declaration(d)).append(";\n");
        else if (s instanceof ExprSt x) b.append(in).append(text(typed(x.e()).e())).append(";\n");
        else if (s instanceof Ret r) b.append(in).append(r.e() == null ? "return" : "return " + text(as(typed(r.e()), base(f.ret())))).append(";\n");
        else if (s instanceof Jump j) b.append(in).append(j.kw()).append(";\n");
        else if (s instanceof Block x) { b.append(in).append('{'); block(x, depth, f, b); b.append('\n'); }
        else if (s instanceof If i) { b.append(in); branch(i, depth, f, b); b.append('\n'); }
        else if (s instanceof While w) { b.append(in).append("while (").append(text(typed(w.c()).e())).append(") {"); block(w.body(), depth, f, b); b.append('\n'); }
        else if (s instanceof DoWhile w) { b.append(in).append("do {"); block(w.body(), depth, f, b); b.append(" while (").append(text(typed(w.c()).e())).append(");\n"); }
        else if (s instanceof For l) {
            open();
            b.append(in).append("for (");
            if (l.init() instanceof Decl d) b.append(declaration(d)); else if (l.init() instanceof ExprSt x) b.append(text(typed(x.e()).e()));
            b.append(l.cond() == null ? ";" : "; " + text(typed(l.cond()).e())).append(l.incr() == null ? ";" : "; " + text(typed(l.incr()).e())).append(") {");
            block(l.body(), depth, f, b);
            b.append('\n');
            close();
        } else if (s instanceof Switch w) {
            b.append(in).append("switch (").append(text(typed(w.e()).e())).append(") {\n");
            open();
            for (St x : w.body().body()) {
                if (x instanceof CaseLabel c) b.append(in).append('\t').append(c.label() == null ? "default" : "case " + text(typed(c.label()).e())).append(":\n");
                else statement(x, depth + 2, f, b);
            }
            close();
            b.append(in).append("}\n");
        }
    }

    private void branch(If i, int depth, Fn f, StringBuilder b) {
        b.append("if (").append(text(typed(i.c()).e())).append(") {");
        block(i.a(), depth, f, b);
        if (i.b() == null) return;
        b.append(" else ");
        if (i.b() instanceof If e) branch(e, depth, f, b);
        else { b.append('{'); block(i.b(), depth, f, b); }
    }

    /** What stands between braces, the opening one written already. */
    private void block(St s, int depth, Fn f, StringBuilder b) {
        List<St> body = s instanceof Block x ? x.body() : List.of(s);
        open();
        if (body.size() == 1 && (body.get(0) instanceof Jump || body.get(0) instanceof Ret || body.get(0) instanceof ExprSt)) {
            StringBuilder one = new StringBuilder();
            statement(body.get(0), 0, f, one);
            if (one.length() < 60) { b.append(' ').append(one.toString().trim()).append(" }"); close(); return; }
        }
        b.append('\n');
        for (St x : body) statement(x, depth + 1, f, b);
        close();
        b.append("\t".repeat(depth)).append('}');
    }

    private String declaration(Decl d) {
        List<String> vars = new ArrayList<>();
        boolean constant = d.quals().contains("const");
        for (Dcl v : d.vars()) constant &= v.init() != null && constant(v.init());
        for (Dcl v : d.vars()) {
            String size = v.sized() ? "[" + (v.size() == null ? "" : text(v.size())) + "]" : "";
            String init = v.init() == null ? "" : " = " + text(as(typed(v.init()), base(d.type())));
            vars.add(safe(v.name()) + size + init);
            scopes.peek().put(v.name(), v.sized() ? d.type() + "[]" : d.type());
            if (constant) constants.peek().add(v.name());
        }
        return (constant ? "const " : "") + safe(d.type()) + " " + String.join(", ", vars);
    }
}
