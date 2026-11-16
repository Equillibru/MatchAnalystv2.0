package com.rk.betanalyst.v2

/**
 * Public identifiers for the Bet Analyst v2 backend. None of these is a secret: the publishable key is
 * designed to ship in apps (row-level security does the protecting) and the web client ID is public.
 * The Supabase secret key and the Google client secret never appear in the app (docs/v2/HANDOVER.md).
 */
object V2Config {
    const val SUPABASE_URL = "https://kjzxurdwedzorxdmnivj.supabase.co"
    const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable_c9f7yb4fK1XughDdkVHKMw_-EGocs2N"
    const val GOOGLE_WEB_CLIENT_ID = "247163961247-36934ebpcpjpcuim0ntq8nd7jluvmg9h.apps.googleusercontent.com"
    const val TERMS_VERSION = "1"
}
