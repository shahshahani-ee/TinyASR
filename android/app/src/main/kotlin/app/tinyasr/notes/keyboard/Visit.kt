package app.tinyasr.notes.keyboard

/**
 * Android creates a keyboard when somebody switches to it. If it appears right then, they want to speak now and have
 * their usual keyboard back afterwards. If it is their usual one, it waits to be asked. Times are in milliseconds.
 */
class Visit(private val createdAt: Long) {
    /** Whether the other keyboard comes back when everything is said. */
    var goesBack = false
        private set

    /** Whether to listen at once. */
    fun shown(now: Long): Boolean {
        val switched = now - createdAt < SOON_MS
        if (switched) goesBack = true
        return switched
    }

    fun hidden() {
        goesBack = false
    }

    private companion object {
        const val SOON_MS = 3_000L
    }
}
