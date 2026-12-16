package rocks.aston.hongguotv.core.playback

/** Bounded in-memory trace shared by the player and IO workers. No titles, network addresses or account data. */
object SwitchTiming {
    private val marks = ArrayDeque<String>()
    @Synchronized fun mark(stage: String) {
        if (marks.size >= 256) marks.removeFirst()
        marks.addLast("${System.nanoTime() / 1_000_000} $stage")
    }
    fun dump(writer: java.io.PrintWriter) {
        val snapshot = synchronized(this) { marks.toList() }
        snapshot.forEach { writer.println("TVSW $it") }
    }
}
