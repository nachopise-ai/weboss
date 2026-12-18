package com.metrolist.android.friends

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream

internal fun encodeFriendsAvatar(resolver: ContentResolver, uri: Uri): String? {
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(avatarSampleSize(info.size.width, info.size.height))
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val options = BitmapFactory.Options().apply {
            inSampleSize = avatarSampleSize(bounds.outWidth, bounds.outHeight)
        }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    }
    val side = minOf(bitmap.width, bitmap.height)
    val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, 144, 144, true)
    for (quality in listOf(86, 72, 58)) {
        val jpeg = ByteArrayOutputStream()
        if (scaled.compress(Bitmap.CompressFormat.JPEG, quality, jpeg) && jpeg.size() <= 24_576) {
            return Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP)
        }
    }
    return null
}

private fun avatarSampleSize(width: Int, height: Int): Int {
    require(width > 0 && height > 0)
    var sample = 1
    while (maxOf(width, height) / sample > 1024) sample *= 2
    return sample
}

