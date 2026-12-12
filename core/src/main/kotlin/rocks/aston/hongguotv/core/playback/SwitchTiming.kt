package rocks.aston.hongguotv.core.playback

/** Main-thread only. No titles, network addresses or account data. */
object SwitchTiming {
    private val marks = ArrayDeque<String>()
    fun mark(stage: String) {
        if (marks.size >= 96) marks.removeFirst()
        marks.addLast("${System.nanoTime() / 1_000_000} $stage")
    }
    fun dump(writer: java.io.PrintWriter) = marks.forEach { writer.println("TVSW $it") }
}
