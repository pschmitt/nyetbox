package dev.pschmitt.nyetbox.data.api

import dev.pschmitt.nyetbox.data.api.dto.DeviceDto
import dev.pschmitt.nyetbox.data.api.dto.DeviceTypeDto
import dev.pschmitt.nyetbox.data.api.dto.ImageAttachmentDto
import dev.pschmitt.nyetbox.data.api.dto.PagedResponseDto
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag

interface NetBoxApi {
    @GET("api/dcim/devices/")
    suspend fun listDevices(
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
        @Query("q") search: String? = null,
        /** Incremental-sync filter - only devices changed at or after this ISO-8601 timestamp. */
        @Query("last_updated__gte") lastUpdatedGte: String? = null,
        @Tag server: ServerPin? = null,
    ): PagedResponseDto<DeviceDto>

    @GET("api/dcim/devices/{id}/")
    suspend fun getDevice(@Path("id") id: Int, @Tag server: ServerPin? = null): DeviceDto

    @GET("api/dcim/device-types/{id}/")
    suspend fun getDeviceType(@Path("id") id: Int, @Tag server: ServerPin? = null): DeviceTypeDto

    @GET("api/extras/image-attachments/")
    suspend fun listImageAttachments(
        @Query("object_type") objectType: String,
        @Query("object_id") objectId: Int? = null,
        @Query("limit") limit: Int = 200,
        @Query("offset") offset: Int = 0,
        @Tag server: ServerPin? = null,
    ): PagedResponseDto<ImageAttachmentDto>
}
