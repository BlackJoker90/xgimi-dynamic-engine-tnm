package com.xgimi.dynamicengine;

import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import javax.lang.model.type.TypeMirror;
import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;

/**
 * The compiler accepts a String.format whose values do not fit its text, and the app then dies when the line is shown.
 * Reads the whole source for that, because the screens themselves run on a projector only.
 */
final class FormatTests {
    private static final Pattern PLACEHOLDER = Pattern.compile("%[-#+ 0,(]*\\d*(?:\\.\\d+)?([a-zA-Z%])");

    private FormatTests() {}

    static void run() throws Exception {
        List<File> files = new ArrayList<>();
        for (String root : new String[]{"src", "build/gen"}) {
            try (Stream<Path> all = Files.walk(Paths.get(root))) {
                files.addAll(all.filter(p -> p.toString().endsWith(".java")).map(Path::toFile).collect(Collectors.toList()));
            }
        }
        List<String> wrong = new ArrayList<>();
        int read = scan(files, wrong);
        DynamicEngineUnitTests.check("Every formatted text gets the values it asks for: " + wrong, read > 40 && wrong.isEmpty());
    }

    private static int scan(List<File> files, List<String> wrong) throws Exception {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        StandardJavaFileManager fm = compiler.getStandardFileManager(null, null, null);
        JavacTask task = (JavacTask) compiler.getTask(null, fm, d -> { },
                List.of("-proc:none", "-cp", System.getProperty("java.class.path")), null, fm.getJavaFileObjectsFromFiles(files));
        Iterable<? extends CompilationUnitTree> units = task.parse();
        task.analyze();
        Trees trees = Trees.instance(task);
        int[] read = new int[1];
        for (CompilationUnitTree unit : units) {
            new TreePathScanner<Void, Void>() {
                private TypeMirror type(ExpressionTree e) { return trees.getTypeMirror(new TreePath(getCurrentPath(), e)); }

                @Override public Void visitMethodInvocation(MethodInvocationTree call, Void v) {
                    if (call.getMethodSelect().toString().equals("String.format")) {
                        read[0]++;
                        List<? extends ExpressionTree> args = call.getArguments();
                        int text = String.valueOf(type(args.get(0))).equals("java.util.Locale") ? 1 : 0;
                        List<String> values = new ArrayList<>();
                        for (ExpressionTree e : args.subList(text + 1, args.size())) values.add(String.valueOf(type(e)));
                        String error = mismatch(constant(args.get(text)), values);
                        if (error != null) {
                            wrong.add(new File(unit.getSourceFile().getName()).getName() + ":" + unit.getLineMap()
                                    .getLineNumber(trees.getSourcePositions().getStartPosition(unit, call)) + " " + error);
                        }
                    }
                    return super.visitMethodInvocation(call, v);
                }
            }.scan(unit, null);
        }
        return read[0];
    }

    /** The text of "a" + "b", or null if part of it is only known when the app runs. */
    private static String constant(ExpressionTree e) {
        if (e instanceof LiteralTree) return String.valueOf(((LiteralTree) e).getValue());
        if (e.getKind() != Tree.Kind.PLUS) return null;
        String left = constant(((BinaryTree) e).getLeftOperand());
        String right = constant(((BinaryTree) e).getRightOperand());
        return left == null || right == null ? null : left + right;
    }

    /** What is wrong, or null. */
    private static String mismatch(String text, List<String> values) {
        if (text == null) return "text is not a constant";
        List<Character> wanted = new ArrayList<>();
        for (Matcher m = PLACEHOLDER.matcher(text); m.find(); ) {
            char kind = m.group(1).charAt(0);
            if (kind != '%' && kind != 'n') wanted.add(kind);
        }
        if (wanted.size() != values.size()) return wanted.size() + " placeholders, " + values.size() + " values";
        for (int i = 0; i < values.size(); i++) {
            String type = values.get(i);
            boolean whole = type.matches("byte|short|int|long|java\\.lang\\.(Byte|Short|Integer|Long)");
            boolean broken = type.matches("float|double|java\\.lang\\.(Float|Double)");
            char kind = wanted.get(i);
            if (kind == 'd' || kind == 'x' || kind == 'X' ? !whole : kind == 'f' || kind == 'e' ? !broken : false) {
                return "%" + kind + " gets " + type;
            }
        }
        return null;
    }
}
