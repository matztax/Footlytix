package de.tactics.app

import androidx.room.Room
import de.tactics.app.data.AppDatabase
import de.tactics.app.data.Club
import de.tactics.app.data.Match
import de.tactics.app.data.Player
import de.tactics.app.data.SquadRepository
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Wiederherstellung und Vereinslöschung gegen eine echte (flüchtige) Datenbank. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RepositoryTest {
    private val context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val dao = db.dao()
    private val backup = BackupRepository(context, db)
    private val otherBackup =
        """{"version":6,"players":[{"id":1,"name":"Neu"}],"clubs":[{"id":1,"name":"Mein Team","isOwn":true}]}"""

    @After
    fun close() = db.close()

    @Test
    fun restoreReplacesDataAndKeepsSafetyCopy() = runBlocking<Unit> {
        dao.upsertPlayer(Player(id = 7, name = "Alt"))
        val safety = backup.restore(otherBackup)
        assertEquals("Neu", dao.getPlayers().single().name)
        assertEquals("Alt", backup.parse(safety.readText()).players.single().name)
    }

    @Test
    fun restoreChangesNothingWhenSafetyCopyFails() = runBlocking<Unit> {
        dao.upsertPlayer(Player(id = 7, name = "Alt"))
        // Eine Datei anstelle des Ordners: Die Sicherheitskopie lässt sich nicht schreiben
        val dir = File(context.filesDir, "backups")
        dir.deleteRecursively()
        dir.writeText("blockiert")
        try {
            backup.restore(otherBackup)
            fail("Wiederherstellung hätte abbrechen müssen")
        } catch (e: BackupRepository.SafetyCopyException) {
            assertEquals("Alt", dao.getPlayers().single().name)
        }
    }

    @Test
    fun matchesKeepOpponentNameAfterClubIsDeleted() = runBlocking<Unit> {
        val club = Club(id = 2, name = "SV Beispiel")
        dao.upsertClub(club)
        dao.upsertClub(Club(id = 3, name = "TSV Anders"))
        dao.upsertMatch(Match(id = 1, dateMillis = 0, opponentClubId = 2))
        dao.upsertMatch(Match(id = 2, dateMillis = 0, opponentClubId = 3))

        SquadRepository(db).deleteClub(club)

        val matches = dao.getMatches().associateBy { it.id }
        assertEquals("SV Beispiel", matches.getValue(1L).opponentName)
        assertEquals(0L, matches.getValue(1L).opponentClubId)
        assertEquals(3L, matches.getValue(2L).opponentClubId)
    }

    @Test
    fun onlyDailyCopiesInFolderAreRecognized() {
        assertTrue(AutoBackup.isDailyCopy("futlytix-2026-10-20.json"))
        assertTrue(AutoBackup.isDailyCopy("neu-futlytix-2026-10-20.json"))
        assertFalse(AutoBackup.isDailyCopy("futlytix-backup-2026-10-20.json"))
        assertFalse(AutoBackup.isDailyCopy("urlaub.json"))
    }
}
