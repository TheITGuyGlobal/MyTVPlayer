package com.biskyt.mytvplayer.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.biskyt.mytvplayer.R
import com.biskyt.mytvplayer.container
import com.biskyt.mytvplayer.core.net.PhoneField
import com.biskyt.mytvplayer.core.net.PhoneForm
import com.biskyt.mytvplayer.core.net.PhoneFormText
import com.biskyt.mytvplayer.ui.theme.showsQrCodes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A QR code of a page that the TV serves on the home network while this shows ([PhoneForm]), with [note] beside it: the
 * user opens the page on their phone and types there, instead of with the remote. The page has the boxes that [fields]
 * gives when it is opened. What the phone sends comes to [received] on the main thread, by box name. Left out when the
 * TV has no address on a home network, and on a touch screen (`showsQrCodes()`), which has its own keyboard.
 */
@Composable
fun PhoneEntry(text: PhoneFormText, note: String, fields: () -> List<PhoneField>, received: (Map<String, String>) -> Unit) {
    if (!showsQrCodes()) return
    val boxes by rememberUpdatedState(fields)
    val onValues by rememberUpdatedState(received)
    var url by remember { mutableStateOf<String?>(null) }
    // The values arrive on the thread of the phone's connection: they are handed on on the main thread.
    val scope = rememberCoroutineScope()
    val homeAddress = LocalContext.current.container.phoneAddress
    LaunchedEffect(Unit) {
        // Kept outside the IO block, so that it is closed even when the screen goes while the server starts.
        var form: PhoneForm? = null
        try {
            withContext(Dispatchers.IO) {
                form = homeAddress()?.let { address ->
                    runCatching { PhoneForm(address, text, { boxes() }) { values -> scope.launch { onValues(values) } } }.getOrNull()
                }
            }
            url = form?.url ?: return@LaunchedEffect
            awaitCancellation()
        } finally {
            form?.close()
        }
    }
    url?.let {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            QrCode(it, Modifier.size(150.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted(note, maxLines = 6)
                // Android lets a browser reach the home network only with this permission (Edge and Brave lacked it).
                Muted(stringResource(R.string.settings_phone_nearby), maxLines = 4)
            }
        }
    }
}
