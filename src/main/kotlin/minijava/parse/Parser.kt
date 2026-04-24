package minijava.parse

import minijava.DiagnosticSink
import minijava.SourceSpan
import minijava.Token
import minijava.TokenKind
import minijava.ast.ArrayIndex
import minijava.ast.ArrayLength
import minijava.ast.AssignStmt
import minijava.ast.BinOp
import minijava.ast.BinaryOp
import minijava.ast.Block
import minijava.ast.BoolLit
import minijava.ast.BoolType
import minijava.ast.CallExpr
import minijava.ast.CastExpr
import minijava.ast.CharLit
import minijava.ast.CharType
import minijava.ast.ClassDecl
import minijava.ast.CompilationUnit
import minijava.ast.ExprStmt
import minijava.ast.Expr
import minijava.ast.ForStmt
import minijava.ast.IfStmt
import minijava.ast.IntArrayType
import minijava.ast.IntLit
import minijava.ast.IntType
import minijava.ast.MethodDecl
import minijava.ast.BoolArrayType
import minijava.ast.CharArrayType
import minijava.ast.MethodCall
import minijava.ast.NewArray
import minijava.ast.Param
import minijava.ast.PrintlnCall
import minijava.ast.ReturnStmt
import minijava.ast.Stmt
import minijava.ast.StringArrayType
import minijava.ast.StringLit
import minijava.ast.StringType
import minijava.ast.Type
import minijava.ast.UnOp
import minijava.ast.UnaryOp
import minijava.ast.VarDeclStmt
import minijava.ast.VarRef
import minijava.ast.VoidType

fun parse(tokens: List<Token>, sink: DiagnosticSink): CompilationUnit? {
    return Parser(tokens, sink).parseCompilationUnit()
}

private class Parser(val tokens: List<Token>, val sink: DiagnosticSink) {
    private var pos = 0

    // ---------- Token helpers ----------

    private fun peek(offset: Int = 0): Token {
        val i = pos + offset
        return if (i < tokens.size) tokens[i] else tokens.last()
    }

    private fun current(): Token = peek(0)

    private fun advance(): Token {
        val t = current()
        if (t.kind != TokenKind.EOF) pos++
        return t
    }

    private fun check(kind: TokenKind): Boolean = current().kind == kind

    private fun match(kind: TokenKind): Boolean {
        if (check(kind)) {
            advance()
            return true
        }
        return false
    }

    private fun expect(kind: TokenKind, message: String): Token {
        if (check(kind)) return advance()
        val t = current()
        sink.report(t, message)
        return t
    }

    private fun spanFrom(start: Token): SourceSpan =
        SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))

    private fun previousOrCurrent(): Token =
        if (pos > 0) tokens[pos - 1] else current()

    private fun isTypeStart(t: Token): Boolean = when (t.kind) {
        TokenKind.INT, TokenKind.BOOLEAN, TokenKind.CHAR, TokenKind.STRING -> true
        else -> false
    }

    // ---------- Error recovery ----------

    private fun syncToSemiOrBrace() {
        while (true) {
            val k = current().kind
            if (k == TokenKind.EOF) return
            if (k == TokenKind.SEMICOLON) {
                advance()
                return
            }
            if (k == TokenKind.RBRACE || k == TokenKind.LBRACE) return
            advance()
        }
    }

    // ---------- Entry point ----------

    fun parseCompilationUnit(): CompilationUnit? {
        val start = current()
        val clazz = parseClassDecl() ?: return null

        // Only one class allowed
        while (!check(TokenKind.EOF)) {
            val t = current()
            if (t.kind == TokenKind.PUBLIC || t.kind == TokenKind.CLASS) {
                sink.report(t, "only one class per file")
            } else {
                sink.report(t, "unexpected token '${t.lexeme}' after class")
            }
            // Consume remaining tokens to avoid infinite loop
            advance()
        }

        val span = SourceSpan.merge(SourceSpan.of(start), clazz.span)
        return CompilationUnit(clazz, span)
    }

    // ---------- Class ----------

    private fun parseClassDecl(): ClassDecl? {
        val start = current()
        if (!match(TokenKind.PUBLIC)) {
            sink.report(start, "expected 'public'")
            return null
        }
        if (!match(TokenKind.CLASS)) {
            sink.report(current(), "expected 'class'")
            return null
        }
        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected class name")
            return null
        }
        val nameTok = advance()
        // Reject extends/implements if they slip through (lexer should catch, but be defensive)
        while (check(TokenKind.IDENT) &&
            (current().lexeme == "extends" || current().lexeme == "implements")
        ) {
            sink.report(current(), "'${current().lexeme}' not supported")
            advance()
            // skip the following ident(s) if any
            if (check(TokenKind.IDENT)) advance()
        }
        if (!match(TokenKind.LBRACE)) {
            sink.report(current(), "expected '{' after class name")
            return null
        }

        val methods = mutableListOf<MethodDecl>()
        while (!check(TokenKind.RBRACE) && !check(TokenKind.EOF)) {
            val before = pos
            val m = parseMethodDecl()
            if (m != null) methods.add(m)
            if (pos == before) {
                // Ensure progress
                sink.report(current(), "unexpected token '${current().lexeme}' in class body")
                advance()
            }
        }

        val endTok = current()
        if (!match(TokenKind.RBRACE)) {
            sink.report(endTok, "expected '}' to close class")
        }

        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return ClassDecl(nameTok.lexeme, methods, span)
    }

    // ---------- Method ----------

    private fun parseMethodDecl(): MethodDecl? {
        val start = current()
        if (!check(TokenKind.PUBLIC)) {
            sink.report(current(), "expected 'public'")
            // advance a token to avoid being stuck
            return null
        }
        advance() // consume public

        if (!check(TokenKind.STATIC)) {
            // Instance member: report and try to recover
            sink.report(current(), "instance members not supported; only `static` methods allowed")
            // Attempt to still parse as if static were there
        } else {
            advance() // consume static
        }

        val returnType = parseReturnType()

        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected method name")
            // skip to next '}' to recover
            while (!check(TokenKind.RBRACE) && !check(TokenKind.EOF) && !check(TokenKind.PUBLIC)) {
                advance()
            }
            return null
        }
        val nameTok = advance()

        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '(' after method name")
            return null
        }

        val params = mutableListOf<Param>()
        if (!check(TokenKind.RPAREN)) {
            val p = parseParam()
            if (p != null) params.add(p)
            while (match(TokenKind.COMMA)) {
                val p2 = parseParam()
                if (p2 != null) params.add(p2)
            }
        }
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after parameter list")
        }

        val body = parseBlock()
        val span = SourceSpan.merge(SourceSpan.of(start), body.span)
        return MethodDecl(nameTok.lexeme, returnType, params, body, span)
    }

    private fun parseReturnType(): Type {
        if (check(TokenKind.VOID)) {
            advance()
            return VoidType
        }
        return parseType()
    }

    private fun parseType(): Type {
        val t = current()
        return when (t.kind) {
            TokenKind.INT -> {
                advance()
                if (check(TokenKind.LBRACKET) && peek(1).kind == TokenKind.RBRACKET) {
                    advance(); advance()
                    IntArrayType
                } else {
                    IntType
                }
            }
            TokenKind.BOOLEAN -> {
                advance()
                if (check(TokenKind.LBRACKET) && peek(1).kind == TokenKind.RBRACKET) {
                    advance(); advance()
                    BoolArrayType
                } else {
                    BoolType
                }
            }
            TokenKind.CHAR -> {
                advance()
                if (check(TokenKind.LBRACKET) && peek(1).kind == TokenKind.RBRACKET) {
                    advance(); advance()
                    CharArrayType
                } else {
                    CharType
                }
            }
            TokenKind.STRING -> {
                advance()
                if (check(TokenKind.LBRACKET) && peek(1).kind == TokenKind.RBRACKET) {
                    advance(); advance()
                    StringArrayType
                } else {
                    StringType
                }
            }
            else -> {
                sink.report(t, "unknown type")
                // don't advance: let caller decide; but advance once to make progress
                advance()
                VoidType
            }
        }
    }

    private fun parseParam(): Param? {
        val start = current()
        if (!isTypeStart(start)) {
            sink.report(start, "expected parameter type")
            return null
        }
        val type = parseType()
        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected parameter name")
            return null
        }
        val nameTok = advance()
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(nameTok))
        return Param(nameTok.lexeme, type, span)
    }

    // ---------- Block ----------

    private fun parseBlock(): Block {
        val start = current()
        if (!match(TokenKind.LBRACE)) {
            sink.report(current(), "expected '{'")
            // build empty block at this position
            return Block(emptyList(), SourceSpan.of(start))
        }
        val stmts = mutableListOf<Stmt>()
        while (!check(TokenKind.RBRACE) && !check(TokenKind.EOF)) {
            val before = pos
            val s = parseStmt()
            if (s != null) stmts.add(s)
            if (pos == before) {
                sink.report(current(), "unexpected token '${current().lexeme}' in block")
                advance()
            }
        }
        if (!match(TokenKind.RBRACE)) {
            sink.report(current(), "expected '}'")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return Block(stmts, span)
    }

    // ---------- Statements ----------

    private fun parseStmt(): Stmt? {
        val t = current()
        return when (t.kind) {
            TokenKind.LBRACE -> parseBlock()
            TokenKind.IF -> parseIf()
            TokenKind.WHILE -> parseWhile()
            TokenKind.FOR -> parseFor()
            TokenKind.RETURN -> parseReturn()
            TokenKind.INT, TokenKind.BOOLEAN, TokenKind.CHAR, TokenKind.STRING -> parseVarDeclStmt()
            TokenKind.IDENT -> parseIdentStartingStmt()
            TokenKind.SEMICOLON -> {
                // empty statement: treat as no-op, skip
                advance()
                null
            }
            else -> {
                // Try parsing as expression statement
                parseExprStmt()
            }
        }
    }

    private fun parseVarDeclStmt(): Stmt? {
        val start = current()
        val type = parseType()
        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected variable name")
            syncToSemiOrBrace()
            return null
        }
        val nameTok = advance()
        if (!match(TokenKind.ASSIGN)) {
            sink.report(current(), "expected '=' in variable declaration")
            syncToSemiOrBrace()
            return null
        }
        val init = parseExpr()
        val endTok = current()
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(endTok, "expected ';' after variable declaration")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return VarDeclStmt(type, nameTok.lexeme, init, span)
    }

    private fun parseIdentStartingStmt(): Stmt? {
        val t = current()
        // Handle System.out.println as a full expression statement
        if (t.lexeme == "System") {
            return parseExprStmt()
        }
        val next = peek(1)
        return when (next.kind) {
            TokenKind.LPAREN -> parseExprStmt()
            TokenKind.ASSIGN -> parseSimpleAssignStmt()
            TokenKind.LBRACKET -> parseArrayAssignStmt()
            else -> {
                // Could be an expression that begins with an ident followed by something odd
                // This would normally not form a valid statement; treat as expr stmt to get diagnostics
                parseExprStmt()
            }
        }
    }

    private fun parseSimpleAssignStmt(): Stmt? {
        val start = current()
        val nameTok = advance() // IDENT
        expect(TokenKind.ASSIGN, "expected '='")
        val value = parseExpr()
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(current(), "expected ';' after assignment")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return AssignStmt(nameTok.lexeme, null, value, span)
    }

    private fun parseArrayAssignStmt(): Stmt? {
        val start = current()
        val nameTok = advance() // IDENT
        if (!match(TokenKind.LBRACKET)) {
            sink.report(current(), "expected '['")
            syncToSemiOrBrace()
            return null
        }
        val index = parseExpr()
        if (!match(TokenKind.RBRACKET)) {
            sink.report(current(), "expected ']'")
            syncToSemiOrBrace()
            return null
        }
        if (check(TokenKind.ASSIGN)) {
            advance()
            val value = parseExpr()
            if (!match(TokenKind.SEMICOLON)) {
                sink.report(current(), "expected ';' after assignment")
            }
            val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
            return AssignStmt(nameTok.lexeme, index, value, span)
        } else {
            sink.report(start, "assignment is a statement, not an expression")
            syncToSemiOrBrace()
            return null
        }
    }

    private fun parseIf(): Stmt {
        val start = current()
        advance() // if
        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '(' after 'if'")
        }
        val cond = parseExpr()
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after if condition")
        }
        val thenStmt = parseStmt() ?: Block(emptyList(), SourceSpan.of(current()))
        val elseStmt: Stmt? = if (match(TokenKind.ELSE)) {
            parseStmt() ?: Block(emptyList(), SourceSpan.of(current()))
        } else null
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return IfStmt(cond, thenStmt, elseStmt, span)
    }

    private fun parseWhile(): Stmt {
        val start = current()
        advance() // while
        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '(' after 'while'")
        }
        val cond = parseExpr()
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after while condition")
        }
        val body = parseStmt() ?: Block(emptyList(), SourceSpan.of(current()))
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return WhileStmtWrap(cond, body, span)
    }

    // Wrapper for readability, inline construct
    @Suppress("FunctionName")
    private fun WhileStmtWrap(cond: Expr, body: Stmt, span: SourceSpan): Stmt =
        minijava.ast.WhileStmt(cond, body, span)

    private fun parseFor(): Stmt {
        val start = current()
        advance() // for
        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '(' after 'for'")
        }
        // Init
        val init: Stmt? = when {
            check(TokenKind.SEMICOLON) -> null
            isTypeStart(current()) -> parseForInitVarDecl()
            check(TokenKind.IDENT) -> parseForInitAssign()
            else -> {
                sink.report(current(), "expected for-init")
                null
            }
        }
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(current(), "expected ';' after for-init")
        }
        // Cond
        val cond: Expr? = if (check(TokenKind.SEMICOLON)) null else parseExpr()
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(current(), "expected ';' after for-condition")
        }
        // Update
        val update: Stmt? = if (check(TokenKind.RPAREN)) null else parseForUpdateAssign()
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after for-update")
        }
        val body = parseStmt() ?: Block(emptyList(), SourceSpan.of(current()))
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return ForStmt(init, cond, update, body, span)
    }

    private fun parseForInitVarDecl(): Stmt? {
        val start = current()
        val type = parseType()
        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected variable name")
            return null
        }
        val nameTok = advance()
        if (!match(TokenKind.ASSIGN)) {
            sink.report(current(), "expected '=' in for-init declaration")
            return null
        }
        val init = parseExpr()
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return VarDeclStmt(type, nameTok.lexeme, init, span)
    }

    private fun parseForInitAssign(): Stmt? = parseForUpdateAssign()

    private fun parseForUpdateAssign(): Stmt? {
        val start = current()
        if (!check(TokenKind.IDENT)) {
            sink.report(current(), "expected identifier")
            return null
        }
        val nameTok = advance()
        if (match(TokenKind.ASSIGN)) {
            val value = parseExpr()
            val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
            return AssignStmt(nameTok.lexeme, null, value, span)
        } else if (match(TokenKind.LBRACKET)) {
            val index = parseExpr()
            if (!match(TokenKind.RBRACKET)) {
                sink.report(current(), "expected ']'")
                return null
            }
            if (!match(TokenKind.ASSIGN)) {
                sink.report(current(), "expected '=' in array assignment")
                return null
            }
            val value = parseExpr()
            val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
            return AssignStmt(nameTok.lexeme, index, value, span)
        } else {
            sink.report(current(), "expected '=' or '[' in for-update")
            return null
        }
    }

    private fun parseReturn(): Stmt {
        val start = current()
        advance() // return
        val value: Expr? = if (check(TokenKind.SEMICOLON)) null else parseExpr()
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(current(), "expected ';' after return")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return ReturnStmt(value, span)
    }

    private fun parseExprStmt(): Stmt? {
        val start = current()
        val expr = parseExpr()
        if (!match(TokenKind.SEMICOLON)) {
            sink.report(current(), "expected ';' after expression")
        }
        if (expr !is CallExpr && expr !is PrintlnCall) {
            sink.report(expr.span, "expression result discarded")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(previousOrCurrent()))
        return ExprStmt(expr, span)
    }

    // ---------- Expressions ----------

    private fun parseExpr(): Expr = parseOr()

    private fun parseOr(): Expr {
        var left = parseAnd()
        while (check(TokenKind.PIPE_PIPE)) {
            advance()
            val right = parseAnd()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(BinOp.OR, left, right, span)
        }
        return left
    }

    private fun parseAnd(): Expr {
        var left = parseEq()
        while (check(TokenKind.AMP_AMP)) {
            advance()
            val right = parseEq()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(BinOp.AND, left, right, span)
        }
        return left
    }

    private fun parseEq(): Expr {
        var left = parseRel()
        while (check(TokenKind.EQ_EQ) || check(TokenKind.BANG_EQ)) {
            val op = if (current().kind == TokenKind.EQ_EQ) BinOp.EQ else BinOp.NE
            advance()
            val right = parseRel()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(op, left, right, span)
        }
        return left
    }

    private fun parseRel(): Expr {
        var left = parseAdd()
        while (check(TokenKind.LT) || check(TokenKind.GT) ||
            check(TokenKind.LT_EQ) || check(TokenKind.GT_EQ)
        ) {
            val op = when (current().kind) {
                TokenKind.LT -> BinOp.LT
                TokenKind.GT -> BinOp.GT
                TokenKind.LT_EQ -> BinOp.LE
                else -> BinOp.GE
            }
            advance()
            val right = parseAdd()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(op, left, right, span)
        }
        return left
    }

    private fun parseAdd(): Expr {
        var left = parseMul()
        while (check(TokenKind.PLUS) || check(TokenKind.MINUS)) {
            val op = if (current().kind == TokenKind.PLUS) BinOp.ADD else BinOp.SUB
            advance()
            val right = parseMul()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(op, left, right, span)
        }
        return left
    }

    private fun parseMul(): Expr {
        var left = parseUnary()
        while (check(TokenKind.STAR) || check(TokenKind.SLASH) || check(TokenKind.PERCENT)) {
            val op = when (current().kind) {
                TokenKind.STAR -> BinOp.MUL
                TokenKind.SLASH -> BinOp.DIV
                else -> BinOp.MOD
            }
            advance()
            val right = parseUnary()
            val span = SourceSpan.merge(left.span, right.span)
            left = BinaryOp(op, left, right, span)
        }
        return left
    }

    private fun parseUnary(): Expr {
        val t = current()
        if (check(TokenKind.BANG)) {
            advance()
            val operand = parseUnary()
            val span = SourceSpan.merge(SourceSpan.of(t), operand.span)
            return UnaryOp(UnOp.NOT, operand, span)
        }
        if (check(TokenKind.MINUS)) {
            advance()
            val operand = parseUnary()
            val span = SourceSpan.merge(SourceSpan.of(t), operand.span)
            return UnaryOp(UnOp.NEG, operand, span)
        }
        // Cast: `(` Type `)` UnaryExpr  — disambiguate from parenthesized expr via next-token lookahead.
        if (check(TokenKind.LPAREN)) {
            val next = peek(1).kind
            if (next == TokenKind.INT || next == TokenKind.BOOLEAN ||
                next == TokenKind.CHAR || next == TokenKind.STRING
            ) {
                advance() // (
                val target = parseType()
                if (!match(TokenKind.RPAREN)) {
                    sink.report(current(), "expected ')' after cast type")
                }
                val operand = parseUnary()
                val span = SourceSpan.merge(SourceSpan.of(t), operand.span)
                return CastExpr(target, operand, span)
            }
        }
        return parsePostfix()
    }

    private fun parsePostfix(): Expr {
        var e = parsePrimary()
        while (true) {
            when {
                check(TokenKind.LBRACKET) -> {
                    advance()
                    val idx = parseExpr()
                    val endTok = current()
                    if (!match(TokenKind.RBRACKET)) {
                        sink.report(current(), "expected ']'")
                    }
                    val span = SourceSpan.merge(e.span, SourceSpan.of(endTok))
                    e = ArrayIndex(e, idx, span)
                }
                check(TokenKind.DOT) -> {
                    advance()
                    if (!check(TokenKind.IDENT)) {
                        sink.report(current(), "expected member name after `.`")
                        if (!check(TokenKind.EOF)) advance()
                        return e
                    }
                    val nameTok = advance()
                    if (check(TokenKind.LPAREN)) {
                        // method call: .name(args)
                        advance()
                        val args = mutableListOf<Expr>()
                        if (!check(TokenKind.RPAREN)) {
                            args.add(parseExpr())
                            while (match(TokenKind.COMMA)) args.add(parseExpr())
                        }
                        val endTok = current()
                        if (!match(TokenKind.RPAREN)) {
                            sink.report(current(), "expected ')' after method arguments")
                        }
                        val span = SourceSpan.merge(e.span, SourceSpan.of(endTok))
                        e = MethodCall(e, nameTok.lexeme, args, span)
                    } else if (nameTok.lexeme == "length") {
                        val span = SourceSpan.merge(e.span, SourceSpan.of(nameTok))
                        e = ArrayLength(e, span)
                    } else {
                        sink.report(nameTok, "expected `length` or a method call after `.`")
                        return e
                    }
                }
                else -> return e
            }
        }
    }

    private fun parsePrimary(): Expr {
        val t = current()
        return when (t.kind) {
            TokenKind.INT_LIT -> {
                advance()
                IntLit(t.intValue, SourceSpan.of(t))
            }
            TokenKind.STRING_LIT -> {
                advance()
                StringLit(t.stringValue, SourceSpan.of(t))
            }
            TokenKind.CHAR_LIT -> {
                advance()
                CharLit(t.intValue, SourceSpan.of(t))
            }
            TokenKind.TRUE -> {
                advance()
                BoolLit(true, SourceSpan.of(t))
            }
            TokenKind.FALSE -> {
                advance()
                BoolLit(false, SourceSpan.of(t))
            }
            TokenKind.NEW -> parseNew()
            TokenKind.LPAREN -> {
                advance()
                val inner = parseExpr()
                if (!match(TokenKind.RPAREN)) {
                    sink.report(current(), "expected ')'")
                }
                inner
            }
            TokenKind.IDENT -> {
                if (t.lexeme == "System") {
                    parsePrintlnCall()
                } else if (peek(1).kind == TokenKind.LPAREN) {
                    parseCallExpr()
                } else if (peek(1).kind == TokenKind.ASSIGN) {
                    // Assignment used as expression
                    sink.report(t, "assignment is a statement, not an expression")
                    advance() // consume IDENT
                    advance() // consume '='
                    // Parse RHS to keep going
                    parseExpr()
                } else {
                    advance()
                    VarRef(t.lexeme, SourceSpan.of(t))
                }
            }
            else -> {
                sink.report(t, "expected expression, got '${t.lexeme}'")
                // Advance to avoid infinite loop
                if (!check(TokenKind.EOF)) advance()
                // Return a dummy VarRef to allow parsing to continue
                VarRef("<error>", SourceSpan.of(t))
            }
        }
    }

    private fun parseNew(): Expr {
        val start = current()
        advance() // new
        val elemType: Type = when (current().kind) {
            TokenKind.INT -> { advance(); IntType }
            TokenKind.BOOLEAN -> { advance(); BoolType }
            TokenKind.CHAR -> { advance(); CharType }
            TokenKind.STRING -> { advance(); StringType }
            else -> {
                sink.report(current(), "expected `int`, `boolean`, `char`, or `String` after `new`")
                if (!check(TokenKind.EOF)) advance()
                return VarRef("<error>", SourceSpan.of(start))
            }
        }
        if (!match(TokenKind.LBRACKET)) {
            sink.report(current(), "expected `[` after element type in `new`")
            return VarRef("<error>", SourceSpan.of(start))
        }
        val size = parseExpr()
        val endTok = current()
        if (!match(TokenKind.RBRACKET)) {
            sink.report(current(), "expected ']'")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(endTok))
        return NewArray(elemType, size, span)
    }

    private fun parsePrintlnCall(): Expr {
        val start = current() // IDENT "System"
        // Consume: System . out . println ( [Expr] )
        advance() // System
        if (!match(TokenKind.DOT)) {
            sink.report(current(), "expected System.out.println")
            return VarRef("<error>", SourceSpan.of(start))
        }
        if (!(check(TokenKind.IDENT) && current().lexeme == "out")) {
            sink.report(current(), "expected System.out.println")
            return VarRef("<error>", SourceSpan.of(start))
        }
        advance() // out
        if (!match(TokenKind.DOT)) {
            sink.report(current(), "expected System.out.println")
            return VarRef("<error>", SourceSpan.of(start))
        }
        val method = if (check(TokenKind.IDENT) && (current().lexeme == "println" || current().lexeme == "print")) {
            current().lexeme
        } else {
            sink.report(current(), "expected System.out.println or System.out.print")
            return VarRef("<error>", SourceSpan.of(start))
        }
        advance() // println or print
        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '(' after $method")
            return VarRef("<error>", SourceSpan.of(start))
        }
        val arg: Expr? = if (check(TokenKind.RPAREN)) null else parseExpr()
        val endTok = current()
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after $method argument")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(endTok))
        return PrintlnCall(arg, span, newline = (method == "println"))
    }

    private fun parseCallExpr(): Expr {
        val start = current()
        val nameTok = advance() // IDENT
        if (!match(TokenKind.LPAREN)) {
            sink.report(current(), "expected '('")
            return VarRef(nameTok.lexeme, SourceSpan.of(nameTok))
        }
        val args = mutableListOf<Expr>()
        if (!check(TokenKind.RPAREN)) {
            args.add(parseExpr())
            while (match(TokenKind.COMMA)) {
                args.add(parseExpr())
            }
        }
        val endTok = current()
        if (!match(TokenKind.RPAREN)) {
            sink.report(current(), "expected ')' after arguments")
        }
        val span = SourceSpan.merge(SourceSpan.of(start), SourceSpan.of(endTok))
        return CallExpr(nameTok.lexeme, args, span)
    }
}
