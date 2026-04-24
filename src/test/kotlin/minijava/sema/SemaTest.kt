package minijava.sema

import minijava.Diagnostic
import minijava.DiagnosticSink
import minijava.ast.ArrayIndex
import minijava.ast.AssignStmt
import minijava.ast.BinaryOp
import minijava.ast.Block
import minijava.ast.CallExpr
import minijava.ast.CompilationUnit
import minijava.ast.Expr
import minijava.ast.ExprStmt
import minijava.ast.IntType
import minijava.ast.MethodDecl
import minijava.ast.PrintlnCall
import minijava.ast.Stmt
import minijava.ast.StringType
import minijava.ast.VarDeclStmt
import minijava.ast.VarRef
import minijava.parse.lex
import minijava.parse.parse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SemaTest {

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun semOk(src: String, baseName: String = "T"): CompilationUnit {
        val sink = DiagnosticSink("t")
        val cu = parse(lex(src, sink), sink)
            ?: run {
                throw AssertionError("parse returned null: ${sink.all.joinToString { it.message }}")
            }
        analyze(cu, baseName, sink)
        assertTrue(
            !sink.hasErrors,
            "expected no errors, got: ${sink.all.joinToString { it.message }}",
        )
        return cu
    }

    private fun semErr(src: String, baseName: String = "T"): List<Diagnostic> {
        val sink = DiagnosticSink("t")
        val cu = parse(lex(src, sink), sink) ?: return sink.all
        analyze(cu, baseName, sink)
        return sink.all
    }

    private fun wrapMain(body: String, className: String = "T"): String =
        "public class $className { public static void main(String[] args) { $body } }"

    private fun method(cu: CompilationUnit, name: String): MethodDecl =
        cu.clazz.methods.first { it.name == name }

    /** Collect all statements recursively from a block. */
    private fun collectStmts(b: Block): List<Stmt> {
        val out = mutableListOf<Stmt>()
        fun walk(s: Stmt) {
            out.add(s)
            when (s) {
                is Block -> s.stmts.forEach { walk(it) }
                else -> {}
            }
        }
        b.stmts.forEach { walk(it) }
        return out
    }

    /** Collect all VarRef expressions inside a method body. */
    private fun collectVarRefs(m: MethodDecl): List<VarRef> {
        val out = mutableListOf<VarRef>()
        fun walkExpr(e: Expr) {
            when (e) {
                is VarRef -> out.add(e)
                is minijava.ast.UnaryOp -> walkExpr(e.operand)
                is BinaryOp -> { walkExpr(e.left); walkExpr(e.right) }
                is CallExpr -> e.args.forEach { walkExpr(it) }
                is PrintlnCall -> e.arg?.let { walkExpr(it) }
                is minijava.ast.MethodCall -> { walkExpr(e.receiver); e.args.forEach { walkExpr(it) } }
                is ArrayIndex -> { walkExpr(e.array); walkExpr(e.index) }
                is minijava.ast.ArrayLength -> walkExpr(e.array)
                is minijava.ast.NewArray -> walkExpr(e.size)
                is minijava.ast.CastExpr -> walkExpr(e.operand)
                else -> {}
            }
        }
        fun walkStmt(s: Stmt) {
            when (s) {
                is Block -> s.stmts.forEach { walkStmt(it) }
                is VarDeclStmt -> walkExpr(s.init)
                is AssignStmt -> { s.index?.let { walkExpr(it) }; walkExpr(s.value) }
                is minijava.ast.IfStmt -> {
                    walkExpr(s.cond); walkStmt(s.thenStmt); s.elseStmt?.let { walkStmt(it) }
                }
                is minijava.ast.WhileStmt -> { walkExpr(s.cond); walkStmt(s.body) }
                is minijava.ast.ForStmt -> {
                    s.init?.let { walkStmt(it) }
                    s.cond?.let { walkExpr(it) }
                    s.update?.let { walkStmt(it) }
                    walkStmt(s.body)
                }
                is minijava.ast.ReturnStmt -> s.value?.let { walkExpr(it) }
                is ExprStmt -> walkExpr(s.expr)
            }
        }
        m.body.stmts.forEach { walkStmt(it) }
        return out
    }

    // ==================================================================
    // Class / method / main
    // ==================================================================

    @Test fun classNameMatchesFileBaseName_ok() {
        semOk("public class T { public static void main(String[] args) {} }", baseName = "T")
    }

    @Test fun classNameMismatchReported() {
        val errs = semErr(
            "public class Other { public static void main(String[] args) {} }",
            baseName = "T",
        )
        assertTrue(
            errs.any { "class name" in it.message && "does not match file name" in it.message },
            "expected class name mismatch, got: $errs",
        )
    }

    @Test fun duplicateMethodReported() {
        val errs = semErr(
            """
            public class T {
                public static int foo() { return 1; }
                public static int foo() { return 2; }
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "duplicate method" in it.message },
            "expected duplicate method diagnostic, got: $errs",
        )
    }

    @Test fun methodDescriptorForIntIntReturnInt() {
        val cu = semOk(
            """
            public class T {
                public static int foo(int a, int b) { return a + b; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        val foo = method(cu, "foo")
        assertEquals("(II)I", foo.descriptor)
    }

    @Test fun methodDescriptorForStringReturnString() {
        val cu = semOk(
            """
            public class T {
                public static String s(String x) { return x; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        assertEquals("(Ljava/lang/String;)Ljava/lang/String;", method(cu, "s").descriptor)
    }

    @Test fun missingMainIsOk() {
        semOk(
            """
            public class T {
                public static int foo() { return 1; }
            }
            """.trimIndent(),
        )
    }

    @Test fun wrongMainSignatureReported() {
        val errs = semErr(
            """
            public class T {
                public static int main(String[] args) { return 0; }
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "main" in it.message && "void main(String[])" in it.message },
            "expected main signature diagnostic, got: $errs",
        )
    }

    // ==================================================================
    // Slot allocation
    // ==================================================================

    @Test fun paramsGetSequentialSlots() {
        val cu = semOk(
            """
            public class T {
                public static int foo(int a, int b, int c) { return a + b + c; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        val foo = method(cu, "foo")
        assertEquals(listOf(0, 1, 2), foo.params.map { it.slot })
    }

    @Test fun localsGetSlotsAfterParams() {
        val cu = semOk(
            """
            public class T {
                public static int foo(int a) {
                    int b = 1;
                    int c = 2;
                    return a + b + c;
                }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        val foo = method(cu, "foo")
        assertEquals(0, foo.params[0].slot)
        val locals = collectStmts(foo.body).filterIsInstance<VarDeclStmt>()
        assertEquals(listOf("b", "c"), locals.map { it.name })
        assertEquals(listOf(1, 2), locals.map { it.slot })
    }

    @Test fun localCountEqualsMaxSlotsUsed() {
        val cu = semOk(
            """
            public class T {
                public static int foo(int a, int b) {
                    int x = 0;
                    return a + b + x;
                }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        val foo = method(cu, "foo")
        // 2 params + 1 local = 3 slots
        assertEquals(3, foo.localCount)
    }

    @Test fun varRefsHaveMatchingSlots() {
        val cu = semOk(
            """
            public class T {
                public static int foo(int a) {
                    int b = a;
                    return a + b;
                }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        val foo = method(cu, "foo")
        val paramSlot = foo.params[0].slot
        val localDecl = collectStmts(foo.body).filterIsInstance<VarDeclStmt>().single()
        val refs = collectVarRefs(foo)
        val refsByName = refs.groupBy { it.name }
        for (r in refsByName["a"].orEmpty()) {
            assertEquals(paramSlot, r.slot, "VarRef `a` slot mismatch")
        }
        for (r in refsByName["b"].orEmpty()) {
            assertEquals(localDecl.slot, r.slot, "VarRef `b` slot mismatch")
        }
    }

    // ==================================================================
    // Name resolution
    // ==================================================================

    @Test fun undeclaredIdentifierReported() {
        val errs = semErr(wrapMain("int x = y;"))
        assertTrue(
            errs.any { "undeclared identifier" in it.message },
            "expected undeclared identifier, got: $errs",
        )
    }

    @Test fun shadowInNestedBlockReported() {
        val errs = semErr(wrapMain("int x = 1; { int x = 2; }"))
        assertTrue(
            errs.any { "shadows existing declaration" in it.message },
            "expected shadow diagnostic, got: $errs",
        )
    }

    @Test fun shadowOfParamNameReported() {
        val errs = semErr(
            """
            public class T {
                public static int foo(int x) { int x = 1; return x; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "shadows existing declaration" in it.message },
            "expected shadow-of-param diagnostic, got: $errs",
        )
    }

    @Test fun useBeforeDeclarationInSameBlockIsUndeclared() {
        val errs = semErr(wrapMain("int x = y; int y = 1;"))
        assertTrue(
            errs.any { "undeclared identifier" in it.message && "y" in it.message },
            "expected undeclared identifier for forward reference, got: $errs",
        )
    }

    @Test fun reuseNameInSiblingBlockOk() {
        // Sibling (non-nested) blocks: each has its own scope, and lookup only walks
        // live parents, so reusing the name is permitted by the current Sema impl.
        semOk(wrapMain("{ int x = 1; } { int x = 2; }"))
    }

    // ==================================================================
    // Type checking — basic ops
    // ==================================================================

    @Test fun intInitWithBoolMismatch() {
        val errs = semErr(wrapMain("int x = true;"))
        assertTrue(
            errs.any { "type mismatch" in it.message },
            "expected type mismatch, got: $errs",
        )
    }

    @Test fun boolInitWithIntExprMismatch() {
        val errs = semErr(wrapMain("boolean b = 1 + 2;"))
        assertTrue(
            errs.any { "type mismatch" in it.message },
            "expected type mismatch, got: $errs",
        )
    }

    @Test fun arithmeticRequiresIntOperands() {
        val errs = semErr(wrapMain("int x = 1 + true;"))
        assertTrue(
            errs.any { "arithmetic requires int operands" in it.message },
            "expected arithmetic-int diagnostic, got: $errs",
        )
    }

    @Test fun ifConditionMustBeBoolean() {
        val errs = semErr(wrapMain("if (1) {}"))
        assertTrue(
            errs.any { "if condition must be" in it.message && "boolean" in it.message },
            "expected if-cond-bool diagnostic, got: $errs",
        )
    }

    @Test fun whileConditionMustBeBoolean() {
        val errs = semErr(wrapMain("int x = 0; while (x) {}"))
        assertTrue(
            errs.any { "while condition must be" in it.message && "boolean" in it.message },
            "expected while-cond-bool diagnostic, got: $errs",
        )
    }

    @Test fun newArraySizeMustBeInt() {
        val errs = semErr(wrapMain("int[] a = new int[true];"))
        assertTrue(
            errs.any { "array size must be" in it.message && "int" in it.message },
            "expected array-size-int diagnostic, got: $errs",
        )
    }

    @Test fun arrayIndexMustBeInt() {
        val errs = semErr(
            wrapMain("int[] a = new int[3]; boolean b = true; int v = a[b];"),
        )
        assertTrue(
            errs.any { "array index must be" in it.message && "int" in it.message },
            "expected array-index-int diagnostic, got: $errs",
        )
    }

    @Test fun stringLengthReturnsInt() {
        val cu = semOk(wrapMain("int n = \"abc\".length();"))
        val main = method(cu, "main")
        val decl = collectStmts(main.body).filterIsInstance<VarDeclStmt>().single()
        // The initializer should have been typed as int.
        assertEquals(IntType, decl.init.type)
    }

    @Test fun charAtArgMustBeInt() {
        val errs = semErr(wrapMain("char c = \"abc\".charAt(\"x\");"))
        assertTrue(
            errs.any { "must be" in it.message && "int" in it.message },
            "expected charAt-int diagnostic, got: $errs",
        )
    }

    @Test fun cannotCastBoolToChar() {
        val errs = semErr(wrapMain("char c = (char) true;"))
        assertTrue(
            errs.any { "cannot cast" in it.message && "boolean" in it.message && "char" in it.message },
            "expected cast-bool-to-char diagnostic, got: $errs",
        )
    }

    // ==================================================================
    // Arrays
    // ==================================================================

    @Test fun intArrayAssignOkAndWrongTypeMismatch() {
        semOk(wrapMain("int[] a = new int[10]; a[0] = 5;"))
        val errs = semErr(wrapMain("int[] a = new int[10]; a[0] = true;"))
        assertTrue(
            errs.any { "array element must be" in it.message || "type mismatch" in it.message },
            "expected array-element type diagnostic, got: $errs",
        )
    }

    @Test fun boolArrayAssignOk() {
        semOk(wrapMain("boolean[] b = new boolean[3]; b[0] = true;"))
    }

    @Test fun charArrayAssignOk() {
        semOk(wrapMain("char[] c = new char[4]; c[0] = 'x';"))
    }

    @Test fun lengthOnIntArrayOk() {
        semOk(wrapMain("int[] a = new int[5]; int n = a.length;"))
    }

    @Test fun lengthOnNonArrayErrors() {
        val errs = semErr(wrapMain("int x = 3; int n = x.length;"))
        assertTrue(
            errs.any { ".length" in it.message && "array" in it.message },
            "expected .length-requires-array diagnostic, got: $errs",
        )
    }

    // ==================================================================
    // println / print / string concat
    // ==================================================================

    private fun findPrintln(m: MethodDecl): PrintlnCall {
        val stmts = collectStmts(m.body)
        val exprs = stmts.filterIsInstance<ExprStmt>()
        val p = exprs.map { it.expr }.filterIsInstance<PrintlnCall>().firstOrNull()
        return assertNotNull(p, "no PrintlnCall found in body")
    }

    @Test fun printlnIntDescriptor() {
        val cu = semOk(wrapMain("System.out.println(5);"))
        assertEquals("(I)V", findPrintln(method(cu, "main")).argDescriptor)
    }

    @Test fun printlnBoolDescriptor() {
        val cu = semOk(wrapMain("System.out.println(true);"))
        assertEquals("(Z)V", findPrintln(method(cu, "main")).argDescriptor)
    }

    @Test fun printlnCharDescriptor() {
        val cu = semOk(wrapMain("System.out.println('a');"))
        assertEquals("(C)V", findPrintln(method(cu, "main")).argDescriptor)
    }

    @Test fun printlnStringDescriptor() {
        val cu = semOk(wrapMain("System.out.println(\"hi\");"))
        assertEquals("(Ljava/lang/String;)V", findPrintln(method(cu, "main")).argDescriptor)
    }

    @Test fun systemOutPrintRequiresArgument() {
        val errs = semErr(wrapMain("System.out.print();"))
        assertTrue(
            errs.any { "System.out.print requires an argument" in it.message },
            "expected print-requires-arg diagnostic, got: $errs",
        )
    }

    @Test fun stringConcatOutsidePrintlnIsError() {
        val errs = semErr(wrapMain("String s = \"a\" + 1;"))
        assertTrue(
            errs.any { "only allowed inside System.out.println" in it.message },
            "expected concat-only-in-println diagnostic, got: $errs",
        )
    }

    @Test fun stringConcatInsidePrintlnOk() {
        val cu = semOk(wrapMain("System.out.println(\"a\" + 1);"))
        val p = findPrintln(method(cu, "main"))
        // arg typed as String, descriptor is String variant.
        assertEquals(StringType, p.arg!!.type)
        assertEquals("(Ljava/lang/String;)V", p.argDescriptor)
    }

    // ==================================================================
    // Return / definite return
    // ==================================================================

    @Test fun nonVoidMethodWithoutReturnReported() {
        val errs = semErr(
            """
            public class T {
                public static int foo() { int x = 1; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "may not return a value on all paths" in it.message },
            "expected missing-return diagnostic, got: $errs",
        )
    }

    @Test fun nonVoidMethodOnlyThenBranchReturnsReported() {
        val errs = semErr(
            """
            public class T {
                public static int foo(int x) {
                    if (x > 0) { return 1; }
                }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "may not return a value on all paths" in it.message },
            "expected missing-return diagnostic, got: $errs",
        )
    }

    @Test fun nonVoidMethodBothBranchesReturnOk() {
        semOk(
            """
            public class T {
                public static int foo(int x) {
                    if (x > 0) { return 1; } else { return 2; }
                }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
    }

    @Test fun bareReturnInNonVoidReported() {
        val errs = semErr(
            """
            public class T {
                public static int foo() { return; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "must return a value" in it.message },
            "expected must-return-a-value diagnostic, got: $errs",
        )
    }

    @Test fun voidMethodWithoutReturnOk() {
        semOk(
            """
            public class T {
                public static void foo() { int x = 1; }
                public static void main(String[] args) {}
            }
            """.trimIndent(),
        )
    }

    // ==================================================================
    // Method calls
    // ==================================================================

    @Test fun undefinedMethodReported() {
        val errs = semErr(wrapMain("foo();"))
        assertTrue(
            errs.any { "undefined method" in it.message && "foo" in it.message },
            "expected undefined-method diagnostic, got: $errs",
        )
    }

    @Test fun argCountMismatchReported() {
        val errs = semErr(
            """
            public class T {
                public static int add(int a, int b) { return a + b; }
                public static void main(String[] args) { add(1); }
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "expects 2 argument" in it.message },
            "expected arg-count diagnostic, got: $errs",
        )
    }

    @Test fun argTypeMismatchReported() {
        val errs = semErr(
            """
            public class T {
                public static int id(int a) { return a; }
                public static void main(String[] args) { int x = id(true); }
            }
            """.trimIndent(),
        )
        assertTrue(
            errs.any { "expected" in it.message && "got" in it.message },
            "expected arg-type diagnostic, got: $errs",
        )
    }
}
