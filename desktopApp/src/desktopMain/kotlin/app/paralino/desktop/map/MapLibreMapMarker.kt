package app.paralino.desktop.map

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.paralino.core.models.base.ImageModel
import app.paralino.core.models.base.ImageType
import app.paralino.core.models.location.LatLng
import app.paralino.core.resources.icons.Res
import app.paralino.core.resources.icons.ic_person
import app.paralino.core.resources.mokoPainterResource
import app.paralino.core.utils.Emojis
import org.jetbrains.compose.resources.painterResource
import kotlin.math.roundToInt
import app.paralino.core.presentation.map.MapMarkerStyle
import app.paralino.core.presentation.map.MapPinData
import app.paralino.core.presentation.map.MapPinType
import app.paralino.core.ui.components.MapMarkerContent
import app.paralino.core.ui.theme.AppColors
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.value.LineCap
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layers.FillLayer
import org.maplibre.compose.layers.LineLayer
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.GeoJsonData
import org.maplibre.compose.sources.VectorSource
import org.maplibre.compose.sources.rememberGeoJsonSource
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position


@Composable
fun MapLibreMarkerComposable(
    state: MapPinData,
    source: VectorSource,
    canTapOnMarker: Boolean,
    zIndex: Float,
    onClick: (MapPinData) -> Unit
) {
    SymbolLayer(
        id = "map-marker-${state.markerId}",
        source = source,
        iconImage = image(mapMarkerIcon(state)),
        iconAllowOverlap = const(true),
        textAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        textIgnorePlacement = const(true),
        onClick = if (canTapOnMarker) {
            {
                onClick(state)
                ClickResult.Consume
            }
        } else {
            null
        },
        sortKey = const(zIndex),
        iconAnchor = when (state.markerStyle) {
            MapMarkerStyle.PIN -> const(SymbolAnchor.Bottom)
            MapMarkerStyle.CIRCLE -> const(SymbolAnchor.Center)
        }
    )
}

@Composable
fun MapLibreMapCircle(
    markerId: String,
    lat: Double,
    lng: Double,
    accuracy: Float,
//    canTapOnMarker: Boolean,
    pinType: MapPinType,
    isFocused: Boolean,
    isSatelliteMode: Boolean,
    onClick: () -> Unit
) {
    val circlePolygon = remember(lat, lng, accuracy) {
        buildAccuracyCirclePolygon(
            center = LatLng(lat = lat, lng = lng),
            radiusMeters = accuracy.toDouble()
        )
    }

    val circleSource = circlePolygon?.let {
        rememberGeoJsonSource(
            data = GeoJsonData.Features(it)
        )
    }

    val fillColor = when (pinType) {
        MapPinType.MEMBER -> AppColors.accentDark.copy(alpha = 0.5f)

        MapPinType.PLACE -> {
            if (isSatelliteMode) {
                Color.Blue.copy(alpha = 0.2f)
            } else {
                if (isSystemInDarkTheme()) {
                    AppColors.accent.copy(alpha = 0.15f)
                } else {
                    Color.Blue.copy(alpha = 0.15f)
                }
            }
        }

        MapPinType.PRIVACY_ZONE -> {
            if (isSatelliteMode) {
                Color.Black.copy(alpha = 0.4f)
            } else {
                if (isSystemInDarkTheme()) {
                    AppColors.accentDark.copy(alpha = 0.25f)
                } else {
                    Color.Black.copy(alpha = 0.25f)
                }
            }
        }
    }

    val strokeColor = when (pinType) {
        MapPinType.MEMBER -> Color.White
        MapPinType.PLACE -> Color.Blue
        MapPinType.PRIVACY_ZONE -> {
            if (isSystemInDarkTheme() || isSatelliteMode) {
                AppColors.redMain
            } else {
                Color.Black
            }
        }
    }

    val strokeWidth = when (pinType) {
        MapPinType.MEMBER -> 2.dp
        MapPinType.PLACE -> 0.dp
        MapPinType.PRIVACY_ZONE -> 4.dp
    }

    val strokeDash = when (pinType) {
        MapPinType.MEMBER -> null
        MapPinType.PLACE -> null
        MapPinType.PRIVACY_ZONE -> const(listOf(2.5f, 1.5f))
    }

    val circleSortKey = const(if (isFocused) 11f else 10f)

    if (circleSource != null) {
        FillLayer(
            id = "circle-fill-${markerId}",
            source = circleSource,
            color = const(fillColor),
            outlineColor = const(Color.Transparent),
            sortKey = circleSortKey,
            onClick = {
                onClick()
                ClickResult.Consume
            }
        )

        if (strokeWidth > 0.dp) {
            LineLayer(
                id = "circle-stroke-${markerId}",
                source = circleSource,
                color = const(strokeColor),
                width = const(strokeWidth),
                dasharray = strokeDash,
                cap = const(LineCap.Round),
                sortKey = circleSortKey,
                onClick = {
                    onClick()
                    ClickResult.Consume
                }
            )
        }
    }
}

@Composable
private fun mapMarkerIcon(
    state: MapPinData,
): ImageBitmap {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val surfaceColor = MaterialTheme.colors.surface
    val backgroundColor = MaterialTheme.colors.background
    val tapImage = state.image ?: ImageModel.emoji(Emojis.lock)
    val emojiPainter = when (tapImage.getImageType()) {
        ImageType.emoji -> tapImage.getImageValue()?.let {
            mokoPainterResource(Emojis.getResourceFromIcon(it))
        }
        ImageType.placeholder -> painterResource(Res.drawable.ic_person)
        ImageType.fileWithKey, null -> null
    }
    val textMeasurer = rememberTextMeasurer()
    return remember(state.markerId, state.active, state.focused, state.image, state.markerStyle, density) {
        val pinPx = with(density) { state.getPinSize().dp.toPx() }
        val sizePx = pinPx.roundToInt().coerceAtLeast(1)
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(sizePx, sizePx)
        val canvas = surface.canvas.asComposeCanvas()
        val drawSize = Size(pinPx, pinPx)
        CanvasDrawScope().draw(density, androidx.compose.ui.unit.LayoutDirection.Ltr, canvas, drawSize) {
            drawMarkerIconContent(
                state = state,
                surfaceColor = surfaceColor,
                backgroundColor = backgroundColor,
                painter = emojiPainter,
                textMeasurer = textMeasurer,
            )
        }
        surface.makeImageSnapshot().toComposeImageBitmap()
    }
}

private fun DrawScope.drawMarkerIconContent(
    state: MapPinData,
    surfaceColor: Color,
    backgroundColor: Color,
    painter: Painter?,
    textMeasurer: TextMeasurer,
) {
    val total = size.width
    val circleColor = if (state.active) AppColors.accentDark else Color.DarkGray
    val innerCenter: Offset
    val innerRadius: Float
    if (state.markerStyle == MapMarkerStyle.PIN) {
        val circleRadius = (total / 2f) * 0.9f
        val center = Offset(total / 2f, circleRadius)
        drawPath(createPinPath(total), color = circleColor)
        innerCenter = Offset(total / 2f, total * 0.45f)
        innerRadius = total * 0.36f
    } else {
        innerCenter = Offset(total / 2f, total / 2f)
        innerRadius = total * 0.4f
    }
    drawCircle(color = surfaceColor, radius = innerRadius, center = innerCenter)
    if (painter != null) {
        drawContext.canvas.save()
        val clipPath = Path().apply {
            addOval(
                Rect(
                    left = innerCenter.x - innerRadius,
                    top = innerCenter.y - innerRadius,
                    right = innerCenter.x + innerRadius,
                    bottom = innerCenter.y + innerRadius,
                ),
            )
        }
        drawContext.canvas.clipPath(clipPath)
        val imageSizePx = innerRadius * 2f * 0.7f
        with(painter) {
            withTransform({
                translate(
                    innerCenter.x - imageSizePx / 2f,
                    innerCenter.y - imageSizePx / 2f,
                )
            }) {
                draw(
                    size = Size(imageSizePx, imageSizePx),
                    colorFilter = if (!state.active) grayscaleFilter else null,
                )
            }
        }
        drawContext.canvas.restore()
    }
    if (state.pinType == MapPinType.PRIVACY_ZONE) {
        val badgeCenter = Offset(total * 0.78f, total * 0.78f)
        val badgeRadius = total * 0.22f
        drawCircle(color = backgroundColor, radius = badgeRadius, center = badgeCenter)
        drawCircle(
            color = AppColors.accentDark.copy(alpha = 0.2f),
            radius = badgeRadius,
            center = badgeCenter,
        )
        val lockText = textMeasurer.measure(
            text = AnnotatedString("🔒"),
            style = androidx.compose.ui.text.TextStyle(fontSize = (total * 0.28f).toSp()),
        )
        drawText(
            textLayoutResult = lockText,
            topLeft = Offset(
                x = badgeCenter.x - lockText.size.width / 2f,
                y = badgeCenter.y - lockText.size.height / 2f,
            ),
        )
    }
}

private val grayscaleFilter = ColorFilter.colorMatrix(
    ColorMatrix().apply { setToSaturation(0f) },
)

private fun createPinPath(totalSize: Float): Path {
    val pointerHeight = totalSize * 0.1f
    val circleRadius = (totalSize / 2f) * 0.9f
    val circleCenter = Offset(totalSize / 2f, circleRadius)
    val circleBottomY = circleCenter.y + circleRadius
    val circlePath = Path().apply {
        addOval(
            Rect(
                left = circleCenter.x - circleRadius,
                top = circleCenter.y - circleRadius,
                right = circleCenter.x + circleRadius,
                bottom = circleCenter.y + circleRadius,
            ),
        )
    }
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
        path2 = trianglePath,
    )
}

private fun buildAccuracyCirclePolygon(
    center: LatLng,
    radiusMeters: Double,
    points: Int = 64
): Polygon? {
    if (radiusMeters <= 0 || points < 3) return null
    val angleStep = 360.0 / points
    val ring = mutableListOf<Position>()

    repeat(points) { index ->
        val heading = index * angleStep
        val target = MapLibreMapUtils.computeOffset(center, radiusMeters, heading)
        ring.add(Position(longitude = target.lng, latitude = target.lat))
    }

    // Close the ring by repeating the first coordinate
    ring.add(ring.first())

    return Polygon(coordinates = listOf(ring))
}