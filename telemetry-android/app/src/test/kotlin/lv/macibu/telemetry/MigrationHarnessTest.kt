package lv.macibu.telemetry

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import lv.macibu.telemetry.data.db.AppDatabase
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * Harness for Room schema migrations. Exported schemas (app/schemas) are test assets.
 * When the DB version goes up: add a Migration, then a test here that creates the old version, fills it,
 * and calls runMigrationsAndValidate(DB, newVersion, true, MIGRATION_x_y). Without a migration the first
 * schema change would crash every installed head unit on open.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class MigrationHarnessTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test fun exportedSchemaV1MatchesEntities() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO lessons(id, studentId, instructorId, carId, startMs, status, isDemo, distanceM, durationS, totalEvents, recoveries, updatedAtMs, dirty) " +
                    "VALUES('l1', 's', 'i', NULL, 1, 'FINISHED', 0, 0, 0, 0, 0, 1, 1)",
            )
        }
        // Opens the file with the current Room entities and checks it against the exported v1 schema.
        helper.runMigrationsAndValidate(DB, 1, true).use { db ->
            db.query("SELECT COUNT(*) FROM lessons").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
        }
    }

    private companion object { const val DB = "migration-test.db" }
}
