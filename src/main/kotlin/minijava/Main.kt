package minijava

import minijava.codegen.emit
import minijava.opt.optimize
import minijava.parse.lex
import minijava.parse.parse
import minijava.sema.analyze
import java.io.File
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    if (args.isEmpty()) {
        System.err.println("usage: minijavac <source.java> [-d <outdir>]")
        exitProcess(2)
    }

    var outDir: File = File(".")
    val sources = mutableListOf<String>()
    var i = 0
    while (i < args.size) {
        when (val a = args[i]) {
            "-d" -> {
                require(i + 1 < args.size) { "-d requires an argument" }
                outDir = File(args[i + 1])
                i += 2
            }
            else -> { sources.add(a); i += 1 }
        }
    }

    if (!outDir.exists()) outDir.mkdirs()

    var hadAnyError = false
    for (path in sources) {
        val file = File(path)
        if (!file.isFile) {
            System.err.println("error: no such file: $path")
            hadAnyError = true
            continue
        }
        val source = file.readText()
        val baseName = file.nameWithoutExtension
        val sink = DiagnosticSink(file.name)

        val tokens = lex(source, sink)
        if (sink.hasErrors) { sink.printAll(); hadAnyError = true; continue }

        val unit = parse(tokens, sink)
        if (sink.hasErrors || unit == null) { sink.printAll(); hadAnyError = true; continue }

        analyze(unit, baseName, sink)
        if (sink.hasErrors) { sink.printAll(); hadAnyError = true; continue }

        if (System.getenv("MJ_NO_OPT") == null) optimize(unit)

        val bytes = emit(unit, file.name)
        val outFile = File(outDir, "${unit.clazz.name}.class")
        outFile.writeBytes(bytes)
        println("wrote ${outFile.path}")
    }

    if (hadAnyError) exitProcess(1)
}
