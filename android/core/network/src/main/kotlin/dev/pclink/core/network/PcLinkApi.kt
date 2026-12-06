package dev.pclink.core.network

import dev.pclink.core.model.ChangePasswordRequest
import dev.pclink.core.model.CommandDto
import dev.pclink.core.model.ConnectConfirmRequest
import dev.pclink.core.model.ConnectPreviewDto
import dev.pclink.core.model.CreateCommandRequest
import dev.pclink.core.model.CreateSessionRequest
import dev.pclink.core.model.DeviceDto
import dev.pclink.core.model.EmailRequest
import dev.pclink.core.model.GitHubReleaseDto
import dev.pclink.core.model.LoginRequest
import dev.pclink.core.model.NotificationPreferencesDto
import dev.pclink.core.model.PairingConfirmRequest
import dev.pclink.core.model.PairingPreviewDto
import dev.pclink.core.model.PairingPreviewRequest
import dev.pclink.core.model.PushTokenRequest
import dev.pclink.core.model.RefreshRequest
import dev.pclink.core.model.RegisterRequest
import dev.pclink.core.model.RegisterResponse
import dev.pclink.core.model.RemoteSessionDto
import dev.pclink.core.model.RenameDeviceRequest
import dev.pclink.core.model.ResetPasswordRequest
import dev.pclink.core.model.TelemetrySample
import dev.pclink.core.model.TokenPair
import dev.pclink.core.model.TurnCredentialsDto
import dev.pclink.core.model.UpdateMeRequest
import dev.pclink.core.model.UpdatePermissionsRequest
import dev.pclink.core.model.UserDto
import dev.pclink.core.model.UserSessionDto
import dev.pclink.core.model.VerifyEmailRequest
import dev.pclink.core.model.WsTicketDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

/** REST surface of PROTOCOL.md §1 (relative to `/api/v1/`). */
interface PcLinkApi {
    // Auth (public)
    @POST("auth/register") suspend fun register(@Body body: RegisterRequest): Response<RegisterResponse>
    @POST("auth/verify-email") suspend fun verifyEmail(@Body body: VerifyEmailRequest): Response<Unit>
    @POST("auth/resend-verification") suspend fun resendVerification(@Body body: EmailRequest): Response<Unit>
    @POST("auth/login") suspend fun login(@Body body: LoginRequest): Response<TokenPair>
    @POST("auth/logout") suspend fun logout(@Body body: RefreshRequest): Response<Unit>
    @POST("auth/password/forgot") suspend fun forgotPassword(@Body body: EmailRequest): Response<Unit>
    @POST("auth/password/reset") suspend fun resetPassword(@Body body: ResetPasswordRequest): Response<Unit>

    // Profile & sessions
    @GET("me") suspend fun me(): Response<UserDto>
    @PATCH("me") suspend fun updateMe(@Body body: UpdateMeRequest): Response<UserDto>
    @POST("me/password") suspend fun changePassword(@Body body: ChangePasswordRequest): Response<Unit>
    @GET("me/sessions") suspend fun sessions(): Response<List<UserSessionDto>>
    @DELETE("me/sessions/{id}") suspend fun revokeSession(@Path("id") id: String): Response<Unit>

    // Pairing
    @POST("pairing/preview") suspend fun pairingPreview(@Body body: PairingPreviewRequest): Response<PairingPreviewDto>
    @POST("pairing/confirm") suspend fun pairingConfirm(@Body body: PairingConfirmRequest): Response<DeviceDto>
    @POST("connect/preview") suspend fun connectPreview(@Body body: PairingPreviewRequest): Response<ConnectPreviewDto>
    @POST("connect/confirm") suspend fun connectConfirm(@Body body: ConnectConfirmRequest): Response<TokenPair>

    // Devices
    @GET("devices") suspend fun devices(): Response<List<DeviceDto>>
    @GET("devices/{id}") suspend fun device(@Path("id") id: String): Response<DeviceDto>
    @PATCH("devices/{id}") suspend fun renameDevice(@Path("id") id: String, @Body body: RenameDeviceRequest): Response<DeviceDto>
    @DELETE("devices/{id}") suspend fun deleteDevice(@Path("id") id: String): Response<Unit>
    @PUT("devices/{id}/permissions") suspend fun updatePermissions(@Path("id") id: String, @Body body: UpdatePermissionsRequest): Response<DeviceDto>
    @GET("devices/{id}/telemetry/latest") suspend fun latestTelemetry(@Path("id") id: String): Response<TelemetrySample>
    @GET("devices/{id}/telemetry/history") suspend fun telemetryHistory(@Path("id") id: String, @Query("hours") hours: Int): Response<List<dev.pclink.core.model.TelemetrySummary>>

    // Sessions
    @POST("sessions") suspend fun createSession(@Body body: CreateSessionRequest): Response<RemoteSessionDto>
    @GET("sessions") suspend fun activeSessions(@Query("active") active: Boolean = true): Response<List<RemoteSessionDto>>
    @DELETE("sessions/{id}") suspend fun endSession(@Path("id") id: String): Response<Unit>
    @GET("sessions/{id}/frame") suspend fun sessionFrame(@Path("id") id: String, @Query("after") after: Long): Response<okhttp3.ResponseBody>
    @GET("sessions/{id}/video") suspend fun sessionVideo(@Path("id") id: String, @Query("after") after: Long): Response<okhttp3.ResponseBody>
    /** One long response carrying video and sound (0.9.6); read as it arrives. */
    // A Call (not suspend): stopping cancels it, which closes the socket without reading the rest (0.9.12).
    @retrofit2.http.Streaming @GET("sessions/{id}/stream") fun sessionStream(@Path("id") id: String): retrofit2.Call<okhttp3.ResponseBody>
    @GET("sessions/{id}/audio") suspend fun sessionAudio(@Path("id") id: String, @Query("after") after: Long): Response<okhttp3.ResponseBody>
    @GET("turn/credentials") suspend fun turnCredentials(): Response<TurnCredentialsDto>
    // Phone screen on the PC (0.11.0)
    @POST("devices/{id}/phone-screen") suspend fun startPhoneScreen(@Path("id") id: String, @Body body: dev.pclink.core.model.PhoneScreenStartRequest): Response<dev.pclink.core.model.PhoneScreenStarted>
    @PUT("devices/{id}/phone-screen/{sid}/frame") suspend fun putPhoneFrame(@Path("id") id: String, @Path("sid") sessionId: String, @Query("width") width: Int, @Query("height") height: Int, @Body body: okhttp3.RequestBody): Response<Unit>
    @DELETE("devices/{id}/phone-screen/{sid}") suspend fun stopPhoneScreen(@Path("id") id: String, @Path("sid") sessionId: String): Response<Unit>

    // Commands
    @POST("devices/{id}/commands") suspend fun createCommand(@Path("id") deviceId: String, @Body body: CreateCommandRequest): Response<CommandDto>
    @GET("devices/{id}/commands/{commandId}") suspend fun command(@Path("id") deviceId: String, @Path("commandId") commandId: String): Response<CommandDto>
    @GET("devices/{id}/commands/{commandId}/clipboard") suspend fun clipboard(@Path("id") deviceId: String, @Path("commandId") commandId: String): Response<okhttp3.ResponseBody>
    @GET("devices/{id}/commands/{commandId}/file") suspend fun fileChunk(@Path("id") deviceId: String, @Path("commandId") commandId: String): Response<okhttp3.ResponseBody>
    @PUT("devices/{id}/file-chunks/{chunkId}") suspend fun putFileChunk(@Path("id") deviceId: String, @Path("chunkId") chunkId: String, @Body body: okhttp3.RequestBody): Response<Unit>
    @GET("devices/{id}/commands/{commandId}/screenshot") suspend fun screenshot(@Path("id") deviceId: String, @Path("commandId") commandId: String): Response<okhttp3.ResponseBody>
    @POST("devices/{id}/commands/{commandId}/cancel") suspend fun cancelCommand(@Path("id") deviceId: String, @Path("commandId") commandId: String): Response<CommandDto>

    // Notifications
    @PUT("push-tokens") suspend fun putPushToken(@Body body: PushTokenRequest): Response<Unit>
    @DELETE("push-tokens/{token}") suspend fun deletePushToken(@Path("token") token: String): Response<Unit>
    @GET("notification-preferences") suspend fun notificationPreferences(): Response<NotificationPreferencesDto>
    @PUT("notification-preferences") suspend fun updateNotificationPreferences(@Body body: NotificationPreferencesDto): Response<NotificationPreferencesDto>

    // WebSocket ticket
    @POST("ws/ticket") suspend fun wsTicket(): Response<WsTicketDto>
}

/** Refresh endpoint on a client without the Authenticator, so refresh can never recurse. */
interface AuthRefreshApi {
    @POST("auth/refresh") suspend fun refresh(@Body body: RefreshRequest): Response<TokenPair>
}

interface GitHubApi {
    @GET("repos/{owner}/{repo}/releases/latest")
    suspend fun latestRelease(
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Header("Accept") accept: String = "application/vnd.github+json",
    ): Response<GitHubReleaseDto>
}
