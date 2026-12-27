package app.iduanju.ui.profile

/** Keep preference labels and selectable values in sync, including the 3.0× option. */
internal object DefaultPlaybackSpeeds {
    val values = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)
    val labels = values.map { "${it}×" }
}
