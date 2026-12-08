package com.apptesters.data

import com.apptesters.BuildConfig

object AppConfig {
    private const val DEFAULT_GOOGLE_WEB_CLIENT_ID =
        "158095289579-67ej1308ipdrte65mh5iqnkkp8m98eo0.apps.googleusercontent.com"

    /** Google OAuth *Web* client ID (the same one configured in Supabase > Auth > Google). */
    val GOOGLE_WEB_CLIENT_ID: String
        get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.ifBlank { DEFAULT_GOOGLE_WEB_CLIENT_ID }
}
