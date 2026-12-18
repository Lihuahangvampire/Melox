package com.melox.player.ui.screen.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melox.player.R
import com.melox.player.source.RemoteTrack
import com.melox.player.source.js.ScriptRuntimeState
import com.melox.player.source.js.ScriptSearchStatus
import com.melox.player.source.js.ScriptSourceMeta
import com.melox.player.source.store.ImportedScript
import com.melox.player.source.store.RemoteSourceEntry
import com.melox.player.ui.component.Icon
import com.melox.player.ui.component.IconButton
import com.melox.player.ui.component.LazyColumn
import com.melox.player.ui.component.OverlayDialog
import com.melox.player.ui.component.OverlayDialogActions
import com.melox.player.ui.component.PageCard
import com.melox.player.ui.component.PageScaffold
import com.melox.player.ui.component.TopAppBar
import com.melox.player.ui.component.TopBarBackdrop
import com.melox.player.ui.component.adjustPadding
import com.melox.player.ui.component.navigationBackIcon
import com.melox.player.ui.component.topBarIconSize
import com.melox.player.ui.glass.GlassTopAppBarDefaults
import top.yukonga.miuix.kmp.basic.IconButtonDefaults
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.melox.player.ui.component.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun RemoteSourcesScreen(
    entries: List<RemoteSourceEntry>,
    scripts: List<ImportedScript>,
    scriptStates: Map<String, ScriptRuntimeState>,
    searchAnchor: Pair<String, ScriptSourceMeta>?,
    searchQuery: String,
    searchResults: List<RemoteTrack>,
    searchStatus: ScriptSearchStatus,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onPlayEntry: (RemoteSourceEntry) -> Unit,
    onInsertEntry: (RemoteSourceEntry) -> Unit,
    onRemoveEntry: (String) -> Unit,
    onAddEntry: (title: String, artist: String?, album: String?, url: String, artwork: String?) -> Unit,
    onImportScript: (Uri, fallbackName: String) -> Unit,
    onRemoveScript: (String) -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onPlayResult: (RemoteTrack) -> Unit,
) {
    val context = LocalContext.current
    val scrollBehavior = MiuixScrollBehavior()
    var showAddDialog by remember { mutableStateOf(false) }

    val scriptPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        onImportScript(uri, context.displayName(uri))
    }

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                TopAppBar(
                    title = stringResource(R.string.remote_sources_title),
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = navigationBackIcon(),
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.topBarIconSize(),
                            )
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .scrollEndHaptic()
                    .overScrollVertical(scrollBehavior = scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = padding.adjustPadding(
                    top = { it + 12.dp },
                    bottom = { maxOf(it, bottomContentPadding) + 16.dp },
                ),
                overscrollEffect = null,
            ) {
            item(key = "scripts_title") {
                Text(
                    text = stringResource(R.string.remote_section_scripts),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 30.dp, top = 8.dp, bottom = 4.dp),
                )
            }
            item(key = "scripts_card") {
                PageCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    ArrowPreference(
                        title = stringResource(R.string.remote_import_script),
                        onClick = { scriptPicker.launch(arrayOf("*/*")) },
                    )
                    if (scripts.isEmpty()) {
                        Text(
                            text = stringResource(R.string.remote_script_empty),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                    scripts.forEach { script ->
                        ScriptRow(
                            script = script,
                            state = scriptStates[script.scriptId],
                            onRemove = { onRemoveScript(script.scriptId) },
                        )
                    }
                }
            }
            if (searchAnchor != null) {
                item(key = "search_title") {
                    Text(
                        text = stringResource(R.string.remote_search_title),
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(start = 30.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                item(key = "search_card") {
                    ScriptSearchPanel(
                        anchor = searchAnchor,
                        searchQuery = searchQuery,
                        results = searchResults,
                        status = searchStatus,
                        onQueryChange = onQueryChange,
                        onSearch = onSearch,
                        onPlayResult = onPlayResult,
                    )
                }
            }
            item(key = "entries_title") {
                Text(
                    text = stringResource(R.string.remote_section_entries),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 30.dp, top = 16.dp, bottom = 4.dp),
                )
            }
            item(key = "entries_card") {
                PageCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    ArrowPreference(
                        title = stringResource(R.string.remote_add_entry),
                        onClick = { showAddDialog = true },
                    )
                    if (entries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.remote_entries_empty),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                    entries.forEach { entry ->
                        EntryRow(
                            entry = entry,
                            onPlay = { onPlayEntry(entry) },
                            onInsert = { onInsertEntry(entry) },
                            onRemove = { onRemoveEntry(entry.entryId) },
                        )
                    }
                }
            }
        }
    }
    }

    AddRemoteEntryDialog(
        show = showAddDialog,
        onDismiss = { showAddDialog = false },
        onConfirm = { title, artist, album, url ->
            onAddEntry(title, artist, album, url, null)
            showAddDialog = false
        },
    )
}

@Composable
private fun ScriptRow(
    script: ImportedScript,
    state: ScriptRuntimeState?,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 20.dp,
                end = GlassTopAppBarDefaults.HorizontalPadding +
                    (GlassTopAppBarDefaults.ButtonSize - IconButtonDefaults.MinWidth) / 2,
                top = 14.dp,
                bottom = 14.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = script.name,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                script.author?.takeIf { it.isNotBlank() }?.let {
                    "${stringResource(R.string.remote_script_author)}: $it"
                },
                script.version?.takeIf { it.isNotBlank() }?.let {
                    "${stringResource(R.string.remote_script_version)}: $it"
                },
            ).joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = scriptStateText(state),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onRemove, glassEnabled = false) {
            Icon(
                imageVector = MiuixIcons.Symbol.Remove2.toImageVector(),
                contentDescription = stringResource(R.string.remote_remove),
            )
        }
    }
}

@Composable
private fun ScriptSearchPanel(
    anchor: Pair<String, ScriptSourceMeta>,
    searchQuery: String,
    results: List<RemoteTrack>,
    status: ScriptSearchStatus,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onPlayResult: (RemoteTrack) -> Unit,
) {
    val queryState = rememberTextFieldState(searchQuery)
    PageCard(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassTextField(
                state = queryState,
                modifier = Modifier.weight(1f),
                label = stringResource(R.string.remote_search_hint),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            IconButton(
                onClick = {
                    onQueryChange(queryState.text.toString())
                    onSearch()
                },
                glassEnabled = false,
            ) {
                Icon(
                    imageVector = MiuixIcons.Symbol.Search.toImageVector(),
                    contentDescription = stringResource(R.string.remote_search_action),
                )
            }
        }
        when (status) {
            ScriptSearchStatus.Loading -> PanelHint(R.string.remote_search_loading)
            is ScriptSearchStatus.Failed -> PanelHint(R.string.remote_search_failed, status.message)
            ScriptSearchStatus.Ready -> {
                if (results.isEmpty()) {
                    PanelHint(R.string.remote_search_empty)
                } else {
                    results.forEach { track ->
                        SearchResultRow(track = track, onPlay = { onPlayResult(track) })
                    }
                }
            }
            ScriptSearchStatus.Idle -> Unit
        }
    }
}

@Composable
private fun SearchResultRow(track: RemoteTrack, onPlay: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(track.artist, track.album)
                .filter { !it.isNullOrBlank() }
                .joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PanelHint(@StringRes res: Int, arg: String? = null) {
    Text(
        text = if (arg != null) stringResource(res, arg) else stringResource(res),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun EntryRow(
    entry: RemoteSourceEntry,
    onPlay: () -> Unit,
    onInsert: () -> Unit,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay)
            .padding(
                start = 20.dp,
                end = GlassTopAppBarDefaults.HorizontalPadding +
                    (GlassTopAppBarDefaults.ButtonSize - IconButtonDefaults.MinWidth) / 2,
                top = 14.dp,
                bottom = 14.dp,
            ),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(entry.artist, entry.album)
                .filter { !it.isNullOrBlank() }
                .joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = entry.streamUrl,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onInsert, glassEnabled = false) {
            Icon(
                imageVector = MiuixIcons.Symbol.Add.toImageVector(),
                contentDescription = stringResource(R.string.remote_insert),
            )
        }
        IconButton(onClick = onRemove, glassEnabled = false) {
            Icon(
                imageVector = MiuixIcons.Symbol.Remove2.toImageVector(),
                contentDescription = stringResource(R.string.remote_remove),
            )
        }
    }
}

@Composable
private fun AddRemoteEntryDialog(
    show: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (title: String, artist: String?, album: String?, url: String) -> Unit,
) {
    val title = rememberTextFieldState("")
    val artist = rememberTextFieldState("")
    val album = rememberTextFieldState("")
    val url = rememberTextFieldState("")
    val valid = title.text.isNotBlank() && url.text.trim().startsWith("http")

    OverlayDialog(
        show = show,
        title = stringResource(R.string.remote_add_dialog_title),
        enableWindowDim = true,
        onDismissRequest = onDismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassTextField(
                state = title,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.remote_field_title),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            GlassTextField(
                state = artist,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.remote_field_artist),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            GlassTextField(
                state = album,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.remote_field_album),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            GlassTextField(
                state = url,
                modifier = Modifier.fillMaxWidth(),
                label = stringResource(R.string.remote_field_url),
                useLabelAsPlaceholder = true,
                lineLimits = TextFieldLineLimits.SingleLine,
            )
            OverlayDialogActions(
                dismissText = stringResource(R.string.clear_queue_confirm_cancel),
                confirmText = stringResource(R.string.clear_queue_confirm_confirm),
                onDismiss = onDismiss,
                onConfirm = {
                    onConfirm(
                        title.text.toString().trim(),
                        artist.text.toString().trim().ifBlank { null },
                        album.text.toString().trim().ifBlank { null },
                        url.text.toString().trim(),
                    )
                },
                confirmEnabled = valid,
            )
        }
    }
}

@Composable
private fun scriptStateText(state: ScriptRuntimeState?): String = when (state) {
    null, ScriptRuntimeState.Pending -> stringResource(R.string.remote_script_pending)
    is ScriptRuntimeState.Loaded -> stringResource(
        R.string.remote_script_sources,
        state.sources.joinToString(" · ") { it.displayName },
    )
    is ScriptRuntimeState.Failed -> stringResource(R.string.remote_script_failed, state.message)
}

private fun Context.displayName(uri: Uri): String {
    return runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    }.getOrNull() ?: "Source script"
}
