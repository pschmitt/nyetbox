package dev.pschmitt.nyetbox.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities =
        [
            DeviceEntity::class,
            NetBoxModelEntity::class,
            NetBoxObjectEntity::class,
            DeviceTypeEntity::class,
            ImageAttachmentEntity::class,
            BookmarkEntity::class,
            ObjectChangeEntity::class,
            DashboardStatEntity::class,
            CustomFieldEntity::class,
            PendingEditEntity::class,
            RecentVisitEntity::class,
            RackElevationEntity::class,
            NewsItemEntity::class,
            CableTraceEntity::class,
            SyncStateEntity::class,
        ],
    version = 21,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase(), CacheDaos {
    abstract override fun deviceDao(): DeviceDao

    abstract override fun netBoxModelDao(): NetBoxModelDao

    abstract override fun netBoxObjectDao(): NetBoxObjectDao

    abstract override fun deviceTypeDao(): DeviceTypeDao

    abstract override fun imageAttachmentDao(): ImageAttachmentDao

    abstract override fun bookmarkDao(): BookmarkDao

    abstract override fun objectChangeDao(): ObjectChangeDao

    abstract override fun dashboardStatDao(): DashboardStatDao

    abstract override fun customFieldDao(): CustomFieldDao

    abstract override fun pendingEditDao(): PendingEditDao

    abstract override fun recentVisitDao(): RecentVisitDao

    abstract override fun rackElevationDao(): RackElevationDao

    abstract override fun newsDao(): NewsDao

    abstract override fun cableTraceDao(): CableTraceDao

    abstract override fun syncStateDao(): SyncStateDao
}
