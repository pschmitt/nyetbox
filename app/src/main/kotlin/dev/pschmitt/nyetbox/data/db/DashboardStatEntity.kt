package dev.pschmitt.nyetbox.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Cache for a handful of simple `count` stat tiles on the dashboard (NBC-9) - one row per NetBox
 * list endpoint checked, e.g. `api/dcim/devices/` -> 382. See
 * [dev.pschmitt.nyetbox.data.repository.DashboardRepository].
 */
@Entity(tableName = "dashboard_stats")
data class DashboardStatEntity(
    @PrimaryKey val endpointPath: String,
    // Legacy display text of older versions; the label shown is resolved from
    // NetBoxEndpointCatalog by endpointPath, so new rows store the endpoint path here.
    val label: String,
    val count: Int,
    val syncedAt: Long,
)
