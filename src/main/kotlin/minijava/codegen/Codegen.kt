package minijava.codegen

import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Opcodes.*

import minijava.ast.*

fun emit(unit: CompilationUnit, sourceFileName: String = ""): ByteArray {
    return Codegen(unit.clazz.name, sourceFileName).run(unit)
}

private class Codegen(val className: String, val sourceFileName: String) {
    private val cw = ClassWriter(ClassWriter.COMPUTE_FRAMES)

    fun run(unit: CompilationUnit): ByteArray {
        cw.visit(
            V17,
            ACC_PUBLIC or ACC_SUPER,
            className,
            null,
            "java/lang/Object",
            null
        )
        if (sourceFileName.isNotEmpty()) cw.visitSource(sourceFileName, null)
        for (m in unit.clazz.methods) {
            emitMethod(m)
        }
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun emitMethod(m: MethodDecl) {
        val mv = cw.visitMethod(
            ACC_PUBLIC or ACC_STATIC,
            m.name,
            m.descriptor,
            null,
            null
        )
        mv.visitCode()
        val gen = MethodGen(mv, className)
        gen.emitStmt(m.body)
        if (m.returnType == VoidType) {
            mv.visitInsn(RETURN)
        }
        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }
}

private class MethodGen(val mv: MethodVisitor, val className: String) {

    fun emitStmt(s: Stmt) {
        if (s !is Block && s.span.startLine > 0) {
            val lbl = Label()
            mv.visitLabel(lbl)
            mv.visitLineNumber(s.span.startLine, lbl)
        }
        when (s) {
            is Block -> {
                for (st in s.stmts) emitStmt(st)
            }
            is VarDeclStmt -> {
                emitExpr(s.init)
                mv.visitVarInsn(storeOp(s.type), s.slot)
            }
            is AssignStmt -> {
                if (s.index == null) {
                    emitExpr(s.value)
                    mv.visitVarInsn(storeOp(s.targetType), s.slot)
                } else {
                    mv.visitVarInsn(ALOAD, s.slot)
                    emitExpr(s.index)
                    emitExpr(s.value)
                    mv.visitInsn(arrayStoreOp(s.targetType))
                }
            }
            is IfStmt -> {
                val lElse = Label()
                val lEnd = Label()
                emitExpr(s.cond)
                mv.visitJumpInsn(IFEQ, lElse)
                emitStmt(s.thenStmt)
                // Skip the fall-through GOTO when the then-branch can never fall through.
                val thenExits = alwaysExits(s.thenStmt)
                if (!thenExits) mv.visitJumpInsn(GOTO, lEnd)
                mv.visitLabel(lElse)
                if (s.elseStmt != null) emitStmt(s.elseStmt)
                mv.visitLabel(lEnd)
            }
            is WhileStmt -> {
                val lStart = Label()
                val lEnd = Label()
                mv.visitLabel(lStart)
                emitExpr(s.cond)
                mv.visitJumpInsn(IFEQ, lEnd)
                emitStmt(s.body)
                mv.visitJumpInsn(GOTO, lStart)
                mv.visitLabel(lEnd)
            }
            is ForStmt -> {
                if (s.init != null) emitStmt(s.init)
                val lStart = Label()
                val lEnd = Label()
                mv.visitLabel(lStart)
                if (s.cond != null) {
                    emitExpr(s.cond)
                    mv.visitJumpInsn(IFEQ, lEnd)
                }
                emitStmt(s.body)
                if (s.update != null) emitStmt(s.update)
                mv.visitJumpInsn(GOTO, lStart)
                mv.visitLabel(lEnd)
            }
            is ReturnStmt -> {
                if (s.value != null) {
                    emitExpr(s.value)
                    val rt = s.value.type
                    when (rt) {
                        IntType, BoolType -> mv.visitInsn(IRETURN)
                        StringType, IntArrayType, StringArrayType -> mv.visitInsn(ARETURN)
                        else -> error("return of unsupported type: $rt")
                    }
                } else {
                    mv.visitInsn(RETURN)
                }
            }
            is ExprStmt -> {
                val e = s.expr
                emitExpr(e)
                // PrintlnCall returns void -> no value on stack
                if (e is PrintlnCall) {
                    // nothing
                } else if (e is CallExpr && e.resolvedReturn != VoidType) {
                    mv.visitInsn(POP)
                }
            }
        }
    }

    fun emitExpr(e: Expr) {
        when (e) {
            is IntLit -> pushInt(e.value)
            is BoolLit -> mv.visitInsn(if (e.value) ICONST_1 else ICONST_0)
            is StringLit -> mv.visitLdcInsn(e.value)
            is CharLit -> pushInt(e.value)
            is CastExpr -> {
                emitExpr(e.operand)
                val from = e.operand.type
                val to = e.targetType
                // Only int <-> char matter at bytecode level. I2C truncates to 16 bits.
                if (to == CharType && from == IntType) mv.visitInsn(I2C)
                // char -> int, int -> int, char -> char: no bytecode change needed.
            }
            is VarRef -> {
                mv.visitVarInsn(loadOp(e.type), e.slot)
            }
            is UnaryOp -> {
                emitExpr(e.operand)
                when (e.op) {
                    UnOp.NEG -> mv.visitInsn(INEG)
                    UnOp.NOT -> {
                        mv.visitInsn(ICONST_1)
                        mv.visitInsn(IXOR)
                    }
                }
            }
            is BinaryOp -> emitBinary(e)
            is CallExpr -> {
                for (a in e.args) emitExpr(a)
                mv.visitMethodInsn(
                    INVOKESTATIC,
                    className,
                    e.name,
                    e.resolvedDescriptor,
                    false
                )
            }
            is MethodCall -> {
                emitExpr(e.receiver)
                for (a in e.args) emitExpr(a)
                mv.visitMethodInsn(
                    INVOKEVIRTUAL,
                    e.ownerClass,
                    e.name,
                    e.resolvedDescriptor,
                    false
                )
            }
            is PrintlnCall -> emitPrintln(e)
            is NewArray -> {
                emitExpr(e.size)
                when (e.elemType) {
                    IntType -> mv.visitIntInsn(NEWARRAY, T_INT)
                    BoolType -> mv.visitIntInsn(NEWARRAY, T_BOOLEAN)
                    CharType -> mv.visitIntInsn(NEWARRAY, T_CHAR)
                    StringType -> mv.visitTypeInsn(ANEWARRAY, "java/lang/String")
                    else -> error("cannot create array of ${e.elemType}")
                }
            }
            is ArrayIndex -> {
                emitExpr(e.array)
                emitExpr(e.index)
                mv.visitInsn(arrayLoadOp(e.array.type))
            }
            is ArrayLength -> {
                emitExpr(e.array)
                mv.visitInsn(ARRAYLENGTH)
            }
        }
    }

    private fun emitBinary(e: BinaryOp) {
        // String concat only appears inside println; Codegen handles it there.
        // If we encounter a BinaryOp ADD with isStringConcat=true here, treat it
        // as a concat expression standalone (yielding a String).
        if (e.op == BinOp.ADD && e.isStringConcat) {
            emitConcatTree(e)
            return
        }
        when (e.op) {
            BinOp.ADD, BinOp.SUB, BinOp.MUL, BinOp.DIV, BinOp.MOD -> {
                emitExpr(e.left)
                emitExpr(e.right)
                val op = when (e.op) {
                    BinOp.ADD -> IADD
                    BinOp.SUB -> ISUB
                    BinOp.MUL -> IMUL
                    BinOp.DIV -> IDIV
                    BinOp.MOD -> IREM
                    else -> error("unreachable")
                }
                mv.visitInsn(op)
            }
            BinOp.LT, BinOp.LE, BinOp.GT, BinOp.GE, BinOp.EQ, BinOp.NE -> {
                emitExpr(e.left)
                emitExpr(e.right)
                val jmp = when (e.op) {
                    BinOp.LT -> IF_ICMPLT
                    BinOp.LE -> IF_ICMPLE
                    BinOp.GT -> IF_ICMPGT
                    BinOp.GE -> IF_ICMPGE
                    BinOp.EQ -> IF_ICMPEQ
                    BinOp.NE -> IF_ICMPNE
                    else -> error("unreachable")
                }
                val lTrue = Label()
                val lEnd = Label()
                mv.visitJumpInsn(jmp, lTrue)
                mv.visitInsn(ICONST_0)
                mv.visitJumpInsn(GOTO, lEnd)
                mv.visitLabel(lTrue)
                mv.visitInsn(ICONST_1)
                mv.visitLabel(lEnd)
            }
            BinOp.AND -> {
                val lFalse = Label()
                val lEnd = Label()
                emitExpr(e.left)
                mv.visitJumpInsn(IFEQ, lFalse)
                emitExpr(e.right)
                mv.visitJumpInsn(IFEQ, lFalse)
                mv.visitInsn(ICONST_1)
                mv.visitJumpInsn(GOTO, lEnd)
                mv.visitLabel(lFalse)
                mv.visitInsn(ICONST_0)
                mv.visitLabel(lEnd)
            }
            BinOp.OR -> {
                val lTrue = Label()
                val lEnd = Label()
                emitExpr(e.left)
                mv.visitJumpInsn(IFNE, lTrue)
                emitExpr(e.right)
                mv.visitJumpInsn(IFNE, lTrue)
                mv.visitInsn(ICONST_0)
                mv.visitJumpInsn(GOTO, lEnd)
                mv.visitLabel(lTrue)
                mv.visitInsn(ICONST_1)
                mv.visitLabel(lEnd)
            }
        }
    }

    private fun emitPrintln(e: PrintlnCall) {
        mv.visitFieldInsn(
            GETSTATIC,
            "java/lang/System",
            "out",
            "Ljava/io/PrintStream;"
        )
        val methodName = if (e.newline) "println" else "print"
        if (e.arg == null) {
            mv.visitMethodInsn(
                INVOKEVIRTUAL,
                "java/io/PrintStream",
                methodName,
                "()V",
                false
            )
            return
        }
        val arg = e.arg
        // If the arg is a String-valued + tree marked as concat, build a StringBuilder chain.
        val isConcatRoot = arg is BinaryOp && arg.op == BinOp.ADD && arg.isStringConcat
        if (isConcatRoot) {
            emitConcatTree(arg)
        } else {
            emitExpr(arg)
        }
        mv.visitMethodInsn(
            INVOKEVIRTUAL,
            "java/io/PrintStream",
            methodName,
            e.argDescriptor,
            false
        )
    }

    fun emitConcatTree(e: Expr) {
        mv.visitTypeInsn(NEW, "java/lang/StringBuilder")
        mv.visitInsn(DUP)
        mv.visitMethodInsn(
            INVOKESPECIAL,
            "java/lang/StringBuilder",
            "<init>",
            "()V",
            false
        )
        appendLeaves(e)
        mv.visitMethodInsn(
            INVOKEVIRTUAL,
            "java/lang/StringBuilder",
            "toString",
            "()Ljava/lang/String;",
            false
        )
    }

    private fun appendLeaves(e: Expr) {
        if (e is BinaryOp && e.op == BinOp.ADD && e.isStringConcat) {
            appendLeaves(e.left)
            appendLeaves(e.right)
        } else {
            appendLeaf(e)
        }
    }

    fun appendLeaf(e: Expr) {
        emitExpr(e)
        val desc = when (e.type) {
            IntType -> "(I)Ljava/lang/StringBuilder;"
            BoolType -> "(Z)Ljava/lang/StringBuilder;"
            CharType -> "(C)Ljava/lang/StringBuilder;"
            StringType -> "(Ljava/lang/String;)Ljava/lang/StringBuilder;"
            else -> error("cannot append leaf of type ${e.type}")
        }
        mv.visitMethodInsn(
            INVOKEVIRTUAL,
            "java/lang/StringBuilder",
            "append",
            desc,
            false
        )
    }

    fun pushInt(n: Int) {
        when (n) {
            -1 -> mv.visitInsn(ICONST_M1)
            0 -> mv.visitInsn(ICONST_0)
            1 -> mv.visitInsn(ICONST_1)
            2 -> mv.visitInsn(ICONST_2)
            3 -> mv.visitInsn(ICONST_3)
            4 -> mv.visitInsn(ICONST_4)
            5 -> mv.visitInsn(ICONST_5)
            in -128..127 -> mv.visitIntInsn(BIPUSH, n)
            in -32768..32767 -> mv.visitIntInsn(SIPUSH, n)
            else -> mv.visitLdcInsn(n)
        }
    }

    fun loadOp(t: Type): Int = when (t) {
        IntType, BoolType, CharType -> ILOAD
        StringType, IntArrayType, BoolArrayType, CharArrayType, StringArrayType -> ALOAD
        else -> error("no load opcode for type $t")
    }

    fun storeOp(t: Type): Int = when (t) {
        IntType, BoolType, CharType -> ISTORE
        StringType, IntArrayType, BoolArrayType, CharArrayType, StringArrayType -> ASTORE
        else -> error("no store opcode for type $t")
    }

    fun arrayLoadOp(arrayType: Type): Int = when (arrayType) {
        IntArrayType -> IALOAD
        BoolArrayType -> BALOAD
        CharArrayType -> CALOAD
        StringArrayType -> AALOAD
        else -> error("no array load opcode for $arrayType")
    }

    fun arrayStoreOp(arrayType: Type): Int = when (arrayType) {
        IntArrayType -> IASTORE
        BoolArrayType -> BASTORE
        CharArrayType -> CASTORE
        StringArrayType -> AASTORE
        else -> error("no array store opcode for $arrayType")
    }

    /** Conservative check: does this stmt always leave the enclosing method via return? */
    private fun alwaysExits(s: Stmt): Boolean = when (s) {
        is ReturnStmt -> true
        is Block -> s.stmts.any { alwaysExits(it) }
        is IfStmt -> s.elseStmt != null &&
            alwaysExits(s.thenStmt) &&
            alwaysExits(s.elseStmt)
        else -> false
    }
}
