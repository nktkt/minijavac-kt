package minijava

data class Diagnostic(val file: String, val line: Int, val col: Int, val message: String) {
    fun format(): String = "$file:$line:$col: error: $message"
}

class DiagnosticSink(val file: String = "<input>") {
    private val list = mutableListOf<Diagnostic>()

    fun report(line: Int, col: Int, message: String) {
        list.add(Diagnostic(file, line, col, message))
    }

    fun report(span: SourceSpan, message: String) {
        report(span.startLine, span.startCol, message)
    }

    fun report(t: Token, message: String) {
        report(t.line, t.col, message)
    }

    val hasErrors: Boolean get() = list.isNotEmpty()
    val all: List<Diagnostic> get() = list.toList()

    fun printAll() {
        for (d in list) System.err.println(d.format())
    }
}

/** Thrown by phases that recover by aborting; the driver catches and continues to error reporting. */
class CompileAbort : RuntimeException()
