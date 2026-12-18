package com.melox.player.ui.component.remote

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melox.player.R
import com.melox.player.source.RemoteTrack
import com.melox.player.source.js.ScriptSearchStatus
import com.melox.player.ui.component.Icon
import com.melox.player.ui.component.IconButton
import com.melox.player.ui.component.PageCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 在线音源搜索面板：输入关键词 → 调用脚本搜索动作 → 结果行点击入队播放。
 * 同时被「在线音源」设置页与首页复用，保证两处视觉一致。
 */
@Composable
fun RemoteMusicSearchPanel(
    searchQuery: String,
    results: List<RemoteTrack>,
    status: ScriptSearchStatus,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onPlayResult: (RemoteTrack) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 12.dp,
) {
    val queryState = rememberTextFieldState(searchQuery)
    PageCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding),
    ) {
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
            ScriptSearchStatus.Loading -> RemoteSearchHint(R.string.remote_search_loading)
            is ScriptSearchStatus.Failed -> RemoteSearchHint(R.string.remote_search_failed, status.message)
            ScriptSearchStatus.Ready -> {
                if (results.isEmpty()) {
                    RemoteSearchHint(R.string.remote_search_empty)
                } else {
                    results.forEach { track ->
                        RemoteSearchResultRow(track = track, onPlay = { onPlayResult(track) })
                    }
                }
            }
            ScriptSearchStatus.Idle -> Unit
        }
    }
}

@Composable
private fun RemoteSearchResultRow(track: RemoteTrack, onPlay: () -> Unit) {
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
private fun RemoteSearchHint(@StringRes res: Int, arg: String? = null) {
    Text(
        text = if (arg != null) stringResource(res, arg) else stringResource(res),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}
