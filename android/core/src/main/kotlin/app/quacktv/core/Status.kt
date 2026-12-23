package app.quacktv.core

/** The word a TV reports to its owner's server for what its player is doing. */
fun playerStatus(hasChannel: Boolean, playing: Boolean, buffering: Boolean, hasProblem: Boolean) = when {
    !hasChannel -> "idle"
    buffering -> "buffering"
    playing -> "playing"
    hasProblem -> "error"
    else -> "paused"
}
