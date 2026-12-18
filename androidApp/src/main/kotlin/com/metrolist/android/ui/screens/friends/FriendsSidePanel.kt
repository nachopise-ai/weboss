package com.metrolist.android.ui.screens.friends

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.friends_close
import com.metrolist.shared.generated.resources.friends_title
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

@Composable
fun FriendsSidePanel(
    invitedFriendId: String?,
    onInviteConsumed: () -> Unit,
    onDismiss: () -> Unit,
    onOpenRoom: () -> Unit,
) {
    val close = stringResource(Res.string.friends_close)
    val dark = MaterialTheme.colorScheme.background.red < 0.35f
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val panelWidth = minOf(maxWidth * 0.87f, 400.dp)
            var entered by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) { entered = true }
            val offset by animateDpAsState(
                targetValue = if (entered) 0.dp else panelWidth,
                animationSpec = tween(210),
                label = "Friends panel",
            )
            Box(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = close }
                    .clickable(onClick = onDismiss),
            )
            Surface(
                modifier = Modifier.align(Alignment.CenterEnd)
                    .padding(top = 24.dp, bottom = 70.dp)
                    .offset(x = offset)
                    .fillMaxHeight()
                    .width(panelWidth),
                shape = RoundedCornerShape(topStart = 26.dp, bottomStart = 26.dp),
                color = if (dark) Color(0xFF101012) else MaterialTheme.colorScheme.surface,
                contentColor = if (dark) Color.White else MaterialTheme.colorScheme.onSurface,
                shadowElevation = 16.dp,
            ) {
                Column {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 18.dp, top = 5.dp, end = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.friends_title),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = onDismiss) { Icon(MetrolistIcons.Outlined.Close, close) }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                    FriendsScreen(
                        invitedFriendId = invitedFriendId,
                        onInviteConsumed = onInviteConsumed,
                        onOpenRoom = onOpenRoom,
                        insidePanel = true,
                    )
                }
            }
        }
    }
}

