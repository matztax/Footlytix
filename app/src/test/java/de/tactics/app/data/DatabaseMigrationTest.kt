package de.tactics.app.data

import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Öffnet eine Datenbank im ältesten unterstützten Stand (Version 2) mit den Einstellungen der App.
 * Room führt dabei alle Migrationen aus und vergleicht das Ergebnis mit den aktuellen Tabellen:
 * Fehlt eine Migration oder passt eine Spalte nicht, schlägt der Test fehl.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class DatabaseMigrationTest {
    private val context = RuntimeEnvironment.getApplication()

    private fun createVersion2(name: String) {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        val id = "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL"
        db.execSQL(
            "CREATE TABLE `players` ($id, `name` TEXT NOT NULL, `number` INTEGER NOT NULL, `position` TEXT NOT NULL, " +
                "`strengths` TEXT NOT NULL, `weaknesses` TEXT NOT NULL, `goals` TEXT NOT NULL, `notes` TEXT NOT NULL, " +
                "`ratingTechnik` INTEGER NOT NULL, `ratingTaktik` INTEGER NOT NULL, `ratingAthletik` INTEGER NOT NULL, " +
                "`ratingMental` INTEGER NOT NULL)"
        )
        db.execSQL("CREATE TABLE `formations` ($id, `name` TEXT NOT NULL, `phasesJson` TEXT NOT NULL)")
        db.execSQL(
            "CREATE TABLE `set_pieces` ($id, `name` TEXT NOT NULL, `type` TEXT NOT NULL, `rolesJson` TEXT NOT NULL, " +
                "`notes` TEXT NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE `video_annotations` ($id, `videoUri` TEXT NOT NULL, `timestampMs` INTEGER NOT NULL, " +
                "`scribblesJson` TEXT NOT NULL, `note` TEXT NOT NULL)"
        )
        db.execSQL("CREATE TABLE `briefings` ($id, `title` TEXT NOT NULL, `text` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE `exercises` ($id, `name` TEXT NOT NULL, `category` TEXT NOT NULL, `durationMin` INTEGER NOT NULL, " +
                "`playersCount` INTEGER NOT NULL, `description` TEXT NOT NULL, `extraMaterial` TEXT NOT NULL, " +
                "`itemsJson` TEXT NOT NULL, `scribblesJson` TEXT NOT NULL)"
        )
        db.execSQL(
            "CREATE TABLE `training_sessions` ($id, `title` TEXT NOT NULL, `date` TEXT NOT NULL, `goal` TEXT NOT NULL, " +
                "`notes` TEXT NOT NULL, `entriesJson` TEXT NOT NULL)"
        )
        db.execSQL("INSERT INTO `players` VALUES (5, 'Max', 9, 'Sturm', '', '', '', 'Notiz', 1, 2, 3, 4)")
        db.execSQL("INSERT INTO `formations` VALUES (3, 'Heimspiel', '[]')")
        db.version = 2
        db.close()
    }

    @Test
    fun dataSurvivesUpdateFromVersion2() = runBlocking<Unit> {
        createVersion2("migration.db")
        val db = AppDatabase.openFile(context, "migration.db")
        try {
            val player = db.dao().getPlayers().single()
            assertEquals(5L, player.id)
            assertEquals("Max", player.name)
            assertEquals("Notiz", player.notes)
            assertEquals(4, player.ratingMental)
            assertEquals("Heimspiel", db.dao().getFormations().single().name)

            // Version 4 führt Vereine ein: bisherige Spieler gehören dann zum eigenen Team
            val own = db.dao().getClubs().single()
            assertEquals(true, own.isOwn)
            assertEquals(own.id, player.clubId)
            assertEquals(AppDatabase.VERSION, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
        }
    }
}
