package com.example.localshare.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import com.example.localshare.data.model.TransferDirection
import com.example.localshare.data.model.TransferStatus

class DbConverters {
    @TypeConverter
    fun fromTransferDirection(value: TransferDirection): String = value.name

    @TypeConverter
    fun toTransferDirection(value: String): TransferDirection = TransferDirection.valueOf(value)

    @TypeConverter
    fun fromTransferStatus(value: TransferStatus): String = value.name

    @TypeConverter
    fun toTransferStatus(value: String): TransferStatus = TransferStatus.valueOf(value)
}

@Database(
    entities = [MessageEntity::class, ReactionEntity::class, NoteEntity::class, FileEntity::class, TransferEntity::class],
    version = 5,
    exportSchema = false
)
@TypeConverters(DbConverters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messageDao(): MessageDao
    abstract fun reactionDao(): ReactionDao
    abstract fun noteDao(): NoteDao
    abstract fun fileDao(): FileDao
    abstract fun transferDao(): TransferDao
}
