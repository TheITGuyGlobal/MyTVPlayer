package com.biskyt.mytvplayer.ui.common

import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.appString

// The watch list (the owner, 2026-12-30): the user's own films and series. Channels keep "Favourites" (ItemActions.kt).
// Only the name differs: the code, the saved data, the backup and the sync say "favourite" for both.

fun watchListLabel(listed: Boolean) = appString(if (listed) R.string.common_watch_list_remove else R.string.common_watch_list_add)

/** As [favouriteAction], for a film or series: "Add to watch list", or "Remove from watch list" for one [listed]. */
fun watchListAction(listed: Boolean, setListed: (Boolean) -> Unit) =
    ItemAction.Run(watchListLabel(listed), icon = favouriteIcon(listed)) { setListed(!listed) }

fun watchListFlash(added: Boolean) = appString(if (added) R.string.common_watch_list_added else R.string.common_watch_list_removed)
