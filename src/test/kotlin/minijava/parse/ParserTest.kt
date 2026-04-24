package minijava.parse

import minijava.Diagnostic
import minijava.DiagnosticSink
import minijava.ast.ArrayIndex
import minijava.ast.ArrayLength
import minijava.ast.AssignStmt
import minijava.ast.BinOp
import minijava.ast.BinaryOp
import minijava.ast.Block
import minijava.ast.BoolType
import minijava.ast.CastExpr
import minijava.ast.CharLit
import minijava.ast.CharType
import minijava.ast.CompilationUnit
import minijava.ast.Expr
import minijava.ast.ExprStmt
import minijava.ast.ForStmt
import minijava.ast.IfStmt
import minijava.ast.IntArrayType
import minijava.ast.IntLit
import minijava.ast.IntType
import minijava.ast.NewArray
import minijava.ast.PrintlnCall
import minijava.ast.ReturnStmt
import minijava.ast.StringArrayType
import minijava.ast.StringLit
import minijava.ast.UnOp
import minijava.ast.UnaryOp
import minijava.ast.VarDeclStmt
import minijava.ast.VarRef
import minijava.ast.VoidType
import minijava.ast.WhileStmt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserTest {

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private fun parseOk(src: String): CompilationUnit {
        val sink = DiagnosticSink("t")
        val tokens = lex(src, sink)
        val cu = parse(tokens, sink)
        assertTrue(
            !sink.hasErrors,
            "expected no errors, got: ${sink.all.joinToString { it.message }}",
        )
        return assertNotNull(cu)
    }

    private fun parseErr(src: String): List<Diagnostic> {
        val sink = DiagnosticSink("t")
        parse(lex(src, sink), sink)
        return sink.all
    }

    private fun wrap(body: String): String =
        "public class T { public static void main(String[] args) { $body } }"

    private fun firstMethodBody(cu: CompilationUnit): Block = cu.clazz.methods[0].body

    private fun firstStmtInMain(src: String) = firstMethodBody(parseOk(wrap(src))).stmts[0]

    // ------------------------------------------------------------------
    // Class / method structure
    // ------------------------------------------------------------------

    @Test fun minimalClassCompilesToCompilationUnit() {
        val cu = parseOk("public class T { public static void main(String[] args) {} }")
        assertEquals("T", cu.clazz.name)
        assertEquals(1, cu.clazz.methods.size)
        assertEquals("main", cu.clazz.methods[0].name)
        assertEquals(VoidType, cu.clazz.methods[0].returnType)
    }

    @Test fun methodWithIntReturnType() {
        val cu = parseOk("public class T { public static int foo() { return 1; } }")
        val m = cu.clazz.methods[0]
        assertEquals("foo", m.name)
        assertEquals(IntType, m.returnType)
        assertEquals(0, m.params.size)
    }

    @Test fun methodWithMultipleParams() {
        val cu = parseOk(
            "public class T { public static void f(int a, boolean b, int[] c) {} }",
        )
        val params = cu.clazz.methods[0].params
        assertEquals(3, params.size)
        assertEquals("a", params[0].name); assertEquals(IntType, params[0].type)
        assertEquals("b", params[1].name); assertEquals(BoolType, params[1].type)
        assertEquals("c", params[2].name); assertEquals(IntArrayType, params[2].type)
    }

    @Test fun mainStringArrayParam() {
        val cu = parseOk("public class T { public static void main(String[] args) {} }")
        val params = cu.clazz.methods[0].params
        assertEquals(1, params.size)
        assertEquals("args", params[0].name)
        assertEquals(StringArrayType, params[0].type)
    }

    @Test fun extendsIsRejected() {
        val errs = parseErr("public class T extends U { public static void main(String[] args) {} }")
        assertTrue(
            errs.any { "extends" in it.message && "not supported" in it.message },
            "expected `extends` not-supported message, got: $errs",
        )
    }

    @Test fun instanceMethodReportsError() {
        val errs = parseErr("public class T { public void foo() {} }")
        assertTrue(
            errs.any { "instance members not supported" in it.message },
            "expected instance-members message, got: $errs",
        )
    }

    // ------------------------------------------------------------------
    // Statements
    // ------------------------------------------------------------------

    @Test fun varDeclStmtIntLit() {
        val stmt = firstStmtInMain("int x = 42;") as VarDeclStmt
        assertEquals("x", stmt.name)
        assertEquals(IntType, stmt.type)
        val init = stmt.init as IntLit
        assertEquals(42, init.value)
    }

    @Test fun ifElseIfElseChainThreeLevels() {
        val body = firstMethodBody(parseOk(wrap(
            "int x = 0; if (x > 0) x = 1; else if (x < 0) x = 0 - 1; else x = 0;",
        )))
        // stmts[0]: VarDeclStmt, stmts[1]: IfStmt
        val outer = body.stmts[1] as IfStmt
        assertNotNull(outer.elseStmt)
        val middle = outer.elseStmt as IfStmt
        assertNotNull(middle.elseStmt)
        // middle.elseStmt is the innermost else branch; no further nested IfStmt
        assertTrue(middle.elseStmt !is IfStmt)
    }

    @Test fun whileBodyIsBlock() {
        val stmt = firstStmtInMain("while (true) { int i = 0; }") as WhileStmt
        assertTrue(stmt.body is Block)
        assertEquals(1, (stmt.body as Block).stmts.size)
    }

    @Test fun forAllThreeParts() {
        val stmt = firstStmtInMain("for (int i = 0; i < 10; i = i + 1) { }") as ForStmt
        assertNotNull(stmt.init)
        assertNotNull(stmt.cond)
        assertNotNull(stmt.update)
        assertTrue(stmt.init is VarDeclStmt)
        assertTrue(stmt.update is AssignStmt)
        assertTrue(stmt.body is Block)
    }

    @Test fun forAllPartsOmitted() {
        val stmt = firstStmtInMain("for (;;) { }") as ForStmt
        assertNull(stmt.init)
        assertNull(stmt.cond)
        assertNull(stmt.update)
        assertTrue(stmt.body is Block)
    }

    @Test fun returnVoidAndReturnExpr() {
        // return; in void method
        val cu1 = parseOk("public class T { public static void f() { return; } }")
        val ret1 = (cu1.clazz.methods[0].body.stmts[0]) as ReturnStmt
        assertNull(ret1.value)
        // return expr; in int method
        val cu2 = parseOk("public class T { public static int f() { return 7; } }")
        val ret2 = (cu2.clazz.methods[0].body.stmts[0]) as ReturnStmt
        val v = ret2.value as IntLit
        assertEquals(7, v.value)
    }

    @Test fun arrayAssignmentStmt() {
        val stmt = firstStmtInMain("int[] a = new int[3]; a[1] = 5;") as? VarDeclStmt
        assertNotNull(stmt)
        // Grab the second statement — the array assignment
        val body = firstMethodBody(parseOk(wrap("int[] a = new int[3]; a[1] = 5;")))
        val assign = body.stmts[1] as AssignStmt
        assertEquals("a", assign.name)
        assertNotNull(assign.index)
        val idx = assign.index as IntLit
        assertEquals(1, idx.value)
        val v = assign.value as IntLit
        assertEquals(5, v.value)
    }

    @Test fun bareExpressionStatementIsError() {
        val errs = parseErr(wrap("x + 1;"))
        assertTrue(
            errs.any { "expression result discarded" in it.message },
            "expected `expression result discarded` error, got: $errs",
        )
    }

    // ------------------------------------------------------------------
    // Expression precedence and associativity
    // ------------------------------------------------------------------

    @Test fun addTimesPrecedence() {
        // 1 + 2 * 3 -> 1 + (2 * 3)
        val stmt = firstStmtInMain("int r = 1 + 2 * 3;") as VarDeclStmt
        val add = stmt.init as BinaryOp
        assertEquals(BinOp.ADD, add.op)
        assertEquals(1, (add.left as IntLit).value)
        val mul = add.right as BinaryOp
        assertEquals(BinOp.MUL, mul.op)
        assertEquals(2, (mul.left as IntLit).value)
        assertEquals(3, (mul.right as IntLit).value)
    }

    @Test fun timesAddPrecedence() {
        // 1 * 2 + 3 -> (1 * 2) + 3
        val stmt = firstStmtInMain("int r = 1 * 2 + 3;") as VarDeclStmt
        val add = stmt.init as BinaryOp
        assertEquals(BinOp.ADD, add.op)
        val mul = add.left as BinaryOp
        assertEquals(BinOp.MUL, mul.op)
        assertEquals(1, (mul.left as IntLit).value)
        assertEquals(2, (mul.right as IntLit).value)
        assertEquals(3, (add.right as IntLit).value)
    }

    @Test fun subtractionLeftAssoc() {
        // 10 - 3 - 2 -> (10 - 3) - 2
        val stmt = firstStmtInMain("int r = 10 - 3 - 2;") as VarDeclStmt
        val outer = stmt.init as BinaryOp
        assertEquals(BinOp.SUB, outer.op)
        assertEquals(2, (outer.right as IntLit).value)
        val inner = outer.left as BinaryOp
        assertEquals(BinOp.SUB, inner.op)
        assertEquals(10, (inner.left as IntLit).value)
        assertEquals(3, (inner.right as IntLit).value)
    }

    @Test fun unaryMinusTighterThanBinary() {
        // -1 + 2 -> (-1) + 2
        val stmt = firstStmtInMain("int r = -1 + 2;") as VarDeclStmt
        val add = stmt.init as BinaryOp
        assertEquals(BinOp.ADD, add.op)
        val neg = add.left as UnaryOp
        assertEquals(UnOp.NEG, neg.op)
        assertEquals(1, (neg.operand as IntLit).value)
        assertEquals(2, (add.right as IntLit).value)
    }

    @Test fun orLooserThanAnd() {
        // a || b && c -> a || (b && c)
        val stmt = firstStmtInMain("boolean r = a || b && c;") as VarDeclStmt
        val or = stmt.init as BinaryOp
        assertEquals(BinOp.OR, or.op)
        assertTrue(or.left is VarRef)
        assertEquals("a", (or.left as VarRef).name)
        val and = or.right as BinaryOp
        assertEquals(BinOp.AND, and.op)
        assertEquals("b", (and.left as VarRef).name)
        assertEquals("c", (and.right as VarRef).name)
    }

    @Test fun arrayLengthPostfix() {
        // a.length -> ArrayLength(VarRef(a))
        val stmt = firstStmtInMain("int n = a.length;") as VarDeclStmt
        val len = stmt.init as ArrayLength
        val arr = len.array as VarRef
        assertEquals("a", arr.name)
    }

    // ------------------------------------------------------------------
    // Primaries
    // ------------------------------------------------------------------

    @Test fun intLiteralValuePreservedNegativeIsUnary() {
        val stmt = firstStmtInMain("int r = -42;") as VarDeclStmt
        val neg = stmt.init as UnaryOp
        assertEquals(UnOp.NEG, neg.op)
        val inner = neg.operand as IntLit
        // The literal itself is non-negative; unary minus supplies the sign.
        assertEquals(42, inner.value)
    }

    @Test fun stringLiteralContentDecoded() {
        val stmt = firstStmtInMain("System.out.println(\"a\\nb\");")
        val es = stmt as ExprStmt
        val call = es.expr as PrintlnCall
        val s = call.arg as StringLit
        assertEquals("a\nb", s.value)
    }

    @Test fun charLiteralEscapeNewline() {
        val stmt = firstStmtInMain("char c = '\\n';") as VarDeclStmt
        val c = stmt.init as CharLit
        assertEquals(10, c.value)
    }

    @Test fun newIntArrayWithAddExpr() {
        val stmt = firstStmtInMain("int[] a = new int[n + 1];") as VarDeclStmt
        val na = stmt.init as NewArray
        assertEquals(IntType, na.elemType)
        val add = na.size as BinaryOp
        assertEquals(BinOp.ADD, add.op)
        assertEquals("n", (add.left as VarRef).name)
        assertEquals(1, (add.right as IntLit).value)
    }

    @Test fun castCharExpr() {
        val stmt = firstStmtInMain("int y = (char) x;") as VarDeclStmt
        val cast = stmt.init as CastExpr
        assertEquals(CharType, cast.targetType)
        val v = cast.operand as VarRef
        assertEquals("x", v.name)
    }

    // ------------------------------------------------------------------
    // System.out
    // ------------------------------------------------------------------

    @Test fun systemOutPrintln() {
        val stmt = firstStmtInMain("System.out.println(\"hi\");") as ExprStmt
        val call = stmt.expr as PrintlnCall
        assertTrue(call.newline)
        val s = call.arg as StringLit
        assertEquals("hi", s.value)
    }

    @Test fun systemOutPrint() {
        val stmt = firstStmtInMain("System.out.print('x');") as ExprStmt
        val call = stmt.expr as PrintlnCall
        assertTrue(!call.newline)
        val c = call.arg as CharLit
        assertEquals('x'.code, c.value)
    }

    @Test fun systemOutFooIsError() {
        val errs = parseErr(wrap("System.out.foo(x);"))
        assertTrue(
            errs.any { "expected System.out.println or System.out.print" in it.message },
            "expected System.out.println/print message, got: $errs",
        )
    }

    // ------------------------------------------------------------------
    // Error recovery
    // ------------------------------------------------------------------

    @Test fun missingSemicolonAdvancesPastNextStmt() {
        val sink = DiagnosticSink("t")
        val cu = parse(lex(wrap("x = 1 y = 2;"), sink), sink)
        assertNotNull(cu)
        assertTrue(
            sink.all.any { "expected ';'" in it.message },
            "expected missing-';' message, got: ${sink.all}",
        )
        // The second statement should still have been parsed.
        val stmts = cu.clazz.methods[0].body.stmts
        assertEquals(2, stmts.size)
        val a2 = stmts[1] as AssignStmt
        assertEquals("y", a2.name)
        assertEquals(2, (a2.value as IntLit).value)
    }

    @Test fun secondClassReportsError() {
        val errs = parseErr(
            "public class T { public static void main(String[] args) {} } " +
                "public class U { public static void main(String[] args) {} }",
        )
        assertTrue(
            errs.any { "only one class per file" in it.message },
            "expected only-one-class message, got: $errs",
        )
    }

    @Test fun assignmentAsExpressionInIfCondition() {
        val errs = parseErr(wrap("if (x = 1) {}"))
        assertTrue(
            errs.any { "assignment is a statement, not an expression" in it.message },
            "expected assignment-not-expression message, got: $errs",
        )
    }
}
