package app.curetto.player.feature.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.curetto.player.core.designsystem.R as DesignR
import app.curetto.player.core.model.PlaylistSummary
import app.curetto.player.feature.library.MAX_SEARCH_QUERY_LENGTH
import app.curetto.player.feature.library.R
import app.curetto.player.feature.library.matchingPlaylists
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AddToPlaylistDialog(
    playlists: List<PlaylistSummary>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (Long) -> Unit,
    onCreatePlaylist: (String) -> Unit
) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val searchState = rememberTextFieldState()
    val newNameState = rememberTextFieldState()
    val newName = newNameState.text.toString()
    val closeOrBack: () -> Unit = {
        if (creating) {
            creating = false
        } else {
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = closeOrBack,
        title = { Text(stringResource(R.string.add_to_playlist)) },
        text = {
            if (creating) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        state = newNameState,
                        label = { Text(stringResource(R.string.playlist_name_label)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        onKeyboardAction = KeyboardActionHandler {
                            if (newName.isNotBlank()) onCreatePlaylist(newName.trim())
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    )
                }
            } else if (playlists.isEmpty()) {
                Text(
                    text = stringResource(R.string.dialog_no_playlists),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            } else {
                val focusManager = LocalFocusManager.current
                val query = searchState.text.toString().trim()
                val matches by produceState<List<PlaylistSummary>?>(
                    initialValue = if (query.isEmpty()) playlists else null,
                    key1 = query,
                    key2 = playlists
                ) {
                    value = if (query.isEmpty()) {
                        playlists
                    } else {
                        withContext(Dispatchers.Default) {
                            matchingPlaylists(playlists, query)
                        }
                    }
                }
                val listState = rememberLazyListState()
                LaunchedEffect(query) {
                    listState.scrollToItem(0)
                }
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        state = searchState,
                        label = { Text(stringResource(R.string.playlist_search)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        inputTransformation = InputTransformation {
                            if (length > MAX_SEARCH_QUERY_LENGTH) revertAllChanges()
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        onKeyboardAction = KeyboardActionHandler { focusManager.clearFocus() },
                        trailingIcon = {
                            if (searchState.text.isNotEmpty()) {
                                IconButton(onClick = { searchState.clearText() }) {
                                    Icon(
                                        painter = painterResource(DesignR.drawable.ic_close),
                                        contentDescription = stringResource(
                                            R.string.library_clear_search
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .testTag("playlist_search")
                    )
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("playlist_choices")
                    ) {
                        val currentMatches = matches
                        if (currentMatches == null) {
                            item { CircularProgressIndicator() }
                        } else if (currentMatches.isEmpty()) {
                            item { Text(stringResource(R.string.library_search_no_match)) }
                        } else {
                            items(items = currentMatches, key = { it.id }) { playlist ->
                                PlaylistChoice(playlist, onSelectPlaylist)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (creating) {
                TextButton(
                    onClick = { if (newName.isNotBlank()) onCreatePlaylist(newName.trim()) },
                    enabled = newName.isNotBlank()
                ) {
                    Text(stringResource(R.string.dialog_create_and_add))
                }
            } else {
                TextButton(onClick = { creating = true }) {
                    Text(stringResource(R.string.playlists_create))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = closeOrBack) {
                Text(
                    stringResource(
                        if (creating) DesignR.string.action_back else DesignR.string.action_cancel
                    )
                )
            }
        }
    )
}

@Composable
private fun PlaylistChoice(playlist: PlaylistSummary, onSelectPlaylist: (Long) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onSelectPlaylist(playlist.id) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            painter = painterResource(DesignR.drawable.ic_queue_music),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = pluralStringResource(
                    R.plurals.track_count,
                    playlist.trackCount,
                    playlist.trackCount
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun CreatePlaylistDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    val nameState = rememberTextFieldState()
    val name = nameState.text.toString()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlists_create)) },
        text = {
            OutlinedTextField(
                state = nameState,
                label = { Text(stringResource(R.string.playlist_name_label)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                onKeyboardAction = KeyboardActionHandler {
                    if (name.isNotBlank()) onCreate(name.trim())
                },
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name.trim()) },
                enabled = name.isNotBlank()
            ) {
                Text(stringResource(R.string.dialog_create))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(DesignR.string.action_cancel))
            }
        }
    )
}
