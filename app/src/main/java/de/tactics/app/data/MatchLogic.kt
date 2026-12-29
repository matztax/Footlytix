package de.tactics.app.data

/** Ergebnis der Spieltag-Auswertung: aktualisiertes Spiel und die neuen Einsatzzeilen. */
data class MatchOutcome(val match: Match, val rows: List<MatchPlayer>)

/** Wer steht gerade auf dem Feld, wer war schon draußen (darf zurück) und wer hat Rot gesehen (darf nicht)? */
data class FieldState(val onField: Set<Long>, val cameOff: Set<Long>, val sentOff: Set<Long>)

private val EVENT_ORDER = compareBy<MatchEvent>({ it.minute }, { it.id })

/** Spieler auf dem Feld nach allen Ereignissen; [events] und [rows] gehören zu genau einem Spiel. */
fun computeFieldState(events: List<MatchEvent>, rows: List<MatchPlayer>): FieldState {
    val onField = rows.filter { it.started }.map { it.playerId }.toMutableSet()
    val cameOff = mutableSetOf<Long>()
    val sentOff = mutableSetOf<Long>()
    events.sortedWith(EVENT_ORDER).forEach { e ->
        when (e.type) {
            "sub" -> {
                onField -= e.playerId
                cameOff += e.playerId
                if (e.otherPlayerId > 0 && e.otherPlayerId !in sentOff) {
                    onField += e.otherPlayerId
                    cameOff -= e.otherPlayerId
                }
            }
            "red" -> {
                onField -= e.playerId
                sentOff += e.playerId
            }
        }
    }
    return FieldState(onField, cameOff - sentOff, sentOff)
}

/**
 * Vorschlag für die Schlussminute. Nachspielzeit zählt nicht zu den Einsatzminuten; erst ab einer
 * Viertelstunde über der Spieldauer gehen wir von einer Verlängerung aus.
 */
fun suggestedEndMinute(clockMinutes: Int, matchLength: Int): Int =
    if (clockMinutes >= matchLength + 15) clockMinutes else matchLength

/**
 * Rechnet Ergebnis, Minuten, Tore, Vorlagen, Karten und Verletzungen aus den Ereignissen eines Spiels aus.
 * Reine Funktion ohne Datenbankzugriff, damit sie sich mit Unit-Tests prüfen lässt.
 *
 * Spieler dürfen mehrfach aus- und wieder eingewechselt werden; ihre Einsatzzeiten werden addiert.
 * Ein Tor ohne Torschütze (playerId = 0) ist ein Eigentor des Gegners: Es zählt nur für das Ergebnis.
 *
 * @param events alle Ereignisse (werden auf [match] gefiltert)
 * @param existingRows alle Einsatzzeilen (werden auf [match] gefiltert)
 * @param endMinute Spielminute, zu der das Spiel beendet wurde
 */
fun computeMatchOutcome(
    match: Match,
    events: List<MatchEvent>,
    existingRows: List<MatchPlayer>,
    endMinute: Int
): MatchOutcome {
    val ev = events.filter { it.matchId == match.id }.sortedWith(EVENT_ORDER)
    val rows = existingRows.filter { it.matchId == match.id }.associateBy { it.playerId }.toMutableMap()

    // Seit wann steht wer auf dem Feld, und wie viele Minuten sind schon zusammengekommen?
    val onSince = rows.values.filter { it.started }.associate { it.playerId to 0 }.toMutableMap()
    val played = onSince.keys.associateWith { 0 }.toMutableMap()
    val sentOff = mutableSetOf<Long>()

    fun leave(playerId: Long, minute: Int) {
        val since = onSince.remove(playerId) ?: return
        played[playerId] = (played[playerId] ?: 0) + (minOf(minute, endMinute) - since).coerceAtLeast(0)
    }

    fun enter(playerId: Long, minute: Int) {
        if (playerId <= 0 || playerId in sentOff || playerId in onSince) return
        onSince[playerId] = minute
        if (playerId !in played) played[playerId] = 0
    }

    ev.forEach { e ->
        when (e.type) {
            "sub" -> {
                leave(e.playerId, e.minute)
                enter(e.otherPlayerId, e.minute)
            }
            "red" -> {
                leave(e.playerId, e.minute)
                sentOff += e.playerId
            }
        }
        listOf(e.playerId, e.otherPlayerId).filter { it > 0 }.forEach { pid ->
            if (!rows.containsKey(pid)) rows[pid] = MatchPlayer(matchId = match.id, playerId = pid)
        }
    }
    onSince.keys.toList().forEach { leave(it, endMinute) }

    val result = rows.values.map { r ->
        r.copy(
            id = 0,
            matchId = match.id,
            // Ohne Startelf und Einwechslung gelten die von Hand eingetragenen Minuten
            minutes = played[r.playerId] ?: r.minutes,
            goals = ev.count { it.type == "goal" && it.playerId == r.playerId },
            assists = ev.count { it.type == "goal" && it.otherPlayerId == r.playerId },
            yellow = ev.count { it.type == "yellow" && it.playerId == r.playerId },
            red = ev.count { it.type == "red" && it.playerId == r.playerId },
            injured = r.injured || ev.any { it.type == "injury" && it.playerId == r.playerId }
        )
    }
    val updated = match.copy(
        played = true,
        goalsFor = ev.count { it.type == "goal" },
        goalsAgainst = ev.count { it.type == "conceded" }
    )
    return MatchOutcome(updated, result)
}
