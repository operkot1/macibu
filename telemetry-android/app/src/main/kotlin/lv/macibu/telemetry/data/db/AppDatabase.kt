package lv.macibu.telemetry.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [UserEntity::class, CarEntity::class, LessonEntity::class, SampleEntity::class, EventReviewEntity::class, CalibrationEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun users(): UserDao
    abstract fun cars(): CarDao
    abstract fun lessons(): LessonDao
    abstract fun samples(): SampleDao
    abstract fun reviews(): ReviewDao
    abstract fun calibrations(): CalibrationDao

    companion object {
        /** The whole database file is encrypted with SQLCipher (AES-256); the key lives in Android Keystore. */
        fun create(context: Context, passphrase: ByteArray): AppDatabase {
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, AppDatabase::class.java, "telemetry.db")
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        }

        /** Unencrypted in-memory database for JVM tests (SQLCipher native code is not available there). */
        fun createInMemoryForTests(context: Context): AppDatabase =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }
}
