package com.metrolist.android.ui.screens.friends

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.metrolist.android.friends.FriendsController
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.friends_sign_out
import com.metrolist.shared.generated.resources.friends_access_pending
import com.metrolist.shared.generated.resources.friends_access_approved
import com.metrolist.shared.generated.resources.friends_access_expired
import com.metrolist.shared.generated.resources.friends_access_rejected
import com.metrolist.shared.generated.resources.friends_access_intro
import com.metrolist.shared.generated.resources.friends_access_request
import com.metrolist.shared.generated.resources.friends_access_check
import com.metrolist.shared.generated.resources.friends_access_code
import com.metrolist.shared.generated.resources.friends_access_redeem
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun FriendsAccessGate(friends: FriendsController) {
    val state = friends.access?.state ?: return
    var code by remember(state) { mutableStateOf("") }
    Text(stringResource(accessStateLabel(state)))
    if (state == "none") {
        Button(friends::requestAccess, enabled = !friends.busy) {
            Text(stringResource(Res.string.friends_access_request))
        }
    }
    OutlinedTextField(
        value = code,
        onValueChange = { code = it.filter { digit -> digit in '0'..'9' }.take(6) },
        label = { Text(stringResource(Res.string.friends_access_code)) },
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        enabled = !friends.busy,
    )
    Button({ friends.redeemAccessCode(code) }, enabled = !friends.busy && code.length == 6) {
        Text(stringResource(Res.string.friends_access_redeem))
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(friends::refresh, enabled = !friends.busy) {
            Text(stringResource(Res.string.friends_access_check))
        }
        TextButton(friends::signOut, enabled = !friends.busy) {
            Text(stringResource(Res.string.friends_sign_out))
        }
    }
}

private fun accessStateLabel(state: String) = when (state) {
    "pending" -> Res.string.friends_access_pending
    "approved" -> Res.string.friends_access_approved
    "expired" -> Res.string.friends_access_expired
    "rejected" -> Res.string.friends_access_rejected
    else -> Res.string.friends_access_intro
}
