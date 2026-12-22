package com.morphix.data.youtube

/**
 * Public playlists that stand in for charts the extractor can no longer load. Its music and movie
 * charts ask charts.youtube.com, which answers 403 since at least December 2026, and the extractor
 * reports that as an empty chart.
 */
internal object ChartPlaylists {
    /** "HOT New Trailers & Exclusives" by Rotten Tomatoes Trailers, newest first. */
    const val MOVIES = "PLScC8g4bqD47c-qHlsfhGH3j6Bg7jzFy-"

    private const val MUSIC_GLOBAL = "PL4fGSI1pDJn6t3TXLGiiJdD-sZbrG3tG0"

    /** "Daily top music videos" of a country, or the global one where YouTube Music has none. */
    fun music(countryCode: String?): String = MUSIC_BY_COUNTRY[countryCode?.uppercase()] ?: MUSIC_GLOBAL

    /** From the playlists of the "YouTube Music Global Charts" channel (UCrKZcyOJVWnJ60zM1XWllNw). */
    private val MUSIC_BY_COUNTRY = mapOf(
        "AE" to "PL4fGSI1pDJn4NCd11e_ojTI-hjP8BZ3P2",
        "AR" to "PL4fGSI1pDJn7fvWchioTU4Hr694rakoFq",
        "AT" to "PL4fGSI1pDJn6nTXyI93uhQ1PQcd2TNr_9",
        "AU" to "PL4fGSI1pDJn49oJBiBD2zBmiVPhcBEZ8M",
        "BE" to "PL4fGSI1pDJn4wJiy11zqxdQZfrFdiKnC5",
        "BO" to "PL4fGSI1pDJn6DmO5O4cz4RKP8LKEoqdBs",
        "BR" to "PL4fGSI1pDJn42DKxDs-EK72Yqz8rNEvPP",
        "CA" to "PL4fGSI1pDJn67AtQMtNrtei-THhjTi2is",
        "CH" to "PL4fGSI1pDJn6CDjLKiiQHm5RaQyG6Bfn4",
        "CL" to "PL4fGSI1pDJn6azVrDd92CNW7SGzJWulAE",
        "CO" to "PL4fGSI1pDJn6J8V3F1Nfgigbyrhd2fhgI",
        "CR" to "PL4fGSI1pDJn7_O1pt-rU-poe6hCMWPHrG",
        "CZ" to "PL4fGSI1pDJn7AIBOQkpwbk1JXQmpjJ-EG",
        "DE" to "PL4fGSI1pDJn5rJbsNK7m0YEDZd7sK4cp_",
        "DK" to "PL4fGSI1pDJn5__GyM3DUmhCJZtXN5-VX3",
        "DO" to "PL4fGSI1pDJn4uBaDGaR83SYz2M3LtVBjH",
        "EC" to "PL4fGSI1pDJn7ZvM15DluGwq1KLe-yoAnr",
        "EE" to "PL4fGSI1pDJn5X53VF9HSqcRDOIIbWBMuX",
        "EG" to "PL4fGSI1pDJn7_GnLswAnmeMCCeShoAy2w",
        "ES" to "PL4fGSI1pDJn70HL5aWGmCq6gQf2qUrh53",
        "FI" to "PL4fGSI1pDJn5I2_irSsrF0MJpSBdDTjKB",
        "FR" to "PL4fGSI1pDJn4jkpIghTDva5AhM3tkkwc9",
        "GB" to "PL4fGSI1pDJn6vTu7hGDifnY39hfhuNTgt",
        "GT" to "PL4fGSI1pDJn4DXmz866hkWJ1o2-RvZLl4",
        "HK" to "PL4fGSI1pDJn6mlLn-G3Wy5IkOy0c6vAWp",
        "HN" to "PL4fGSI1pDJn6Ceo0zCGirsevggp-4h7wK",
        "HU" to "PL4fGSI1pDJn59QrSY-qXp-MCr1ZkgiIMO",
        "ID" to "PL4fGSI1pDJn4lW6MJA2q37CfnraqAizqE",
        "IE" to "PL4fGSI1pDJn5N_ks_uVRlLZK4BQwokWxw",
        "IL" to "PL4fGSI1pDJn40HnUeplGxSQCiEo6X49co",
        "IN" to "PL4fGSI1pDJn5oibdgJt8Hy0-dr2B7kSs2",
        "IS" to "PL4fGSI1pDJn6ALJAdeGsIt8B_lDlCbMUe",
        "IT" to "PL4fGSI1pDJn4BS_9asdKGOdwGJr-5JJVu",
        "JP" to "PL4fGSI1pDJn5cKcVCiye7vSc7fpUkPVEi",
        "KE" to "PL4fGSI1pDJn4wHSFMuVhQW54RmaH96zqv",
        "KR" to "PL4fGSI1pDJn6Q7vxp4-2ETPMtSuAPuZ8Y",
        "LU" to "PL4fGSI1pDJn6noVUo_L39FFy-iXf3vt0M",
        "MX" to "PL4fGSI1pDJn6J_wL2E_YUjJ8GLv_UBUl4",
        "MY" to "PL4fGSI1pDJn7YNomnbWJafeiSD0Njd_E0",
        "NG" to "PL4fGSI1pDJn6m_9rWS8nos4bUc9wrYqIe",
        "NI" to "PL4fGSI1pDJn78VK6LRGnCi_gPtKEU2gLf",
        "NL" to "PL4fGSI1pDJn4lR7fy0VR1x0aqIz91ikA2",
        "NO" to "PL4fGSI1pDJn49zGLJljyGaRKxFOioh_G7",
        "NZ" to "PL4fGSI1pDJn6yAau5xfZshj4K2Bq18X6p",
        "PA" to "PL4fGSI1pDJn5WST6qHnp-voASc7esEnhW",
        "PE" to "PL4fGSI1pDJn4pUfp4kzYqLnPcm5uaXjzt",
        "PH" to "PL4fGSI1pDJn6Om_YVOh3AFFutgCzWQkk2",
        "PL" to "PL4fGSI1pDJn4EB1b0AiAsDBbx3UNs8p9Z",
        "PT" to "PL4fGSI1pDJn7B6QcArc934RKz42uusH2P",
        "PY" to "PL4fGSI1pDJn4OjY5BoqBJEbVr0Bj3DVhc",
        "RO" to "PL4fGSI1pDJn5g03bDx6iOtIvqzUJPSsqq",
        "RS" to "PL4fGSI1pDJn4bQtK4Z5n8vxBX77mrp6Hj",
        "RU" to "PL4fGSI1pDJn6PdL-nb0NaA0lAwyzsJ9XX",
        "SA" to "PL4fGSI1pDJn5sThd6pzoifFB4ilP2N9fv",
        "SE" to "PL4fGSI1pDJn7OJO4mu2uckgIkw825l8DS",
        "SG" to "PL4fGSI1pDJn48xDvYtQitKcVWbBXFXxoK",
        "SV" to "PL4fGSI1pDJn6sgLr80JsLW__MmAiZbPa_",
        "TH" to "PL4fGSI1pDJn4Luc7rPUxkSrDNyAzvBfji",
        "TR" to "PL4fGSI1pDJn6K25Wo9fqy6bQLluWfvC61",
        "TW" to "PL4fGSI1pDJn6MIkp4QMHxyQjHqf_jAwJ0",
        "TZ" to "PL4fGSI1pDJn7vQOZ1go2Xnfy2ephcg-xW",
        "UA" to "PL4fGSI1pDJn6_CLaOYbA2_n9-zYL_oAPp",
        "UG" to "PL4fGSI1pDJn6q7Gi5kw9HIPMoBr_86aLT",
        "US" to "PL4fGSI1pDJn61unMfmrUSz68RT8IFFnks",
        "UY" to "PL4fGSI1pDJn4LSgyFO1kKYuEFm7VZpfPu",
        "VN" to "PL4fGSI1pDJn57DkisEwlIpcs9FAt5yudJ",
        "ZA" to "PL4fGSI1pDJn6eo1wmed5IGeEz8wNhbOjy",
        "ZW" to "PL4fGSI1pDJn6W3ly3Ze0XFW1ro4K-l_Vf",
    )
}
