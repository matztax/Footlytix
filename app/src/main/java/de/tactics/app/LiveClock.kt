package de.tactics.app

import android.content.Context

/**
 * Stand der Spieluhr. Gespeichert wird der Zeitpunkt des letzten Starts statt einer laufenden Zahl:
 * So läuft die Uhr richtig weiter, auch wenn Android die App zwischendurch beendet.
 *
 * @param baseMs bis zum letzten Start oder zur Pause gespielte Zeit
 * @param startedAt Zeitpunkt des letzten Starts; 0 = Uhr steht
 */
data class LiveClock(val baseMs: Long = 0L, val startedAt: Long = 0L) {
    val running: Boolean get() = startedAt > 0L

    fun elapsed(now: Long): Long = baseMs + if (running) (now - startedAt).coerceAtLeast(0L) else 0L

    fun toggled(now: Long): LiveClock = if (running) LiveClock(elapsed(now)) else copy(startedAt = now)

    /** Uhr auf eine bestimmte Zeit stellen; läuft sie gerade, läuft sie von dort weiter. */
    fun withElapsed(ms: Long, now: Long): LiveClock = LiveClock(ms.coerceAtLeast(0L), if (running) now else 0L)

    /** Eine vergessene Uhr (über vier Stunden) bleibt beim Öffnen auf der regulären Spieldauer stehen. */
    fun recovered(now: Long, matchLength: Int): LiveClock =
        if (running && elapsed(now) > FORGOTTEN_MS) LiveClock(matchLength * 60_000L) else this

    private companion object {
        const val FORGOTTEN_MS = 4 * 60 * 60_000L
    }
}

/** Merkt sich Spieluhr und Spieldauer je Spiel, damit beides einen Neustart der App übersteht. */
class LiveClockStore(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("futlytix_live", Context.MODE_PRIVATE)

    fun clock(matchId: Long): LiveClock = LiveClock(sp.getLong("base_$matchId", 0L), sp.getLong("start_$matchId", 0L))

    fun saveClock(matchId: Long, clock: LiveClock) {
        sp.edit().putLong("base_$matchId", clock.baseMs).putLong("start_$matchId", clock.startedAt).apply()
    }

    /** Spieldauer dieses Spiels, sonst die zuletzt eingestellte. */
    fun length(matchId: Long): Int = sp.getInt("length_$matchId", sp.getInt(DEFAULT_LENGTH, 90))

    fun saveLength(matchId: Long, minutes: Int) {
        sp.edit().putInt("length_$matchId", minutes).putInt(DEFAULT_LENGTH, minutes).apply()
    }

    fun clearClock(matchId: Long) {
        sp.edit().remove("base_$matchId").remove("start_$matchId").apply()
    }

    fun clearMatch(matchId: Long) {
        sp.edit().remove("base_$matchId").remove("start_$matchId").remove("length_$matchId").apply()
    }

    /** Nach einer Wiederherstellung gehören die Nummern zu anderen Spielen; nur die übliche Spieldauer bleibt. */
    fun clearAll() {
        val length = sp.getInt(DEFAULT_LENGTH, 90)
        sp.edit().clear().putInt(DEFAULT_LENGTH, length).apply()
    }

    private companion object {
        const val DEFAULT_LENGTH = "default_length"
    }
}
