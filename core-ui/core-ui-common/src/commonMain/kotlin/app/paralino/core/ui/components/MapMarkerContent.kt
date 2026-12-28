package app.paralino.core.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.paralino.core.models.base.DeviceType
import app.paralino.core.models.base.ImageModel
import app.paralino.core.presentation.map.MapMarkerStyle
import app.paralino.core.presentation.map.MapPinData
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.presentation.map.MapSpeedTone
import app.paralino.core.provider.current
import app.paralino.core.resources.CoreAppIcons
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import app.paralino.core.ui.theme.AppColors
import app.paralino.core.utils.Emojis

@Composable
fun MapMarkerContent(
    modifier: Modifier = Modifier,
    state: MapPinData,
    zoom: Double = 14.0
) {
    val pinSize = remember(state, zoom) {
        state.getPinSizeForZoom(zoom).dp
    }
    val speedTone = state.speedTone
    val speedText = state.speedText
    val showSpeedBubble = speedTone != null && !speedText.isNullOrBlank()

    if (!showSpeedBubble) {
        MarkerPin(
            modifier = modifier.size(pinSize),
            state = state,
            pinSize = pinSize
        )
        return
    }

    // D-style speed bubble next to the avatar. The bitmap is padded
    // symmetrically so the map anchor (bottom-center / center) still points
    // at the pin itself.
    val isBig = pinSize >= 90.dp
    val bubbleWidth = if (isBig) 92.dp else 60.dp
    val gap = 4.dp
    val padX = bubbleWidth + gap
    val bubbleTop = (pinSize * 0.5f - (if (isBig) 30.dp else 20.dp) - (if (isBig) 8.dp else 2.dp))
        .coerceAtLeast(0.dp)

    Box(modifier = modifier.size(width = pinSize + padX * 2, height = pinSize)) {
        MarkerPin(
            modifier = Modifier.align(Alignment.Center).size(pinSize),
            state = state,
            pinSize = pinSize
        )
        SpeedBubble(
            tone = speedTone,
            text = speedText,
            limitKmh = state.speedLimitLabel,
            big = isBig,
            modifier = Modifier
                .align(Alignment.TopStart)
                .offset(x = padX + pinSize * 0.5f + pinSize * 0.4f + gap, y = bubbleTop)
        )
    }
}

@Composable
private fun SpeedBubble(
    tone: MapSpeedTone,
    text: String,
    limitKmh: String?,
    big: Boolean,
    modifier: Modifier = Modifier
) {
    val background = when (tone) {
        MapSpeedTone.WALK -> Color(0xFF3B82F6)
        MapSpeedTone.BIKE -> Color(0xFF10A37F)
        MapSpeedTone.DRIVE -> Color(0xFFF59E0B)
        MapSpeedTone.FAST -> Color(0xFFEF4444)
        MapSpeedTone.OVER_LIMIT -> Color(0xFFDC2626)
    }
    val emoji = when (tone) {
        MapSpeedTone.WALK -> "\uD83D\uDEB6"
        MapSpeedTone.BIKE -> "\uD83D\uDEB4"
        MapSpeedTone.DRIVE -> "\uD83D\uDE97"
        MapSpeedTone.FAST -> "\uD83C\uDFCE"
        MapSpeedTone.OVER_LIMIT -> "\uD83D\uDEA8"
    }
    val displayText = if (limitKmh.isNullOrBlank()) text else "$text · $limitKmh"
    val bubbleHeight = if (big) 30.dp else 20.dp
    val fontSize = if (big) 14.sp else 10.sp
    val paddingH = if (big) 9.dp else 6.dp

    Row(
        modifier = modifier
            .height(bubbleHeight)
            .background(color = background, shape = RoundedCornerShape(50))
            .padding(horizontal = paddingH),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = emoji, fontSize = if (big) 15.sp else 11.sp, maxLines = 1)
        Spacer(modifier = Modifier.width(if (big) 3.dp else 2.dp))
        Text(
            text = displayText,
            color = Color.White,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun MarkerPin(
    modifier: Modifier = Modifier,
    state: MapPinData,
    pinSize: Dp
) {
    val pxSize = with(LocalDensity.current) { pinSize.toPx() }

    Box(
        modifier = modifier.size(pinSize),
        contentAlignment = Alignment.TopCenter
    ) {
        if (state.markerStyle == MapMarkerStyle.PIN) {
            val pinPath = remember(pxSize) {
                createPinPath(pxSize)
            }
            Canvas(modifier = Modifier.matchParentSize()) {
                drawPath(
                    path = pinPath,
                    color = if (state.active) AppColors.accentDark else Color.DarkGray
                )
            }
        }
        val maxSize = when (state.markerStyle) {
            MapMarkerStyle.PIN -> 0.9f
            MapMarkerStyle.CIRCLE -> 1f
        }
        Box(
            modifier = Modifier.size(pinSize * maxSize),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(
                        pinSize * when (DeviceType.current) {
                            DeviceType.Android, DeviceType.Desktop -> 0.8f
                            DeviceType.iOS -> 0.7f
                        }
                    )
                    .background(
                        color = MaterialTheme.colors.surface,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                // when rendering on iOS size is not the same, probably because of bubble image from moko
                ImageModelImage(
                    modifier = Modifier.matchParentSize(),
                    imageModel = state.image ?: ImageModel.emoji(Emojis.lock),
                    clipShape = CircleShape,
                    useBackgroundForEmoji = false,
                    colorFilter = if (!state.active) {
                        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })
                    } else {
                        null
                    }
                )
            }
        }

        when (state.pinType) {
            MapPinType.PRIVACY_ZONE -> {
                Icon(
                    modifier = Modifier
                        .size(pinSize / 2)
                        .background(
                            color = MaterialTheme.colors.background,
                            shape = CircleShape
                        )
                        .background(
                            color = AppColors.accentDark.copy(alpha = 0.2f),
                            shape = CircleShape
                        )
                        .padding(1.dp)
                        .align(Alignment.BottomEnd),
                    painter = CoreAppIcons.PrivacyZone.asPainterResource(),
                    tint = AppColors.accentDark,
                    contentDescription = null
                )
            }

            MapPinType.MEMBER,
            MapPinType.PLACE -> {}
        }
    }
}

private fun createPinPath(totalSize: Float): Path {
    val pointerHeight = totalSize * 0.1f
    val circleRadius = (totalSize / 2f) * 0.9f
    val circleCenter = Offset(totalSize / 2f, circleRadius)
    val circleBottomY = circleCenter.y + circleRadius

    // Circle path
    val circlePath = Path().apply {
        addOval(
            Rect(
                left = circleCenter.x - circleRadius,
                top = circleCenter.y - circleRadius,
                right = circleCenter.x + circleRadius,
                bottom = circleCenter.y + circleRadius
            )
        )
    }

    // Triangle path
    val triangleHalfWidth = circleRadius * 0.45f
    val triangleOverlap = pointerHeight * 0.8f
    val trianglePath = Path().apply {
        moveTo(totalSize / 2f, circleBottomY + pointerHeight)
        lineTo(totalSize / 2f - triangleHalfWidth, circleBottomY - triangleOverlap)
        lineTo(totalSize / 2f + triangleHalfWidth, circleBottomY - triangleOverlap)
        close()
    }

    return Path.combine(
        operation = PathOperation.Union,
        path1 = circlePath,
        path2 = trianglePath
    )
}
