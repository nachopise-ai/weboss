package com.metrolist.android.friends

import com.metrolist.android.BuildConfig
import java.net.URI

private val friendIdPattern = Regex("[0-9]{10}")
private const val FRIEND_INVITE_PATH = "/friends/add/"

internal fun friendsInviteLink(id: String): String {
    val host = BuildConfig.FRIENDS_LINK_HOST
    if (host.isBlank() || !friendIdPattern.matches(id)) return ""
    return "https://$host$FRIEND_INVITE_PATH$id"
}

internal fun parseFriendInvite(raw: String): String? {
    val host = BuildConfig.FRIENDS_LINK_HOST.takeIf(String::isNotBlank) ?: return null
    val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
    if (!"https".equals(uri.scheme, ignoreCase = true) ||
        !host.equals(uri.host, ignoreCase = true) ||
        uri.rawUserInfo != null ||
        (uri.port != -1 && uri.port != 443)
    ) {
        return null
    }
    val path = uri.rawPath ?: return null
    if (!path.startsWith(FRIEND_INVITE_PATH)) return null
    return path.removePrefix(FRIEND_INVITE_PATH).takeIf(friendIdPattern::matches)
}
