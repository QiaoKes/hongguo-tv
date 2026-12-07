package rocks.aston.hongguotv

import rocks.aston.hongguotv.core.model.LibraryEntry

/** Completed playback resumes at the following episode, or restarts the completed series. */
internal fun LibraryEntry.forResume(): LibraryEntry = if (completed) {
    copy(episode = if (drama.episodeCount > episode) episode + 1 else 1, videoId = "", positionMs = 0)
} else this
