package ru.kheynov.vrubay.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import ru.kheynov.vrubay.BuildConfig
import ru.kheynov.vrubay.data.thumbnail

@Composable
internal fun Cover(id: String) {
    val bitmap by produceState<ImageBitmap?>(null, id) {
        value = thumbnail(id)?.asImageBitmap()
    }
    Box(Modifier.size(64.dp, 40.dp).clip(RoundedCornerShape(6.dp)).background(ink), Alignment.Center) {
        bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            ?: Label("▶", 15, mint)
    }
}

@Composable
internal fun JoinCode(modifier: Modifier) {
    val qr = remember {
        val matrix = QRCodeWriter().encode(BuildConfig.PARTY_URL, BarcodeFormat.QR_CODE, 640, 640)
        val pixels = IntArray(640 * 640) { if (matrix[it % 640, it / 640]) -16777216 else -1 }
        Bitmap.createBitmap(pixels, 640, 640, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
    Image(qr, "Открыть Врубай", modifier.clip(surface), filterQuality = FilterQuality.None)
}
