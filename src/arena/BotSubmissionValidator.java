package arena;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;

public class BotSubmissionValidator {

    private static final class Rule {
        final String reason;
        final Pattern pattern;

        Rule(String reason, String regex) {
            this.reason = reason;
            this.pattern = Pattern.compile(regex, Pattern.DOTALL);
        }
    }

    private static final Set<String> ENGINE_FILES = Set.of(
        "Arena.java",
        "ArenaFrame.java",
        "BaseBot.java",
        "GameEngine.java",
        "Point.java",
        "BotSubmissionValidator.java",
        "Main.java"
    );

    private static final Set<String> ALLOWED_UTIL_CLASSES = Set.of(
        "*", "List", "ArrayList", "LinkedList", "Map", "HashMap", "TreeMap", "LinkedHashMap",
        "Set", "HashSet", "TreeSet", "LinkedHashSet", "Queue", "Deque", "ArrayDeque",
        "PriorityQueue", "Stack", "Collections", "Arrays", "Random", "Comparator",
        "Objects", "Optional", "Iterator", "BitSet", "EnumMap", "EnumSet", "AbstractMap"
    );

    private static final Set<String> ALLOWED_LANG_CLASSES = Set.of(
        "Math", "Integer", "Double", "Float", "Long", "Short", "Byte", "Boolean",
        "Character", "String", "Object", "Number", "Comparable", "Iterable", "StringBuilder"
    );

    private static final Set<String> ALLOWED_SYSTEM_MEMBERS = Set.of(
        "out", "err", "currentTimeMillis", "nanoTime", "arraycopy", "identityHashCode"
    );

    private static final Pattern UNICODE_ESCAPE = Pattern.compile("\\\\u[0-9a-fA-F]{4}");
    private static final Pattern IMPORT_STMT = Pattern.compile("\\bimport\\s+(?:static\\s+)?([A-Za-z0-9_.*\\s]+?);");
    private static final Pattern QUALIFIED_PKG = Pattern.compile("\\b(java|javax|sun|jdk|com\\.sun|org\\.w3c|org\\.xml|org\\.ietf|org\\.omg)\\s*\\.\\s*([A-Za-z0-9_$.\\s]+)");
    private static final Pattern SYSTEM_MEMBER = Pattern.compile("\\bSystem\\s*\\.\\s*([A-Za-z0-9_]+)");

    private static final List<Rule> FORBIDDEN_BODY_RULES = List.of(
        // No-import reflection & dynamic loading
        new Rule("Reflection / introspection call",
            "\\b(getClass|getSuperclass|getInterfaces|getClassLoader|getDeclaredField|getDeclaredFields|getDeclaredMethod|getDeclaredMethods|getDeclaredConstructor|getDeclaredConstructors|getField|getFields|getMethod|getMethods|getConstructor|getConstructors|setAccessible|newInstance|forName|MethodHandles|VarHandle|Unsafe|ClassLoader|Instrumentation|ScriptEngine)\\b"),
        new Rule("Reflective invocation", "\\.\\s*invoke\\s*\\("),

        // Hidden threads & concurrency
        new Rule("Threading / concurrency API",
            "\\b(Thread|Runnable|Callable|Executor|ExecutorService|Executors|ForkJoinPool|CompletableFuture|Timer|TimerTask|Process|ProcessBuilder|Runtime)\\b"),
        new Rule("Parallel stream execution", "\\bparallelStream\\s*\\(|\\.\\s*parallel\\s*\\("),

        // Engine internals & AWT/Swing UI access
        new Rule("Engine internal / UI access",
            "\\b(ArenaFrame|BotState|BotSubmissionValidator|EventQueue|SwingUtilities|Toolkit|KeyboardFocusManager)\\b"),
        new Rule("Direct Arena member access (only Arena.GRID_SIZE is allowed)",
            "\\bArena\\s*\\.\\s*(?!GRID_SIZE\\b)[A-Za-z0-9_]+"),
        new Rule("Shadowing engine class",
            "\\b(?:class|interface|enum|record)\\s+(Arena|ArenaFrame|BaseBot|BotAction|MoveType|Point|BotState|BotSubmissionValidator)\\b"),

        // Static initializers, native code, finalizers
        new Rule("Static initializer block", "\\bstatic\\s*\\{"),
        new Rule("Native code declaration", "\\bnative\\b"),
        new Rule("Finalizer override", "\\bvoid\\s+finalize\\s*\\("),

        // Overriding protected/engine methods
        new Rule("Overriding takeDamage", "\\bvoid\\s+takeDamage\\s*\\("),
        new Rule("Overriding distanceTo", "\\bint\\s+distanceTo\\s*\\("),
        new Rule("Overriding getDirectionTo", "\\bString\\s+getDirectionTo\\s*\\("),

        // Direct tampering with BaseBot stat fields
        new Rule("Direct stat mutation",
            "\\b(?:this|super)\\s*\\.\\s*(hp|maxHp|ammo|visionRange|damage|kills|damageDealt|cratesCollected|deathTurn|isAlive|pos)\\s*(?:[+\\-*/%&|^]?=(?!=)|\\+\\+|--)")
    );

    public static List<String> validateFile(Path file) throws IOException {
        List<String> violations = new ArrayList<>();
        String rawSource = Files.readString(file, StandardCharsets.UTF_8);

        // 1. Reject Unicode escapes on raw source (javac processes these before comments)
        Matcher uni = UNICODE_ESCAPE.matcher(rawSource);
        while (uni.find()) {
            violations.add("Line " + lineNumberAt(rawSource, uni.start())
                + ": Unicode escape sequence not allowed (" + uni.group() + ")");
        }

        // 2. Strip comments and blank out string/char/text-block contents while keeping line numbers
        String clean = stripCommentsAndLiterals(rawSource);

        // 3. Enforce strict import allowlist (works across multiline imports)
        Matcher imp = IMPORT_STMT.matcher(clean);
        StringBuffer bodyBuilder = new StringBuffer();
        while (imp.find()) {
            String target = imp.group(1).replaceAll("\\s+", "");
            if (!isAllowedImport(target)) {
                violations.add("Line " + lineNumberAt(clean, imp.start())
                    + ": Disallowed import '" + target + "'");
            }
            // Replace import with same number of newlines so line numbers stay exact
            imp.appendReplacement(bodyBuilder, Matcher.quoteReplacement(preserveNewlines(imp.group())));
        }
        imp.appendTail(bodyBuilder);
        String body = bodyBuilder.toString();

        // 4. Reject disallowed fully-qualified package usage in body
        Matcher pkg = QUALIFIED_PKG.matcher(body);
        while (pkg.find()) {
            String fullRef = (pkg.group(1) + "." + pkg.group(2)).replaceAll("\\s+", "");
            if (!isAllowedQualifiedRef(fullRef)) {
                violations.add("Line " + lineNumberAt(body, pkg.start())
                    + ": Disallowed qualified package reference '" + fullRef + "'");
            }
        }

        // 5. Restrict System.* calls to safe members
        Matcher sys = SYSTEM_MEMBER.matcher(body);
        while (sys.find()) {
            String member = sys.group(1);
            if (!ALLOWED_SYSTEM_MEMBERS.contains(member)) {
                violations.add("Line " + lineNumberAt(body, sys.start())
                    + ": Disallowed System member 'System." + member + "'");
            }
        }

        // 6. Run multiline-aware body rules
        for (Rule rule : FORBIDDEN_BODY_RULES) {
            Matcher m = rule.pattern.matcher(body);
            while (m.find()) {
                String snippet = m.group().replaceAll("\\s+", " ").trim();
                violations.add("Line " + lineNumberAt(body, m.start())
                    + ": " + rule.reason + " ('" + snippet + "')");
            }
        }

        return violations;
    }

    private static boolean isAllowedImport(String target) {
        if (target.equals("java.awt.Color")) return true;
        if (target.equals("java.lang.Math") || target.startsWith("java.lang.Math.")) return true;
        if (target.equals("arena.*") || target.equals("arena.BaseBot") ||
            target.equals("arena.Point") || target.equals("arena.BotAction") ||
            target.equals("arena.MoveType")) {
            return true;
        }
        if (target.startsWith("java.util.")) {
            String rest = target.substring("java.util.".length());
            int dot = rest.indexOf('.');
            String top = (dot == -1) ? rest : rest.substring(0, dot);
            // Allow java.util.* and safe collection classes, but never subpackages like java.util.concurrent
            return ALLOWED_UTIL_CLASSES.contains(top) && !rest.startsWith("concurrent");
        }
        return false;
    }

    private static boolean isAllowedQualifiedRef(String ref) {
        if (ref.equals("java.awt.Color") || ref.startsWith("java.awt.Color.")) return true;
        if (ref.startsWith("java.lang.")) {
            String rest = ref.substring("java.lang.".length());
            int dot = rest.indexOf('.');
            String cls = (dot == -1) ? rest : rest.substring(0, dot);
            return ALLOWED_LANG_CLASSES.contains(cls);
        }
        if (ref.startsWith("java.util.")) {
            String rest = ref.substring("java.util.".length());
            int dot = rest.indexOf('.');
            String cls = (dot == -1) ? rest : rest.substring(0, dot);
            return ALLOWED_UTIL_CLASSES.contains(cls) && !cls.equals("*");
        }
        return false;
    }

    private static String stripCommentsAndLiterals(String src) {
        StringBuilder out = new StringBuilder(src.length());
        int n = src.length();
        boolean inLineComment = false;
        boolean inBlockComment = false;
        boolean inString = false;
        boolean inTextBlock = false;
        boolean inChar = false;

        for (int i = 0; i < n; i++) {
            char c = src.charAt(i);
            char next = (i + 1 < n) ? src.charAt(i + 1) : '\0';
            char next2 = (i + 2 < n) ? src.charAt(i + 2) : '\0';

            if (inLineComment) {
                if (c == '\n') { inLineComment = false; out.append('\n'); }
                else out.append(' ');
            } else if (inBlockComment) {
                if (c == '*' && next == '/') { inBlockComment = false; out.append("  "); i++; }
                else out.append(c == '\n' ? '\n' : ' ');
            } else if (inTextBlock) {
                if (c == '\\' && i + 1 < n) {
                    out.append(' ').append(next == '\n' ? '\n' : ' ');
                    i++;
                } else if (c == '"' && next == '"' && next2 == '"') {
                    inTextBlock = false;
                    out.append("\"\"\"");
                    i += 2;
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
            } else if (inString) {
                if (c == '\\' && i + 1 < n) {
                    out.append("  ");
                    i++;
                } else if (c == '"') {
                    inString = false;
                    out.append('"');
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
            } else if (inChar) {
                if (c == '\\' && i + 1 < n) {
                    out.append("  ");
                    i++;
                } else if (c == '\'') {
                    inChar = false;
                    out.append('\'');
                } else {
                    out.append(c == '\n' ? '\n' : ' ');
                }
            } else {
                if (c == '/' && next == '/') {
                    inLineComment = true; out.append("  "); i++;
                } else if (c == '/' && next == '*') {
                    inBlockComment = true; out.append("  "); i++;
                } else if (c == '"' && next == '"' && next2 == '"') {
                    inTextBlock = true; out.append("\"\"\""); i += 2;
                } else if (c == '"') {
                    inString = true; out.append('"');
                } else if (c == '\'') {
                    inChar = true; out.append('\'');
                } else {
                    out.append(c);
                }
            }
        }
        return out.toString();
    }

    private static int lineNumberAt(String text, int index) {
        int line = 1;
        for (int i = 0; i < index && i < text.length(); i++) {
            if (text.charAt(i) == '\n') line++;
        }
        return line;
    }

    private static String preserveNewlines(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            sb.append(s.charAt(i) == '\n' ? '\n' : ' ');
        }
        return sb.toString();
    }

    public static Map<Path, List<String>> validatePath(Path target) throws IOException {
        Map<Path, List<String>> report = new LinkedHashMap<>();
        if (Files.isRegularFile(target)) {
            report.put(target, validateFile(target));
            return report;
        }

        try (Stream<Path> walk = Files.walk(target)) {
            List<Path> javaFiles = walk
                .filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".java"))
                .filter(p -> !ENGINE_FILES.contains(p.getFileName().toString()))
                .sorted()
                .toList();

            for (Path file : javaFiles) {
                report.put(file, validateFile(file));
            }
        }
        return report;
    }

    public static void main(String[] args) throws IOException {
        Path target = (args.length > 0) ? Paths.get(args[0]) : Paths.get(".");
        Map<Path, List<String>> results = validatePath(target);

        boolean anyFailed = false;
        for (Map.Entry<Path, List<String>> entry : results.entrySet()) {
            Path file = entry.getKey();
            List<String> violations = entry.getValue();
            if (violations.isEmpty()) {
                System.out.println("[PASS] " + file.getFileName());
            } else {
                anyFailed = true;
                System.out.println("[FAIL] " + file.getFileName());
                for (String v : violations) {
                    System.out.println("   - " + v);
                }
            }
        }

        if (anyFailed) System.exit(1);
    }
}