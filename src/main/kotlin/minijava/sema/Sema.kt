package minijava.sema

import minijava.DiagnosticSink
import minijava.ast.*

fun analyze(unit: CompilationUnit, fileBaseName: String, sink: DiagnosticSink) {
    Sema(sink, fileBaseName).analyze(unit)
}

private class Sema(val sink: DiagnosticSink, val fileBaseName: String) {

    private val methods = mutableMapOf<String, MethodDecl>()

    // Per-method mutable state.
    private var nextSlot = 0
    private var maxSlot = 0
    private var curScope: Scope? = null
    private var currentMethod: MethodDecl? = null

    private class Scope(val parent: Scope?) {
        val map = hashMapOf<String, Binding>()
    }

    private data class Binding(val slot: Int, val type: Type)

    // ===== Top-level =====

    fun analyze(unit: CompilationUnit) {
        val clazz = unit.clazz

        // Phase A: class name check.
        if (clazz.name != fileBaseName) {
            sink.report(
                clazz.span,
                "class name `${clazz.name}` does not match file name `$fileBaseName`"
            )
        }

        // Build method map, checking duplicates.
        for (m in clazz.methods) {
            val existing = methods[m.name]
            if (existing != null) {
                sink.report(m.span, "duplicate method `${m.name}`")
            } else {
                methods[m.name] = m
            }
        }

        // Fill descriptors. All array types are now freely usable as param types.
        for (m in clazz.methods) {
            // If it's named `main`, enforce exact shape:
            //   public static void main(String[])
            if (m.name == "main") {
                val ok = m.returnType == VoidType &&
                        m.params.size == 1 &&
                        m.params[0].type is StringArrayType
                if (!ok) {
                    sink.report(
                        m.span,
                        "method `main` must have signature `public static void main(String[])`"
                    )
                }
            }

            m.descriptor = buildDescriptor(m.params.map { it.type }, m.returnType)
        }

        // Phase B: per-method check.
        for (m in clazz.methods) {
            checkMethod(m)
        }
    }

    private fun buildDescriptor(paramTypes: List<Type>, ret: Type): String {
        val sb = StringBuilder()
        sb.append('(')
        for (t in paramTypes) sb.append(t.descriptor())
        sb.append(')')
        sb.append(ret.descriptor())
        return sb.toString()
    }

    // ===== Per-method checking =====

    private fun checkMethod(m: MethodDecl) {
        currentMethod = m
        nextSlot = 0
        maxSlot = 0
        curScope = null

        pushScope()
        // Params form the outermost scope.
        for (p in m.params) {
            val existing = lookup(p.name)
            if (existing != null) {
                sink.report(p.span, "duplicate parameter `${p.name}`")
                p.slot = existing.slot
            } else {
                val s = allocSlot()
                p.slot = s
                curScope!!.map[p.name] = Binding(s, p.type)
            }
        }

        // Walk the body.
        checkBlock(m.body)

        // Definite-return check.
        if (m.returnType != VoidType) {
            if (!returnsOnAllPaths(m.body)) {
                sink.report(
                    m.span,
                    "method `${m.name}` may not return a value on all paths"
                )
            }
        }

        popScope()

        m.localCount = maxSlot
        currentMethod = null
    }

    // ===== Scope / slot helpers =====

    private fun pushScope() {
        curScope = Scope(curScope)
    }

    private fun popScope() {
        curScope = curScope?.parent
    }

    private fun lookup(name: String): Binding? {
        var s = curScope
        while (s != null) {
            val b = s.map[name]
            if (b != null) return b
            s = s.parent
        }
        return null
    }

    private fun allocSlot(): Int {
        val s = nextSlot
        nextSlot += 1
        if (nextSlot > maxSlot) maxSlot = nextSlot
        return s
    }

    // ===== Statements =====

    private fun checkBlock(b: Block) {
        pushScope()
        for (s in b.stmts) checkStmt(s)
        popScope()
    }

    private fun checkStmt(s: Stmt) {
        when (s) {
            is Block -> checkBlock(s)

            is VarDeclStmt -> {
                // First: type-check the init.
                val initType = checkExpr(s.init)

                // Shadow check: any scope in stack (including params).
                if (lookup(s.name) != null) {
                    sink.report(s.span, "local `${s.name}` shadows existing declaration")
                    // Still assign a fresh slot so later references at least have a slot.
                    val slot = allocSlot()
                    s.slot = slot
                    // Register locally anyway so references resolve with correct type.
                    curScope!!.map[s.name] = Binding(slot, s.type)
                } else {
                    val slot = allocSlot()
                    s.slot = slot
                    curScope!!.map[s.name] = Binding(slot, s.type)
                }

                // Assignability: exact match, with ErrorType treated as compatible.
                if (initType != ErrorType && initType != s.type) {
                    sink.report(
                        s.span,
                        "type mismatch: cannot initialize `${s.type}` with `$initType`"
                    )
                }
            }

            is AssignStmt -> {
                val b = lookup(s.name)
                if (b == null) {
                    sink.report(s.span, "undeclared identifier `${s.name}`")
                    s.slot = -1
                    s.targetType = ErrorType
                    // Still check the value for inner errors.
                    if (s.index != null) checkExpr(s.index)
                    checkExpr(s.value)
                } else {
                    s.slot = b.slot
                    s.targetType = b.type
                    val idxType = s.index?.let { checkExpr(it) }
                    val valType = checkExpr(s.value)

                    if (s.index != null) {
                        // name[index] = value
                        val elem = b.type.arrayElemType()
                        if (elem == null && b.type != ErrorType) {
                            sink.report(
                                s.span,
                                "indexed assignment requires an array type, got `${b.type}`"
                            )
                        }
                        if (idxType != null && idxType != ErrorType && idxType != IntType) {
                            sink.report(
                                s.span,
                                "array index must be `int`, got `$idxType`"
                            )
                        }
                        if (elem != null && valType != ErrorType && valType != elem) {
                            sink.report(
                                s.span,
                                "array element must be `$elem`, got `$valType`"
                            )
                        }
                    } else {
                        // name = value — exact type match required.
                        if (valType != ErrorType && b.type != ErrorType && valType != b.type) {
                            sink.report(
                                s.span,
                                "type mismatch: cannot assign `$valType` to `${b.type}`"
                            )
                        }
                    }
                }
            }

            is IfStmt -> {
                val ct = checkExpr(s.cond)
                if (ct != ErrorType && ct != BoolType) {
                    sink.report(s.span, "if condition must be `boolean`, got `$ct`")
                }
                checkStmt(s.thenStmt)
                if (s.elseStmt != null) checkStmt(s.elseStmt)
            }

            is WhileStmt -> {
                val ct = checkExpr(s.cond)
                if (ct != ErrorType && ct != BoolType) {
                    sink.report(s.span, "while condition must be `boolean`, got `$ct`")
                }
                checkStmt(s.body)
            }

            is ForStmt -> {
                // `for` typically introduces its own scope for init.
                pushScope()
                if (s.init != null) checkStmt(s.init)
                if (s.cond != null) {
                    val ct = checkExpr(s.cond)
                    if (ct != ErrorType && ct != BoolType) {
                        sink.report(s.span, "for condition must be `boolean`, got `$ct`")
                    }
                }
                if (s.update != null) checkStmt(s.update)
                checkStmt(s.body)
                popScope()
            }

            is ReturnStmt -> {
                val m = currentMethod!!
                if (s.value == null) {
                    if (m.returnType != VoidType) {
                        sink.report(
                            s.span,
                            "method `${m.name}` must return a value of type `${m.returnType}`"
                        )
                    }
                } else {
                    val vt = checkExpr(s.value)
                    if (m.returnType == VoidType) {
                        sink.report(
                            s.span,
                            "void method `${m.name}` cannot return a value"
                        )
                    } else if (vt != ErrorType && vt != m.returnType) {
                        sink.report(
                            s.span,
                            "return type mismatch: expected `${m.returnType}`, got `$vt`"
                        )
                    }
                }
            }

            is ExprStmt -> {
                // Only CallExpr or PrintlnCall are allowed as statement-expressions.
                when (s.expr) {
                    is CallExpr, is PrintlnCall -> checkExpr(s.expr)
                    else -> {
                        // Defensive: still type-check so its internal errors surface.
                        checkExpr(s.expr)
                        sink.report(s.span, "expression result discarded")
                    }
                }
            }
        }
    }

    // ===== Expressions =====

    private fun checkExpr(e: Expr, inPrintlnArg: Boolean = false): Type {
        val t: Type = when (e) {
            is IntLit -> IntType
            is BoolLit -> BoolType
            is StringLit -> StringType
            is CharLit -> CharType

            is CastExpr -> {
                val inner = checkExpr(e.operand, inPrintlnArg = false)
                val tgt = e.targetType
                when {
                    inner == ErrorType -> tgt
                    tgt == IntType && (inner == IntType || inner == CharType) -> tgt
                    tgt == CharType && (inner == IntType || inner == CharType) -> tgt
                    else -> {
                        sink.report(e.span, "cannot cast `$inner` to `$tgt`")
                        tgt
                    }
                }
            }

            is VarRef -> {
                val b = lookup(e.name)
                if (b == null) {
                    sink.report(e.span, "undeclared identifier `${e.name}`")
                    e.slot = -1
                    ErrorType
                } else {
                    e.slot = b.slot
                    b.type
                }
            }

            is UnaryOp -> {
                val ot = checkExpr(e.operand, inPrintlnArg = false)
                when (e.op) {
                    UnOp.NEG -> {
                        if (ot == ErrorType) ErrorType
                        else if (ot == IntType) IntType
                        else {
                            sink.report(e.span, "unary `-` requires int")
                            ErrorType
                        }
                    }
                    UnOp.NOT -> {
                        if (ot == ErrorType) ErrorType
                        else if (ot == BoolType) BoolType
                        else {
                            sink.report(e.span, "unary `!` requires boolean")
                            ErrorType
                        }
                    }
                }
            }

            is BinaryOp -> checkBinaryOp(e, inPrintlnArg)

            is CallExpr -> checkCall(e)

            is PrintlnCall -> {
                val arg = e.arg
                val methodName = if (e.newline) "println" else "print"
                if (arg == null) {
                    if (!e.newline) {
                        sink.report(e.span, "System.out.print requires an argument")
                    }
                    e.argDescriptor = "()V"
                } else {
                    val at = checkExpr(arg, inPrintlnArg = true)
                    e.argDescriptor = when (at) {
                        IntType -> "(I)V"
                        BoolType -> "(Z)V"
                        CharType -> "(C)V"
                        StringType -> "(Ljava/lang/String;)V"
                        ErrorType -> "(I)V"
                        else -> {
                            sink.report(
                                e.span,
                                "System.out.$methodName argument must be int, boolean, char, or String (got `$at`)"
                            )
                            "(I)V"
                        }
                    }
                }
                VoidType
            }

            is MethodCall -> checkMethodCall(e)

            is NewArray -> {
                val st = checkExpr(e.size)
                if (st != ErrorType && st != IntType) {
                    sink.report(e.span, "array size must be `int`, got `$st`")
                }
                e.elemType.toArrayType()
                    ?: run { sink.report(e.span, "cannot create array of `${e.elemType}`"); ErrorType }
            }

            is ArrayIndex -> {
                val at = checkExpr(e.array)
                val it = checkExpr(e.index)
                val elem = at.arrayElemType()
                if (at != ErrorType && elem == null) {
                    sink.report(e.span, "indexing requires an array type, got `$at`")
                }
                if (it != ErrorType && it != IntType) {
                    sink.report(e.span, "array index must be `int`, got `$it`")
                }
                elem ?: ErrorType
            }

            is ArrayLength -> {
                val at = checkExpr(e.array)
                if (at != ErrorType && at.arrayElemType() == null) {
                    sink.report(e.span, "`.length` requires an array type, got `$at`")
                }
                IntType
            }
        }
        e.type = t
        return t
    }

    private fun checkBinaryOp(e: BinaryOp, inPrintlnArg: Boolean): Type {
        // For ADD we need to consider string concatenation (only valid in println-arg context).
        if (e.op == BinOp.ADD) {
            // Recurse with inPrintlnArg propagated (so nested `+` chains under a println can concat).
            val lt = checkExpr(e.left, inPrintlnArg = inPrintlnArg)
            val rt = checkExpr(e.right, inPrintlnArg = inPrintlnArg)

            if (lt == ErrorType || rt == ErrorType) return ErrorType

            val hasString = lt == StringType || rt == StringType

            if (hasString) {
                if (!inPrintlnArg) {
                    sink.report(
                        e.span,
                        "String concatenation only allowed inside System.out.println"
                    )
                    return ErrorType
                }
                // Each side must be int, bool, char, or String.
                if (lt != IntType && lt != BoolType && lt != CharType && lt != StringType) {
                    sink.report(
                        e.span,
                        "cannot concatenate `$lt` with String"
                    )
                    return ErrorType
                }
                if (rt != IntType && rt != BoolType && rt != CharType && rt != StringType) {
                    sink.report(
                        e.span,
                        "cannot concatenate String with `$rt`"
                    )
                    return ErrorType
                }
                e.isStringConcat = true
                return StringType
            }

            // Plain int + int.
            if (lt == IntType && rt == IntType) {
                e.isStringConcat = false
                return IntType
            }
            sink.report(e.span, "arithmetic requires int operands")
            return ErrorType
        }

        // All other binary operators: their subtrees do NOT inherit inPrintlnArg for
        // string-concat purposes — string `+` inside e.g. `<` is still a stand-alone
        // expression and should obey the usual rule. We pass inPrintlnArg=true down
        // only through ADD chains. (Relational/equality/etc. make the children not
        // the direct argument anymore, so we pass false.)
        val lt = checkExpr(e.left, inPrintlnArg = false)
        val rt = checkExpr(e.right, inPrintlnArg = false)

        return when (e.op) {
            BinOp.SUB, BinOp.MUL, BinOp.DIV, BinOp.MOD -> {
                if (lt == ErrorType || rt == ErrorType) ErrorType
                else if (lt == IntType && rt == IntType) IntType
                else {
                    sink.report(e.span, "arithmetic requires int operands")
                    ErrorType
                }
            }
            BinOp.LT, BinOp.LE, BinOp.GT, BinOp.GE -> {
                if (lt == ErrorType || rt == ErrorType) ErrorType
                else if ((lt == IntType || lt == CharType) && (rt == IntType || rt == CharType)) BoolType
                else {
                    sink.report(e.span, "relational requires int or char operands")
                    ErrorType
                }
            }
            BinOp.EQ, BinOp.NE -> {
                if (lt == ErrorType || rt == ErrorType) ErrorType
                else if (lt == IntType && rt == IntType) BoolType
                else if (lt == BoolType && rt == BoolType) BoolType
                else if ((lt == IntType || lt == CharType) && (rt == IntType || rt == CharType)) BoolType
                else {
                    sink.report(e.span, "equality requires matching int, char, or boolean operands")
                    ErrorType
                }
            }
            BinOp.AND, BinOp.OR -> {
                if (lt == ErrorType || rt == ErrorType) ErrorType
                else if (lt == BoolType && rt == BoolType) BoolType
                else {
                    sink.report(e.span, "`&&` / `||` require boolean operands")
                    ErrorType
                }
            }
            BinOp.ADD -> error("unreachable")
        }
    }

    private fun checkMethodCall(e: MethodCall): Type {
        val rt = checkExpr(e.receiver)
        for (a in e.args) checkExpr(a)
        if (rt == ErrorType) return ErrorType

        // Only String.length() and String.charAt(int) are supported.
        if (rt == StringType) {
            when (e.name) {
                "length" -> {
                    if (e.args.isNotEmpty()) {
                        sink.report(e.span, "String.length() takes no arguments")
                    }
                    e.ownerClass = "java/lang/String"
                    e.resolvedDescriptor = "()I"
                    return IntType
                }
                "charAt" -> {
                    if (e.args.size != 1) {
                        sink.report(e.span, "String.charAt() expects exactly 1 argument")
                    } else if (e.args[0].type != IntType && e.args[0].type != ErrorType) {
                        sink.report(e.args[0].span, "String.charAt() argument must be `int`, got `${e.args[0].type}`")
                    }
                    e.ownerClass = "java/lang/String"
                    e.resolvedDescriptor = "(I)C"
                    return CharType
                }
            }
        }
        sink.report(e.span, "only `.length()` and `.charAt(int)` on `String` are supported")
        return ErrorType
    }

    private fun checkCall(e: CallExpr): Type {
        val callee = methods[e.name]
        if (callee == null) {
            sink.report(e.span, "undefined method `${e.name}`")
            // Still type-check args for their internal errors.
            for (a in e.args) checkExpr(a)
            e.resolvedDescriptor = ""
            e.resolvedReturn = ErrorType
            return ErrorType
        }

        // Check arg count.
        if (e.args.size != callee.params.size) {
            sink.report(
                e.span,
                "method `${e.name}` expects ${callee.params.size} argument(s), got ${e.args.size}"
            )
            for (a in e.args) checkExpr(a)
        } else {
            for (i in e.args.indices) {
                val at = checkExpr(e.args[i])
                val pt = callee.params[i].type
                if (at != ErrorType && at != pt) {
                    sink.report(
                        e.args[i].span,
                        "argument ${i + 1} to `${e.name}`: expected `$pt`, got `$at`"
                    )
                }
            }
        }

        e.resolvedDescriptor = callee.descriptor
        e.resolvedReturn = callee.returnType
        return callee.returnType
    }

    // ===== Definite-return =====

    private fun returnsOnAllPaths(s: Stmt): Boolean {
        return when (s) {
            is ReturnStmt -> true
            is Block -> s.stmts.any { returnsOnAllPaths(it) }
            is IfStmt -> {
                if (s.elseStmt == null) false
                else returnsOnAllPaths(s.thenStmt) && returnsOnAllPaths(s.elseStmt)
            }
            is WhileStmt -> false
            is ForStmt -> false
            else -> false
        }
    }
}
