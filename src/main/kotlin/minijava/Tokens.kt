package minijava

enum class TokenKind {
    // Keywords
    PUBLIC, CLASS, STATIC, VOID, INT, BOOLEAN, CHAR, STRING, IF, ELSE, WHILE, FOR, RETURN,
    TRUE, FALSE, NEW,
    // Punctuation
    LPAREN, RPAREN, LBRACE, RBRACE, LBRACKET, RBRACKET, COMMA, SEMICOLON, DOT, ASSIGN,
    // Operators
    PLUS, MINUS, STAR, SLASH, PERCENT,
    BANG, AMP_AMP, PIPE_PIPE,
    EQ_EQ, BANG_EQ, LT, GT, LT_EQ, GT_EQ,
    // Literals
    INT_LIT, STRING_LIT, CHAR_LIT,
    // Other
    IDENT, EOF,
}

data class Token(
    val kind: TokenKind,
    val lexeme: String,
    val line: Int,
    val col: Int,
    val intValue: Int = 0,        // for INT_LIT
    val stringValue: String = "", // for STRING_LIT (decoded)
)

data class SourceSpan(val startLine: Int, val startCol: Int, val endLine: Int, val endCol: Int) {
    companion object {
        val NONE = SourceSpan(-1, -1, -1, -1)
        fun of(t: Token) = SourceSpan(t.line, t.col, t.line, t.col + t.lexeme.length)
        fun merge(a: SourceSpan, b: SourceSpan) =
            SourceSpan(a.startLine, a.startCol, b.endLine, b.endCol)
    }
}
