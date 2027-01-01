package com.todoapp.android.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProjectEntity::class,
        LabelEntity::class,
        TaskEntity::class,
        PendingOpEntity::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class TodoDatabase : RoomDatabase() {
    abstract fun dao(): TodoDao

    companion object {
        @Volatile
        private var instance: TodoDatabase? = null

        fun get(context: Context): TodoDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TodoDatabase::class.java,
                    "todo_offline.db",
                ).fallbackToDestructiveMigration(true).build().also { instance = it }
            }
    }
}
