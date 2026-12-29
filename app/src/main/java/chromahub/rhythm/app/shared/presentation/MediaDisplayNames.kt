package chromahub.rhythm.app.shared.presentation

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import chromahub.rhythm.app.R
import chromahub.rhythm.app.shared.data.model.PlaybackLocation
import chromahub.rhythm.app.shared.data.model.Playlist

internal fun String.mediaValue(fallback: String): String =
    if (isBlank() || trim().equals("<unknown>", ignoreCase = true)) fallback else this

@Composable
internal fun String.artistLabel(): String =
    if (this == "Unknown Artist") stringResource(R.string.unknown_artist)
    else mediaValue(stringResource(R.string.unknown_artist))

@Composable
internal fun Playlist.displayTitle(): String {
    if (!isDefault) return name
    return when (name) {
        "Recently Added" -> stringResource(R.string.settings_smart_playlist_recently_added)
        "Most Played" -> stringResource(R.string.settings_smart_playlist_most_played)
        "On Repeat" -> stringResource(R.string.settings_smart_playlist_on_repeat)
        "Forgotten Favorites" -> stringResource(R.string.settings_smart_playlist_forgotten_favorites)
        "Recently Played" -> stringResource(R.string.settings_smart_playlist_recently_played)
        else -> name
    }
}

@Composable
internal fun PlaybackLocation.outputLabel(): String = when (id) {
    "speaker" -> stringResource(R.string.output_phone_label)
    "wired_headset" -> stringResource(R.string.output_wired_label)
    else -> name
}
