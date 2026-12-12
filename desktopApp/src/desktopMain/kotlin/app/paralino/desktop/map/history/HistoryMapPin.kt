package app.paralino.desktop.map.history

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.paralino.core.resources.CoreAppIcons.asPainterResource
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expressions.ast.Expression
import org.maplibre.compose.expressions.dsl.Feature.get
import org.maplibre.compose.expressions.dsl.asBoolean
import org.maplibre.compose.expressions.dsl.condition
import org.maplibre.compose.expressions.dsl.const
import org.maplibre.compose.expressions.dsl.image
import org.maplibre.compose.expressions.dsl.switch
import org.maplibre.compose.expressions.value.BooleanValue
import org.maplibre.compose.expressions.value.SymbolAnchor
import org.maplibre.compose.layers.SymbolLayer
import org.maplibre.compose.sources.VectorSource
import org.maplibre.compose.interaction.ClickResult

@Composable
fun MapLibreHistoryMarkerComposable(
    source: VectorSource,
    canTapOnMarker: Boolean,
    zIndex: Float,
    filter: Expression<BooleanValue>? = null,
    onClick: (String) -> Unit
) {
    SymbolLayer(
        id = "history-unclustered",
        source = source,
        iconImage = switch(
            condition(
                test = get("isClustered").asBoolean(),
                output = image(
                    historyMarkerIcon(
                        isAccurate = true,
                        isClustered = true
                    )
                )
            ),
            condition(
                test = get("isInaccurate").asBoolean(),
                output = image(
                    historyMarkerIcon(
                        isAccurate = false,
                        isClustered = false
                    )
                )
            ),
            fallback = image(
                historyMarkerIcon(
                    isAccurate = true,
                    isClustered = false
                )
            )
        ),
        iconAllowOverlap = const(true),
        filter = filter,
        sortKey = const(zIndex),
        onClick = if (canTapOnMarker) {
            { features ->
                features.firstOrNull()?.let { feature ->
                    feature.id?.jsonPrimitive?.content?.let { onClick(it) }
                    ClickResult.Consume
                } ?: ClickResult.Pass
            }
        } else {
            null
        },
        iconAnchor = switch(
            condition(
                test = get("isClustered").asBoolean(),
                output = const(SymbolAnchor.Center)
            ),
            fallback = const(SymbolAnchor.Bottom)
        )
    )
}

@Composable
fun MapLibreHistoryStartStopMarkerComposable(
    source: VectorSource,
    canTapOnMarker: Boolean,
    zIndex: Float,
    filter: Expression<BooleanValue>? = null,
    onClick: (String) -> Unit
) {
    SymbolLayer(
        id = "history-start-stop",
        source = source,
        iconImage = switch(
            condition(
                test = get("isStartPoint").asBoolean(),
                output = image(historyStartStopMarkerIcon(content = "A"))
            ),
            fallback = image(historyStartStopMarkerIcon(content = "B"))
        ),
        iconAllowOverlap = const(true),
        textAllowOverlap = const(true),
        iconIgnorePlacement = const(true),
        textIgnorePlacement = const(true),
        filter = filter,
        sortKey = const(zIndex),
        iconAnchor = const(SymbolAnchor.Center),
        onClick = if (canTapOnMarker) {
            { features ->
                features.firstOrNull()?.let { feature ->
                    val pointId = feature.properties?.get("pointId")?.jsonPrimitive?.content
                        ?: feature.id?.jsonPrimitive?.content
                    if (pointId != null) {
                        onClick(pointId)
                        ClickResult.Consume
                    } else {
                        ClickResult.Pass
                    }
                } ?: ClickResult.Pass
            }
        } else {
            null
        },
    )
}

@Composable
internal fun historyMarkerIcon(
    isAccurate: Boolean,
    isClustered: Boolean
): ImageBitmap {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val painter = (
        if (isClustered) {
            app.paralino.core.resources.CoreAppIcons.CircleCircle
        } else if (isAccurate) {
            app.paralino.core.resources.CoreAppIcons.LocationOnFilled
        } else {
            app.paralino.core.resources.CoreAppIcons.NotListedLocationFilled
        }
        ).asPainterResource()
    val sizeDp = if (isClustered) 24 else if (isAccurate) 16 else 28
    return remember(isAccurate, isClustered, density) {
        val px = with(density) { sizeDp.dp.toPx() }.roundToInt().coerceAtLeast(1)
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(px, px)
        val canvas = surface.canvas.asComposeCanvas()
        val drawSize = androidx.compose.ui.geometry.Size(px.toFloat(), px.toFloat())
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
            density,
            androidx.compose.ui.unit.LayoutDirection.Ltr,
            canvas,
            drawSize,
        ) {
            if (isClustered) {
                drawCircle(
                    color = app.paralino.core.ui.theme.AppColors.lightSurface,
                    radius = size.width / 2f,
                    center = center,
                )
            }
            with(painter) {
                draw(
                    size = drawSize,
                    colorFilter = if (isClustered) {
                        androidx.compose.ui.graphics.ColorFilter.tint(app.paralino.core.ui.theme.AppColors.redMain)
                    } else {
                        null
                    },
                )
            }
        }
        surface.makeImageSnapshot().toComposeImageBitmap()
    }
}

@Composable
private fun historyStartStopMarkerIcon(content: String): ImageBitmap {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
    return remember(content, density) {
        val px = with(density) { 18.dp.toPx() }.roundToInt().coerceAtLeast(1)
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(px, px)
        val canvas = surface.canvas.asComposeCanvas()
        val drawSize = androidx.compose.ui.geometry.Size(px.toFloat(), px.toFloat())
        androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
            density,
            androidx.compose.ui.unit.LayoutDirection.Ltr,
            canvas,
            drawSize,
        ) {
            drawCircle(
                color = app.paralino.core.ui.theme.AppColors.redMain,
                radius = size.width / 2f,
                center = center,
            )
            drawCircle(
                color = androidx.compose.ui.graphics.Color.White,
                radius = size.width / 2f - with(density) { 0.5.dp.toPx() },
                center = center,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = with(density) { 1.dp.toPx() }),
            )
            val layout = textMeasurer.measure(
                text = androidx.compose.ui.text.AnnotatedString(content),
                style = androidx.compose.ui.text.TextStyle(
                    color = androidx.compose.ui.graphics.Color.White,
                    fontSize = 10.sp,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                ),
            )
            drawText(
                textLayoutResult = layout,
                topLeft = androidx.compose.ui.geometry.Offset(
                    x = center.x - layout.size.width / 2f,
                    y = center.y - layout.size.height / 2f,
                ),
            )
        }
        surface.makeImageSnapshot().toComposeImageBitmap()
    }
}

