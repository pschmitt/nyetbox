package dev.pschmitt.nyetbox.data.schema

import androidx.annotation.StringRes
import dev.pschmitt.nyetbox.R
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Small shared helpers for turning a NetBox object's absolute detail URL / endpoint path into the
 * pieces the rest of the app needs to navigate to or icon a NetBox object generically. Originally
 * lived as private functions inside `GenericFieldRenderer`/`GenericListScreen` (NBC-6); pulled out
 * here so the dashboard's bookmark/changelog rows (NBC-9) can resolve navigation targets and icons
 * exactly the same way, instead of a third copy of the same logic.
 */
object NetBoxRef {
    const val DEVICES_ENDPOINT_PATH = "api/dcim/devices/"
    const val DEVICE_TYPES_ENDPOINT_PATH = "api/dcim/device-types/"
    const val INTERFACES_ENDPOINT_PATH = "api/dcim/interfaces/"
    const val IP_ADDRESSES_ENDPOINT_PATH = "api/ipam/ip-addresses/"
    const val RACKS_ENDPOINT_PATH = "api/dcim/racks/"
    const val SITES_ENDPOINT_PATH = "api/dcim/sites/"
    const val LOCATIONS_ENDPOINT_PATH = "api/dcim/locations/"
    const val CABLES_ENDPOINT_PATH = "api/dcim/cables/"

    /** "https://host/api/dcim/sites/3/" -> "api/dcim/sites/" (strips the trailing id segment). */
    fun endpointFromDetailUrl(detailUrl: String): String? {
        val path = detailUrl.toHttpUrlOrNull()?.encodedPath ?: return null
        val trimmed = path.trim('/')
        val lastSlash = trimmed.lastIndexOf('/')
        if (lastSlash < 0) return null
        return trimmed.substring(0, lastSlash + 1)
    }

    /**
     * Mirrors [dev.pschmitt.nyetbox.data.repository.DirectoryRepository]'s `appKey` shape
     * (`"plugins/<plugin>"` for plugin models, else the plain app segment) so
     * [dev.pschmitt.nyetbox.ui.directory.AppIcons] picks the same icon for a given object type
     * everywhere it's rendered (sidebar, generic list rows, dashboard rows, ...).
     */
    fun appKeyFromEndpointPath(endpointPath: String): String {
        val segments = endpointPath.trim('/').split('/')
        return if (segments.size >= 4 && segments[1] == "plugins") "plugins/${segments[2]}"
        else segments.getOrElse(1) { "" }
    }
}

/**
 * Metadata for the model types the app treats specially beyond generic NetBox navigation.
 * [labelRes] is the display name of the object type; identity is the [endpointPath].
 */
data class NetBoxEndpointMetadata(
    val endpointPath: String,
    @StringRes val labelRes: Int,
    val appKey: String,
    val typedDetail: Boolean = false,
    val supportsDeviceTypeImages: Boolean = false,
)

/** Shared registry for stable core model identity; plugin models continue through [NetBoxRef]. */
object NetBoxEndpointCatalog {
    val coreModels: List<NetBoxEndpointMetadata> =
        listOf(
            NetBoxEndpointMetadata(
                NetBoxRef.DEVICES_ENDPOINT_PATH,
                R.string.endpoint_label_devices,
                "dcim",
                typedDetail = true,
                supportsDeviceTypeImages = true,
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.DEVICE_TYPES_ENDPOINT_PATH,
                R.string.endpoint_label_device_types,
                "dcim",
                supportsDeviceTypeImages = true,
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.SITES_ENDPOINT_PATH,
                R.string.endpoint_label_sites,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.RACKS_ENDPOINT_PATH,
                R.string.endpoint_label_racks,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.IP_ADDRESSES_ENDPOINT_PATH,
                R.string.endpoint_label_ip_addresses,
                "ipam",
            ),
            NetBoxEndpointMetadata("api/ipam/prefixes/", R.string.endpoint_label_prefixes, "ipam"),
            NetBoxEndpointMetadata(
                "api/circuits/circuits/",
                R.string.endpoint_label_circuits,
                "circuits",
            ),
            NetBoxEndpointMetadata(
                "api/virtualization/virtual-machines/",
                R.string.endpoint_label_virtual_machines,
                "virtualization",
            ),
            NetBoxEndpointMetadata(
                "api/tenancy/tenants/",
                R.string.endpoint_label_tenants,
                "tenancy",
            ),
            // NBC-437: the dashboard's stat tiles are user-choosable (see
            // SettingsRepository.statsOrder/hiddenStats), so this list is deliberately broader than
            // just the handful that used to be the only hardcoded options - one entry per commonly
            // browsed NetBox model across the apps this catalog already knows an icon for
            // (AppIcons.BY_APP_KEY), not an exhaustive sweep of NetBox's full data model.
            NetBoxEndpointMetadata(
                NetBoxRef.LOCATIONS_ENDPOINT_PATH,
                R.string.endpoint_label_locations,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                "api/dcim/manufacturers/",
                R.string.endpoint_label_manufacturers,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                "api/dcim/device-roles/",
                R.string.endpoint_label_device_roles,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.INTERFACES_ENDPOINT_PATH,
                R.string.endpoint_label_interfaces,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                NetBoxRef.CABLES_ENDPOINT_PATH,
                R.string.endpoint_label_cables,
                "dcim",
            ),
            NetBoxEndpointMetadata(
                "api/dcim/power-feeds/",
                R.string.endpoint_label_power_feeds,
                "dcim",
            ),
            NetBoxEndpointMetadata("api/ipam/vlans/", R.string.endpoint_label_vlans, "ipam"),
            NetBoxEndpointMetadata("api/ipam/vrfs/", R.string.endpoint_label_vrfs, "ipam"),
            NetBoxEndpointMetadata("api/ipam/asns/", R.string.endpoint_label_asns, "ipam"),
            NetBoxEndpointMetadata(
                "api/virtualization/clusters/",
                R.string.endpoint_label_clusters,
                "virtualization",
            ),
            NetBoxEndpointMetadata(
                "api/circuits/providers/",
                R.string.endpoint_label_providers,
                "circuits",
            ),
            NetBoxEndpointMetadata(
                "api/wireless/wireless-lans/",
                R.string.endpoint_label_wireless_lans,
                "wireless",
            ),
            NetBoxEndpointMetadata(
                "api/tenancy/contacts/",
                R.string.endpoint_label_contacts,
                "tenancy",
            ),
        )

    private val byPath = coreModels.associateBy { it.endpointPath }

    fun forPath(endpointPath: String): NetBoxEndpointMetadata? = byPath[endpointPath]
}
