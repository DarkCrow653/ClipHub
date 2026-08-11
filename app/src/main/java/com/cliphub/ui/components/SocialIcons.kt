package com.cliphub.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val VibrantPurple = Color(0xFFA855F7)

@Composable
fun SocialAppIcon(
    platform: String,
    modifier: Modifier = Modifier,
    tint: Color = VibrantPurple
) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        when (platform.lowercase()) {
            "youtube" -> YouTubeIcon(tint = tint)
            "instagram" -> InstagramIcon(tint = tint)
            "tiktok" -> TikTokIcon(tint = tint)
            "facebook" -> FacebookIcon(tint = tint)
            else -> GenericSocialIcon(platform = platform, tint = tint)
        }
    }
}

@Composable
fun YouTubeIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val width = size.width
        val height = size.height
        
        // YouTube play button background box
        drawRoundRect(
            color = tint,
            topLeft = Offset(0f, height * 0.18f),
            size = Size(width, height * 0.64f),
            cornerRadius = CornerRadius(width * 0.22f, height * 0.22f)
        )
        
        // Inner play triangle
        val trianglePath = Path().apply {
            moveTo(width * 0.38f, height * 0.36f)
            lineTo(width * 0.68f, height * 0.50f)
            lineTo(width * 0.38f, height * 0.64f)
            close()
        }
        drawPath(path = trianglePath, color = Color(0xFF0A0A0F))
    }
}

@Composable
fun InstagramIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val width = size.width
        val height = size.height
        val strokeWidth = width * 0.12f
        
        // Camera outer squircle
        drawRoundRect(
            color = tint,
            topLeft = Offset(strokeWidth / 2, strokeWidth / 2),
            size = Size(width - strokeWidth, height - strokeWidth),
            cornerRadius = CornerRadius(width * 0.28f, height * 0.28f),
            style = Stroke(width = strokeWidth)
        )
        
        // Inner lens circle
        drawCircle(
            color = tint,
            radius = width * 0.22f,
            center = Offset(width / 2, height / 2),
            style = Stroke(width = strokeWidth)
        )
        
        // Top right flash dot
        drawCircle(
            color = tint,
            radius = width * 0.05f,
            center = Offset(width * 0.72f, height * 0.28f)
        )
    }
}

@Composable
fun TikTokIcon(tint: Color) {
    Canvas(modifier = Modifier.size(24.dp)) {
        val width = size.width
        val height = size.height
        val strokeWidth = width * 0.13f
        
        // TikTok musical note shape
        val path = Path().apply {
            moveTo(width * 0.52f, height * 0.15f)
            cubicTo(
                width * 0.52f, height * 0.32f,
                width * 0.68f, height * 0.42f,
                width * 0.85f, height * 0.42f
            )
            moveTo(width * 0.52f, height * 0.15f)
            lineTo(width * 0.52f, height * 0.62f)
            cubicTo(
                width * 0.52f, height * 0.82f,
                width * 0.32f, height * 0.88f,
                width * 0.22f, height * 0.74f
            )
            cubicTo(
                width * 0.12f, height * 0.60f,
                width * 0.28f, height * 0.48f,
                width * 0.48f, height * 0.52f
            )
        }
        drawPath(
            path = path,
            color = tint,
            style = Stroke(width = strokeWidth)
        )
    }
}

@Composable
fun FacebookIcon(tint: Color) {
    Box(
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(tint),
        contentAlignment = Alignment.BottomEnd
    ) {
        Text(
            text = "f",
            color = Color(0xFF0A0A0F),
            fontSize = 20.sp,
            fontWeight = FontWeight.Black,
            modifier = Modifier.padding(end = 4.dp, bottom = 0.dp)
        )
    }
}

@Composable
fun GenericSocialIcon(platform: String, tint: Color) {
    Text(
        text = platform.take(2).uppercase(),
        color = tint,
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold
    )
}
