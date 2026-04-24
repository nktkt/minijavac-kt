package minijava.e2e

import minijava.DiagnosticSink
import minijava.codegen.emit
import minijava.opt.optimize
import minijava.parse.lex
import minijava.parse.parse
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.lang.reflect.InvocationTargetException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * End-to-end tests for the MiniJava compiler.
 *
 * Each test compiles a small MiniJava source to JVM bytecode, defines the class
 * via an in-memory ClassLoader, reflectively invokes `main(String[])` and
 * asserts the captured stdout.
 */
class EndToEndTest {

    // ------------------------------------------------------------------
    // Infrastructure
    // ------------------------------------------------------------------

    private class BytesClassLoader(parent: ClassLoader) : ClassLoader(parent) {
        fun define(name: String, bytes: ByteArray): Class<*> =
            defineClass(name, bytes, 0, bytes.size)
    }

    /** Compile one MiniJava source to raw class bytes; fail on any diagnostic. */
    private fun compile(src: String, className: String, runOptimizer: Boolean): ByteArray {
        val fileName = "$className.java"
        val sink = DiagnosticSink(fileName)
        val tokens = lex(src, sink)
        assertFalse(
            sink.hasErrors,
            "lex errors: ${sink.all.joinToString { it.message }}",
        )
        val unit = parse(tokens, sink)
            ?: fail("parse returned null: ${sink.all.joinToString { it.message }}")
        assertFalse(
            sink.hasErrors,
            "parse errors: ${sink.all.joinToString { it.message }}",
        )
        analyzeAndCheck(unit, className, sink)
        if (runOptimizer) optimize(unit)
        return emit(unit, fileName)
    }

    private fun analyzeAndCheck(
        unit: minijava.ast.CompilationUnit,
        className: String,
        sink: DiagnosticSink,
    ) {
        minijava.sema.analyze(unit, className, sink)
        assertFalse(
            sink.hasErrors,
            "sema errors: ${sink.all.joinToString { it.message }}",
        )
    }

    /** Load class bytes and call `main(String[])`, returning captured stdout. */
    private fun runBytes(bytes: ByteArray, className: String): String {
        val loader = BytesClassLoader(Thread.currentThread().contextClassLoader)
        val cls = loader.define(className, bytes)
        val main = cls.getDeclaredMethod("main", Array<String>::class.java)
        val oldOut = System.out
        val buf = ByteArrayOutputStream()
        System.setOut(PrintStream(buf, true, Charsets.UTF_8))
        try {
            main.invoke(null, arrayOf<String>())
        } finally {
            System.setOut(oldOut)
        }
        return buf.toString(Charsets.UTF_8)
    }

    /** Compile (optimized) + load + run main; return stdout. */
    private fun runMainOptimized(src: String, className: String): String {
        val bytes = compile(src, className, runOptimizer = true)
        return runBytes(bytes, className)
    }

    /** Compile (no optimizer) + load + run main; return stdout. */
    private fun runMainUnoptimized(src: String, className: String): String {
        val bytes = compile(src, className, runOptimizer = false)
        return runBytes(bytes, className)
    }

    /** Default: optimized pipeline (mirrors the real driver). */
    private fun runMain(src: String, className: String): String =
        runMainOptimized(src, className)

    /** Compare stdout ignoring trailing line separator differences. */
    private fun assertStdoutEquals(expected: String, actual: String) {
        assertEquals(expected.trim(), actual.trim())
    }

    /** Compare stdout as list of lines (platform-independent). */
    private fun assertLinesEqual(expected: List<String>, actual: String) {
        val got = actual.split(Regex("\\r\\n|\\r|\\n"))
            .let { if (it.isNotEmpty() && it.last().isEmpty()) it.dropLast(1) else it }
        assertEquals(expected, got)
    }

    // ------------------------------------------------------------------
    // Tests
    // ------------------------------------------------------------------

    @Test fun printlnInt() {
        val src = """
            public class PrintInt {
                public static void main(String[] args) {
                    System.out.println(42);
                }
            }
        """.trimIndent()
        val out = runMain(src, "PrintInt")
        assertStdoutEquals("42", out)
        assertTrue(out.startsWith("42"), "expected output to start with 42, got: $out")
    }

    @Test fun printlnBoolean() {
        val src = """
            public class PrintBool {
                public static void main(String[] args) {
                    System.out.println(true);
                    System.out.println(false);
                }
            }
        """.trimIndent()
        val out = runMain(src, "PrintBool")
        assertLinesEqual(listOf("true", "false"), out)
    }

    @Test fun printlnString() {
        val src = """
            public class PrintStr {
                public static void main(String[] args) {
                    System.out.println("hello world");
                }
            }
        """.trimIndent()
        assertStdoutEquals("hello world", runMain(src, "PrintStr"))
    }

    @Test fun printlnChar() {
        val src = """
            public class PrintChar {
                public static void main(String[] args) {
                    System.out.println('H');
                }
            }
        """.trimIndent()
        assertStdoutEquals("H", runMain(src, "PrintChar"))
    }

    @Test fun arithmetic() {
        // (2+3)*4 - 5 = 15
        val src = """
            public class Arith {
                public static void main(String[] args) {
                    int x = (2 + 3) * 4 - 5;
                    System.out.println(x);
                }
            }
        """.trimIndent()
        assertStdoutEquals("15", runMain(src, "Arith"))
    }

    @Test fun shortCircuitAnd() {
        // bomb() throws ArithmeticException if ever called. A local `b = false` defeats
        // compile-time folding so we truly exercise the && short-circuit at runtime.
        val src = """
            public class SCAnd {
                public static boolean bomb() {
                    int x = 1 / 0;
                    return true;
                }
                public static void main(String[] args) {
                    boolean b = false;
                    if (b && bomb()) {
                        System.out.println("nope");
                    } else {
                        System.out.println("ok");
                    }
                }
            }
        """.trimIndent()
        assertStdoutEquals("ok", runMain(src, "SCAnd"))
    }

    @Test fun shortCircuitOr() {
        // || short-circuits when left is true.
        val src = """
            public class SCOr {
                public static boolean bomb() {
                    int x = 1 / 0;
                    return true;
                }
                public static void main(String[] args) {
                    boolean b = true;
                    if (b || bomb()) {
                        System.out.println("ok");
                    } else {
                        System.out.println("nope");
                    }
                }
            }
        """.trimIndent()
        assertStdoutEquals("ok", runMain(src, "SCOr"))
    }

    @Test fun ifElseIfElseChain() {
        // FizzBuzz-ish over 1..6 -> "1", "2", "Fizz", "4", "Buzz", "Fizz"
        val src = """
            public class FizzSix {
                public static void main(String[] args) {
                    for (int i = 1; i <= 6; i = i + 1) {
                        if (i % 15 == 0) {
                            System.out.println("FizzBuzz");
                        } else if (i % 3 == 0) {
                            System.out.println("Fizz");
                        } else if (i % 5 == 0) {
                            System.out.println("Buzz");
                        } else {
                            System.out.println(i);
                        }
                    }
                }
            }
        """.trimIndent()
        assertLinesEqual(
            listOf("1", "2", "Fizz", "4", "Buzz", "Fizz"),
            runMain(src, "FizzSix"),
        )
    }

    @Test fun whileLoopSum() {
        val src = """
            public class WhileSum {
                public static void main(String[] args) {
                    int i = 1;
                    int s = 0;
                    while (i <= 10) {
                        s = s + i;
                        i = i + 1;
                    }
                    System.out.println(s);
                }
            }
        """.trimIndent()
        assertStdoutEquals("55", runMain(src, "WhileSum"))
    }

    @Test fun forLoopSum() {
        val src = """
            public class ForSum {
                public static void main(String[] args) {
                    int s = 0;
                    for (int i = 1; i <= 10; i = i + 1) {
                        s = s + i;
                    }
                    System.out.println(s);
                }
            }
        """.trimIndent()
        assertStdoutEquals("55", runMain(src, "ForSum"))
    }

    @Test fun recursionFib() {
        // fib(8) = 21
        val src = """
            public class FibRec {
                public static int fib(int n) {
                    if (n < 2) {
                        return n;
                    }
                    return fib(n - 1) + fib(n - 2);
                }
                public static void main(String[] args) {
                    System.out.println(fib(8));
                }
            }
        """.trimIndent()
        assertStdoutEquals("21", runMain(src, "FibRec"))
    }

    @Test fun intArrayCreateFillSum() {
        val src = """
            public class IntArr {
                public static void main(String[] args) {
                    int[] a = new int[5];
                    for (int i = 0; i < a.length; i = i + 1) {
                        a[i] = i + 1;
                    }
                    int s = 0;
                    for (int i = 0; i < a.length; i = i + 1) {
                        s = s + a[i];
                    }
                    System.out.println(s);
                }
            }
        """.trimIndent()
        assertStdoutEquals("15", runMain(src, "IntArr"))
    }

    @Test fun charArrayBuildAndPrint() {
        val src = """
            public class CharArr {
                public static void main(String[] args) {
                    char[] s = new char[2];
                    s[0] = 'H';
                    s[1] = 'i';
                    System.out.print(s[0]);
                    System.out.print(s[1]);
                    System.out.println();
                }
            }
        """.trimIndent()
        assertStdoutEquals("Hi", runMain(src, "CharArr"))
    }

    @Test fun stringConcatInPrintln() {
        val src = """
            public class Concat {
                public static void main(String[] args) {
                    System.out.println("a=" + 1 + " b=" + true);
                }
            }
        """.trimIndent()
        assertStdoutEquals("a=1 b=true", runMain(src, "Concat"))
    }

    @Test fun stringLengthAndCharAt() {
        // Reverse "abc" -> print 'c','b','a' yielding "cba".
        val src = """
            public class Reverse {
                public static void main(String[] args) {
                    String s = "abc";
                    int i = s.length() - 1;
                    while (i >= 0) {
                        System.out.print(s.charAt(i));
                        i = i - 1;
                    }
                    System.out.println();
                }
            }
        """.trimIndent()
        assertStdoutEquals("cba", runMain(src, "Reverse"))
    }

    @Test fun charCast() {
        // (char)(65 + 1) = 'B'
        val src = """
            public class Cast {
                public static void main(String[] args) {
                    char c = (char)(65 + 1);
                    System.out.println(c);
                }
            }
        """.trimIndent()
        assertStdoutEquals("B", runMain(src, "Cast"))
    }

    @Test fun arrayIndexOutOfBoundsThrows() {
        val src = """
            public class OOB {
                public static void main(String[] args) {
                    int[] a = new int[3];
                    int i = 5;
                    System.out.println(a[i]);
                }
            }
        """.trimIndent()
        val bytes = compile(src, "OOB", runOptimizer = true)
        val loader = BytesClassLoader(Thread.currentThread().contextClassLoader)
        val cls = loader.define("OOB", bytes)
        val main = cls.getDeclaredMethod("main", Array<String>::class.java)
        // Redirect stdout so any partial prints don't clutter test output.
        val oldOut = System.out
        System.setOut(PrintStream(ByteArrayOutputStream(), true, Charsets.UTF_8))
        try {
            val ite = assertFailsWith<InvocationTargetException> {
                main.invoke(null, arrayOf<String>())
            }
            val cause = ite.cause
            assertTrue(
                cause is ArrayIndexOutOfBoundsException,
                "expected ArrayIndexOutOfBoundsException, got: $cause",
            )
        } finally {
            System.setOut(oldOut)
        }
    }

    @Test fun deadCodeStyleIfElseReturn() {
        // After `if (x>0) return 1; else return 0;` the method returns an int.
        // Just assert end-to-end behavior on both branches.
        val src = """
            public class DeadCode {
                public static int sign(int x) {
                    if (x > 0) {
                        return 1;
                    } else {
                        return 0;
                    }
                }
                public static void main(String[] args) {
                    System.out.println(sign(7));
                    System.out.println(sign(-3));
                    System.out.println(sign(0));
                }
            }
        """.trimIndent()
        assertLinesEqual(
            listOf("1", "0", "0"),
            runMain(src, "DeadCode"),
        )
    }

    @Test fun constantFoldingSmokeOptimized() {
        // `int x = 2 + 3 * 4;` -> 14. With optimizer.
        val src = """
            public class Fold {
                public static void main(String[] args) {
                    int x = 2 + 3 * 4;
                    System.out.println(x);
                }
            }
        """.trimIndent()
        assertStdoutEquals("14", runMainOptimized(src, "Fold"))
    }

    @Test fun constantFoldingSmokeUnoptimized() {
        // Same program must also run correctly with the optimizer disabled.
        val src = """
            public class FoldU {
                public static void main(String[] args) {
                    int x = 2 + 3 * 4;
                    System.out.println(x);
                }
            }
        """.trimIndent()
        assertStdoutEquals("14", runMainUnoptimized(src, "FoldU"))
    }

    @Test fun optimizedAndUnoptimizedAgreeOnFold() {
        // Same program, both pipelines, same output.
        val src = """
            public class Agree {
                public static void main(String[] args) {
                    System.out.println(2 + 3 * 4);
                }
            }
        """.trimIndent()
        val a = runMainOptimized(src, "Agree")
        val b = runMainUnoptimized(src, "Agree")
        assertEquals(a.trim(), b.trim(), "optimized vs unoptimized output differs")
        assertStdoutEquals("14", a)
    }
}
