package com.dorukhona.app.core

/**
 * BACKEND CONFIG — fill this when connecting your ready backend.
 * Now the app works in DEMO mode (Room + Mock data) without any keys.
 *
 * Later:
 * 1. Paste Supabase Project URL and Anon Key below.
 * 2. Paste Cloudflare API URL (proxy in front of Supabase).
 * 3. Paste Resend API key (password-reset emails).
 * 4. Replace AppRepository internals with Supabase REST/Auth calls.
 *    Screens and ViewModel do NOT need to change.
 */
object BackendConfig {
    const val IS_DEMO_MODE = true

    // Supabase
    const val SUPABASE_URL = "https://YOUR_PROJECT.supabase.co"
    const val SUPABASE_ANON_KEY = "YOUR_ANON_KEY"

    // Cloudflare (DNS Proxy / Workers — no R2, no card needed)
    const val CLOUDFLARE_API_URL = "https://api.YOUR_DOMAIN.com"

    // Resend (SMTP for Supabase Auth password reset)
    const val RESEND_API_KEY = "YOUR_RESEND_KEY"

    // Weekly medicines DB (scripts/weekly_update.py -> medicines_db.json)
    const val MEDICINES_DB_URL = "https://raw.githubusercontent.com/YOUR_USER/Dorukhona/main/scripts/medicines_db.json"
}
