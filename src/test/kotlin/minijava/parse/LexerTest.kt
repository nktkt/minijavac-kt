package minijava.parse

import minijava.Diagnostic
import minijava.DiagnosticSink
import minijava.Token
import minijava.TokenKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class LexerTest {

    private fun lexOk(src: String): List<Token> {
        val sink = DiagnosticSink("t")
        val tokens = lex(src, sink)
        assertTrue(!sink.hasErrors, "expected no errors, got: ${sink.all}")
        return tokens
    }

    private fun lexErr(src: String): List<Diagnostic> {
        val sink = DiagnosticSink("t")
        lex(src, sink)
        return sink.all
    }

    private fun kinds(tokens: List<Token>): List<TokenKind> = tokens.map { it.kind }

    // ------------------------------------------------------------------
    // Happy-path
    // ------------------------------------------------------------------

    @Test fun emptyInput() {
        val toks = lexOk("")
        assertEquals(listOf(TokenKind.EOF), kinds(toks))
    }

    @Test fun whitespaceAndNewlinesAreSkipped() {
        val toks = lexOk("   \n\t  \r\n   ")
        assertEquals(listOf(TokenKind.EOF), kinds(toks))
    }

    @Test fun lineCommentSkippedToEndOfLine() {
        val toks = lexOk("// abc def\n 1")
        assertEquals(listOf(TokenKind.INT_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(1, toks[0].intValue)
        assertEquals(2, toks[0].line)
    }

    @Test fun blockCommentSkipped() {
        val toks = lexOk("/* a b c */ 42")
        assertEquals(listOf(TokenKind.INT_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(42, toks[0].intValue)
    }

    @Test fun keywordsLexToExpectedKinds() {
        val src = "public class static void int boolean char String if else while for return true false new"
        val expected = listOf(
            TokenKind.PUBLIC, TokenKind.CLASS, TokenKind.STATIC, TokenKind.VOID,
            TokenKind.INT, TokenKind.BOOLEAN, TokenKind.CHAR, TokenKind.STRING,
            TokenKind.IF, TokenKind.ELSE, TokenKind.WHILE, TokenKind.FOR,
            TokenKind.RETURN, TokenKind.TRUE, TokenKind.FALSE, TokenKind.NEW,
            TokenKind.EOF,
        )
        assertEquals(expected, kinds(lexOk(src)))
    }

    @Test fun nonKeywordIdentifiers() {
        val src = "System out println print length foo_bar _x1"
        val toks = lexOk(src)
        assertEquals(
            listOf(
                TokenKind.IDENT, TokenKind.IDENT, TokenKind.IDENT, TokenKind.IDENT,
                TokenKind.IDENT, TokenKind.IDENT, TokenKind.IDENT, TokenKind.EOF,
            ),
            kinds(toks),
        )
        assertEquals(
            listOf("System", "out", "println", "print", "length", "foo_bar", "_x1"),
            toks.dropLast(1).map { it.lexeme },
        )
    }

    @Test fun allPunctuationTokens() {
        val src = "( ) { } [ ] , ; . = + - * / %"
        val expected = listOf(
            TokenKind.LPAREN, TokenKind.RPAREN, TokenKind.LBRACE, TokenKind.RBRACE,
            TokenKind.LBRACKET, TokenKind.RBRACKET, TokenKind.COMMA, TokenKind.SEMICOLON,
            TokenKind.DOT, TokenKind.ASSIGN,
            TokenKind.PLUS, TokenKind.MINUS, TokenKind.STAR, TokenKind.SLASH, TokenKind.PERCENT,
            TokenKind.EOF,
        )
        assertEquals(expected, kinds(lexOk(src)))
    }

    @Test fun twoCharOperatorsPreferredOverOneChar() {
        val src = "== != <= >= && ||"
        val expected = listOf(
            TokenKind.EQ_EQ, TokenKind.BANG_EQ, TokenKind.LT_EQ,
            TokenKind.GT_EQ, TokenKind.AMP_AMP, TokenKind.PIPE_PIPE,
            TokenKind.EOF,
        )
        assertEquals(expected, kinds(lexOk(src)))
    }

    @Test fun integerLiteralBasic() {
        val toks = lexOk("0 7 42 100000")
        assertEquals(
            listOf(TokenKind.INT_LIT, TokenKind.INT_LIT, TokenKind.INT_LIT, TokenKind.INT_LIT, TokenKind.EOF),
            kinds(toks),
        )
        assertEquals(0, toks[0].intValue)
        assertEquals(7, toks[1].intValue)
        assertEquals(42, toks[2].intValue)
        assertEquals(100000, toks[3].intValue)
    }

    @Test fun stringLiteralWithEscapes() {
        // Source literal: "a\nb\tc\\d\"e"
        val src = "\"a\\nb\\tc\\\\d\\\"e\""
        val toks = lexOk(src)
        assertEquals(listOf(TokenKind.STRING_LIT, TokenKind.EOF), kinds(toks))
        // Decoded string: a\nb\tc\d"e (where \n and \t are actual control chars)
        assertEquals("a\nb\tc\\d\"e", toks[0].stringValue)
    }

    @Test fun charLiteralBasic() {
        val toks = lexOk("'a'")
        assertEquals(listOf(TokenKind.CHAR_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(97, toks[0].intValue)
    }

    @Test fun charLiteralEscapeNewline() {
        val toks = lexOk("'\\n'")
        assertEquals(listOf(TokenKind.CHAR_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(10, toks[0].intValue)
    }

    @Test fun charLiteralEscapeZero() {
        val toks = lexOk("'\\0'")
        assertEquals(listOf(TokenKind.CHAR_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(0, toks[0].intValue)
    }

    @Test fun charLiteralEscapeBackslash() {
        val toks = lexOk("'\\\\'")
        assertEquals(listOf(TokenKind.CHAR_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(92, toks[0].intValue)
    }

    @Test fun charLiteralEscapeSingleQuote() {
        val toks = lexOk("'\\''")
        assertEquals(listOf(TokenKind.CHAR_LIT, TokenKind.EOF), kinds(toks))
        assertEquals(39, toks[0].intValue)
    }

    @Test fun lineAndColTracking() {
        // "  foo\n  bar" -> foo at (1,3), bar at (2,3)
        val toks = lexOk("  foo\n  bar")
        assertEquals(listOf(TokenKind.IDENT, TokenKind.IDENT, TokenKind.EOF), kinds(toks))
        assertEquals(1, toks[0].line)
        assertEquals(3, toks[0].col)
        assertEquals("foo", toks[0].lexeme)
        assertEquals(2, toks[1].line)
        assertEquals(3, toks[1].col)
        assertEquals("bar", toks[1].lexeme)
    }

    // ------------------------------------------------------------------
    // Error cases
    // ------------------------------------------------------------------

    @Test fun reservedUnsupportedKeywordNull() {
        val sink = DiagnosticSink("t")
        val toks = lex("null", sink)
        assertTrue(sink.hasErrors, "expected error for `null`")
        val d = sink.all.single()
        assertTrue(
            d.message.contains("null") && d.message.contains("not supported"),
            "expected `null` not-supported message, got: ${d.message}",
        )
        // Token still emitted as IDENT with the lexeme
        assertEquals(listOf(TokenKind.IDENT, TokenKind.EOF), kinds(toks))
        assertEquals("null", toks[0].lexeme)
    }

    @Test fun unsupportedOperatorPlusPlus() {
        val diags = lexErr("++")
        assertTrue(diags.isNotEmpty(), "expected at least one diagnostic")
        assertTrue(
            diags.any { it.message.contains("++") && it.message.contains("not supported") },
            "expected `++` not-supported message, got: $diags",
        )
    }

    @Test fun unsupportedOperatorQuestionMark() {
        val diags = lexErr("?")
        assertTrue(
            diags.any { it.message.contains("?") && it.message.contains("not supported") },
            "expected `?` not-supported message, got: $diags",
        )
    }

    @Test fun unsupportedOperatorColon() {
        val diags = lexErr(":")
        assertTrue(
            diags.any { it.message.contains(":") && it.message.contains("not supported") },
            "expected `:` not-supported message, got: $diags",
        )
    }

    @Test fun unterminatedStringLiteralNewline() {
        val diags = lexErr("\"abc\n")
        assertTrue(
            diags.any { it.message.contains("unterminated string literal") },
            "expected unterminated-string message, got: $diags",
        )
    }

    @Test fun unterminatedStringLiteralEof() {
        val diags = lexErr("\"abc")
        assertTrue(
            diags.any { it.message.contains("unterminated string literal") },
            "expected unterminated-string message (EOF), got: $diags",
        )
    }

    @Test fun invalidStringEscape() {
        val diags = lexErr("\"\\x\"")
        assertTrue(
            diags.any { it.message.contains("invalid escape sequence") && it.message.contains("\\x") },
            "expected invalid-escape message, got: $diags",
        )
    }

    @Test fun integerLiteralOverflow() {
        val sink = DiagnosticSink("t")
        val toks = lex("99999999999999", sink)
        assertTrue(sink.hasErrors, "expected overflow error")
        assertTrue(
            sink.all.any { it.message.contains("integer literal out of range") },
            "expected out-of-range message, got: ${sink.all}",
        )
        val intTok = toks.first { it.kind == TokenKind.INT_LIT }
        assertEquals(0, intTok.intValue)
    }

    @Test fun emptyCharLiteral() {
        val diags = lexErr("''")
        assertTrue(
            diags.any { it.message.contains("empty char literal") },
            "expected empty-char-literal message, got: $diags",
        )
    }

    @Test fun unterminatedBlockComment() {
        val diags = lexErr("/* abc")
        assertTrue(
            diags.any { it.message.contains("unterminated block comment") },
            "expected unterminated-block-comment message, got: $diags",
        )
    }

    // ------------------------------------------------------------------
    // Edge cases
    // ------------------------------------------------------------------

    @Test fun lineCommentAtEofWithoutTrailingNewline() {
        val toks = lexOk("// trailing comment no newline")
        assertEquals(listOf(TokenKind.EOF), kinds(toks))
    }

    @Test fun dotIsDotNotPartOfNumber() {
        val toks = lexOk(".")
        assertEquals(listOf(TokenKind.DOT, TokenKind.EOF), kinds(toks))
    }
}
