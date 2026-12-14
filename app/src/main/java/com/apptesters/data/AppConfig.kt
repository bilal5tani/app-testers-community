package com.apptesters.data

import com.apptesters.BuildConfig

object AppConfig {
    private const val DEFAULT_GOOGLE_WEB_CLIENT_ID =
        "158095289579-67ej1308ipdrte65mh5iqnkkp8m98eo0.apps.googleusercontent.com"
    private const val DEFAULT_COMMUNITY_GROUP_URL =
        "https://groups.google.com/g/app-testers-community"
    private const val DEFAULT_COMMUNITY_GROUP_EMAIL =
        "app-testers-community@googlegroups.com"

    /** Google OAuth *Web* client ID (the same one configured in Supabase > Auth > Google). */
    val GOOGLE_WEB_CLIENT_ID: String
        get() = BuildConfig.GOOGLE_WEB_CLIENT_ID.ifBlank { DEFAULT_GOOGLE_WEB_CLIENT_ID }

    const val COMMUNITY_GROUP_NAME: String = "App Testers Community Group"

    /** Common Google Group web link shared by all developers & testers during onboarding. */
    val COMMUNITY_GROUP_URL: String
        get() = BuildConfig.COMMUNITY_GROUP_URL.ifBlank { DEFAULT_COMMUNITY_GROUP_URL }

    /** Common Google Group email to paste into Play Console > Closed testing > Google Groups. */
    val COMMUNITY_GROUP_EMAIL: String
        get() = BuildConfig.COMMUNITY_GROUP_EMAIL.ifBlank { DEFAULT_COMMUNITY_GROUP_EMAIL }

    const val PRIVACY_POLICY_URL: String =
        "https://sites.google.com/view/apptesters-privacy-policy/home"

    const val ACCOUNT_DELETION_URL: String =
        "https://sites.google.com/view/apptesters-privacy-policy/account-deleteion"

    const val REQUEST_DATA_URL: String =
        "https://sites.google.com/view/apptesters-privacy-policy/request-data"

    const val APP_INVITE_URL: String =
        "https://play.google.com/store/apps/details?id=com.apptesters"
}
