package minijava.ast

import minijava.SourceSpan

// ===== Types =====
sealed class Type {
    abstract fun descriptor(): String
}
data object IntType : Type() {
    override fun descriptor() = "I"
    override fun toString() = "int"
}
data object BoolType : Type() {
    override fun descriptor() = "Z"
    override fun toString() = "boolean"
}
data object CharType : Type() {
    override fun descriptor() = "C"
    override fun toString() = "char"
}
data object VoidType : Type() {
    override fun descriptor() = "V"
    override fun toString() = "void"
}
data object StringType : Type() {
    override fun descriptor() = "Ljava/lang/String;"
    override fun toString() = "String"
}
data object IntArrayType : Type() {
    override fun descriptor() = "[I"
    override fun toString() = "int[]"
}
data object BoolArrayType : Type() {
    override fun descriptor() = "[Z"
    override fun toString() = "boolean[]"
}
data object CharArrayType : Type() {
    override fun descriptor() = "[C"
    override fun toString() = "char[]"
}
data object StringArrayType : Type() {
    override fun descriptor() = "[Ljava/lang/String;"
    override fun toString() = "String[]"
}

/** Element type of an array type; non-array → null. */
fun Type.arrayElemType(): Type? = when (this) {
    IntArrayType -> IntType
    BoolArrayType -> BoolType
    CharArrayType -> CharType
    StringArrayType -> StringType
    else -> null
}

/** The corresponding array type for an element type, or null if not supported. */
fun Type.toArrayType(): Type? = when (this) {
    IntType -> IntArrayType
    BoolType -> BoolArrayType
    CharType -> CharArrayType
    StringType -> StringArrayType
    else -> null
}
/** Used by the typer for error recovery; never reaches codegen. */
data object ErrorType : Type() {
    override fun descriptor() = "?"
    override fun toString() = "<error>"
}

// ===== Nodes =====
sealed class Node { abstract val span: SourceSpan }

data class CompilationUnit(
    val clazz: ClassDecl,
    override val span: SourceSpan,
) : Node()

data class ClassDecl(
    val name: String,
    val methods: List<MethodDecl>,
    override val span: SourceSpan,
) : Node()

data class MethodDecl(
    val name: String,
    val returnType: Type,
    val params: List<Param>,
    val body: Block,
    override val span: SourceSpan,
    var localCount: Int = 0,
    var descriptor: String = "",
) : Node()

data class Param(
    val name: String,
    val type: Type,
    override val span: SourceSpan,
    var slot: Int = -1,
) : Node()

// ===== Statements =====
sealed class Stmt : Node()

data class Block(
    val stmts: List<Stmt>,
    override val span: SourceSpan,
) : Stmt()

data class VarDeclStmt(
    val type: Type,
    val name: String,
    val init: Expr,
    override val span: SourceSpan,
    var slot: Int = -1,
) : Stmt()

/** Simple assignment `name = value`, or array assignment `name[index] = value` when index != null. */
data class AssignStmt(
    val name: String,
    val index: Expr?,
    val value: Expr,
    override val span: SourceSpan,
    var slot: Int = -1,
    var targetType: Type = VoidType,
) : Stmt()

data class IfStmt(
    val cond: Expr,
    val thenStmt: Stmt,
    val elseStmt: Stmt?,
    override val span: SourceSpan,
) : Stmt()

data class WhileStmt(
    val cond: Expr,
    val body: Stmt,
    override val span: SourceSpan,
) : Stmt()

data class ForStmt(
    val init: Stmt?,
    val cond: Expr?,
    val update: Stmt?,
    val body: Stmt,
    override val span: SourceSpan,
) : Stmt()

data class ReturnStmt(
    val value: Expr?,
    override val span: SourceSpan,
) : Stmt()

data class ExprStmt(
    val expr: Expr,
    override val span: SourceSpan,
) : Stmt()

// ===== Expressions =====
sealed class Expr : Node() {
    var type: Type = VoidType
}

data class IntLit(val value: Int, override val span: SourceSpan) : Expr()
data class BoolLit(val value: Boolean, override val span: SourceSpan) : Expr()
data class StringLit(val value: String, override val span: SourceSpan) : Expr()
data class CharLit(val value: Int, override val span: SourceSpan) : Expr()
data class CastExpr(val targetType: Type, val operand: Expr, override val span: SourceSpan) : Expr()

data class VarRef(
    val name: String,
    override val span: SourceSpan,
    var slot: Int = -1,
) : Expr()

data class UnaryOp(
    val op: UnOp,
    val operand: Expr,
    override val span: SourceSpan,
) : Expr()

data class BinaryOp(
    val op: BinOp,
    val left: Expr,
    val right: Expr,
    override val span: SourceSpan,
    var isStringConcat: Boolean = false,
) : Expr()

data class CallExpr(
    val name: String,
    val args: List<Expr>,
    override val span: SourceSpan,
    var resolvedDescriptor: String = "",
    var resolvedReturn: Type = VoidType,
) : Expr()

data class PrintlnCall(
    val arg: Expr?,
    override val span: SourceSpan,
    val newline: Boolean = true,
    var argDescriptor: String = "",
) : Expr()

data class NewArray(val elemType: Type, val size: Expr, override val span: SourceSpan) : Expr()

/** Virtual method call on a receiver expression. Currently restricted to String.length() and String.charAt(int). */
data class MethodCall(
    val receiver: Expr,
    val name: String,
    val args: List<Expr>,
    override val span: SourceSpan,
    var ownerClass: String = "",
    var resolvedDescriptor: String = "",
) : Expr()
data class ArrayIndex(val array: Expr, val index: Expr, override val span: SourceSpan) : Expr()
data class ArrayLength(val array: Expr, override val span: SourceSpan) : Expr()

enum class UnOp { NEG, NOT }
enum class BinOp {
    ADD, SUB, MUL, DIV, MOD,
    LT, LE, GT, GE, EQ, NE,
    AND, OR,
}
