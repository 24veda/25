package com.grammesh.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

/**
 * Schema version 1. Future versions MUST add a Migration here (never use destructive migration:
 * local message history is user data). Schemas are exported to app/schemas for migration tests.
 */
@Database(
    entities = [
        DeviceEntity::class, GroupEntity::class, GroupKeyEntity::class, GroupMemberEntity::class,
        MessageEntity::class, MessageRecipientEntity::class, ForwardingEntity::class, AckEntity::class,
        ConnectionEntity::class, PairingRequestEntity::class, SecurityEventEntity::class, PrefEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class MeshDatabase : RoomDatabase() {
    abstract fun dao(): MeshDao

    companion object {
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun build(ctx: Context): MeshDatabase =
            Room.databaseBuilder(ctx.applicationContext, MeshDatabase::class.java, "grammesh.db")
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
