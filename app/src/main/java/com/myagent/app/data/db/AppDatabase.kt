package com.myagent.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.myagent.app.data.db.dao.ConversationDao
import com.myagent.app.data.db.dao.MessageDao
import com.myagent.app.data.db.dao.PresetDao
import com.myagent.app.data.db.dao.WorldBookDao
import com.myagent.app.data.db.entity.ConversationEntity
import com.myagent.app.data.db.entity.MessageEntity
import com.myagent.app.data.db.entity.ModelPresetEntity
import com.myagent.app.data.db.entity.WorldBookEntryEntity

/**
 * 应用本地数据库（Room）。
 *
 * 需在 Application 中调用 [init] 完成初始化，之后通过 [instance] 获取单例。
 * 已提供 1→2（模型预设新增思考强度字段）、2→3（会话新增用户称呼字段）、
 * 3→4（会话新增后置提示词字段）、4→5（会话新增状态栏优化字段）、
 * 5→6（消息新增剧情总结/分支字段、会话新增剧情增强字段）、
 * 6→7（会话新增状态栏/剧情总结独立模型预设字段）、
 * 7→8（会话新增自定义状态栏定义与正文剔除标签字段）、
 * 8→9（消息新增正文/状态栏/剧情总结三路请求的 token 字段）、
 * 9→10（消息新增三路 token 的"是否本地估算"标记字段）
 * 与 10→11（消息新增本轮注入世界书标题快照字段）、11→12（会话新增角色头像路径字段）、
 * 12→13（世界书条目新增常驻开关字段）的显式迁移；
 * 其余版本变化仍采用重建表策略（[RoomDatabase.Builder.fallbackToDestructiveMigration]）。
 */
@Database(
    entities = [
        ModelPresetEntity::class,
        ConversationEntity::class,
        MessageEntity::class,
        WorldBookEntryEntity::class,
    ],
    version = 13,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun presetDao(): PresetDao

    abstract fun conversationDao(): ConversationDao

    abstract fun messageDao(): MessageDao

    abstract fun worldBookDao(): WorldBookDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /** 1 → 2：模型预设新增思考强度（reasoning_effort）字段。 */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE model_preset ADD COLUMN reasoning_effort TEXT")
            }
        }

        /** 2 → 3：会话新增用户称呼（user_name）字段。 */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN user_name TEXT NOT NULL DEFAULT '用户'")
            }
        }

        /** 3 → 4：会话新增后置提示词（post_history_prompt）字段。 */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN post_history_prompt TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 4 → 5：会话新增状态栏优化相关字段。 */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_bar_optimization INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_body_instruction TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_bar_instruction TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_force_no_thinking INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 5 → 6：消息新增剧情总结/分支字段，会话新增剧情增强字段。 */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE message ADD COLUMN summary TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE message ADD COLUMN branches TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation ADD COLUMN story_enhancement INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversation ADD COLUMN story_branches INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE conversation ADD COLUMN story_rounds INTEGER NOT NULL DEFAULT 2")
            }
        }

        /** 6 → 7：会话新增状态栏/剧情总结请求的独立模型预设字段（可空，null=跟随主预设）。 */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_preset_id INTEGER")
                db.execSQL("ALTER TABLE conversation ADD COLUMN story_preset_id INTEGER")
            }
        }

        /** 7 → 8：会话新增自定义状态栏定义与正文剔除标签字段。 */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_template TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE conversation ADD COLUMN status_strip_tags TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 8 → 9：消息新增正文/状态栏/剧情总结三路请求的 token 估算字段（可空，历史消息保持 null）。 */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE message ADD COLUMN body_prompt_tokens INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN body_completion_tokens INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN status_prompt_tokens INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN status_completion_tokens INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN story_prompt_tokens INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN story_completion_tokens INTEGER")
            }
        }

        /** 9 → 10：消息新增三路 token 的"是否本地估算"标记（true=估算，null=未记录/服务端真实值）。 */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE message ADD COLUMN body_tokens_estimated INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN status_tokens_estimated INTEGER")
                db.execSQL("ALTER TABLE message ADD COLUMN story_tokens_estimated INTEGER")
            }
        }

        /** 10 → 11：消息新增本轮注入世界书标题快照（JSON 数组文本，历史消息为空串=未记录）。 */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE message ADD COLUMN worldbook_titles TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 11 → 12：会话新增角色头像本地路径（avatar_path），历史会话默认为空串。 */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE conversation ADD COLUMN avatar_path TEXT NOT NULL DEFAULT ''")
            }
        }

        /** 12 → 13：世界书条目新增常驻注入标记（constant），历史条目默认为 0（按关键词触发）。 */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE worldbook_entry ADD COLUMN constant INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 使用 Application Context 创建（或复用）数据库单例。 */
        fun init(context: Context) {
            synchronized(this) {
                if (INSTANCE == null) {
                    INSTANCE = Room.databaseBuilder(
                        context.applicationContext,
                        AppDatabase::class.java,
                        "myagent.db",
                    )
                        .addMigrations(
                            MIGRATION_1_2,
                            MIGRATION_2_3,
                            MIGRATION_3_4,
                            MIGRATION_4_5,
                            MIGRATION_5_6,
                            MIGRATION_6_7,
                            MIGRATION_7_8,
                            MIGRATION_8_9,
                            MIGRATION_9_10,
                            MIGRATION_10_11,
                            MIGRATION_11_12,
                            MIGRATION_12_13,
                        )
                        .fallbackToDestructiveMigration(dropAllTables = true)
                        .build()
                }
            }
        }

        /** 已初始化的数据库单例；未初始化时抛出明确错误。 */
        val instance: AppDatabase
            get() = INSTANCE ?: error("AppDatabase 未初始化")
    }
}
