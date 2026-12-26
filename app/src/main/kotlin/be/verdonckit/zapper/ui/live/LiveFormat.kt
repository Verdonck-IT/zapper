package be.verdonckit.zapper.ui.live

import be.verdonckit.zapper.api.LiveProgram
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** "20:35" in de tijdzone van het toestel. */
fun clock(millis: Long): String = CLOCK.format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

/** Hoe ver het programma zit (0–1); null zonder begin- of einduur. */
fun liveProgress(p: LiveProgram, now: Long): Float? {
    val start = p.startMillis ?: return null
    val end = p.endMillis?.takeIf { it > start } ?: return null
    return ((now - start).toFloat() / (end - start)).coerceIn(0f, 1f)
}
