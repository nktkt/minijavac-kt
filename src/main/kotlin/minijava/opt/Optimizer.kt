package minijava.opt

import minijava.ast.*

/**
 * Run AST-to-AST optimizations. Currently constant folding over arithmetic,
 * comparison, and logical operators when operands reduce to literals.
 *
 * Rebuilds the tree in place by overwriting method bodies. All mutable fields
 * filled by Sema (slots, descriptors, types) are preserved via data class
 * `copy()`.
 */
fun optimize(unit: CompilationUnit) {
    for (m in unit.clazz.methods) {
        val newBody = foldStmt(m.body) as Block
        // MethodDecl.body is a val; we can only mutate by replacing the whole method.
        // Use reflection narrowly to swap the body field.
        val f = MethodDecl::class.java.getDeclaredField("body")
        f.isAccessible = true
        f.set(m, newBody)
    }
}

private fun foldStmt(s: Stmt): Stmt = when (s) {
    is Block -> s.copy(stmts = s.stmts.map { foldStmt(it) })
    is VarDeclStmt -> s.copy(init = fold(s.init))
    is AssignStmt -> s.copy(
        value = fold(s.value),
        index = s.index?.let { fold(it) },
    )
    is IfStmt -> s.copy(
        cond = fold(s.cond),
        thenStmt = foldStmt(s.thenStmt),
        elseStmt = s.elseStmt?.let { foldStmt(it) },
    )
    is WhileStmt -> s.copy(cond = fold(s.cond), body = foldStmt(s.body))
    is ForStmt -> s.copy(
        init = s.init?.let { foldStmt(it) },
        cond = s.cond?.let { fold(it) },
        update = s.update?.let { foldStmt(it) },
        body = foldStmt(s.body),
    )
    is ReturnStmt -> s.copy(value = s.value?.let { fold(it) })
    is ExprStmt -> s.copy(expr = fold(s.expr))
}

/** Post-order fold: recurse into children first, then try to fold the node itself. */
private fun fold(e: Expr): Expr {
    // data class copy() does NOT preserve Expr.type (it's a base-class var, not a ctor param).
    // So every rebuilt node must have its type re-stamped from the original.
    val folded: Expr = when (e) {
        is IntLit, is BoolLit, is StringLit, is CharLit, is VarRef -> return e
        is CastExpr -> {
            val inner = fold(e.operand)
            // Fold (char)<intLit> and (int)<charLit> at compile time.
            when {
                e.targetType == CharType && inner is IntLit ->
                    CharLit(inner.value and 0xFFFF, e.span).also { it.type = CharType }
                e.targetType == IntType && inner is CharLit ->
                    IntLit(inner.value, e.span).also { it.type = IntType }
                e.targetType == CharType && inner is CharLit -> inner
                e.targetType == IntType && inner is IntLit -> inner
                else -> e.copy(operand = inner)
            }
        }
        is UnaryOp -> {
            val inner = fold(e.operand)
            when {
                e.op == UnOp.NEG && inner is IntLit ->
                    IntLit(-inner.value, e.span).also { it.type = IntType }
                e.op == UnOp.NOT && inner is BoolLit ->
                    BoolLit(!inner.value, e.span).also { it.type = BoolType }
                else -> e.copy(operand = inner)
            }
        }
        is BinaryOp -> {
            val l = fold(e.left); val r = fold(e.right)
            foldBinary(e, l, r) ?: e.copy(left = l, right = r)
        }
        is CallExpr -> e.copy(args = e.args.map { fold(it) })
        is MethodCall -> e.copy(receiver = fold(e.receiver), args = e.args.map { fold(it) })
        is PrintlnCall -> e.copy(arg = e.arg?.let { fold(it) })
        is NewArray -> e.copy(size = fold(e.size))
        is ArrayIndex -> e.copy(array = fold(e.array), index = fold(e.index))
        is ArrayLength -> e.copy(array = fold(e.array))
    }
    if (folded.type == VoidType && e.type != VoidType) folded.type = e.type
    return folded
}

private fun foldBinary(orig: BinaryOp, l: Expr, r: Expr): Expr? {
    // Never collapse string concatenation; codegen lowers it specially.
    if (orig.isStringConcat) return null

    // Int arithmetic / comparison
    if (l is IntLit && r is IntLit) {
        val a = l.value; val b = r.value
        return when (orig.op) {
            BinOp.ADD -> IntLit(a + b, orig.span).also { it.type = IntType }
            BinOp.SUB -> IntLit(a - b, orig.span).also { it.type = IntType }
            BinOp.MUL -> IntLit(a * b, orig.span).also { it.type = IntType }
            // Skip DIV/MOD when divisor == 0 — preserve the runtime ArithmeticException.
            BinOp.DIV -> if (b == 0) null else IntLit(a / b, orig.span).also { it.type = IntType }
            BinOp.MOD -> if (b == 0) null else IntLit(a % b, orig.span).also { it.type = IntType }
            BinOp.LT -> BoolLit(a < b, orig.span).also { it.type = BoolType }
            BinOp.LE -> BoolLit(a <= b, orig.span).also { it.type = BoolType }
            BinOp.GT -> BoolLit(a > b, orig.span).also { it.type = BoolType }
            BinOp.GE -> BoolLit(a >= b, orig.span).also { it.type = BoolType }
            BinOp.EQ -> BoolLit(a == b, orig.span).also { it.type = BoolType }
            BinOp.NE -> BoolLit(a != b, orig.span).also { it.type = BoolType }
            else -> null
        }
    }

    // Bool equality and logic
    if (l is BoolLit && r is BoolLit) {
        val a = l.value; val b = r.value
        return when (orig.op) {
            BinOp.EQ -> BoolLit(a == b, orig.span).also { it.type = BoolType }
            BinOp.NE -> BoolLit(a != b, orig.span).also { it.type = BoolType }
            BinOp.AND -> BoolLit(a && b, orig.span).also { it.type = BoolType }
            BinOp.OR -> BoolLit(a || b, orig.span).also { it.type = BoolType }
            else -> null
        }
    }

    // Short-circuit: preserve the other side's evaluation where needed.
    if (orig.op == BinOp.AND) {
        if (l is BoolLit) return if (l.value) r else BoolLit(false, orig.span).also { it.type = BoolType }
        if (r is BoolLit && r.value) return l
    }
    if (orig.op == BinOp.OR) {
        if (l is BoolLit) return if (l.value) BoolLit(true, orig.span).also { it.type = BoolType } else r
        if (r is BoolLit && !r.value) return l
    }
    return null
}
