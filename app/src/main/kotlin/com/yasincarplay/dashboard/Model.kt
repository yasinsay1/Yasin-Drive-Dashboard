package com.yasincarplay.dashboard

/** A playable stream: a radio station or a podcast episode. */
data class Track(val id: String, val title: String, val subtitle: String, val url: String, val art: String = "")

data class Podcast(val feedUrl: String, val title: String, val art: String = "")
